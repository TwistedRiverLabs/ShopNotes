package com.example.shopnotes

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.work.Data
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/*
 * Wait alerts: a quiet buzz when a timed wait reaches its target, so you know without looking at the app.
 *   "Food: Order* food -> Food arrived <= 14m"   14 minutes after Ordered Food, if no Food Arrived yet:
 *                                                 "Food: 14m target passed"
 *   "Total visit: Entered -> Left >= 45m"         45 minutes after Entered: "Total visit: 45m minimum reached"
 *
 * Everything happens on the phone: no internet and no server. Android's WorkManager runs the alert later,
 * even if the app is closed or the phone restarts. It can run a minute or so late when the phone is idle.
 *
 * Planning works like DELETE then INSERT: whenever a shop's notes, rules or status change (Db calls sync),
 * all of its planned alerts are cancelled and the ones still needed are planned again. So a "Food Arrived"
 * note, Undo, deleting or editing a note, or completing the shop all take care of themselves.
 */

/** An alert for one open wait. key is unique per shop, rule and round; at is when the target is reached. */
data class WaitAlert(val key: String, val label: String, val target: Target, val at: Long) {
    val text get() = if (target.op == "<=") "$label: ${target.short} target passed" else "$label: ${target.short} minimum reached"
}

/**
 * The alerts a shop needs right now: one for each rule with a target whose wait has started and not ended.
 * Plain function (no Android), like QuickButtons.kt. In SQL terms:
 *   SELECT rule, start_note FROM timings WHERE target IS NOT NULL AND start IS NOT NULL AND end IS NULL
 */
fun waitAlerts(shopId: Long, notes: List<Note>, rules: List<TimingRule>): List<WaitAlert> =
    rules.mapIndexedNotNull { i, r ->
        val target = r.target ?: return@mapIndexedNotNull null
        // Only the latest round of a rule can still be open (an earlier one always has an end).
        val t = computeTimings(notes, listOf(r)).lastOrNull() ?: return@mapIndexedNotNull null
        val start = t.start
        if (start == null || t.end != null) null
        else WaitAlert("wait_${shopId}_${i}_${start.id}", r.label, target, start.ts + target.seconds * 1000)
    }

object WaitAlerts {
    private const val CHANNEL = "wait_alerts"
    private const val TAG = "wait"                   // on every planned alert
    private fun shopTag(shopId: Long) = "wait_shop_$shopId"
    private const val SHOP = "shop"
    private const val KEY = "key"

    fun canNotify(c: Context) =
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True if the shop has any rule with a target, so it's worth asking for notification permission. */
    fun hasTargets(c: Context, shop: Shop) = parseRules(rulesFor(c, shop)).any { it.target != null }

    /** Re-plans one shop's alerts. Never throws: a problem here must not stop a note from being saved. */
    fun sync(c: Context, db: Db, shopId: Long) {
        runCatching {
            val wm = WorkManager.getInstance(c)
            wm.cancelAllWorkByTag(shopTag(shopId))
            val shop = db.shop(shopId)
            // A deleted or completed shop needs no alerts.
            val alerts = if (shop == null || shop.done) emptyList()
                else waitAlerts(shopId, db.notes(shopId), parseRules(rulesFor(c, shop)))

            // Take down an alert that's showing for a wait that has since ended ("Food Arrived" was saved).
            // The trailing "_" keeps shop 1 from matching shop 12.
            val keys = alerts.map { it.key }.toSet()
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.activeNotifications
                .filter { val tag = it.tag; tag != null && tag.startsWith("wait_${shopId}_") && tag !in keys }
                .forEach { nm.cancel(it.tag, it.id) }

            // Plan the ones still ahead. A wait already past its target (a note logged "5m ago") gets no
            // alert: the pop-up already shows it in red.
            val now = System.currentTimeMillis()
            alerts.filter { it.at > now }.forEach { a ->
                wm.enqueue(
                    OneTimeWorkRequest.Builder(WaitAlertWorker::class.java)
                        .setInitialDelay(a.at - now, TimeUnit.MILLISECONDS)
                        .setInputData(Data.Builder().putLong(SHOP, shopId).putString(KEY, a.key).build())
                        .addTag(TAG).addTag(shopTag(shopId))
                        .build()
                )
            }
        }.onFailure { Log.w("WaitAlerts", "Couldn't plan wait alerts for shop $shopId", it) }
    }

    /** After a backup restore: forget every planned alert, then plan again for the restored shops. */
    fun syncAll(c: Context, db: Db) {
        runCatching { WorkManager.getInstance(c).cancelAllWorkByTag(TAG) }
        db.shops().forEach { sync(c, db, it.id) }
    }

    /** Called by the worker when the time comes. Checks again first, in case the wait ended meanwhile. */
    internal fun fire(c: Context, shopId: Long, key: String) {
        if (!canNotify(c)) return
        val db = Db(c)
        val shop = db.shop(shopId) ?: return
        if (shop.done) return
        val a = waitAlerts(shopId, db.notes(shopId), parseRules(rulesFor(c, shop))).firstOrNull { it.key == key } ?: return
        show(c, shop, a)
    }

    private fun show(c: Context, shop: Shop, a: WaitAlert) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            // Undercover-friendly: vibrate only, no sound, no pop-over-the-screen (DEFAULT, not HIGH).
            // Creating it again is harmless; after the first time, the user's own channel settings win.
            NotificationChannel(CHANNEL, "Wait alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A buzz when a timed wait reaches its target"
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 150, 250) // two short buzzes
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
            }
        )
        // Tapping opens the quick note pop-up for the active shop (to log the arrival), else the app.
        val target = if (Prefs.activeId(c) == shop.id) QuickNoteActivity::class.java else MainActivity::class.java
        val open = PendingIntent.getActivity(
            c, a.key.hashCode(),
            Intent(c, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // What the lock screen shows instead, so the table can't read it.
        val hidden = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Reminder")
            .build()
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit) // same icon as the app
            .setContentTitle(a.text)
            .setContentText(shop.name)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setWhen(a.at).setShowWhen(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // The tag is the alert's key, so sync can find it and take it down when the wait ends.
        nm.notify(a.key, 0, n)
    }

    class WaitAlertWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
        override fun doWork(): Result {
            val key = inputData.getString(KEY) ?: return Result.success()
            runCatching { fire(applicationContext, inputData.getLong(SHOP, -1L), key) }
                .onFailure { Log.w("WaitAlerts", "Wait alert failed", it) }
            return Result.success()
        }
    }
}
