package android.database.sqlite
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
open class SQLiteDatabase {
    fun setForeignKeyConstraintsEnabled(v: Boolean) {}
    fun execSQL(s: String) {}
    fun execSQL(s: String, args: Array<out Any?>) {}
    fun query(table:String, columns:Array<String>, selection:String?, selectionArgs:Array<String>?, groupBy:String?, having:String?, orderBy:String?, limit:String? = null): Cursor = TODO()
    fun query(table:String, columns:Array<String>, selection:String?, selectionArgs:Array<String>?, groupBy:String?, having:String?, orderBy:String?): Cursor = TODO()
    fun delete(table:String, where:String, args:Array<String>): Int = 0
    fun insertWithOnConflict(table:String, nullColumnHack:String?, values:ContentValues, conflictAlgorithm:Int): Long = 1
    fun beginTransaction() {}
    fun setTransactionSuccessful() {}
    fun endTransaction() {}
    fun close() {}
    companion object {
        const val CONFLICT_REPLACE=5
        const val OPEN_READWRITE=0
        fun openDatabase(path:String, factory:Any?, flags:Int): SQLiteDatabase = SQLiteDatabase()
    }
}
abstract class SQLiteOpenHelper(context: Context, name:String, factory:Any?, version:Int) {
    val writableDatabase: SQLiteDatabase get() = SQLiteDatabase()
    val readableDatabase: SQLiteDatabase get() = SQLiteDatabase()
    protected open fun onConfigure(db: SQLiteDatabase) {}
    protected abstract fun onCreate(db: SQLiteDatabase)
    protected abstract fun onUpgrade(db: SQLiteDatabase, oldVersion:Int, newVersion:Int)
    fun close() {}
}
