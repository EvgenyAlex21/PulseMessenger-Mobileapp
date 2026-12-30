package android.database
interface Cursor : java.io.Closeable {
    fun moveToFirst(): Boolean
    fun moveToNext(): Boolean
    fun getString(index: Int): String?
    fun getBlob(index: Int): ByteArray?
    fun getInt(index: Int): Int
}
