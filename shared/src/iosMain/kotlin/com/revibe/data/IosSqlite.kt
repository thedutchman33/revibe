@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.data

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import platform.sqlite3.SQLITE_DONE
import platform.sqlite3.SQLITE_NULL
import platform.sqlite3.SQLITE_OK
import platform.sqlite3.SQLITE_ROW
import platform.sqlite3.sqlite3
import platform.sqlite3.sqlite3_bind_double
import platform.sqlite3.sqlite3_bind_int64
import platform.sqlite3.sqlite3_bind_null
import platform.sqlite3.sqlite3_bind_text
import platform.sqlite3.sqlite3_changes
import platform.sqlite3.sqlite3_close
import platform.sqlite3.sqlite3_column_count
import platform.sqlite3.sqlite3_column_double
import platform.sqlite3.sqlite3_column_int
import platform.sqlite3.sqlite3_column_int64
import platform.sqlite3.sqlite3_column_name
import platform.sqlite3.sqlite3_column_text
import platform.sqlite3.sqlite3_column_type
import platform.sqlite3.sqlite3_errmsg
import platform.sqlite3.sqlite3_exec
import platform.sqlite3.sqlite3_finalize
import platform.sqlite3.sqlite3_open
import platform.sqlite3.sqlite3_prepare_v2
import platform.sqlite3.sqlite3_step
import platform.sqlite3.sqlite3_stmt

/**
 * Minimal SQLite3 wrapper used by the iOS store. Apple ships SQLite as a system
 * library, so this adds no dependency to the Android or desktop targets and
 * keeps the released platforms untouched.
 *
 * Every call is synchronous; [IosLibraryStore] serialises access with a mutex
 * and runs it on [kotlinx.coroutines.Dispatchers.IO].
 */
internal class IosSqlite(path: String) {

    private val handle: CPointer<sqlite3>

    init {
        val opened = memScoped {
            val out = alloc<CPointerVar<sqlite3>>()
            val result = sqlite3_open(path, out.ptr)
            val database = out.value
            if (result != SQLITE_OK || database == null) {
                val message = database?.let { sqlite3_errmsg(it)?.toKString() } ?: "code $result"
                if (database != null) sqlite3_close(database)
                error("Could not open the Revibe database: $message")
            }
            database
        }
        handle = opened
        exec("PRAGMA journal_mode=WAL")
        exec("PRAGMA synchronous=NORMAL")
        exec("PRAGMA busy_timeout=5000")
        exec("PRAGMA foreign_keys=ON")
    }

    fun close() {
        sqlite3_close(handle)
    }

    fun exec(sql: String) {
        val result = sqlite3_exec(handle, sql, null, null, null)
        if (result != SQLITE_OK) {
            error("SQLite error $result (${sql.take(160)}): ${sqlite3_errmsg(handle)?.toKString()}")
        }
    }

    fun run(sql: String, args: List<Any?> = emptyList()): Int = memScoped {
        val statement = prepare(sql)
        try {
            bind(statement, args)
            val result = sqlite3_step(statement)
            if (result != SQLITE_DONE && result != SQLITE_ROW) {
                error("SQLite step error $result (${sql.take(160)}): ${sqlite3_errmsg(handle)?.toKString()}")
            }
            sqlite3_changes(handle)
        } finally {
            sqlite3_finalize(statement)
        }
    }

    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (Row) -> T): List<T> = memScoped {
        val statement = prepare(sql)
        try {
            bind(statement, args)
            val rows = mutableListOf<T>()
            while (true) {
                when (val result = sqlite3_step(statement)) {
                    SQLITE_ROW -> rows += map(Row(statement))
                    SQLITE_DONE -> break
                    else -> error(
                        "SQLite step error $result (${sql.take(160)}): ${sqlite3_errmsg(handle)?.toKString()}",
                    )
                }
            }
            rows
        } finally {
            sqlite3_finalize(statement)
        }
    }

    fun <T> transaction(block: () -> T): T {
        exec("BEGIN IMMEDIATE")
        return try {
            val result = block()
            exec("COMMIT")
            result
        } catch (error: Throwable) {
            runCatching { exec("ROLLBACK") }
            throw error
        }
    }

    private fun MemScope.prepare(sql: String): CPointer<sqlite3_stmt> {
        val out = alloc<CPointerVar<sqlite3_stmt>>()
        val result = sqlite3_prepare_v2(handle, sql, -1, out.ptr, null)
        if (result != SQLITE_OK) {
            error("SQLite prepare error $result (${sql.take(160)}): ${sqlite3_errmsg(handle)?.toKString()}")
        }
        return out.value ?: error("SQLite returned no statement for ${sql.take(160)}")
    }

    /**
     * Strings are bound from memory owned by the surrounding [memScoped] block.
     * The statement is stepped inside that same block, so SQLITE_STATIC is safe
     * here and no transient destructor pointer is required.
     */
    private fun MemScope.bind(statement: CPointer<sqlite3_stmt>, args: List<Any?>) {
        args.forEachIndexed { index, value ->
            val position = index + 1
            when (value) {
                null -> sqlite3_bind_null(statement, position)
                is String -> {
                    val text = value.cstr
                    sqlite3_bind_text(statement, position, text.ptr, -1, null)
                }
                is Boolean -> sqlite3_bind_int64(statement, position, if (value) 1L else 0L)
                is Int -> sqlite3_bind_int64(statement, position, value.toLong())
                is Long -> sqlite3_bind_int64(statement, position, value)
                is Float -> sqlite3_bind_double(statement, position, value.toDouble())
                is Double -> sqlite3_bind_double(statement, position, value)
                else -> {
                    val text = value.toString().cstr
                    sqlite3_bind_text(statement, position, text.ptr, -1, null)
                }
            }
        }
    }

    /** One result row. Column lookups by name are cached per row. */
    class Row internal constructor(private val statement: CPointer<sqlite3_stmt>) {
        private val names: Map<String, Int> by lazy {
            buildMap {
                for (index in 0 until sqlite3_column_count(statement)) {
                    val name = sqlite3_column_name(statement, index)?.toKString() ?: continue
                    put(name, index)
                }
            }
        }

        private fun index(name: String): Int = names[name] ?: error("No column named $name")

        fun text(name: String): String? = text(index(name))
        fun text(index: Int): String? =
            if (sqlite3_column_type(statement, index) == SQLITE_NULL) {
                null
            } else {
                sqlite3_column_text(statement, index)?.reinterpret<ByteVar>()?.toKString()
            }

        fun long(name: String): Long = sqlite3_column_int64(statement, index(name))
        fun int(name: String): Int = sqlite3_column_int(statement, index(name))
        fun double(name: String): Double = sqlite3_column_double(statement, index(name))
        fun isNull(name: String): Boolean = sqlite3_column_type(statement, index(name)) == SQLITE_NULL
        fun intOrNull(name: String): Int? = if (isNull(name)) null else int(name)
        fun longOrNull(name: String): Long? = if (isNull(name)) null else long(name)
    }
}
