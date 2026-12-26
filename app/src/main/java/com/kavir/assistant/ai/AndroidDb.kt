package com.kavir.assistant.ai

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** The memory database, in the app's private storage (backup is disabled in the manifest). */
class AndroidDb(context: Context) : Db {
    private val helper = object : SQLiteOpenHelper(context.applicationContext, "kavir_memory.db", null, Schema.VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
            // Deleted rows are overwritten, so "clear" really removes the text.
            db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            for (sql in Schema.create) db.execSQL(sql)
        }

        // Future versions must migrate here. Never drop tables: the history must survive updates.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            for (sql in Schema.create) db.execSQL(sql)
        }
    }

    private val db: SQLiteDatabase get() = helper.writableDatabase

    override fun exec(sql: String, vararg args: Any?) {
        db.execSQL(sql, args)
    }

    override fun insert(sql: String, vararg args: Any?): Long {
        val st = db.compileStatement(sql)
        return st.use {
            args.forEachIndexed { i, a ->
                when (a) {
                    null -> it.bindNull(i + 1)
                    is Long -> it.bindLong(i + 1, a)
                    is Int -> it.bindLong(i + 1, a.toLong())
                    else -> it.bindString(i + 1, a.toString())
                }
            }
            it.executeInsert()
        }
    }

    override fun query(sql: String, vararg args: Any?): List<List<Any?>> {
        val bound = Array(args.size) { args[it].toString() }
        return db.rawQuery(sql, bound).use { c ->
            val rows = ArrayList<List<Any?>>(c.count)
            while (c.moveToNext()) {
                rows.add(List(c.columnCount) { i ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        else -> c.getString(i)
                    }
                })
            }
            rows
        }
    }

    override fun <T> tx(block: () -> T): T {
        val d = db
        d.beginTransactionNonExclusive()
        try {
            val result = block()
            d.setTransactionSuccessful()
            return result
        } finally {
            d.endTransaction()
        }
    }

    /** Returns freed space after a wipe. Must not be called inside a transaction. */
    fun compact() {
        db.execSQL("VACUUM")
    }
}
