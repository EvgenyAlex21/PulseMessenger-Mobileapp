package android.content
import java.io.File
open class Context {
    open val applicationContext: Context get() = this
    open val noBackupFilesDir: File get() = File("/tmp")
}
class ContentValues {
    fun put(k: String, v: String?) {}
    fun put(k: String, v: ByteArray?) {}
    fun put(k: String, v: Int?) {}
}
