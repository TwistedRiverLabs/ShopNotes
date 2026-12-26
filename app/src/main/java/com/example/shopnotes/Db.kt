package com.example.shopnotes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Category { Restaurant, Bar, Hotel, Store;
    companion object {
        fun of(s: String?): Category = entries.firstOrNull { it.name == s } ?: Restaurant
    }
}

// completedAt: when the shop was FIRST marked complete. Reopening doesn't clear it, so the 90-day timer keeps running.
// buttons / timings: this shop's own quick buttons and timing rules (from its guidelines), or null to use the
// category's. dueHours: how long after the visit the report is due.
data class Shop(val id: Long, val name: String, val category: Category = Category.Restaurant, val done: Boolean = false,
                val completedAt: Long? = null, val buttons: String? = null, val timings: String? = null,
                val dueHours: Int? = null, val visitDate: String? = null, val address: String? = null,
                val lat: Double? = null, val lng: Double? = null)

/**
 * A line from the shop's guidelines. kind: "detail" (fee, date…), "check" (tick off), "question" (a form question).
 * answer: for questions, "Yes", "No" or "N/A" once you've tapped one; null while unanswered.
 */
data class ShopItem(val id: Long, val shopId: Long, val kind: String, val section: String, val text: String,
                    val done: Boolean = false, val answer: String? = null)

/** The answers a form question can have, in the order the buttons show them. */
val ANSWERS = listOf("Yes", "No", "N/A")
data class Note(val id: Long, val shopId: Long, val ts: Long, val text: String)
data class Hit(val note: Note, val shop: Shop)

// Wraps the search text for LIKE, so typed % _ or \ are matched literally.
private fun like(q: String) =
    "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

fun fmt(ts: Long): String =
    SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(ts))

// Shop Photo pictures. Each is saved twice: a private copy (path) and a Gallery copy (gallery_uri).
// lat/lng/address stay NULL when no location fix is available; gallery_uri stays NULL if the copy failed.
private const val CREATE_PHOTOS =
    "CREATE TABLE photos(id INTEGER PRIMARY KEY AUTOINCREMENT, shop_id INTEGER NOT NULL, ts INTEGER NOT NULL, " +
        "lat REAL, lng REAL, address TEXT, path TEXT NOT NULL, gallery_uri TEXT)"

// Columns every Shop query selects, in the order readShop expects (like a shared SELECT list).
private const val SHOP_COLS =
    "s.id,s.name,s.category,s.done,s.completed_at,s.buttons,s.timings,s.due_hours,s.visit_date,s.address,s.lat,s.lng"

private fun dbl(c: android.database.Cursor, i: Int) = if (c.isNull(i)) null else c.getDouble(i)

private fun readShop(c: android.database.Cursor, from: Int = 0) = Shop(
    c.getLong(from), c.getString(from + 1), Category.of(c.getString(from + 2)), c.getInt(from + 3) == 1,
    if (c.isNull(from + 4)) null else c.getLong(from + 4),
    c.getString(from + 5), c.getString(from + 6), if (c.isNull(from + 7)) null else c.getInt(from + 7),
    c.getString(from + 8), c.getString(from + 9), dbl(c, from + 10), dbl(c, from + 11)
)

private const val CREATE_ITEMS =
    "CREATE TABLE items(id INTEGER PRIMARY KEY AUTOINCREMENT, shop_id INTEGER NOT NULL, kind TEXT NOT NULL, " +
        "section TEXT NOT NULL DEFAULT '', text TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, answer TEXT)"

// The mileage log. It deliberately has no link to the shops table: shops are deleted 90 days after completing,
// but mileage records have to be kept for years, so each drive keeps its own copy of the names and addresses.
private const val CREATE_LEGS =
    "CREATE TABLE trip_legs(id INTEGER PRIMARY KEY AUTOINCREMENT, trip_date TEXT NOT NULL, seq INTEGER NOT NULL, " +
        "from_name TEXT NOT NULL, to_name TEXT NOT NULL, from_address TEXT NOT NULL DEFAULT '', " +
        "to_address TEXT NOT NULL DEFAULT '', est_miles REAL, miles REAL, deductible INTEGER NOT NULL, " +
        "reason TEXT NOT NULL DEFAULT '')"

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "notes.db", null, 8) {
    private val appCtx: Context = ctx.applicationContext

    // Every change to a shop's notes, rules or status re-plans its wait alerts (WaitAlerts.kt), like a trigger
    // AFTER INSERT/UPDATE/DELETE, so no screen has to remember to do it.
    private fun waitsChanged(shopId: Long) = WaitAlerts.sync(appCtx, this, shopId)

    private fun noteShop(noteId: Long): Long? =
        readableDatabase.rawQuery("SELECT shop_id FROM notes WHERE id=?", arrayOf(noteId.toString()))
            .use { if (it.moveToFirst()) it.getLong(0) else null }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE shops(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, category TEXT NOT NULL DEFAULT 'Restaurant', done INTEGER NOT NULL DEFAULT 0, completed_at INTEGER, buttons TEXT, timings TEXT, due_hours INTEGER, visit_date TEXT, address TEXT, lat REAL, lng REAL)")
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, shop_id INTEGER NOT NULL, ts INTEGER NOT NULL, text TEXT NOT NULL)")
        db.execSQL(CREATE_PHOTOS)
        db.execSQL(CREATE_ITEMS)
        db.execSQL(CREATE_LEGS)
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        // v1 -> v2: shops get a category; existing shops become Restaurant.
        if (o < 2) db.execSQL("ALTER TABLE shops ADD COLUMN category TEXT NOT NULL DEFAULT 'Restaurant'")
        // v2 -> v3: shops can be marked complete.
        if (o < 3) db.execSQL("ALTER TABLE shops ADD COLUMN done INTEGER NOT NULL DEFAULT 0")
        // v3 -> v4: Shop Photo pictures.
        if (o < 4) db.execSQL(CREATE_PHOTOS)
        // v4 -> v5: when a shop was first completed, for deleting it 90 days later. Shops already
        // complete get today's date, so nothing is deleted the moment this version is installed.
        if (o < 5) {
            db.execSQL("ALTER TABLE shops ADD COLUMN completed_at INTEGER")
            db.execSQL("UPDATE shops SET completed_at=? WHERE done=1", arrayOf(System.currentTimeMillis()))
        }
        // v5 -> v6: guidelines. A checklist table, and each shop's own buttons, timings and report due time.
        if (o < 6) {
            db.execSQL("ALTER TABLE shops ADD COLUMN buttons TEXT")
            db.execSQL("ALTER TABLE shops ADD COLUMN timings TEXT")
            db.execSQL("ALTER TABLE shops ADD COLUMN due_hours INTEGER")
            db.execSQL(CREATE_ITEMS)
        }
        // v6 -> v7: Yes / No / N/A answers on form questions. (A v5-or-older database got the column
        // just above, because CREATE_ITEMS already includes it; adding it twice would fail.)
        if (o == 6) db.execSQL("ALTER TABLE items ADD COLUMN answer TEXT")
        // v7 -> v8: each shop's visit date and address for routes, and the mileage log.
        if (o < 8) {
            listOf("visit_date TEXT", "address TEXT", "lat REAL", "lng REAL")
                .forEach { db.execSQL("ALTER TABLE shops ADD COLUMN $it") }
            db.execSQL(CREATE_LEGS)
        }
    }

    fun addShop(name: String, category: Category): Long =
        writableDatabase.insert("shops", null, ContentValues().apply {
            put("name", name); put("category", category.name)
        })

    fun shops(): List<Shop> {
        val out = mutableListOf<Shop>()
        readableDatabase.rawQuery("SELECT $SHOP_COLS FROM shops s ORDER BY s.id DESC", null).use {
            while (it.moveToNext()) out += readShop(it)
        }
        return out
    }

    fun shop(id: Long): Shop? =
        readableDatabase.rawQuery("SELECT $SHOP_COLS FROM shops s WHERE s.id=?", arrayOf(id.toString())).use {
            if (it.moveToFirst()) readShop(it) else null
        }

    fun shopName(id: Long): String? =
        readableDatabase.rawQuery("SELECT name FROM shops WHERE id=?", arrayOf(id.toString())).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun renameShop(id: Long, name: String) {
        writableDatabase.update("shops", ContentValues().apply { put("name", name) }, "id=?", arrayOf(id.toString()))
    }

    fun setCategory(id: Long, category: Category) {
        writableDatabase.update("shops", ContentValues().apply { put("category", category.name) }, "id=?", arrayOf(id.toString()))
    }

    /**
     * Completing stamps completed_at only if it is still empty (COALESCE keeps an earlier time), and reopening
     * leaves it alone, so switching a shop back and forth never restarts its 90 days.
     */
    fun setDone(id: Long, done: Boolean) {
        if (done) writableDatabase.execSQL(
            "UPDATE shops SET done=1, completed_at=COALESCE(completed_at, ?) WHERE id=?",
            arrayOf(System.currentTimeMillis(), id)
        ) else writableDatabase.execSQL("UPDATE shops SET done=0 WHERE id=?", arrayOf(id))
        waitsChanged(id)
    }

    /** Shops first completed before the cutoff time, whether or not they were reopened since. */
    fun completedBefore(cutoff: Long): List<Long> {
        val out = mutableListOf<Long>()
        readableDatabase.rawQuery(
            "SELECT id FROM shops WHERE completed_at IS NOT NULL AND completed_at < ?", arrayOf(cutoff.toString())
        ).use { while (it.moveToNext()) out += it.getLong(0) }
        return out
    }

    fun searchShops(q: String): List<Shop> {
        val out = mutableListOf<Shop>()
        readableDatabase.rawQuery(
            "SELECT $SHOP_COLS FROM shops s WHERE s.name LIKE ? ESCAPE '\\' ORDER BY s.id DESC", arrayOf(like(q))
        ).use {
            while (it.moveToNext()) out += readShop(it)
        }
        return out
    }

    fun searchNotes(q: String): List<Hit> {
        val out = mutableListOf<Hit>()
        readableDatabase.rawQuery(
            "SELECT n.id,n.shop_id,n.ts,n.text,$SHOP_COLS FROM notes n JOIN shops s ON s.id=n.shop_id " +
                "WHERE n.text LIKE ? ESCAPE '\\' ORDER BY n.ts DESC", arrayOf(like(q))
        ).use {
            while (it.moveToNext()) {
                val note = Note(it.getLong(0), it.getLong(1), it.getLong(2), it.getString(3))
                out += Hit(note, readShop(it, 4))
            }
        }
        return out
    }

    fun deleteShop(id: Long) {
        writableDatabase.delete("items", "shop_id=?", arrayOf(id.toString()))
        writableDatabase.delete("notes", "shop_id=?", arrayOf(id.toString()))
        writableDatabase.delete("photos", "shop_id=?", arrayOf(id.toString()))
        writableDatabase.delete("shops", "id=?", arrayOf(id.toString()))
        waitsChanged(id)
    }

    /** Sets the shop's visit date (yyyy-MM-dd) and address, with the address's map position if it was found. */
    fun setVisit(id: Long, date: String?, address: String?, lat: Double?, lng: Double?) {
        writableDatabase.update("shops", ContentValues().apply {
            put("visit_date", date); put("address", address); put("lat", lat); put("lng", lng)
        }, "id=?", arrayOf(id.toString()))
    }

    /**
     * Days with a shop or a saved drive, newest first. Shops are deleted after 90 days but the mileage log isn't,
     * so without the second SELECT an old day couldn't be opened to fix or remove its drives.
     * UNION (not UNION ALL) drops the duplicates.
     */
    fun mileageDates(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT visit_date FROM shops WHERE visit_date IS NOT NULL " +
                "UNION SELECT trip_date FROM trip_legs ORDER BY 1 DESC", null
        ).use { while (it.moveToNext()) out += it.getString(0) }
        return out
    }

    fun shopsOn(date: String): List<Shop> {
        val out = mutableListOf<Shop>()
        readableDatabase.rawQuery("SELECT $SHOP_COLS FROM shops s WHERE s.visit_date=? ORDER BY s.id", arrayOf(date))
            .use { while (it.moveToNext()) out += readShop(it) }
        return out
    }

    private fun readLeg(c: android.database.Cursor) = LogLeg(
        c.getLong(0), c.getString(1), c.getInt(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6),
        dbl(c, 7), dbl(c, 8), c.getInt(9) == 1, c.getString(10)
    )
    private val LEG_COLS = "id,trip_date,seq,from_name,to_name,from_address,to_address,est_miles,miles,deductible,reason"

    /** The mileage log, or one day of it (date = null for all days). */
    fun legs(date: String? = null): List<LogLeg> {
        val out = mutableListOf<LogLeg>()
        val (where, args) = if (date == null) "" to null else " WHERE trip_date=?" to arrayOf(date)
        readableDatabase.rawQuery("SELECT $LEG_COLS FROM trip_legs$where ORDER BY trip_date DESC, seq", args)
            .use { while (it.moveToNext()) out += readLeg(it) }
        return out
    }

    /**
     * Saves a planned day to the log in place of whatever was saved for that day before, all or nothing.
     * Real miles you typed carry over to any drive with the same from and to (like replaceItems does for ticks).
     */
    fun saveDay(date: String, planned: List<Leg>) {
        val typed = legs(date).filter { it.miles != null }.associate { (it.fromName to it.toName) to it.miles }
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.delete("trip_legs", "trip_date=?", arrayOf(date))
            planned.forEachIndexed { i, l ->
                insertLeg(w, LogLeg(0, date, i, l.from.name, l.to.name, l.from.address, l.to.address, l.estMiles,
                    typed[l.from.name to l.to.name], l.deductible, l.reason))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    private fun insertLeg(w: SQLiteDatabase, l: LogLeg) {
        w.insertOrThrow("trip_legs", null, ContentValues().apply {
            put("trip_date", l.date); put("seq", l.seq); put("from_name", l.fromName); put("to_name", l.toName)
            put("from_address", l.fromAddress); put("to_address", l.toAddress); put("est_miles", l.estMiles)
            put("miles", l.miles); put("deductible", if (l.deductible) 1 else 0); put("reason", l.reason)
        })
    }

    /** The real miles for one drive, or null to go back to the estimate. */
    fun setLegMiles(id: Long, miles: Double?) {
        writableDatabase.update("trip_legs", ContentValues().apply { put("miles", miles) }, "id=?", arrayOf(id.toString()))
    }

    fun deleteDay(date: String) {
        writableDatabase.delete("trip_legs", "trip_date=?", arrayOf(date))
    }

    /** Records a Shop Photo picture. lat/lng/address are null when there was no location fix. */
    fun addPhoto(shopId: Long, ts: Long, lat: Double?, lng: Double?, address: String?, path: String, galleryUri: String?) {
        writableDatabase.insert("photos", null, ContentValues().apply {
            put("shop_id", shopId); put("ts", ts)
            put("lat", lat); put("lng", lng); put("address", address)
            put("path", path); put("gallery_uri", galleryUri)
        })
    }

    /** Saves the shop's own buttons, timings and due time (null = use the category's / none). */
    fun setSetup(id: Long, buttons: String?, timings: String?, dueHours: Int?) {
        writableDatabase.update("shops", ContentValues().apply {
            put("buttons", buttons); put("timings", timings); put("due_hours", dueHours)
        }, "id=?", arrayOf(id.toString()))
        waitsChanged(id)
    }

    fun items(shopId: Long): List<ShopItem> {
        val out = mutableListOf<ShopItem>()
        readableDatabase.rawQuery(
            "SELECT id,shop_id,kind,section,text,done,answer FROM items WHERE shop_id=? ORDER BY id", arrayOf(shopId.toString())
        ).use {
            while (it.moveToNext()) out += ShopItem(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4),
                it.getInt(5) == 1, it.getString(6))
        }
        return out
    }

    fun setItemDone(id: Long, done: Boolean) {
        writableDatabase.update("items", ContentValues().apply { put("done", if (done) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    /** answer: "Yes", "No", "N/A", or null to clear it. */
    fun setItemAnswer(id: Long, answer: String?) {
        writableDatabase.update("items", ContentValues().apply { put("answer", answer) }, "id=?", arrayOf(id.toString()))
    }

    /**
     * Swaps the shop's guideline items for new ones, all or nothing (like DELETE + INSERT in one transaction).
     * Ticks and answers carry over to any line that is still there word for word ("Paste again" keeps your work),
     * like a LEFT JOIN of the new lines to the old ones on (kind, text).
     */
    fun replaceItems(shopId: Long, items: List<ShopItem>) {
        val old = items(shopId).associateBy { it.kind to it.text }
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.delete("items", "shop_id=?", arrayOf(shopId.toString()))
            items.forEach { new ->
                val was = old[new.kind to new.text]
                insertItem(w, shopId, if (was == null) new else new.copy(done = new.done || was.done, answer = new.answer ?: was.answer))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    private fun insertItem(w: SQLiteDatabase, shopId: Long, i: ShopItem) {
        w.insertOrThrow("items", null, ContentValues().apply {
            put("shop_id", shopId); put("kind", i.kind); put("section", i.section); put("text", i.text)
            put("done", if (i.done) 1 else 0); put("answer", i.answer)
        })
    }

    /** Gallery copies of the shop's Shop Photo pictures (content:// URIs as text). */
    fun galleryUris(shopId: Long): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT gallery_uri FROM photos WHERE shop_id=? AND gallery_uri IS NOT NULL", arrayOf(shopId.toString())
        ).use { while (it.moveToNext()) out += it.getString(0) }
        return out
    }

    /** The Gallery copy of one Shop Photo picture, found by the path of the app's copy; null for any other photo. */
    fun galleryUri(path: String): String? =
        readableDatabase.rawQuery("SELECT gallery_uri FROM photos WHERE path=?", arrayOf(path))
            .use { if (it.moveToFirst()) it.getString(0) else null }

    /** Drops a Shop Photo picture's record, matched by the path of the app's copy. */
    fun deletePhoto(path: String) {
        writableDatabase.delete("photos", "path=?", arrayOf(path))
    }

    /** Returns the new note's id (SQLite's rowid, like SCOPE_IDENTITY()), or -1 if the insert failed. */
    fun addNote(shopId: Long, text: String, ts: Long = System.currentTimeMillis()): Long {
        val id = writableDatabase.insert("notes", null, ContentValues().apply {
            put("shop_id", shopId); put("ts", ts); put("text", text)
        })
        waitsChanged(shopId)
        return id
    }

    fun notes(shopId: Long): List<Note> {
        val out = mutableListOf<Note>()
        readableDatabase.rawQuery(
            "SELECT id,shop_id,ts,text FROM notes WHERE shop_id=? ORDER BY ts ASC",
            arrayOf(shopId.toString())
        ).use {
            while (it.moveToNext()) out += Note(it.getLong(0), it.getLong(1), it.getLong(2), it.getString(3))
        }
        return out
    }

    /** Deletes everything and inserts the given shops (keeping their ids), notes and guideline items, all or nothing. */
    fun replaceAll(shops: List<Pair<Shop, List<Note>>>, items: Map<Long, List<ShopItem>> = emptyMap(),
                   legs: List<LogLeg>? = null) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            // A backup made before the mileage log existed has none; keep the phone's log rather than wipe it.
            if (legs != null) {
                w.delete("trip_legs", null, null)
                legs.forEach { insertLeg(w, it) }
            }
            w.delete("items", null, null)
            w.delete("notes", null, null)
            w.delete("shops", null, null)
            for ((s, notes) in shops) {
                w.insertOrThrow("shops", null, ContentValues().apply {
                    put("id", s.id); put("name", s.name); put("category", s.category.name); put("done", if (s.done) 1 else 0)
                    put("completed_at", s.completedAt)
                    put("buttons", s.buttons); put("timings", s.timings); put("due_hours", s.dueHours)
                    put("visit_date", s.visitDate); put("address", s.address); put("lat", s.lat); put("lng", s.lng)
                })
                items[s.id].orEmpty().forEach { insertItem(w, s.id, it) }
                notes.forEach { n ->
                    w.insertOrThrow("notes", null, ContentValues().apply {
                        put("shop_id", s.id); put("ts", n.ts); put("text", n.text)
                    })
                }
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        WaitAlerts.syncAll(appCtx, this)
    }

    fun updateNote(id: Long, text: String, ts: Long) {
        writableDatabase.update("notes", ContentValues().apply { put("text", text); put("ts", ts) }, "id=?", arrayOf(id.toString()))
        noteShop(id)?.let { waitsChanged(it) }
    }

    fun deleteNote(id: Long) {
        val shopId = noteShop(id) // look it up before the row is gone
        writableDatabase.delete("notes", "id=?", arrayOf(id.toString()))
        shopId?.let { waitsChanged(it) }
    }

    fun exportText(shop: Shop): String =
        shop.name + "\n" + notes(shop.id).joinToString("\n") { "${fmt(it.ts)} - ${it.text}" }
}

val DEFAULT_PRESETS: Map<Category, List<String>> = mapOf(
    Category.Restaurant to listOf(
        "Entered", "Greeted", "Sat down", "Server", "Ordered Drink", "Drinks Arrived", "Ordered Food",
        "Food Arrived", "Checked on", "Requested check", "Check received", "Left"
    ),
    Category.Bar to listOf(
        "Entered", "Greeted", "Sat at bar", "Bartender", "ID checked", "Ordered Drink", "Drink Served",
        "Ordered Food", "Food Arrived", "Checked on", "Requested check", "Check received", "Left"
    ),
    Category.Hotel to listOf(
        "Arrived", "Greeted", "Check-in started", "Key received", "Entered room",
        "Called front desk", "Room service ordered", "Room service arrived", "Housekeeping",
        "Check-out", "Left"
    ),
    Category.Store to listOf(
        "Entered", "Greeted", "Approached by staff", "Asked question", "Product shown",
        "Fitting room", "Upsell offered", "In checkout line", "Paid", "Receipt received", "Left"
    ),
)

/** This shop's quick buttons if its guidelines set some, else its category's (like COALESCE(shop, category)). */
fun buttonsFor(c: Context, s: Shop): List<String> =
    s.buttons?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() } ?: Prefs.presets(c, s.category)

/** This shop's timing rules if its guidelines set some, else its category's. */
fun rulesFor(c: Context, s: Shop): String = s.timings?.takeIf { it.isNotBlank() } ?: Prefs.timingRules(c, s.category)

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    private fun parse(s: String?) = s?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
    fun presets(c: Context, cat: Category): List<String> {
        val saved = p(c).getString("presets_${cat.name}", null)
            // Quick buttons saved before categories existed carry over to Restaurant.
            ?: if (cat == Category.Restaurant) p(c).getString("presets", null) else null
        return parse(saved) ?: DEFAULT_PRESETS.getValue(cat)
    }
    fun setPresets(c: Context, cat: Category, lines: String) =
        p(c).edit().putString("presets_${cat.name}", lines).apply()
    fun timingRules(c: Context, cat: Category): String =
        p(c).getString("timings_${cat.name}", null) ?: DEFAULT_TIMINGS.getValue(cat)
    fun setTimingRules(c: Context, cat: Category, text: String) =
        p(c).edit().putString("timings_${cat.name}", text).apply()
    fun all(c: Context): Map<String, *> = p(c).all
    fun put(c: Context, key: String, value: String) = p(c).edit().putString(key, value).apply()
    /** The note last saved from the quick note pop-up, when it was saved, and the checklist lines it ticked. */
    fun setLastSaved(c: Context, noteId: Long, ticked: List<Long>) = p(c).edit()
        .putLong("undo_note", noteId).putLong("undo_at", System.currentTimeMillis())
        .putString("undo_ticked", ticked.joinToString(",")).apply()
    fun lastSaved(c: Context): Pair<Long, Long>? =
        p(c).getLong("undo_note", -1L).takeIf { it >= 0 }?.let { it to p(c).getLong("undo_at", 0L) }
    fun lastTicked(c: Context): List<Long> =
        p(c).getString("undo_ticked", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
    fun clearLastSaved(c: Context) = p(c).edit().remove("undo_note").remove("undo_at").remove("undo_ticked").apply()
    fun activeId(c: Context): Long = p(c).getLong("active", -1L)
    fun setActive(c: Context, id: Long) = p(c).edit().putLong("active", id).apply()
    /** Home address for routes, with its map position (kept as text, like the other settings). */
    fun home(c: Context): Place? {
        val a = p(c).getString("home_address", null)?.takeIf { it.isNotBlank() } ?: return null
        return Place("Home", a, p(c).getString("home_lat", null)?.toDoubleOrNull(), p(c).getString("home_lng", null)?.toDoubleOrNull())
    }
    fun setHome(c: Context, address: String, lat: Double?, lng: Double?) = p(c).edit()
        .putString("home_address", address).putString("home_lat", lat?.toString() ?: "")
        .putString("home_lng", lng?.toString() ?: "").apply()
    /** Count trips from home when a shop is farther than this many miles; null = never (the default). */
    fun outsideMiles(c: Context): Double? = p(c).getString("outside_miles", null)?.toDoubleOrNull()
    fun setOutsideMiles(c: Context, miles: Double?) = p(c).edit().putString("outside_miles", miles?.toString() ?: "").apply()
    /** The welcome (Welcome.kt) has been shown and closed once. */
    fun welcomed(c: Context) = p(c).getBoolean("welcomed", false)
    fun setWelcomed(c: Context) = p(c).edit().putBoolean("welcomed", true).apply()
    /** Ask for the fingerprint or PIN when the app opens. On unless turned off; not carried in backups. */
    fun lockOn(c: Context) = p(c).getBoolean("lock_on", true)
    fun setLockOn(c: Context, on: Boolean) = p(c).edit().putBoolean("lock_on", on).apply()
    /** The main screen's "Home screen buttons" card (WidgetSetup.kt) was hidden. */
    fun widgetCardHidden(c: Context) = p(c).getBoolean("widget_card_hidden", false)
    fun setWidgetCardHidden(c: Context, hidden: Boolean) = p(c).edit().putBoolean("widget_card_hidden", hidden).apply()
    fun label(c: Context): String = p(c).getString("label", "Notes") ?: "Notes"
    fun setLabel(c: Context, s: String) = p(c).edit().putString("label", s).apply()
}
