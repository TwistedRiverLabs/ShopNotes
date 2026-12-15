package com.example.shopnotes

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/*
 * Shops are deleted automatically 90 days after they were FIRST marked complete (shops.completed_at).
 * Reopening a shop doesn't restart or stop the timer. In SQL terms the cleanup finds:
 *   SELECT id FROM shops WHERE completed_at < now - 90 days
 * Deleting a shop, by hand or by this cleanup, removes its notes, the app's photo copies, and the Gallery
 * copies of its Shop Photo pictures (see deleteGalleryCopies). Timestamp Camera's own photos are never
 * deleted. If Android asks to approve deleting a Gallery copy and the user declines, the shop is kept.
 */
object Retention {
    const val KEEP_DAYS = 90
    private val KEEP_MS = TimeUnit.DAYS.toMillis(KEEP_DAYS.toLong())

    /** When the shop will be deleted, or null if it has never been completed. */
    fun deleteAt(s: Shop): Long? = s.completedAt?.plus(KEEP_MS)

    fun deleteDate(s: Shop): String? =
        deleteAt(s)?.let { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(it)) }

    /** Shops due for deletion. */
    fun expired(db: Db): List<Long> = db.completedBefore(System.currentTimeMillis() - KEEP_MS)

    /** Deletes the shops' notes, photo records and the app's photo copies. Gallery copies are deleted before this. */
    fun deleteShops(c: Context, db: Db, ids: Collection<Long>) {
        ids.forEach { id ->
            db.deleteShop(id)
            PhotoStore.deleteShop(c, id)
        }
        // The widget must not keep adding notes to a shop that no longer exists.
        if (Prefs.activeId(c) in ids) Prefs.setActive(c, -1L)
    }
}
