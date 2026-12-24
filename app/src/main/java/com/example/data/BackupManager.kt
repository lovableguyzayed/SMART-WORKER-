package com.example.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.BuildConfig
import com.example.data.db.AppDatabase
import com.example.data.repo.AuthRepository
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The whole app in one zip: `info.json` (what it holds), `data.json` (every row
 * of every table) and `images/`. Restoring replaces everything in a single
 * transaction, after keeping a copy of what was there.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val auth: AuthRepository,
) {
    data class Info(val createdAt: LocalDateTime, val company: String, val workers: Int, val attendance: Int)

    /** A checked backup waiting for the owner's yes. */
    class Ready internal constructor(internal val file: File, val info: Info)

    /** A copy the app made by itself before replacing or deleting data. */
    data class SafetyCopy(val file: File, val info: Info)

    /** A problem worth showing as it is; anything else gets a general message. */
    class BackupException(message: String) : IOException(message)

    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val safetyDir = File(context.filesDir, "safety")

    private val _lastSaved = MutableStateFlow(prefs.getString(KEY_LAST, null)?.let { LocalDateTime.parse(it) })
    /** When a backup file was last saved outside the app. */
    val lastSaved: StateFlow<LocalDateTime?> = _lastSaved.asStateFlow()

    private val _safetyCopies = MutableStateFlow<List<SafetyCopy>>(emptyList())
    val safetyCopies: StateFlow<List<SafetyCopy>> = _safetyCopies.asStateFlow()

    // ── Making one ─────────────────────────────────────────────────────────

    /** Written and read back privately first, so the owner never keeps a broken file. */
    suspend fun saveTo(uri: Uri): Info = withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "backup-out.zip")
        try {
            val info = write(temp)
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw BackupException("Is jagah file nahi ban payi. Doosri jagah chuno.")
            out.use { o -> temp.inputStream().use { it.copyTo(o) } }
            prefs.edit().putString(KEY_LAST, info.createdAt.toString()).apply()
            _lastSaved.value = info.createdAt
            info
        } finally {
            temp.delete()
        }
    }

    internal suspend fun write(file: File): Info = withContext(Dispatchers.IO) {
        val images = mutableMapOf<String, File>()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            val info = db.withTransaction {
                val sql = db.openHelper.writableDatabase
                zip.putNextEntry(ZipEntry(DATA))
                val json = JsonWriter(zip.writer())
                json.beginObject()
                for (table in tables(sql)) {
                    json.name(table).beginArray()
                    sql.query("SELECT * FROM `$table`").use { rows ->
                        while (rows.moveToNext()) {
                            json.beginObject()
                            for (i in 0 until rows.columnCount) {
                                val column = rows.getColumnName(i)
                                json.name(column)
                                when (rows.getType(i)) {
                                    Cursor.FIELD_TYPE_NULL -> json.nullValue()
                                    Cursor.FIELD_TYPE_INTEGER -> json.value(rows.getLong(i))
                                    Cursor.FIELD_TYPE_FLOAT -> json.value(rows.getDouble(i))
                                    else -> json.value(rows.getString(i))
                                }
                                if (IMAGE_COLUMNS[table] == column && !rows.isNull(i)) {
                                    File(rows.getString(i)).takeIf { it.isFile }?.let { images[it.name] = it }
                                }
                            }
                            json.endObject()
                        }
                    }
                    json.endArray()
                }
                json.endObject()
                json.flush()
                zip.closeEntry()
                Info(
                    createdAt = LocalDateTime.now().withNano(0),
                    company = db.companyDao().once()?.name.orEmpty(),
                    workers = db.workerDao().count(),
                    attendance = count(sql, "attendance_records"),
                )
            }
            for ((name, image) in images) {
                zip.putNextEntry(ZipEntry("$IMAGES$name"))
                image.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(INFO))
            val json = JsonWriter(zip.writer())
            json.beginObject()
            json.name("format").value(FORMAT.toLong())
            json.name("schema").value(db.openHelper.readableDatabase.version.toLong())
            json.name("app").value(BuildConfig.VERSION_NAME)
            json.name("createdAt").value(info.createdAt.toString())
            json.name("company").value(info.company)
            json.name("workers").value(info.workers.toLong())
            json.name("attendance").value(info.attendance.toLong())
            json.name("recovery").value(auth.recoveryHash)
            json.endObject()
            json.flush()
            zip.closeEntry()
        }
        check(file).info
    }

    // ── Bringing one back ──────────────────────────────────────────────────

    /** Copy the chosen file in and make sure it is a whole, usable backup. */
    suspend fun open(uri: Uri): Ready = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "backup-in.zip")
        val input = context.contentResolver.openInputStream(uri) ?: throw BackupException("File nahi khuli.")
        input.use { i -> file.outputStream().use { i.copyTo(it) } }
        Ready(file, check(file).info)
    }

    private class Checked(val info: Info, val recovery: String?)

    private fun check(file: File): Checked = try {
        ZipFile(file).use { zip ->
            // ZipFile does not compare checksums by itself.
            for (entry in zip.entries()) {
                val crc = CRC32()
                zip.getInputStream(entry).use { s -> CheckedInputStream(s, crc).copyTo(NOWHERE) }
                if (crc.value != entry.crc) throw BackupException(NOT_A_BACKUP)
            }
            if (zip.getEntry(DATA) == null) throw BackupException(NOT_A_BACKUP)
            val fields = mutableMapOf<String, String?>()
            val info = zip.getEntry(INFO) ?: throw BackupException(NOT_A_BACKUP)
            JsonReader(zip.getInputStream(info).reader()).use { json ->
                json.beginObject()
                while (json.hasNext()) {
                    val name = json.nextName()
                    fields[name] = if (json.peek() == JsonToken.NULL) { json.nextNull(); null } else json.nextString()
                }
                json.endObject()
            }
            fun number(name: String) = fields[name]?.toIntOrNull() ?: throw BackupException(NOT_A_BACKUP)
            if (number("format") > FORMAT || number("schema") > db.openHelper.readableDatabase.version) {
                throw BackupException("Ye backup naye version ka hai. Pehle app update karo.")
            }
            Checked(
                Info(
                    createdAt = LocalDateTime.parse(fields["createdAt"] ?: throw BackupException(NOT_A_BACKUP)),
                    company = fields["company"].orEmpty(),
                    workers = number("workers"),
                    attendance = number("attendance"),
                ),
                fields["recovery"],
            )
        }
    } catch (e: BackupException) {
        throw e
    } catch (e: Exception) {
        throw BackupException(NOT_A_BACKUP)
    }

    /**
     * Replace everything with [file]. All or nothing: any problem leaves the
     * data as it was. Signs out, because the accounts come from the backup too.
     */
    suspend fun restore(file: File): Info = withContext(Dispatchers.IO) {
        val checked = check(file)
        if (db.userDao().count() > 0) keepSafetyCopy(inUse = file)
        ZipFile(file).use { zip ->
            val images = unpackImages(zip)
            try {
                db.withTransaction { replaceRows(zip, images) }
            } catch (e: Exception) {
                images.values.forEach { it.delete() }
                throw e as? BackupException ?: BackupException("Backup wapas nahi aa paya. Aapka purana data waisa hi hai.")
            }
        }
        auth.recoveryHash = checked.recovery
        auth.logout()
        checked.info
    }

    private suspend fun replaceRows(zip: ZipFile, images: Map<String, File>) {
        val sql = db.openHelper.writableDatabase
        val tables = tables(sql)
        for (table in tables) sql.execSQL("DELETE FROM `$table`")
        JsonReader(zip.getInputStream(zip.getEntry(DATA)).reader()).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                val table = json.nextName()
                if (table !in tables) throw BackupException(NOT_A_BACKUP)
                val columns = columns(sql, table)
                json.beginArray()
                while (json.hasNext()) {
                    val row = ContentValues()
                    json.beginObject()
                    while (json.hasNext()) {
                        val column = json.nextName()
                        if (column !in columns) throw BackupException(NOT_A_BACKUP)
                        when (json.peek()) {
                            JsonToken.NULL -> { json.nextNull(); row.putNull(column) }
                            JsonToken.NUMBER -> json.nextString().let { n ->
                                n.toLongOrNull()?.let { row.put(column, it) } ?: row.put(column, n.toDouble())
                            }
                            else -> row.put(column, json.nextString())
                        }
                    }
                    json.endObject()
                    if (IMAGE_COLUMNS[table] != null) {
                        val column = IMAGE_COLUMNS.getValue(table)
                        // The app's folder can differ on another phone.
                        val image = row.getAsString(column)?.let { images[File(it).name] }
                        if (image != null) row.put(column, image.absolutePath) else row.putNull(column)
                    }
                    sql.insert(table, SQLiteDatabase.CONFLICT_ABORT, row)
                }
                json.endArray()
            }
            json.endObject()
        }
        if (db.userDao().owner() == null) throw BackupException("Is backup mein malik ka account nahi hai.")
    }

    private fun unpackImages(zip: ZipFile): Map<String, File> {
        val dir = File(context.filesDir, "images").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        return zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(IMAGES) }.associate { entry ->
            val name = File(entry.name).name // never a path from inside the zip
            val target = File(dir, "r${stamp}_$name")
            zip.getInputStream(entry).use { i -> target.outputStream().use { i.copyTo(it) } }
            name to target
        }
    }

    // ── Safety copies ──────────────────────────────────────────────────────

    /** Call before anything that deletes data in bulk. [inUse] is never cleared away. */
    suspend fun keepSafetyCopy(inUse: File? = null) = withContext(Dispatchers.IO) {
        safetyDir.mkdirs()
        val name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        val temp = File(safetyDir, "$name.tmp")
        write(temp)
        if (!temp.renameTo(File(safetyDir, "$name.zip"))) throw IOException("rename failed")
        safetyFiles().drop(KEEP).filter { it != inUse }.forEach { it.delete() }
        refreshSafetyCopies()
    }

    private fun safetyFiles(): List<File> =
        safetyDir.listFiles { f -> f.extension == "zip" }.orEmpty().sortedByDescending { it.name }

    suspend fun refreshSafetyCopies() = withContext(Dispatchers.IO) {
        _safetyCopies.value = safetyFiles().mapNotNull { f -> runCatching { SafetyCopy(f, check(f).info) }.getOrNull() }
    }

    // ── SQLite helpers ─────────────────────────────────────────────────────

    private fun tables(sql: SupportSQLiteDatabase): List<String> = sql.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
            "AND name NOT IN ('android_metadata', 'room_master_table') ORDER BY name",
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    private fun columns(sql: SupportSQLiteDatabase, table: String): Set<String> =
        sql.query("PRAGMA table_info(`$table`)").use { c ->
            val name = c.getColumnIndexOrThrow("name")
            buildSet { while (c.moveToNext()) add(c.getString(name)) }
        }

    private fun count(sql: SupportSQLiteDatabase, table: String): Int =
        sql.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); c.getInt(0) }

    private companion object {
        const val FORMAT = 1
        const val KEEP = 5
        const val INFO = "info.json"
        const val DATA = "data.json"
        const val IMAGES = "images/"
        const val KEY_LAST = "last_saved"
        const val NOT_A_BACKUP = "Ye SmartWorker ki backup file nahi hai, ya file kharab hai."

        /** Columns holding the path of a picture in the app's own storage. */
        val IMAGE_COLUMNS = mapOf("workers" to "profileImage", "company_settings" to "logo")

        val NOWHERE = object : java.io.OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
    }
}
