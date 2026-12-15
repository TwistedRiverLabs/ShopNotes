package com.example.shopnotes

/*
 * Timing rules, one per line:   Label: start -> end
 *
 * Each side is matched against the START of a note, ignoring capitals.
 *   *   matches any text          "Order* drink" matches "Ordered Drink" and "Order drink: 2 beers"
 *   |   separates alternatives    "Drink* arrived | Drink* served"
 * Start a pattern with * to match anywhere in the note: "*drink*arrived".
 *
 * Optional target at the end:  <= 5m  (must be under) or  >= 20m  (must be at least), in s or m.
 *   "Drinks: Order* drink -> Drink* arrived <= 5m"
 *
 * The time is measured from a note matching the start to the next note matching the end.
 * If the start happens again later (a second round of drinks), each round is timed separately.
 */

val DEFAULT_TIMINGS: Map<Category, String> = mapOf(
    Category.Restaurant to """
        Greeting: Entered -> Greeted
        Seating: Entered -> Sat down | Seated
        Drinks: Order* drink -> Drink* arrived | Drink* served
        Food: Order* food -> Food arrived | Food served
        Check: Requested check -> Check received
        Total visit: Entered -> Left
    """.trimIndent(),
    Category.Bar to """
        Greeting: Entered -> Greeted
        Drinks: Order* drink -> Drink* served | Drink* arrived
        Food: Order* food -> Food arrived | Food served
        Check: Requested check -> Check received
        Total visit: Entered -> Left
    """.trimIndent(),
    Category.Hotel to """
        Greeting: Arrived -> Greeted
        Check-in: Check-in started -> Key received
        Room service: Room service ordered -> Room service arrived
        Total visit: Arrived -> Left
    """.trimIndent(),
    Category.Store to """
        Greeting: Entered -> Greeted
        Staff approach: Entered -> Approached by staff
        Checkout: In checkout line -> Paid
        Total visit: Entered -> Left
    """.trimIndent(),
)

/** A goal from the guidelines: op is "<=" (within) or ">=" (at least). */
data class Target(val op: String, val seconds: Long) {
    fun met(ms: Long) = if (op == "<=") ms <= seconds * 1000 else ms >= seconds * 1000
    /** "5m" or "60s". */
    val short get() = if (seconds % 60 == 0L) "${seconds / 60}m" else "${seconds}s"
    override fun toString() = (if (op == "<=") "target " else "at least ") + short
}

class TimingRule(val label: String, val start: Regex, val end: Regex, val target: Target? = null)

/** One measured interval. end is null when the start was found but no matching end followed. */
data class Timing(val label: String, val start: Note?, val end: Note?, val target: Target? = null) {
    val millis: Long? get() = if (start != null && end != null) end.ts - start.ts else null
    /** null when there's no target or nothing measured yet. */
    val met: Boolean? get() = target?.let { t -> millis?.let { t.met(it) } }
}

private val TARGET = Regex("\\s+(<=|>=)\\s*(\\d+)\\s*(s|m)\\s*$", RegexOption.IGNORE_CASE)

private fun pattern(p: String): Regex {
    val alts = p.split('|').map { it.trim() }.filter { it.isNotEmpty() }
    val body = alts.joinToString("|") { alt ->
        alt.split('*').joinToString(".*") { Regex.escape(it) }
    }
    return Regex("^(?:$body)", RegexOption.IGNORE_CASE)
}

fun parseRules(text: String): List<TimingRule> = text.lines().mapNotNull { line ->
    val colon = line.indexOf(':')
    val arrow = line.indexOf("->")
    if (colon < 0 || arrow < colon) return@mapNotNull null
    val label = line.substring(0, colon).trim()
    val start = line.substring(colon + 1, arrow).trim()
    var end = line.substring(arrow + 2).trim()
    // "… <= 5m" at the end is the target, not part of the end pattern.
    val target = TARGET.find(" $end")?.let { m ->
        end = end.substring(0, end.length - (m.value.length - 1)).trim()
        Target(m.groupValues[1], m.groupValues[2].toLong() * if (m.groupValues[3].equals("m", true)) 60 else 1)
    }
    if (label.isEmpty() || start.isEmpty() || end.isEmpty()) null
    else TimingRule(label, pattern(start), pattern(end), target)
}

fun computeTimings(notes: List<Note>, rules: List<TimingRule>): List<Timing> {
    val sorted = notes.sortedBy { it.ts }
    return rules.flatMap { r ->
        val out = mutableListOf<Timing>()
        var pending: Note? = null
        for (n in sorted) {
            val t = n.text.trim()
            if (pending != null && r.end.containsMatchIn(t)) {
                out += Timing(r.label, pending, n, r.target); pending = null
            } else if (pending == null && r.start.containsMatchIn(t)) {
                pending = n
            }
        }
        if (pending != null) out += Timing(r.label, pending, null, r.target)
        if (out.isEmpty()) out += Timing(r.label, null, null, r.target)
        // Number repeated rounds: "Drinks (1)", "Drinks (2)".
        if (out.size > 1) out.mapIndexed { i, t -> t.copy(label = "${r.label} (${i + 1})") } else out
    }
}

/** Choices offered when "Food Arrived" is tapped in the quick note pop-up. */
val FOOD_ITEMS = listOf("Snacks", "Sides", "Main", "Salad", "Sandwich")

private val ORDERED_FOOD = Regex("^order.*food", RegexOption.IGNORE_CASE)
private val FOOD_ARRIVED = Regex("^food arrived\\s*:\\s*(.+)", RegexOption.IGNORE_CASE)

/**
 * One timing per item named in a note like "Food Arrived: Main, Salad", measured from the
 * latest "Ordered Food" note before it. Typed items count too ("Food Arrived: Soup").
 * An item that arrives twice becomes "Food: Sides (1)", "Food: Sides (2)".
 */
fun foodItemTimings(notes: List<Note>): List<Timing> {
    val out = mutableListOf<Timing>()
    var ordered: Note? = null
    for (n in notes.sortedBy { it.ts }) {
        val t = n.text.trim()
        if (ORDERED_FOOD.containsMatchIn(t)) ordered = n
        val m = FOOD_ARRIVED.find(t) ?: continue
        // "Main, Salad · anything typed" -> the part before " · ", split on commas.
        m.groupValues[1].substringBefore(" · ").split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
            // Use the button's spelling when it is one, so "main" and "Main" count as the same item.
            val item = FOOD_ITEMS.firstOrNull { it.equals(part, ignoreCase = true) } ?: part
            out += Timing("Food: $item", ordered, n)
        }
    }
    // Like GROUP BY label with ROW_NUMBER(): only labels that occur more than once get a number.
    val counts = out.groupingBy { it.label }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return out.map { t ->
        if (counts.getValue(t.label) == 1) t
        else {
            val n = (seen[t.label] ?: 0) + 1
            seen[t.label] = n
            t.copy(label = "${t.label} ($n)")
        }
    }
}

fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 3600 -> "%dh %02dm %02ds".format(s / 3600, s / 60 % 60, s % 60)
        s >= 60 -> "%dm %02ds".format(s / 60, s % 60)
        else -> "${s}s"
    }
}

fun describe(t: Timing): String = when {
    t.start == null -> "not recorded"
    t.end == null -> "no end (started ${fmt(t.start.ts)})"
    else -> "${duration(t.millis!!)}  (${fmt(t.start.ts)} → ${fmt(t.end.ts)})"
} + targetMark(t)

/** "  ✓ target 5m" / "  ✗ at least 20m", or nothing when the timing has no target. */
fun targetMark(t: Timing): String {
    val target = t.target ?: return ""
    return when (t.met) {
        true -> "  ✓ $target"
        false -> "  ✗ $target"
        null -> "  ($target)"
    }
}

fun timingsText(timings: List<Timing>): String =
    "Timings\n" + timings.joinToString("\n") { "${it.label}: ${describe(it)}" }
