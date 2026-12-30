package com.pulse.messenger.security

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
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
                        $COLUMN_ACCOUNT_TAG TEXT,
                        $COLUMN_RECORD_TYPE_TAG TEXT,
                        $COLUMN_NONCE BLOB NOT NULL,
                        $COLUMN_CIPHERTEXT BLOB NOT NULL,
                        $COLUMN_FORMAT_VERSION INTEGER NOT NULL
                    )""".trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX ${TABLE_RECORDS}_group_idx ON $TABLE_RECORDS($COLUMN_GROUP_TAG)"
                )
                db.execSQL(
                    "CREATE INDEX ${TABLE_RECORDS}_account_type_idx ON $TABLE_RECORDS($COLUMN_ACCOUNT_TAG, $COLUMN_GROUP_TAG, $COLUMN_RECORD_TYPE_TAG)"
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion == 1 && newVersion == 2) {
                    // Preserve v1 ciphertext verbatim. Legacy records continue to decrypt with
                    // the installation key; only newly written rows use account-scoped keys.
                    db.execSQL("ALTER TABLE $TABLE_RECORDS ADD COLUMN $COLUMN_ACCOUNT_TAG TEXT")
                    db.execSQL("ALTER TABLE $TABLE_RECORDS ADD COLUMN $COLUMN_RECORD_TYPE_TAG TEXT")
                    db.execSQL(
                        "CREATE INDEX ${TABLE_RECORDS}_account_type_idx ON $TABLE_RECORDS($COLUMN_ACCOUNT_TAG, $COLUMN_GROUP_TAG, $COLUMN_RECORD_TYPE_TAG)"
                    )
                    return
                }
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
     * Enumerate records of one MLS type in one group. Raw record keys are recovered only after
     * successful AES-GCM authentication; database indexes remain HMACs.
     */
    fun listRecords(accountId: ByteArray, groupId: ByteArray, recordType: String): List<MlsVaultRecord> =
        transaction { listRecords(accountId, groupId, recordType) }

    /**
     * Delete the account AES key first, then remove its v2 records transactionally. If the
     * process stops between these steps, remaining ciphertext is inaccessible and writes fail
     * closed. This is account-scoped key invalidation, not per-epoch MLS forward-secrecy deletion.
     * Legacy v1 records are intentionally not silently claimed as erased.
     */
    fun destroyAccountScopedState(accountId: ByteArray): Int = lock.withLock {
        require(accountId.isNotEmpty() && accountId.size <= MAX_ACCOUNT_ID_BYTES) {
            "Недопустимый идентификатор аккаунта для MLS-хранилища."
        }
        val tag = accountTag(accountId)
        // Key-first ordering is deliberate: a crash can leave undecryptable ciphertext rows,
        // but cannot leave a deleted row's old account key available through this vault.
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        keyStore.deleteEntry(accountAesAlias(accountId))
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val removed = db.delete(
                TABLE_RECORDS,
                "$COLUMN_ACCOUNT_TAG = ?",
                arrayOf(tag)
            )
            db.setTransactionSuccessful()
            removed
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Run a batch of record mutations in one SQLite transaction. If the block throws, all writes
     * in the batch are rolled back. This is a building block for a future native operation
     * boundary, not proof that OpenMLS state transitions are currently transactional.
     */
    fun <T> transaction(block: Transaction.() -> T): T = lock.withLock {
        val db = helper.writableDatabase
        db.beginTransaction()
        val transaction = Transaction(db)
        try {
            val result = transaction.block()
            db.setTransactionSuccessful()
            result
        } finally {
            // Invalidate before ending the SQLite transaction. A block may return or retain
            // the Transaction receiver; neither case may permit later out-of-transaction I/O.
            transaction.finish()
            db.endTransaction()
        }
    }

    /**
     * Exposes no raw SQLite handle. The receiver is confined to the thread and lifetime of the
     * owning transaction block; escaped or cross-thread use fails before touching SQLite.
     */
    inner class Transaction internal constructor(private val db: SQLiteDatabase) {
        private val ownerThread = Thread.currentThread()
        @Volatile private var active = true

        internal fun finish() {
            active = false
        }

        private fun ensureActive() {
            check(active && Thread.currentThread() === ownerThread) {
                "MLS transaction handle can only be used on its owner thread while the block is active."
            }
        }

        fun get(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray): ByteArray? {
            ensureActive()
            validateIdentity(accountId, groupId, recordType, recordKey)
            val groupTag = groupTag(accountId, groupId)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            db.query(
                TABLE_RECORDS,
                arrayOf(
                    COLUMN_GROUP_TAG,
                    COLUMN_ACCOUNT_TAG,
                    COLUMN_RECORD_TYPE_TAG,
                    COLUMN_NONCE,
                    COLUMN_CIPHERTEXT,
                    COLUMN_FORMAT_VERSION
                ),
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
                if (!constantTimeAsciiEquals(groupTag, storedGroupTag)) {
                    throw MlsVaultIntegrityException("Нарушена привязка MLS-записи к группе.")
                }
                val nonce = cursor.getBlob(3)
                    ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует nonce.")
                val ciphertext = cursor.getBlob(4)
                    ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует ciphertext.")
                val version = cursor.getInt(5)
                return when (version) {
                    LEGACY_FORMAT_VERSION -> decrypt(
                        loadKey(AES_KEY_ALIAS),
                        legacyAssociatedData(rowId, groupTag),
                        nonce,
                        ciphertext
                    )
                    FORMAT_VERSION -> {
                        val storedAccountTag = cursor.getString(1)
                            ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует account tag.")
                        val storedTypeTag = cursor.getString(2)
                            ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует type tag.")
                        if (!constantTimeAsciiEquals(accountTag(accountId), storedAccountTag) ||
                            !constantTimeAsciiEquals(recordTypeTag(recordType), storedTypeTag)
                        ) {
                            throw MlsVaultIntegrityException("Нарушена привязка MLS-записи к аккаунту или типу.")
                        }
                        val encoded = decrypt(
                            loadAccountAesKey(accountId),
                            associatedData(rowId, storedAccountTag, groupTag, storedTypeTag),
                            nonce,
                            ciphertext
                        )
                        val record = decodeRecordPayload(encoded)
                        if (!MessageDigest.isEqual(record.recordKey, recordKey)) {
                            throw MlsVaultIntegrityException("Ключ MLS-записи не совпадает с индексом.")
                        }
                        record.value
                    }
                    else -> throw MlsVaultIntegrityException("Версия зашифрованной MLS-записи не поддерживается.")
                }
            }
        }

        fun put(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray, value: ByteArray) {
            ensureActive()
            validateIdentity(accountId, groupId, recordType, recordKey)
            require(value.size <= MAX_RECORD_BYTES) { "MLS-запись превышает допустимый размер 16 МБ." }
            val groupTag = groupTag(accountId, groupId)
            val accountTag = accountTag(accountId)
            val typeTag = recordTypeTag(recordType)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            val encoded = encodeRecordPayload(recordKey, value)
            val (nonce, ciphertext) = encrypt(
                loadOrCreateAccountAesKey(accountId, db),
                associatedData(rowId, accountTag, groupTag, typeTag),
                encoded
            )
            val values = ContentValues().apply {
                put(COLUMN_RECORD_ID, rowId)
                put(COLUMN_GROUP_TAG, groupTag)
                put(COLUMN_ACCOUNT_TAG, accountTag)
                put(COLUMN_RECORD_TYPE_TAG, typeTag)
                put(COLUMN_NONCE, nonce)
                put(COLUMN_CIPHERTEXT, ciphertext)
                put(COLUMN_FORMAT_VERSION, FORMAT_VERSION)
            }
            val result = db.insertWithOnConflict(TABLE_RECORDS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            check(result != -1L) { "Не удалось сохранить зашифрованное состояние MLS." }
        }

        fun listRecords(accountId: ByteArray, groupId: ByteArray, recordType: String): List<MlsVaultRecord> {
            ensureActive()
            validateGroupIdentity(accountId, groupId)
            require(recordType.matches(RECORD_TYPE_PATTERN)) { "Недопустимый тип MLS-записи." }
            val accountTag = accountTag(accountId)
            val groupTag = groupTag(accountId, groupId)
            val typeTag = recordTypeTag(recordType)
            val records = ArrayList<MlsVaultRecord>()
            db.query(
                TABLE_RECORDS,
                arrayOf(COLUMN_RECORD_ID, COLUMN_NONCE, COLUMN_CIPHERTEXT, COLUMN_FORMAT_VERSION),
                "$COLUMN_ACCOUNT_TAG = ? AND $COLUMN_GROUP_TAG = ? AND $COLUMN_RECORD_TYPE_TAG = ?",
                arrayOf(accountTag, groupTag, typeTag),
                null,
                null,
                "$COLUMN_RECORD_ID ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    if (records.size >= MAX_LIST_RECORDS) {
                        throw MlsVaultException("Слишком много MLS-записей одного типа для безопасного перечисления.")
                    }
                    val rowId = cursor.getString(0)
                        ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует идентификатор.")
                    val nonce = cursor.getBlob(1)
                        ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует nonce.")
                    val ciphertext = cursor.getBlob(2)
                        ?: throw MlsVaultIntegrityException("В MLS-записи отсутствует ciphertext.")
                    val version = cursor.getInt(3)
                    if (version != FORMAT_VERSION) {
                        throw MlsVaultIntegrityException("В списке обнаружен неподдерживаемый формат MLS-записи.")
                    }
                    val encoded = decrypt(
                        loadAccountAesKey(accountId),
                        associatedData(rowId, accountTag, groupTag, typeTag),
                        nonce,
                        ciphertext
                    )
                    val decoded = decodeRecordPayload(encoded)
                    val expectedRowId = recordId(accountId, groupId, recordType, decoded.recordKey)
                    if (!constantTimeAsciiEquals(expectedRowId, rowId)) {
                        throw MlsVaultIntegrityException("MLS-запись не соответствует своему непрозрачному индексу.")
                    }
                    records += MlsVaultRecord(decoded.recordKey, decoded.value)
                }
            }
            return records
        }

        fun delete(accountId: ByteArray, groupId: ByteArray, recordType: String, recordKey: ByteArray) {
            ensureActive()
            validateIdentity(accountId, groupId, recordType, recordKey)
            val rowId = recordId(accountId, groupId, recordType, recordKey)
            db.delete(TABLE_RECORDS, "$COLUMN_RECORD_ID = ?", arrayOf(rowId))
        }

        fun deleteGroup(accountId: ByteArray, groupId: ByteArray) {
            ensureActive()
            validateGroupIdentity(accountId, groupId)
            val groupTag = groupTag(accountId, groupId)
            db.delete(TABLE_RECORDS, "$COLUMN_GROUP_TAG = ?", arrayOf(groupTag))
        }
    }

    override fun close() {
        lock.withLock { helper.close() }
    }

    private fun encrypt(key: SecretKey, aad: ByteArray, value: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Let Android Keystore generate the IV; randomizedEncryptionRequired is enabled on the key.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val nonce = cipher.iv ?: throw MlsVaultException("Android Keystore не вернул nonce для MLS-записи.")
        check(nonce.size == NONCE_BYTES) { "Android Keystore вернул nonce неверного размера." }
        cipher.updateAAD(aad)
        return nonce to cipher.doFinal(value)
    }

    private fun decrypt(key: SecretKey, aad: ByteArray, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        if (nonce.size != NONCE_BYTES || ciphertext.size !in (TAG_BITS / 8)..(MAX_RECORD_BYTES + MAX_RECORD_PAYLOAD_OVERHEAD)) {
            throw MlsVaultIntegrityException("Повреждён формат зашифрованной MLS-записи.")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw MlsVaultIntegrityException("Проверка подлинности MLS-записи не пройдена.", error)
        }
    }

    private fun legacyAssociatedData(rowId: String, groupTag: String): ByteArray =
        FORMAT_DOMAIN + byteArrayOf(LEGACY_FORMAT_VERSION.toByte()) +
            rowId.toByteArray(Charsets.US_ASCII) + groupTag.toByteArray(Charsets.US_ASCII)

    private fun associatedData(rowId: String, accountTag: String, groupTag: String, typeTag: String): ByteArray =
        FORMAT_DOMAIN + byteArrayOf(FORMAT_VERSION.toByte()) +
            accountTag.toByteArray(Charsets.US_ASCII) +
            groupTag.toByteArray(Charsets.US_ASCII) +
            typeTag.toByteArray(Charsets.US_ASCII) +
            rowId.toByteArray(Charsets.US_ASCII)

    private data class DecodedRecord(val recordKey: ByteArray, val value: ByteArray)

    private fun encodeRecordPayload(recordKey: ByteArray, value: ByteArray): ByteArray {
        require(recordKey.size <= MAX_RECORD_KEY_BYTES)
        require(value.size <= MAX_RECORD_BYTES)
        return ByteArrayOutputStream(recordKey.size + value.size + 8).use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeInt(RECORD_PAYLOAD_VERSION)
                output.writeInt(recordKey.size)
                output.write(recordKey)
                output.writeInt(value.size)
                output.write(value)
            }
            buffer.toByteArray()
        }
    }

    private fun decodeRecordPayload(payload: ByteArray): DecodedRecord {
        try {
            DataInputStream(payload.inputStream()).use { input ->
                if (input.readInt() != RECORD_PAYLOAD_VERSION) {
                    throw MlsVaultIntegrityException("Версия полезной нагрузки MLS-записи не поддерживается.")
                }
                val keySize = input.readInt()
                if (keySize !in 0..MAX_RECORD_KEY_BYTES || keySize > input.available()) {
                    throw MlsVaultIntegrityException("Некорректная длина ключа MLS-записи.")
                }
                val key = ByteArray(keySize).also(input::readFully)
                val valueSize = input.readInt()
                if (valueSize !in 0..MAX_RECORD_BYTES || valueSize != input.available()) {
                    throw MlsVaultIntegrityException("Некорректная длина значения MLS-записи.")
                }
                val value = ByteArray(valueSize).also(input::readFully)
                return DecodedRecord(key, value)
            }
        } catch (error: MlsVaultException) {
            throw error
        } catch (error: Exception) {
            throw MlsVaultIntegrityException("Повреждена сериализация MLS-записи.", error)
        }
    }

    private fun accountTag(accountId: ByteArray): String =
        hmac(ACCOUNT_DOMAIN + lengthPrefix(accountId)).toHex()

    private fun recordTypeTag(recordType: String): String =
        hmac(TYPE_DOMAIN + lengthPrefix(recordType.toByteArray(Charsets.UTF_8))).toHex()

    private fun accountAesAlias(accountId: ByteArray): String =
        ACCOUNT_AES_KEY_PREFIX + MessageDigest.getInstance("SHA-256").digest(accountId).toHex()

    private fun loadOrCreateAccountAesKey(accountId: ByteArray, db: SQLiteDatabase): SecretKey = synchronized(KEY_INIT_LOCK) {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val alias = accountAesAlias(accountId)
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return@synchronized existing
        val existingRows = db.query(
            TABLE_RECORDS,
            arrayOf(COLUMN_RECORD_ID),
            "$COLUMN_ACCOUNT_TAG = ?",
            arrayOf(accountTag(accountId)),
            null, null, null, "1"
        ).use { it.moveToFirst() }
        if (existingRows) {
            throw MlsVaultKeyUnavailableException(
                "Ключ MLS-аккаунта отсутствует, хотя зашифрованные записи ещё существуют. Новый ключ не будет создан автоматически."
            )
        }
        generateAesKey(alias)
        (KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.getKey(alias, null) as? SecretKey)
            ?: throw MlsVaultKeyUnavailableException("Не удалось создать ключ MLS-аккаунта в Android Keystore.")
    }

    private fun loadAccountAesKey(accountId: ByteArray): SecretKey {
        val alias = accountAesAlias(accountId)
        return loadKey(alias)
    }

    private fun constantTimeAsciiEquals(left: String, right: String): Boolean =
        MessageDigest.isEqual(left.toByteArray(Charsets.US_ASCII), right.toByteArray(Charsets.US_ASCII))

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
        if (!hasAes) generateAesKey(AES_KEY_ALIAS)
        if (!hasHmac) generateHmacKey()
    }

    private fun generateAesKey(alias: String) {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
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

        private const val DATABASE_VERSION = 2
        private const val LEGACY_FORMAT_VERSION = 1
        private const val FORMAT_VERSION = 2
        private const val RECORD_PAYLOAD_VERSION = 1
        private const val MAX_ACCOUNT_ID_BYTES = 512
        private const val MAX_GROUP_ID_BYTES = 512
        private const val MAX_RECORD_KEY_BYTES = 4096
        private const val MAX_RECORD_BYTES = 16 * 1024 * 1024
        private const val MAX_RECORD_PAYLOAD_OVERHEAD = MAX_RECORD_KEY_BYTES + 12
        private const val MAX_LIST_RECORDS = 10_000
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val AES_KEY_ALIAS = "com.pulse.messenger.mls.state.aes.v1" // legacy v1 rows only
        private const val ACCOUNT_AES_KEY_PREFIX = "com.pulse.messenger.mls.account.aes.v2."
        private const val HMAC_KEY_ALIAS = "com.pulse.messenger.mls.state.index.hmac.v1"
        private const val TABLE_RECORDS = "mls_records"
        private const val COLUMN_RECORD_ID = "record_id"
        private const val COLUMN_GROUP_TAG = "group_tag"
        private const val COLUMN_ACCOUNT_TAG = "account_tag"
        private const val COLUMN_RECORD_TYPE_TAG = "record_type_tag"
        private const val COLUMN_NONCE = "nonce"
        private const val COLUMN_CIPHERTEXT = "ciphertext"
        private const val COLUMN_FORMAT_VERSION = "format_version"
        private val RECORD_TYPE_PATTERN = Regex("^[a-z][a-z0-9_.-]{0,63}$")
        private val KEY_INIT_LOCK = Any()
        private val FORMAT_DOMAIN = "PULSE-MLS-VAULT".toByteArray(Charsets.US_ASCII)
        private val GROUP_DOMAIN = "PULSE-MLS-GROUP-v1".toByteArray(Charsets.US_ASCII)
        private val ROW_DOMAIN = "PULSE-MLS-ROW-v1".toByteArray(Charsets.US_ASCII)
        private val ACCOUNT_DOMAIN = "PULSE-MLS-ACCOUNT-v2".toByteArray(Charsets.US_ASCII)
        private val TYPE_DOMAIN = "PULSE-MLS-TYPE-v2".toByteArray(Charsets.US_ASCII)
    }
}

data class MlsVaultRecord(
    val recordKey: ByteArray,
    val value: ByteArray
)

open class MlsVaultException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

class MlsVaultIntegrityException(message: String, cause: Throwable? = null) : MlsVaultException(message, cause)

class MlsVaultKeyUnavailableException(message: String) : MlsVaultException(message)
