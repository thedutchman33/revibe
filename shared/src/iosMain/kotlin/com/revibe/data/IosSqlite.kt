@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.data

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import sqlite3.SQLITE_DONE
import sqlite3.SQLITE_NULL
import sqlite3.SQLITE_OK
import sqlite3.SQLITE_ROW
import sqlite3.sqlite3_bind_double
import sqlite3.sqlite3_bind_int64
import sqlite3.sqlite3_bind_null
import sqlite3.sqlite3_bind_text
import sqlite3.sqlite3_changes
import sqlite3.sqlite3_close
import sqlite3.sqlite3_column_count
import sqlite3.sqlite3_column_double
import sqlite3.sqlite3_column_int
import sqlite3.sqlite3_column_int64
import sqlite3.sqlite3_column_name
import sqlite3.sqlite3_column_text
import sqlite3.sqlite3_column_type
import sqlite3.sqlite3_errmsg
import sqlite3.sqlite3_exec
import sqlite3.sqlite3_finalize
import sqlite3.sqlite3_open
import sqlite3.sqlite3_prepare_v2
import sqlite3.sqlite3_step

/**
 * Minimal SQLite3 wrapper used by the iOS store. Apple ships SQLite as a system
 * library, so this adds no dependency to the Android or desktop targets and
 * keeps the released platforms untouched.
 *
 * Every call is synchronous; [IosLibraryStore] serialises access with a mutex
 * and runs it on [kotlinx.coroutines.Dispatchers.Default].
 */
internal class IosSqlite(path: String) {

    private val handle: COpaquePointer

    init {
        val opened = memScoped {
            val out = alloc<COpaquePointerVar>()
            val result = sqlite3_open(path, out.ptr.reinterpret())
            val database = out.value
            if (result != SQLITE_OK || database == null) {
                val message = database?.let { sqlite3_errmsg(it.reinterpret())?.toKString() }
                    ?: "code $result"
                if (database != null) sqlite3_close(database.reinterpret())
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
        sqlite3_close(handle.reinterpret())
    }

    fun exec(sql: String) {
        val result = sqlite3_exec(handle.reinterpret(), sql, null, null, null)
        if (result != SQLITE_OK) {
            error("SQLite error $result (${sql.take(160)}): ${sqlite3_errmsg(handle.reinterpret())?.toKString()}")
        }
    }

    fun run(sql: String, args: List<Any?> = emptyList()): Int = memScoped {
        val statement = prepare(sql)
        try {
            bind(statement, args)
            val result = sqlite3_step(statement.reinterpret())
            if (result != SQLITE_DONE && result != SQLITE_ROW) {
                error(
                    "SQLite step error $result (${sql.take(160)}): " +
                        "${sqlite3_errmsg(handle.reinterpret())?.toKString()}",
                )
            }
            sqlite3_changes(handle.reinterpret())
        } finally {
            sqlite3_finalize(statement.reinterpret())
        }
    }

    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (Row) -> T): List<T> = memScoped {
        val statement = prepare(sql)
        try {
            bind(statement, args)
            val rows = mutableListOf<T>()
            while (true) {
                when (val result = sqlite3_step(statement.reinterpret())) {
                    SQLITE_ROW -> rows += map(Row(statement))
                    SQLITE_DONE -> break
                    else -> error(
                        "SQLite step error $result (${sql.take(160)}): " +
                            "${sqlite3_errmsg(handle.reinterpret())?.toKString()}",
                    )
                }
            }
            rows
        } finally {
            sqlite3_finalize(statement.reinterpret())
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

    private fun MemScope.prepare(sql: String): COpaquePointer {
        val out = alloc<COpaquePointerVar>()
        val result = sqlite3_prepare_v2(handle.reinterpret(), sql, -1, out.ptr.reinterpret(), null)
        if (result != SQLITE_OK) {
            error(
                "SQLite prepare error $result (${sql.take(160)}): " +
                    "${sqlite3_errmsg(handle.reinterpret())?.toKString()}",
            )
        }
        return out.value ?: error("SQLite returned no statement for ${sql.take(160)}")
    }

    /**
     * Strings are bound from memory owned by the surrounding [memScoped] block.
     * The statement is stepped inside that same block, so SQLITE_STATIC is safe
     * here and no transient destructor pointer is required.
     */
    private fun MemScope.bind(statement: COpaquePointer, args: List<Any?>) {
        args.forEachIndexed { index, value ->
            val position = index + 1
            when (value) {
                null -> sqlite3_bind_null(statement.reinterpret(), position)
                is String -> {
                    val text = value.cstr
                    sqlite3_bind_text(statement.reinterpret(), position, text.ptr, -1, null)
                }
                is Boolean -> sqlite3_bind_int64(statement.reinterpret(), position, if (value) 1L else 0L)
                is Int -> sqlite3_bind_int64(statement.reinterpret(), position, value.toLong())
                is Long -> sqlite3_bind_int64(statement.reinterpret(), position, value)
                is Float -> sqlite3_bind_double(statement.reinterpret(), position, value.toDouble())
                is Double -> sqlite3_bind_double(statement.reinterpret(), position, value)
                else -> {
                    val text = value.toString().cstr
                    sqlite3_bind_text(statement.reinterpret(), position, text.ptr, -1, null)
                }
            }
        }
    }

    /** One result row. Column lookups by name are cached per row. */
    class Row internal constructor(private val statement: COpaquePointer) {
        private val names: Map<String, Int> by lazy {
            buildMap {
                for (index in 0 until sqlite3_column_count(statement.reinterpret())) {
                    val name = sqlite3_column_name(statement.reinterpret(), index)?.toKString() ?: continue
                    put(name, index)
                }
            }
        }

        private fun index(name: String): Int = names[name] ?: error("No column named $name")

        fun text(name: String): String? = text(index(name))
        fun text(index: Int): String? =
            if (sqlite3_column_type(statement.reinterpret(), index) == SQLITE_NULL) {
                null
            } else {
                sqlite3_column_text(statement.reinterpret(), index)?.reinterpret<ByteVar>()?.toKString()
            }

        fun long(name: String): Long = sqlite3_column_int64(statement.reinterpret(), index(name))
        fun int(name: String): Int = sqlite3_column_int(statement.reinterpret(), index(name))
        fun double(name: String): Double = sqlite3_column_double(statement.reinterpret(), index(name))
        fun isNull(name: String): Boolean =
            sqlite3_column_type(statement.reinterpret(), index(name)) == SQLITE_NULL
        fun intOrNull(name: String): Int? = if (isNull(name)) null else int(name)
        fun longOrNull(name: String): Long? = if (isNull(name)) null else long(name)
    }
}
