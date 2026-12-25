package com.example.shopnotes

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/*
 * An export is a password-encrypted file (see BackupCrypto) wrapping a .zip that holds shopnotes.json (every shop with its notes, plus the quick buttons, timing rules
 * and widget label) and the app's saved photos under photos/<shop id>/, with each shop's removed.txt list of
 * deleted photos. Photos still only in the camera folder
 * are not included. Restore also accepts older unencrypted .zip exports, and a plain .json from before photos
 * were saved in the app.
 */
object Backup {
    // 2: shops carry "completed", the time they were first completed.
    // 3: shops carry their guidelines: "buttons", "timings", "dueHours" and "items" (details, checklist, questions).
    // 4: form question items carry "answer" (Yes / No / N/A).
    // 5: shops carry "visitDate", "address", "lat", "lng"; a top-level "mileage" array holds the mileage log.
    private const val FORMAT = 5
    private const val DATA = "shopnotes.json"
    private val PHOTO_ENTRY = Regex("""^photos/(\d+)/([A-Za-z0-9_.\-]+\.jpg)$""")
    // Each shop's list of photos deleted from it (see PhotoStore.remove), so they stay hidden after a restore.
    private val REMOVED_ENTRY = Regex("""^photos/(\d+)/(removed\.txt)$""")
    // Exports can take a few seconds with many photos, and should finish even if the app locks meanwhile.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The header and key of an encrypted backup, so the password is only turned into a key once. */
    class Secret(val header: BackupCrypto.Header, val key: javax.crypto.SecretKey)

    class Contents(
        val json: JSONObject, val created: Long, val shops: Int, val notes: Int,
        val photos: Int, val uri: Uri, val zip: Boolean, val secret: Secret?
    )

    private fun keepPref(key: String) =
        key.startsWith("presets_") || key.startsWith("timings_") || key == "presets" || key == "label" ||
            key.startsWith("home_") || key == "outside_miles"

    private fun mileage(db: Db) = JSONArray().apply {
        db.legs().forEach { l ->
            put(JSONObject().put("date", l.date).put("seq", l.seq).put("from", l.fromName).put("to", l.toName)
                .put("fromAddress", l.fromAddress).put("toAddress", l.toAddress).put("deductible", l.deductible)
                .put("reason", l.reason).apply {
                    l.estMiles?.let { put("estMiles", it) }
                    l.miles?.let { put("miles", it) }
                })
        }
    }

    private fun optDouble(o: JSONObject, key: String): Double? = if (o.has(key)) o.getDouble(key) else null

    fun build(c: Context, db: Db): String {
        val shops = JSONArray()
        db.shops().forEach { s ->
            val notes = JSONArray()
            db.notes(s.id).forEach { n -> notes.put(JSONObject().put("ts", n.ts).put("text", n.text)) }
            val o = JSONObject().put("id", s.id).put("name", s.name).put("category", s.category.name)
                .put("done", s.done).put("notes", notes)
            s.completedAt?.let { o.put("completed", it) }
            s.buttons?.let { o.put("buttons", it) }
            s.timings?.let { o.put("timings", it) }
            s.dueHours?.let { o.put("dueHours", it) }
            s.visitDate?.let { o.put("visitDate", it) }
            s.address?.let { o.put("address", it) }
            s.lat?.let { o.put("lat", it) }
            s.lng?.let { o.put("lng", it) }
            val items = JSONArray()
            db.items(s.id).forEach { i ->
                items.put(JSONObject().put("kind", i.kind).put("section", i.section).put("text", i.text).put("done", i.done)
                    .apply { if (i.answer != null) put("answer", i.answer) })
            }
            if (items.length() > 0) o.put("items", items)
            shops.put(o)
        }
        val prefs = JSONObject()
        Prefs.all(c).forEach { (k, v) -> if (keepPref(k) && v is String) prefs.put(k, v) }
        return JSONObject().put("app", "ShopNotes").put("format", FORMAT)
            .put("created", System.currentTimeMillis()).put("shops", shops).put("mileage", mileage(db)).put("prefs", prefs).toString(2)
    }

    /** Writes the zip and returns how many photos went into it. */
    private fun writeZip(c: Context, db: Db, out: OutputStream, password: CharArray): Int {
        var photos = 0
        // Layers, inside out: zip -> encrypt -> buffer -> file. Closing the zip closes them all.
        ZipOutputStream(BackupCrypto.encrypting(out.buffered(), password)).use { z ->
            z.setLevel(1) // photos are already compressed; a light level keeps exporting quick
            z.putNextEntry(ZipEntry(DATA))
            z.write(build(c, db).toByteArray(Charsets.UTF_8))
            z.closeEntry()
            PhotoStore.root(c).listFiles().orEmpty().filter { it.isDirectory }.forEach { shopDir ->
                shopDir.listFiles().orEmpty().forEach { f ->
                    val name = "photos/${shopDir.name}/${f.name}"
                    val isPhoto = PHOTO_ENTRY.matches(name)
                    if (f.isFile && (isPhoto || REMOVED_ENTRY.matches(name))) {
                        z.putNextEntry(ZipEntry(name))
                        f.inputStream().use { it.copyTo(z) }
                        z.closeEntry()
                        if (isPhoto) photos++
                    }
                }
            }
        }
        return photos
    }

    fun fileName(): String =
        "shopnotes-backup-" + SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date()) + ".snbak"

    const val MIME = "application/octet-stream"

    private fun toast(c: Context, msg: String) = Toast.makeText(c, msg, Toast.LENGTH_LONG).show()

    /** Writes the export to a location the user chose in the system "Save to" screen. */
    fun save(c: Context, uri: Uri, password: CharArray) {
        val app = c.applicationContext
        toast(app, "Exporting…")
        scope.launch {
            val r = runCatching {
                val out = app.contentResolver.openOutputStream(uri, "wt") ?: error("Could not write to that location")
                writeZip(app, Db(app), out, password)
            }
            password.fill('\u0000')
            withContext(Dispatchers.Main) {
                r.onSuccess { toast(app, "Exported, with $it photos") }
                    .onFailure { toast(app, "Export failed: ${it.message}") }
            }
        }
    }

    /** Writes the export to a temporary file and opens the share sheet, to send it to any app or drive. */
    fun share(c: Context, password: CharArray) {
        val app = c.applicationContext
        toast(app, "Preparing export…")
        scope.launch {
            val r = runCatching {
                val dir = File(app.cacheDir, "backups").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() } // only the newest export is kept on the phone
                File(dir, fileName()).also { f -> f.outputStream().use { writeZip(app, Db(app), it, password) } }
            }
            password.fill('\u0000')
            withContext(Dispatchers.Main) {
                r.onFailure { toast(app, "Export failed: ${it.message}") }.onSuccess { file ->
                    val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                    val send = Intent(Intent.ACTION_SEND).setType(MIME)
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, file.name)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(file.name, uri)
                    // Started from the app context, so the chooser needs its own task.
                    app.startActivity(Intent.createChooser(send, "Export all to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    private fun open(c: Context, uri: Uri): InputStream =
        c.contentResolver.openInputStream(uri) ?: error("Could not open the file")

    /** The backup's contents, decrypted if it is encrypted. */
    private fun plain(c: Context, uri: Uri, secret: Secret?): InputStream {
        val input = open(c, uri)
        if (secret == null) return input
        return try {
            BackupCrypto.readHeader(input)
            BackupCrypto.decrypting(input, secret.header, secret.key)
        } catch (t: Throwable) { input.close(); throw t }
    }

    private fun encrypted(c: Context, uri: Uri): Boolean = open(c, uri).use {
        val b = ByteArray(6)
        it.read(b) == 6 && BackupCrypto.isEncrypted(b)
    }

    private fun isZip(c: Context, uri: Uri, secret: Secret?): Boolean = plain(c, uri, secret).use {
        val b = ByteArray(2)
        it.read(b) == 2 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() // zip files start with "PK"
    }

    private fun parse(text: String?): JSONObject {
        val json = runCatching { JSONObject(text ?: "") }.getOrElse { error("This is not a ShopNotes backup") }
        if (json.optString("app") != "ShopNotes" || !json.has("shops")) error("This is not a ShopNotes backup")
        if (json.optInt("format") > FORMAT) error("This backup is from a newer version of the app")
        return json
    }

    /**
     * Reads and checks an export (encrypted, or an older .zip or .json). Throws with a readable message if it is
     * not one, BackupCrypto.NeedsPassword if it is encrypted and no password was given, and
     * BackupCrypto.WrongPassword if the password doesn't open it.
     */
    fun read(c: Context, uri: Uri, password: CharArray?): Contents {
        val secret = if (encrypted(c, uri)) {
            if (password == null) throw BackupCrypto.NeedsPassword()
            val h = open(c, uri).use { BackupCrypto.readHeader(it) }
            Secret(h, BackupCrypto.key(password, h))
        } else null
        val zip = isZip(c, uri, secret)
        var text: String? = null
        var photos = 0
        if (zip) {
            ZipInputStream(plain(c, uri, secret).buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name == DATA) text = z.readBytes().toString(Charsets.UTF_8)
                    else if (PHOTO_ENTRY.matches(e.name)) photos++
                }
            }
        } else {
            text = open(c, uri).use { it.readBytes().toString(Charsets.UTF_8) }
        }
        val json = parse(text)
        val shops = json.getJSONArray("shops")
        val notes = (0 until shops.length()).sumOf { shops.getJSONObject(it).optJSONArray("notes")?.length() ?: 0 }
        return Contents(json, json.optLong("created"), shops.length(), notes, photos, uri, zip, secret)
    }

    /**
     * Replaces every shop, note, saved photo and setting with the export's contents. Photos are unpacked to a
     * side folder first and only swapped in once the notes are restored, so a failure leaves the old ones in place.
     */
    fun restore(c: Context, db: Db, b: Contents) {
        val arr = b.json.getJSONArray("shops")
        val now = System.currentTimeMillis()
        val itemsByShop = mutableMapOf<Long, List<ShopItem>>()
        val shops = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val notes = o.optJSONArray("notes") ?: JSONArray()
            val done = o.optBoolean("done")
            // Backups from before format 2 have no completion time: a completed shop's 90 days start now.
            val completed = if (o.has("completed")) o.getLong("completed") else if (done) now else null
            val items = o.optJSONArray("items") ?: JSONArray()
            itemsByShop[o.getLong("id")] = (0 until items.length()).map { j ->
                val it = items.getJSONObject(j)
                ShopItem(0, 0, it.getString("kind"), it.optString("section"), it.getString("text"), it.optBoolean("done"),
                    it.optString("answer").ifEmpty { null })
            }
            Shop(o.getLong("id"), o.getString("name"), Category.of(o.optString("category")), done, completed,
                o.optString("buttons").ifEmpty { null }, o.optString("timings").ifEmpty { null },
                if (o.has("dueHours")) o.getInt("dueHours") else null,
                o.optString("visitDate").ifEmpty { null }, o.optString("address").ifEmpty { null },
                optDouble(o, "lat"), optDouble(o, "lng")) to
                (0 until notes.length()).map { j ->
                    val n = notes.getJSONObject(j)
                    Note(0, 0, n.getLong("ts"), n.getString("text"))
                }
        }
        // Backups from before format 5 have no "mileage"; null keeps the phone's mileage log as it is.
        val legs = b.json.optJSONArray("mileage")?.let { arr2 ->
            (0 until arr2.length()).map { i ->
                val l = arr2.getJSONObject(i)
                LogLeg(0, l.getString("date"), l.optInt("seq"), l.getString("from"), l.getString("to"),
                    l.optString("fromAddress"), l.optString("toAddress"), optDouble(l, "estMiles"), optDouble(l, "miles"),
                    l.optBoolean("deductible"), l.optString("reason"))
            }
        }
        val root = PhotoStore.root(c)
        val staging = File(c.filesDir, "photos_restore").apply { deleteRecursively() }
        try {
            if (b.zip) {
                ZipInputStream(plain(c, b.uri, b.secret).buffered()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        // Only names like photos/12/TimePhoto_x.jpg or photos/12/removed.txt are unpacked,
                        // so a file can't land outside the folder.
                        val m = PHOTO_ENTRY.matchEntire(e.name) ?: REMOVED_ENTRY.matchEntire(e.name) ?: continue
                        val dir = File(staging, m.groupValues[1]).apply { mkdirs() }
                        File(dir, m.groupValues[2]).outputStream().use { z.copyTo(it) }
                    }
                }
            }
            db.replaceAll(shops, itemsByShop, legs)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        }
        if (b.zip) {
            root.deleteRecursively()
            if (staging.exists() && !staging.renameTo(root)) error("Notes restored, but photos could not be moved into place")
        } else {
            // An older .json has no photos: keep saved photos for shops that still exist, drop the rest.
            val ids = shops.map { it.first.id.toString() }.toSet()
            root.listFiles().orEmpty().filter { it.name !in ids }.forEach { it.deleteRecursively() }
        }
        val prefs = b.json.optJSONObject("prefs") ?: JSONObject()
        prefs.keys().forEach { k -> if (keepPref(k)) Prefs.put(c, k, prefs.getString(k)) }
    }
}
