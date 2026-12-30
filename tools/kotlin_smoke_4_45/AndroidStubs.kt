package android.content

class Context {
    companion object { const val MODE_PRIVATE: Int = 0 }
    val applicationContext: Context get() = this
    private val values = mutableMapOf<String, SharedPreferences>()
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = values.getOrPut(name) { SharedPreferences() }
}

class SharedPreferences {
    private val values = mutableMapOf<String, String>()
    fun getString(key: String, defaultValue: String?): String? = values[key] ?: defaultValue
    fun edit(): Editor = Editor(values)
    class Editor(private val values: MutableMap<String, String>) {
        fun putString(key: String, value: String): Editor { values[key] = value; return this }
        fun commit(): Boolean = true
    }
}
