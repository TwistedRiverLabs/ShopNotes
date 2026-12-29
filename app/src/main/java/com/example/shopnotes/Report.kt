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

// Question words that mean "how long did it take", so the matching timing is shown next to the question.
// ("seconds" alone isn't enough: "a second drink" is not about time.)
private val ASKS_TIME = Regex("within|how long|timely", RegexOption.IGNORE_CASE)

private val I = RegexOption.IGNORE_CASE

// What a question is about -> the quick button notes that record it.
private val EVENTS = listOf(
    Regex("greet", I) to Regex("^(server )?greet", I),
    Regex("\\bseat", I) to Regex("^(sat|seated)", I),
    Regex("check(ed)? back|check on", I) to Regex("^(table visit|checked on|check-?back)", I),
    Regex("drink|beverage|cocktail", I) to Regex("^(order\\w* drink|drinks? (arrived|served))", I),
    Regex("appetizer|snack", I) to Regex("^(food arrived.*snack|app\\w* (arrived|served))", I),
    Regex("entr[eé]e|\\bmains?\\b", I) to Regex("^(order\\w* food|food arrived(?!.*snack))", I),
    Regex("\\b(check|bill|payment|pay)\\b", I) to Regex("^(requested check|check received|paid)", I),
    Regex("thank|invite|depart|leave|left|goodbye", I) to Regex("^left", I),
    Regex("server'?s name|introduce|name of (your|the) server", I) to Regex("^(server|bartender)\\b", I),
)

private val TABLE_VISIT = Regex("^table visit\\b", I)

// Words too common to link a question with a typed note.
private val COMMON = setOf(
    "were", "was", "did", "does", "your", "you", "the", "and", "with", "that", "this", "they", "their", "there", "from",
    "have", "what", "when", "which", "into", "during", "throughout", "before", "after", "about", "been", "being",
    "able", "applicable", "please", "state", "select", "visit", "restaurant", "staff", "person", "member", "server",
    "bartender", "host", "order", "ordered", "items", "generally", "appearance", "professional", "clean",
    "received", "arrived", "check", "delivered", "experience", "based", "would", "other", "specific",
)

/**
 * Notes that answer a question: the quick buttons for what it asks about (greeting, check, departure…), plus
 * typed notes sharing a distinctive word with it ("restroom", "manager", "modified"). Up to 3, in time order.
 */
private fun relatedNotes(question: String, notes: List<Note>): List<Note> {
    val q = question.substringBefore('(') // the part in brackets is instructions, not the question
    // Manager questions are about the manager, so only notes that mention one, not greeting or table times.
    var rules = if ("manager" in q.lowercase()) emptyList() else EVENTS.filter { (topic, _) -> topic.containsMatchIn(q) }
    if (Regex("check(ed)? back|check on", I).containsMatchIn(q)) rules = rules.filterNot { it.first.pattern.contains("bill") }
    val words = Regex("[A-Za-z]{5,}").findAll(q).map { it.value.lowercase() }.filter { it !in COMMON }
        .map { it.take(6) }.toSet() // first 6 letters, so "modify" finds "modified"
    return notes.filter { n ->
        val text = n.text.trim()
        rules.any { it.second.containsMatchIn(text) } ||
            // Without the button's own name, or every question with the word "table" would list the table visits.
            Regex("[A-Za-z]{5,}").findAll(text.replace(TABLE_VISIT, "")).any { it.value.lowercase().take(6) in words }
    }.take(3)
}

fun reportText(shop: Shop, notes: List<Note>, timings: List<Timing>, photoCount: Int, items: List<ShopItem> = emptyList()): String {
    val sorted = notes.sortedBy { it.ts }
    val first = sorted.firstOrNull()
    val last = sorted.lastOrNull()
    // Report forms use 12-hour times, with seconds since many ask for them. Add the date only past midnight.
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val multiDay = first != null && day.format(Date(first.ts)) != day.format(Date(last!!.ts))
    val clock = SimpleDateFormat(if (multiDay) "MMM d, h:mm:ss a" else "h:mm:ss a", Locale.getDefault())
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

    // The form's questions in the form's order (with the form's own numbers), with the matching
    // timing next to any question about time: "#8 Were drinks delivered within 5 minutes…?  → 4m 10s ✓ target 5m".
    val questions = items.filter { it.kind == "question" }
    if (questions.isNotEmpty()) {
        out.appendLine().appendLine("FORM")
        questions.forEachIndexed { i, q ->
            if (q.section.isNotEmpty() && (i == 0 || questions[i - 1].section != q.section)) out.appendLine().appendLine(q.section)
            val timing = Guidelines.subject(q.text)?.takeIf { ASKS_TIME.containsMatchIn(q.text) }
                ?.let { Guidelines.timingLabel(it) }
                ?.let { label -> measured.lastOrNull { it.label.equals(label, true) && it.end != null } }
            // Your answer, or for an unanswered timing question with a target, what the timing says.
            val auto = if (q.answer == null && timing?.met != null) (if (timing.met == true) "Yes" else "No") else null
            out.appendLine(q.text + when {
                q.answer != null -> "  ${q.answer}"
                auto != null -> "  $auto (from timing)"
                else -> ""
            })
            when {
                // A timing question: how long, the target, and the two times.
                timing != null -> out.appendLine("   → ${duration(timing.millis!!)}${targetMark(timing)} " +
                    "(${t(timing.start!!.ts)} to ${t(timing.end!!.ts)})")
                // Any other question: when the notes about it were made, e.g. "→ 8:12:05 PM Check received".
                else -> relatedNotes(q.text, sorted).takeIf { it.isNotEmpty() }?.let { ns ->
                    out.appendLine("   → " + ns.joinToString("; ") { "${t(it.ts)} ${it.text.trim()}" })
                }
            }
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
