package com.example.shopnotes

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/*
 * Shops are deleted automatically 90 days after they were FIRST marked complete (shops.completed_at).
 * Reopening a shop doesn't restart or stop the timer. In SQL terms the cleanup is:
 *   DELETE FROM shops WHERE completed_at < now - 90 days   (plus that shop's notes, photos and photo files)
 * Photos in the camera folder or Gallery belong to the user and are never touched, same as a manual delete.
 */
object Retention {
    const val KEEP_DAYS = 90
    private val KEEP_MS = TimeUnit.DAYS.toMillis(KEEP_DAYS.toLong())

    /** When the shop will be deleted, or null if it has never been completed. */
    fun deleteAt(s: Shop): Long? = s.completedAt?.plus(KEEP_MS)

    fun deleteDate(s: Shop): String? =
        deleteAt(s)?.let { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(it)) }

    /** Deletes every expired shop and returns how many were deleted. Runs off the main thread. */
    fun purge(c: Context, db: Db): Int {
        val expired = db.completedBefore(System.currentTimeMillis() - KEEP_MS)
        expired.forEach { id ->
            db.deleteShop(id)
            PhotoStore.deleteShop(c, id)
        }
        // The widget must not keep adding notes to a shop that no longer exists.
        if (Prefs.activeId(c) in expired) Prefs.setActive(c, -1L)
        return expired.size
    }
}
