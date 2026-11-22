package com.example.fitness_tracker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

internal class EncryptedDatabase private constructor(private val context: Context) :
    SQLiteOpenHelper(context, "fitness.db", null, 1) {
    private val cipher by lazy { StorageKey.cipher() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE records (category TEXT NOT NULL, position INTEGER NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(category, position))")
        db.execSQL("CREATE TABLE migration (version INTEGER PRIMARY KEY)")
    }
    override fun onConfigure(db: SQLiteDatabase) { db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() } }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported database migration from schema $oldVersion to $newVersion")
    }

    @Synchronized fun <T> transaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { val result = block(); db.setTransactionSuccessful(); return result }
        finally { db.endTransaction() }
    }

    @Synchronized fun migrate() {
        val legacy = context.getSharedPreferences("fitness", Context.MODE_PRIVATE)
        transaction {
            val migrated = readableDatabase.rawQuery("SELECT version FROM migration WHERE version=1", null).use { it.moveToFirst() }
            if (!migrated) {
                legacy.all.forEach { (name, value) ->
                    val text = if (value is Set<*>) JSONArray(value.toList()).toString() else value.toString()
                    val migratedText = if (name == "sessions") JSONArray(text).let { a ->
                        JSONArray().apply { for (i in a.length() - 1 downTo 0) put(a.getJSONObject(i)) }.toString()
                    } else text
                    write(name, migratedText)
                }
                writableDatabase.execSQL("INSERT INTO migration(version) VALUES(1)")
            }
        }

        check(legacy.edit().clear().commit()) { "Legacy storage cleanup failed" }
        check(context.deleteSharedPreferences("fitness")) { "Legacy storage removal failed" }
    }

    @Synchronized fun getString(name: String, fallback: String?): String? {
        val rows = readableDatabase.query("records", arrayOf("position", "payload"), "category=?", arrayOf(name), null, null, "position").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cipher.decrypt(cursor.getBlob(1), "$name:${cursor.getInt(0)}").toString(Charsets.UTF_8)) }
        }
        if (rows.isEmpty()) return fallback
        return if (name in collections) JSONArray().apply { rows.forEach { put(org.json.JSONObject(it)) } }.toString() else rows.single()
    }
    fun getInt(name: String, fallback: Int) = getString(name, null)?.toInt() ?: fallback
    fun getBoolean(name: String, fallback: Boolean) = getString(name, null)?.toBooleanStrict() ?: fallback
    fun getStringSet(name: String, fallback: Set<String>?): Set<String>? = getString(name, null)?.let {
        val array = JSONArray(it); (0 until array.length()).map { i -> array.getString(i) }.toSet()
    } ?: fallback

    private fun write(name: String, value: String?) {
        val db = writableDatabase
        if (value == null) { db.delete("records", "category=?", arrayOf(name)); return }
        val rows = if (name in collections) JSONArray(value).let { a -> (0 until a.length()).map { a.getJSONObject(it).toString() } } else listOf(value)
        val existing = db.query("records", arrayOf("position", "payload"), "category=?", arrayOf(name), null, null, null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getInt(0), cursor.getBlob(1)) }
        }
        rows.forEachIndexed { position, text ->
            val label = "$name:$position"
            val previous = existing[position]?.let { cipher.decrypt(it, label).toString(Charsets.UTF_8) }
            if (previous != text) db.insertWithOnConflict("records", null, ContentValues().apply {
                put("category", name); put("position", position)
                put("payload", cipher.encrypt(text.toByteArray(Charsets.UTF_8), label))
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) { "Record write failed" } }
        }
        db.delete("records", "category=? AND position>=?", arrayOf(name, rows.size.toString()))
    }

    fun edit() = Editor()
    inner class Editor {
        private val changes = linkedMapOf<String, String?>()
        fun putString(name: String, value: String?) = apply { changes[name] = value }
        fun putInt(name: String, value: Int) = putString(name, value.toString())
        fun putBoolean(name: String, value: Boolean) = putString(name, value.toString())
        fun putStringSet(name: String, value: Set<String>) = putString(name, JSONArray(value.toList()).toString())
        fun apply() { transaction { changes.forEach { (name, value) -> write(name, value) } } }
    }
    fun erase() = transaction { writableDatabase.delete("records", null, null); Unit }
    companion object {
        private val collections = setOf("sessions", "activity", "friends")
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: EncryptedDatabase? = null
        fun get(context: Context): EncryptedDatabase = instance ?: synchronized(this) {
            instance ?: EncryptedDatabase(context.applicationContext).also { instance = it }
        }
    }
}
