package com.example.shopnotes

/*
 * Which quick buttons the pop-up shows, in what order, and which checklist lines a button ticks.
 * Plain functions over notes and rules (no Android), so they are easy to follow and to test.
 */

/** Quick buttons with these names ask for a name, descriptors and extra notes before saving. */
val STAFF_ROLES = setOf("server", "bartender")

/**
 * Quick buttons that stay in the pop-up after they're used, because a visit can have more than one
 * (another round of drinks, a second server). Every other button, including custom and imported
 * ones, disappears once the shop has a note from it.
 */
private val REPEATABLE_BUTTONS = STAFF_ROLES + setOf(
    "ordered drink", "drinks arrived", "drink arrived", "drink served",
    "ordered food", "food arrived", "table visit",
    "checked on" // "Table visit" before version 8; shops and edited button lists can still have it
)

fun isRepeatable(button: String) = button.trim().lowercase() in REPEATABLE_BUTTONS

/** True if this note came from this button: exactly its text, or its text then ":" and more. */
fun usedBy(note: String, button: String): Boolean {
    val n = note.trim()
    val b = button.trim()
    return n.equals(b, ignoreCase = true) || n.startsWith("$b:", ignoreCase = true)
}

private val I = RegexOption.IGNORE_CASE
private val ORDER_BUTTON = Regex("^order", I)
private val ARRIVAL_BUTTON = Regex("^(\\w+)\\s+(arrived|served)\\b", I)

/** True if this rule's wait has started and not ended yet (the last round is still open). */
private fun isOpen(rule: TimingRule, notes: List<Note>): Boolean =
    computeTimings(notes, listOf(rule)).lastOrNull()?.let { it.start != null && it.end == null } == true

/**
 * Order/arrival pairs, using the shop's timing rules:
 * - "Drinks Arrived" shows only while a drink wait is open (some rule started by "Ordered Drinks" has no end yet).
 * - "Ordered Drink" hides while every wait it starts is still open (you're already waiting on it).
 * Buttons that no rule times (Server, Table visit, anything custom) always show.
 */
fun pairingAllows(button: String, rules: List<TimingRule>, notes: List<Note>): Boolean {
    val b = button.trim()
    ARRIVAL_BUTTON.find(b)?.let { m ->
        // "Drinks Arrived" -> the waits an "Ordered Drinks" note would start.
        val orderText = "Ordered " + m.groupValues[1]
        val waits = rules.filter { it.start.containsMatchIn(orderText) }
        return waits.isEmpty() || waits.any { isOpen(it, notes) }
    }
    if (ORDER_BUTTON.containsMatchIn(b)) {
        val waits = rules.filter { it.start.containsMatchIn(b) }
        return waits.isEmpty() || !waits.all { isOpen(it, notes) }
    }
    return true
}

/**
 * The buttons to show, like:
 *   SELECT button FROM buttons
 *   WHERE (repeatable AND pairing allows it) OR NOT EXISTS (a note from this button)
 * with the next step (the first unused one-time button) moved to the front. Returns the list and that button.
 */
fun visibleButtons(presets: List<String>, notes: List<Note>, rules: List<TimingRule>): Pair<List<String>, String?> {
    val shown = presets.filter { p ->
        if (isRepeatable(p)) pairingAllows(p, rules, notes) else notes.none { usedBy(it.text, p) }
    }
    val next = shown.firstOrNull { !isRepeatable(it) }
    return (if (next == null) shown else listOf(next) + (shown - next)) to next
}

// Words that say what happened rather than what it was about, so they can't link a button to a checklist line.
private val GENERIC = setOf(
    "order", "ordered", "arrived", "served", "received", "requested", "checked", "started", "entered", "other"
)

private fun words(text: String): Set<String> =
    Regex("[A-Za-z]{4,}").findAll(text).map { it.value.lowercase() }.filter { it !in GENERIC }
        .map { it.take(6) }.toSet() // first 6 letters, so "dessert" finds "desserts"

// A line asking for more than one thing ("an appetizer, entree and dessert") is left for you to tick.
private val SEVERAL = Regex(",|\\band\\b|\\bor\\b|;", I)

// A line about buying something, so "Drinks must arrive within 5 minutes" (a rule for the staff) isn't ticked.
private val BUYING = Regex("\\b(order|purchase|buy|try)", I)

/**
 * Unticked checklist lines this saved note completes: lines asking for one thing that contain every
 * distinctive word of the button. "Ordered Dessert" ticks "Must order a dessert" but not
 * "Order an entree and a dessert".
 * - Order buttons, and each item picked in Food Arrived ("Salad"), only tick lines about ordering or buying.
 * - Server/Bartender, Table visit and other arrival buttons tick nothing: checklist lines about them are rules for the staff.
 * - Any other button (custom or imported, e.g. "Restroom checked") ticks a line with all its words.
 */
fun checklistTicks(note: String, presets: List<String>, items: List<ShopItem>): List<ShopItem> {
    val n = note.trim()
    val button = presets.firstOrNull { usedBy(n, it) }?.trim() ?: return emptyList()
    val buying: Boolean
    val labels: List<String>
    when {
        button.lowercase() in STAFF_ROLES || button.equals("table visit", ignoreCase = true) -> return emptyList()
        button.equals("food arrived", ignoreCase = true) -> {
            // "Food Arrived: Main, Salad · typed" -> "Main", "Salad".
            buying = true
            labels = n.substringAfter(':', "").substringBefore(" · ").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        ARRIVAL_BUTTON.containsMatchIn(button) -> return emptyList()
        else -> { buying = ORDER_BUTTON.containsMatchIn(button); labels = listOf(button) }
    }
    val wordSets = labels.map { words(it) }.filter { it.isNotEmpty() }
    return items.filter { i ->
        i.kind == "check" && !i.done && !SEVERAL.containsMatchIn(i.text) &&
            (!buying || BUYING.containsMatchIn(i.text)) &&
            words(i.text).let { line -> wordSets.any { line.containsAll(it) } }
    }
}
