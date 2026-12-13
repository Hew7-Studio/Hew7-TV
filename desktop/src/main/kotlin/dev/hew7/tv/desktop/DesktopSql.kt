package dev.hew7.tv.desktop

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.hew7.tv.platform.SqlConnection
import dev.hew7.tv.platform.SqlCursor
import dev.hew7.tv.platform.SqlDatabase
import dev.hew7.tv.platform.SqlFiles
import dev.hew7.tv.platform.SqlSchema
import dev.hew7.tv.platform.SqlStatement
import java.nio.file.Files
import java.nio.file.Path
import androidx.sqlite.SQLiteStatement as Native

/**
 * [SqlFiles] on a PC: the SQLite bundled with the app, in the user's own app folder. Write-ahead
 * logging lets reading go on during a refresh, as on Android. A SQLite connection must only be used
 * by one thread at a time, so each thread gets its own, the way Android's SQLite works inside.
 */
class DesktopSqlFiles(private val folder: Path) : SqlFiles {
    private val driver = BundledSQLiteDriver()

    override fun open(name: String, schema: SqlSchema): SqlConnection {
        Files.createDirectories(folder)
        val file = fileOf(name).toString()
        // Created or upgraded once, before any other use.
        driver.open(file).use { c ->
            c.execSQL("PRAGMA journal_mode=WAL")
            val db = ThreadDb(c)
            schema.onConfigure(db)
            val old = c.prepare("PRAGMA user_version").use { it.step(); it.getLong(0).toInt() }
            if (old != schema.version) {
                db.beginTransaction()
                try {
                    if (old == 0) schema.onCreate(db) else schema.onUpgrade(db, old, schema.version)
                    c.execSQL("PRAGMA user_version=${schema.version}")
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
        return PerThread(file, schema)
    }

    override fun delete(name: String) {
        val file = fileOf(name)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) Files.deleteIfExists(file.resolveSibling(file.fileName.toString() + suffix))
    }

    private fun fileOf(name: String): Path {
        // Names come from the app's own code; checked anyway so one can never point outside the folder.
        require(NAME.matches(name)) { "bad database name" }
        return folder.resolve(name)
    }

    /** One connection per thread; those of threads that have ended are closed as new ones open. */
    private inner class PerThread(private val file: String, private val schema: SqlSchema) : SqlConnection {
        private val open = HashMap<Thread, ThreadDb>()
        @Volatile private var closed = false

        private fun current(): ThreadDb = synchronized(open) {
            check(!closed) { "database closed" }
            open[Thread.currentThread()]?.let { return it }
            open.entries.removeAll { (thread, db) -> (!thread.isAlive).also { if (it) db.connection.close() } }
            val c = driver.open(file)
            // Waits for another thread's write instead of failing at once.
            c.execSQL("PRAGMA busy_timeout=10000")
            ThreadDb(c).also {
                schema.onConfigure(it)
                open[Thread.currentThread()] = it
            }
        }

        private val db = object : SqlDatabase {
            override fun execSQL(sql: String) = current().execSQL(sql)
            override fun rawQuery(sql: String, args: Array<String>?) = current().rawQuery(sql, args)
            override fun compileStatement(sql: String) = current().compileStatement(sql)
            override fun delete(table: String, where: String?, args: Array<String>?) = current().delete(table, where, args)
            override fun beginTransaction() = current().beginTransaction()
            override fun setTransactionSuccessful() = current().setTransactionSuccessful()
            override fun endTransaction() = current().endTransaction()
        }

        override val readable: SqlDatabase get() = db
        override val writable: SqlDatabase get() = db

        override fun close() = synchronized(open) {
            closed = true
            open.values.forEach { it.connection.close() }
            open.clear()
        }
    }

    private companion object {
        val NAME = Regex("[A-Za-z0-9._-]{1,64}")
    }
}

/** One thread's connection, with Android-style nested transactions (kept only if every level succeeds). */
private class ThreadDb(val connection: SQLiteConnection) : SqlDatabase {
    private var depth = 0
    private var failed = false
    private val levelOk = ArrayList<Boolean>()

    override fun execSQL(sql: String) = connection.execSQL(sql)

    override fun rawQuery(sql: String, args: Array<String>?): SqlCursor {
        val s = connection.prepare(sql)
        args?.forEachIndexed { i, v -> s.bindText(i + 1, v) }
        return Cursor(s)
    }

    override fun compileStatement(sql: String): SqlStatement = Statement(connection, connection.prepare(sql))

    override fun delete(table: String, where: String?, args: Array<String>?): Int {
        // Table names are constants from the app's own code; checked so nothing else can be spliced in.
        require(TABLE.matches(table)) { "bad table name" }
        connection.prepare("DELETE FROM $table" + (where?.let { " WHERE $it" } ?: "")).use { s ->
            args?.forEachIndexed { i, v -> s.bindText(i + 1, v) }
            s.step()
        }
        return connection.prepare("SELECT changes()").use { it.step(); it.getLong(0).toInt() }
    }

    override fun beginTransaction() {
        if (depth == 0) {
            connection.execSQL("BEGIN IMMEDIATE")
            failed = false
        }
        depth++
        levelOk += false
    }

    override fun setTransactionSuccessful() {
        levelOk[levelOk.lastIndex] = true
    }

    override fun endTransaction() {
        check(depth > 0) { "no transaction" }
        if (!levelOk.removeAt(levelOk.lastIndex)) failed = true
        depth--
        if (depth == 0) connection.execSQL(if (failed) "ROLLBACK" else "COMMIT")
    }

    private companion object {
        val TABLE = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")
    }
}

private class Cursor(private val s: Native) : SqlCursor {
    private var started = false

    override fun moveToNext(): Boolean {
        started = true
        return s.step()
    }

    override fun moveToFirst(): Boolean {
        if (started) s.reset()
        started = true
        return s.step()
    }

    override fun isNull(i: Int) = s.isNull(i)
    override fun getString(i: Int): String = s.getText(i)
    override fun getInt(i: Int) = s.getLong(i).toInt()
    override fun getLong(i: Int) = s.getLong(i)
    override fun close() = s.close()
}

private class Statement(private val connection: SQLiteConnection, private val s: Native) : SqlStatement {
    override fun bindString(i: Int, value: String) = s.bindText(i, value)
    override fun bindLong(i: Int, value: Long) = s.bindLong(i, value)
    override fun clearBindings() = s.clearBindings()

    override fun executeInsert(): Long {
        s.step()
        s.reset()
        return connection.prepare("SELECT changes(), last_insert_rowid()").use {
            it.step()
            if (it.getLong(0) > 0) it.getLong(1) else -1L
        }
    }

    override fun close() = s.close()
}
