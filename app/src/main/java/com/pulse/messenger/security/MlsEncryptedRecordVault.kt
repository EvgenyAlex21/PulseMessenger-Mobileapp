package com.pulse.messenger.security

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.withLock
import java.util.concurrent.locks.ReentrantLock

/**
 * Android Keystore-backed encrypted storage for opaque MLS records.
 *
 * This is a persistence substrate only. It is not an OpenMLS StorageProvider implementation and
 * must not be passed off as one. In particular, deleting a SQLite row does not provide the
 * irrevocable key erasure required by OpenMLS for forward secrecy. See the native MLS README.
 */
class MlsEncryptedRecordVault(
    context: Context,
    databaseName: String = DEFAULT_DATABASE_NAME
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val databaseFile: File
    private val helper: SQLiteOpenHelper
    private val lock = ReentrantLock()

    init {
        require(databaseName.matches(Regex("^[A-Za-z0-9_.-]{1,80}\\.db$"))) {
            "Недопустимое имя хранилища MLS."
        }
        val directory = appContext.noBackupFilesDir
        check(directory.exists() || directory.mkdirs()) { "Не удалось создать закрытый каталог MLS." }
        databaseFile = File(directory, databaseName)
        ensureKeystoreKeys(databaseFile)

        helper = object : SQLiteOpenHelper(appContext, databaseFile.absolutePath, null, DATABASE_VERSION) {
            override fun onConfigure(db: SQLiteDatabase) {
                super.onConfigure(db)
                db.setForeignKeyConstraintsEnabled(true)
                db.execSQL("PRAGMA secure_delete = ON")
                db.execSQL("PRAGMA synchronous = FULL")
            }

            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE $TABLE_RECORDS (
                        $COLUMN_RECORD_ID TEXT NOT NULL PRIMARY KEY,
                        $COLUMN_GROUP_TAG TEXT NOT NULL,
                        $COLUMN_NONCE BLOB NOT NULL,
                        $COLUMN_CIPHERTEXT BLOB NOT NULL,
                        $COLUMN_FORMAT_VERSION INTEGER NOT NULL
                    )""".trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX ${TABLE_RECORDS}_group_idx ON $TABLE_RECORDS($COLUMN_GROUP_TAG)"
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                // No implicit destructive migration for cryptographic state.
                throw MlsVaultException("Неизвестная версия защищённого хранилища MLS: $oldVersion.")
            }
        }
    }

    /** Read one value. A missing record returns null; authentication failures throw. */
    fun get(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray): ByteArray? =
        transaction { get(accountId, groupId, recordType, recordKey) }

    /** Store one opaque record using AES-256-GCM and Android Keystore-managed keys. */
    fun put(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray, value: ByteArray) {
        transaction { put(accountId, groupId, recordType, recordKey, value) }
    }

    /** Delete one record. This is a logical DB deletion, not a forward-secrecy erasure guarantee. */
    fun delete(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray) {
        transaction { delete(accountId, groupId, recordType, recordKey) }
    }

    /** Delete every record belonging to a group identifier. */
    fun deleteGroup(accountId: ByteArray, groupId: ByteArray) {
        transaction { deleteGroup(accountId, groupId) }
    }

    /**
     * Run a batch of record mutations in one SQLite transaction. If the block throws, all writes
     * in the batch are rolled back. This is a building block for a future native operation
     * boundary, not proof that OpenMLS state transitions are currently transactional.
     */
    fun <T> transaction(block: Transaction.() -> T): T = lock.withLock {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val result = Transaction(db).block()
            db.setTransactionSuccessful()
            result
        } finally {
            db.endTransaction()
        }
    }

    /** Exposes no raw SQLite handle and keeps all mutations inside the owning transaction. */
    inner class Transaction internal constructor(private val db: SQLiteDatabase) {
        fun get(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray): ByteArray? {
            validateIdentity(accountId, groupId, recordType, recordKey)
            val groupTag = groupTag(accountId, groupId)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            db.query(
                TABLE_RECORDS,
                arrayOf(COLUMN_GROUP_TAG, COLUMN_NONCE, COLUMN_CIPHERTEXT, COLUMN_FORMAT_VERSION),
                "$COLUMN_RECORD_ID = ?",
                arrayOf(rowId),
                null,
                null,
                null,
                "1"
            ).use { cursor ->
                if (!cursor.moveToFirst()) return null
                val storedGroupTag = cursor.getString(0)
                    ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует group tag.")
                if (!MessageDigest.isEqual(groupTag.toByteArray(Charsets.US_ASCII), storedGroupTag.toByteArray(Charsets.US_ASCII))) {
                    throw MlsVaultIntegrityException("Нарушена привязка MLS-записи к группе.")
                }
                val nonce = cursor.getBlob(1)
                    ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует nonce.")
                val ciphertext = cursor.getBlob(2)
                    ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует ciphertext.")
                val version = cursor.getInt(3)
                if (version != FORMAT_VERSION) {
                    throw MlsVaultIntegrityException("Версия зашифрованной MLS-записи не поддерживается.")
                }
                return decrypt(rowId, groupTag, nonce, ciphertext)
            }
        }

        fun put(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray, value: ByteArray) {
            validateIdentity(accountId, groupId, recordType, recordKey)
            require(value.size <= MAX_RECORD_BYTES) { "MLS-запись превышает допустимый размер 16 МБ." }
            val groupTag = groupTag(accountId, groupId)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            val (nonce, ciphertext) = encrypt(rowId, groupTag, value)
            val values = ContentValues().apply {
                put(COLUMN_RECORD_ID, rowId)
                put(COLUMN_GROUP_TAG, groupTag)
                put(COLUMN_NONCE, nonce)
                put(COLUMN_CIPHERTEXT, ciphertext)
                put(COLUMN_FORMAT_VERSION, FORMAT_VERSION)
            }
            val result = db.insertWithOnConflict(TABLE_RECORDS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            check(result != -1L) { "Не удалось сохранить зашифрованное состояние MLS." }
        }

        fun delete(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray) {
            validateIdentity(accountId, groupId, recordType, recordKey)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            db.delete(TABLE_RECORDS, "$COLUMN_RECORD_ID = ?", arrayOf(rowId))
        }

        fun deleteGroup(accountId: ByteArray, groupId: ByteArray) {
            validateGroupIdentity(accountId, groupId)
            val groupTag = groupTag(accountId, groupId)
            db.delete(TABLE_RECORDS, "$COLUMN_GROUP_TAG = ?", arrayOf(groupTag))
        }
    }

    override fun close() {
        lock.withLock { helper.close() }
    }

    private fun encrypt(rowId: String, groupTag: String, value: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Let Android Keystore generate the IV; randomizedEncryptionRequired is enabled on the key.
        cipher.init(Cipher.ENCRYPT_MODE, loadAesKey())
        val nonce = cipher.iv ?: throw MlsVaultException("Android Keystore не вернул nonce для MLS-записи.")
        check(nonce.size == NONCE_BYTES) { "Android Keystore вернул nonce неверного размера." }
        cipher.updateAAD(associatedData(rowId, groupTag))
        return nonce to cipher.doFinal(value)
    }

    private fun decrypt(rowId: String, groupTag: String, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        if (nonce.size != NONCE_BYTES || ciphertext.size !in (TAG_BITS / 8)..(MAX_RECORD_BYTES + TAG_BITS / 8)) {
            throw MlsVaultIntegrityException("Повреждён формат зашифрованной MLS-записи.")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadAesKey(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData(rowId, groupTag))
        return try {
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw MlsVaultIntegrityException("Проверка подлинности MLS-записи не пройдена.", error)
        }
    }

    private fun associatedData(rowId: String, groupTag: String): ByteArray =
        FORMAT_DOMAIN + byteArrayOf(FORMAT_VERSION.toByte()) +
            rowId.toByteArray(Charsets.US_ASCII) + groupTag.toByteArray(Charsets.US_ASCII)

    private fun groupTag(accountId: ByteArray, groupId: ByteArray): String =
        hmac(GROUP_DOMAIN + lengthPrefix(accountId) + lengthPrefix(groupId)).toHex()

    private fun recordId(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray): String {
        val typeBytes = recordType.toByteArray(Charsets.UTF_8)
        return hmac(
            ROW_DOMAIN + lengthPrefix(accountId) + lengthPrefix(groupId) +
                lengthPrefix(typeBytes) + lengthPrefix(recordKey)
        ).toHex()
    }

    private fun hmac(input: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(loadHmacKey())
        return mac.doFinal(input)
    }

    private fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun lengthPrefix(value: ByteArray): ByteArray =
        ByteArrayOutputStream(value.size + 4).use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeInt(value.size)
                output.write(value)
            }
            buffer.toByteArray()
        }

    private fun validateGroupIdentity(accountId: ByteArray, groupId: ByteArray) {
        require(accountId.isNotEmpty() && accountId.size <= MAX_ACCOUNT_ID_BYTES) {
            "Недопустимый идентификатор аккаунта для MLS-хранилища."
        }
        require(groupId.isNotEmpty() && groupId.size <= MAX_GROUP_ID_BYTES) {
            "Недопустимый идентификатор MLS-группы."
        }
    }

    private fun validateIdentity(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray) {
        validateGroupIdentity(accountId, groupId)
        require(recordType.matches(RECORD_TYPE_PATTERN)) { "Недопустимый тип MLS-записи." }
        require(recordKey.size <= MAX_RECORD_KEY_BYTES) { "Недопустимый ключ MLS-записи." }
    }

    private fun loadAesKey(): SecretKey = loadKey(AES_KEY_ALIAS)
    private fun loadHmacKey(): SecretKey = loadKey(HMAC_KEY_ALIAS)

    private fun loadKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return (keyStore.getKey(alias, null) as? SecretKey)
            ?: throw MlsVaultKeyUnavailableException("Ключ Android Keystore недоступен: $alias")
    }

    private fun ensureKeystoreKeys(databaseFile: File) = synchronized(KEY_INIT_LOCK) {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val hasPersistentDatabase = databaseFile.exists() && databaseFile.length() > 0L
        val hasAes = keyStore.containsAlias(AES_KEY_ALIAS)
        val hasHmac = keyStore.containsAlias(HMAC_KEY_ALIAS)
        if (hasPersistentDatabase && (!hasAes || !hasHmac)) {
            throw MlsVaultKeyUnavailableException(
                "База MLS существует, но связанный ключ Android Keystore отсутствует. Данные не будут перешифрованы новым ключом."
            )
        }
        if (!hasAes) generateAesKey()
        if (!hasHmac) generateHmacKey()
    }

    private fun generateAesKey() {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                AES_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        generator.generateKey()
    }

    private fun generateHmacKey() {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(HMAC_KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        generator.generateKey()
    }

    companion object {
        const val DEFAULT_DATABASE_NAME = "pulse_mls_state_v1.db"

        private const val DATABASE_VERSION = 1
        private const val FORMAT_VERSION = 1
        private const val MAX_ACCOUNT_ID_BYTES = 512
        private const val MAX_GROUP_ID_BYTES = 512
        private const val MAX_RECORD_KEY_BYTES = 4096
        private const val MAX_RECORD_BYTES = 16 * 1024 * 1024
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val AES_KEY_ALIAS = "com.pulse.messenger.mls.state.aes.v1"
        private const val HMAC_KEY_ALIAS = "com.pulse.messenger.mls.state.index.hmac.v1"
        private const val TABLE_RECORDS = "mls_records"
        private const val COLUMN_RECORD_ID = "record_id"
        private const val COLUMN_GROUP_TAG = "group_tag"
        private const val COLUMN_NONCE = "nonce"
        private const val COLUMN_CIPHERTEXT = "ciphertext"
        private const val COLUMN_FORMAT_VERSION = "format_version"
        private val RECORD_TYPE_PATTERN = Regex("^[a-z][a-z0-9_.-]{0,63}$")
        private val KEY_INIT_LOCK = Any()
        private val FORMAT_DOMAIN = "PULSE-MLS-VAULT".toByteArray(Charsets.US_ASCII)
        private val GROUP_DOMAIN = "PULSE-MLS-GROUP-v1".toByteArray(Charsets.US_ASCII)
        private val ROW_DOMAIN = "PULSE-MLS-ROW-v1".toByteArray(Charsets.US_ASCII)
    }
}

open class MlsVaultException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

class MlsVaultIntegrityException(message: String, cause: Throwable? = null) : MlsVaultException(message, cause)

class MlsVaultKeyUnavailableException(message: String) : MlsVaultException(message)
