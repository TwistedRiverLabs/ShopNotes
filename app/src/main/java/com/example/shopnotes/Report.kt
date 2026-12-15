package com.example.shopnotes

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * A shop's notes laid out the way report forms ask for them: visit summary, timings, staff descriptions,
 * then the full timeline with how far into the visit each note was. Plain text, so it can be pasted into
 * any report site or app.
 */
private val STAFF = Regex("^(server|bartender)\\b", RegexOption.IGNORE_CASE)

fun reportText(shop: Shop, notes: List<Note>, timings: List<Timing>, photoCount: Int): String {
    val sorted = notes.sortedBy { it.ts }
    val first = sorted.firstOrNull()
    val last = sorted.lastOrNull()
    // Report forms use 12-hour times. Add the date only when the visit runs past midnight.
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val multiDay = first != null && day.format(Date(first.ts)) != day.format(Date(last!!.ts))
    val clock = SimpleDateFormat(if (multiDay) "MMM d, h:mm a" else "h:mm a", Locale.getDefault())
    fun t(ts: Long) = clock.format(Date(ts))

    val out = StringBuilder()
    out.appendLine(shop.name)
    out.appendLine("Category: ${shop.category.name}")
    if (first != null) {
        out.appendLine("Date: " + SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault()).format(Date(first.ts)))
        out.appendLine("Time in: ${t(first.ts)}   Time out: ${t(last!!.ts)}   Length: ${duration(last.ts - first.ts)}")
    }

    val measured = timings.filter { it.start != null }
    if (measured.isNotEmpty()) {
        out.appendLine().appendLine("TIMINGS")
        measured.forEach { x ->
            val e = x.end
            val line =
                if (e == null) "${x.label}: no end recorded (started ${t(x.start!!.ts)})"
                else "${x.label}: ${duration(x.millis!!)} (${t(x.start!!.ts)} to ${t(e.ts)})"
            out.appendLine(line + targetMark(x)) // e.g. "  ✓ target 5m"
        }
    }

    val staff = sorted.filter { STAFF.containsMatchIn(it.text.trim()) }
    if (staff.isNotEmpty()) {
        out.appendLine().appendLine("STAFF")
        staff.forEach { out.appendLine("${it.text.trim()} (${t(it.ts)})") }
    }

    if (first != null) {
        out.appendLine().appendLine("TIMELINE")
        sorted.forEach { n ->
            val into = n.ts - first.ts
            out.appendLine("${t(n.ts)}  ${n.text.trim()}" + if (into >= 60_000) "  (+${into / 60_000}m)" else "")
        }
    }
    if (photoCount > 0) out.appendLine().appendLine("Photos: $photoCount")
    return out.toString().trimEnd()
}
