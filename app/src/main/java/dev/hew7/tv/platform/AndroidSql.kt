package dev.hew7.tv.platform

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement

/** [SqlFiles] on Android: its own SQLite, with write-ahead logging so reading goes on during a refresh. */
class AndroidSqlFiles(context: Context) : SqlFiles {
    private val app = context.applicationContext

    override fun open(name: String, schema: SqlSchema): SqlConnection {
        val helper = object : SQLiteOpenHelper(app, name, null, schema.version) {
            override fun onConfigure(db: SQLiteDatabase) = schema.onConfigure(AndroidDb(db))
            override fun onCreate(db: SQLiteDatabase) = schema.onCreate(AndroidDb(db))
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = schema.onUpgrade(AndroidDb(db), oldVersion, newVersion)
        }
        helper.setWriteAheadLoggingEnabled(true)
        return object : SqlConnection {
            override val readable: SqlDatabase get() = AndroidDb(helper.readableDatabase)
            override val writable: SqlDatabase get() = AndroidDb(helper.writableDatabase)
            override fun close() = helper.close()
        }
    }

    override fun delete(name: String) {
        app.deleteDatabase(name)
    }
}

private class AndroidDb(private val db: SQLiteDatabase) : SqlDatabase {
    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun rawQuery(sql: String, args: Array<String>?): SqlCursor = AndroidCursor(db.rawQuery(sql, args))
    override fun compileStatement(sql: String): SqlStatement = AndroidStatement(db.compileStatement(sql))
    override fun delete(table: String, where: String?, args: Array<String>?): Int = db.delete(table, where, args)
    override fun beginTransaction() = db.beginTransaction()
    override fun setTransactionSuccessful() = db.setTransactionSuccessful()
    override fun endTransaction() = db.endTransaction()
}

private class AndroidCursor(private val c: Cursor) : SqlCursor {
    override fun moveToNext() = c.moveToNext()
    override fun moveToFirst() = c.moveToFirst()
    override fun isNull(i: Int) = c.isNull(i)
    override fun getString(i: Int): String = c.getString(i)
    override fun getInt(i: Int) = c.getInt(i)
    override fun getLong(i: Int) = c.getLong(i)
    override fun close() = c.close()
}

private class AndroidStatement(private val s: SQLiteStatement) : SqlStatement {
    override fun bindString(i: Int, value: String) = s.bindString(i, value)
    override fun bindLong(i: Int, value: Long) = s.bindLong(i, value)
    override fun clearBindings() = s.clearBindings()
    override fun executeInsert() = s.executeInsert()
    override fun close() = s.close()
}
