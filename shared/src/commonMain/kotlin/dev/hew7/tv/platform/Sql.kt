package dev.hew7.tv.platform

import java.io.Closeable

/*
 * The few SQLite calls Hew7 TV makes, under the names Android uses, so the catalogue code reads the
 * same on every system: Android's own SQLite on a TV, the bundled cross-platform SQLite on a PC.
 * SQL text is always a constant from the calling code; values only ever go in as bound arguments.
 */

interface SqlCursor : Closeable {
    fun moveToNext(): Boolean
    fun moveToFirst(): Boolean
    fun isNull(i: Int): Boolean
    fun getString(i: Int): String
    fun getInt(i: Int): Int
    fun getLong(i: Int): Long
}

fun SqlCursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)

interface SqlStatement : Closeable {
    fun bindString(i: Int, value: String)
    fun bindLong(i: Int, value: Long)
    fun clearBindings()
    /** Runs an INSERT; returns the new row id (or -1). */
    fun executeInsert(): Long
}

interface SqlDatabase {
    fun execSQL(sql: String)
    fun rawQuery(sql: String, args: Array<String>?): SqlCursor
    fun compileStatement(sql: String): SqlStatement
    /** Deletes rows matching [where] (null: all); returns how many. */
    fun delete(table: String, where: String?, args: Array<String>?): Int
    fun beginTransaction()
    fun setTransactionSuccessful()
    fun endTransaction()
}

/** Runs [body] in a transaction that's kept only if it finishes. */
inline fun <T> SqlDatabase.transaction(body: SqlDatabase.() -> T): T {
    beginTransaction()
    try {
        val result = body()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

/** What a database needs done when it is opened, created or upgraded (like Android's SQLiteOpenHelper). */
interface SqlSchema {
    val version: Int
    fun onConfigure(db: SqlDatabase) {}
    fun onCreate(db: SqlDatabase)
    fun onUpgrade(db: SqlDatabase, oldVersion: Int, newVersion: Int)
}

/** An open database file. */
interface SqlConnection : Closeable {
    val readable: SqlDatabase
    val writable: SqlDatabase
}

/** Opens and deletes database files on this system. */
interface SqlFiles {
    fun open(name: String, schema: SqlSchema): SqlConnection
    fun delete(name: String)
}
