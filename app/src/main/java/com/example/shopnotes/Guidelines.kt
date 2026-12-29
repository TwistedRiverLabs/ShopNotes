package com.example.shopnotes

/*
 * Reads the text of a shop's guidelines page (pasted, or shared from the browser) and suggests what to set
 * up for that shop: details (fee, date, address…), a checklist, the form's yes/no questions, quick buttons
 * and timing rules with targets. Everything is a suggestion; the review screen decides what is saved.
 *
 * In SQL terms it's a text-to-rows parse: split the page into lines, then a CASE WHEN tags each line as a
 * heading, a "Label: value" detail, a checklist line, a form question, a timing target or boilerplate.
 * Tested on pages from two shopping companies, in the two layouts below. Others use the same generic rules.
 * Nothing leaves the phone, and there's no AI: just the patterns below.
 */

class ParsedItem(val section: String, val text: String, val selected: Boolean)

/** Food the shop requires you to order: all of it for the Food Arrived picker, and which of it is the entrée. */
class FoodItems(val all: List<String>, val entrees: List<String>)

class ParsedGuidelines(
    val name: String?,
    val category: Category?,
    val details: List<String>,
    val checks: List<ParsedItem>,
    val questions: List<ParsedItem>,
    val buttons: List<String>,
    val timings: String,
    val dueHours: Int?,
)

object Guidelines {
    private val NUMBERS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty-five" to 45, "sixty" to 60,
        "ninety" to 90
    )
    private val I = RegexOption.IGNORE_CASE
    // Words that make a line worth putting on the checklist.
    private val KEY = Regex(
        "\\b(must|required?|requires|be sure|do not|don't|never|only|minimum|at least|order|ask|visit|photos?|" +
            "receipts?|tip|gratuity|pay|sit|seated|guest|remain|modify|submit|within|responsible for|verify|" +
            "verifying|confirm|confirming|prohibited|not permitted|not allowed|reject\\w*|no duplicate)\\b", I
    )
    // Sections about writing the report rather than doing the visit: their lines start unticked.
    private val WRITING = Regex("form guidelines|narrative|writing|completing the checklist|timestamps|staff interactions", I)
    private val SKIP_LABELS = setOf("hours", "location", "shopper", "shop description")
    private val ANSWERS = Regex("\\s+(Yes \\| No( \\| N/A)?|Great \\| .*|Photo Required|0 \\| 1 \\| .*)$")
    private val TIME = Regex("\\b(within|minimum of|at least)\\s+(\\d+|[a-z-]+)\\s+(seconds?|secs?|minutes?|mins?|hours?)\\b", I)
    private val EMAIL = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val LABEL = Regex("^([A-Z][A-Za-z ]{1,25}):\\s*(.*)$")

    private class Target(val op: String, val seconds: Long, val line: String)

    private fun num(s: String): Int? = s.toIntOrNull() ?: NUMBERS[s.lowercase()]

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    private fun isHeading(t: String): Boolean {
        if (t.length > 45 || Regex("[.?!:;,]$").containsMatchIn(t) || ',' in t || '@' in t || "http" in t) return false
        if (Regex("^[#\\-•*\\d]").containsMatchIn(t)) return false
        val words = t.split(' ')
        if (words.size > 6) return false
        if (t.length > 3 && t == t.uppercase() && t.any { it.isLetter() }) return true
        return t[0].isUpperCase() && words.all { w -> w.length <= 3 || !w[0].isLetter() || w[0].isUpperCase() }
    }

    private fun titled(t: String) =
        if (t == t.uppercase()) t.lowercase().split(' ').joinToString(" ") { cap(it) } else t

    /**
     * Food items from purchase lines like "1 item from Snacks", "1 Fried Chicken entrée" or
     * "1 Sandwich or Salad entrée" -> Snacks, Fried Chicken, Sandwich, Salad. Drinks are left out.
     */
    fun foodItems(lines: List<String>): FoodItems {
        val all = mutableListOf<String>()
        val entrees = mutableListOf<String>()
        lines.map { it.trim() }.filter { it.length < 50 }.forEach { line ->
            val m = Regex("^(\\d+|one|two)\\s+(?:items?\\s+from\\s+(?:the\\s+)?)?(.+?)\\.?$", I).find(line) ?: return@forEach
            var what = m.groupValues[2]
            if (Regex("beverage|drink|cocktail|beer|wine|alcohol", I).containsMatchIn(what)) return@forEach
            val entree = Regex("\\s+entr[eé]es?$", I).containsMatchIn(what)
            what = what.replace(Regex("\\s+entr[eé]es?$", I), "")
            what.split(Regex("\\s+or\\s+|/", I)).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 30 }.forEach { part ->
                val name = part.split(' ').joinToString(" ") { cap(it) }
                if (all.none { it.equals(name, true) }) all += name
                if (entree && entrees.none { it.equals(name, true) }) entrees += name
            }
        }
        return FoodItems(all, entrees)
    }

    /** The label of the timing rule fromTargets makes for a subject, to match form questions with timings. */
    fun timingLabel(subject: String): String? = when (subject) {
        "servergreet" -> "Server greeting"
        "greeting" -> "Greeting"
        "drinks" -> "Drinks"
        "appetizer" -> "Appetizer"
        "checkback" -> "Check-back"
        "entree" -> "Entree"
        "dessert" -> "Dessert"
        "bar" -> "Bar time"
        else -> null
    }

    /** What a timing target or form question is about, from the words in its line. */
    fun subject(line: String): String? {
        val l = line.lowercase()
        return when {
            Regex("check(ed)? back|check on you").containsMatchIn(l) -> "checkback"
            "greet" in l -> if ("server" in l || "bartender" in l) "servergreet" else "greeting"
            Regex("\\bbar\\b").containsMatchIn(l) && Regex("minimum|at least|remain").containsMatchIn(l) -> "bar"
            Regex("appetizer|starter").containsMatchIn(l) -> "appetizer"
            Regex("entr[eé]e|\\bmain\\b|\\bmeals?\\b").containsMatchIn(l) -> "entree"
            "dessert" in l -> "dessert"
            Regex("drink|beverage|cocktail").containsMatchIn(l) -> "drinks"
            else -> null
        }
    }

    private fun target(op: String, seconds: Long) =
        if (seconds >= 60 && seconds % 60 == 0L) "$op ${seconds / 60}m" else "$op ${seconds}s"

    /** Handles a "Label: value" line near the top. Returns true if the line was used up (kept or skipped). */
    private fun labelLine(t: String, details: MutableList<String>): Boolean {
        val m = LABEL.find(t) ?: return false
        val label = m.groupValues[1].trim()
        val value = m.groupValues[2].trim()
        return when (label.lowercase()) {
            in SKIP_LABELS -> true // includes "Shopper:", so your name is never saved
            "compensation" -> { details += "Fee: " + value.replace(Regex("^Shop Pays:\\s*", I), ""); true }
            "reimbursement", "date", "time", "detailed dates", "project" ->
                if (value.isNotEmpty()) { details += "$label: $value"; true } else false
            "contact" -> value.isEmpty()
            else -> false
        }
    }

    fun parse(
        text: String, current: Category,
        defaultButtons: (Category) -> List<String>, defaultTimings: (Category) -> String
    ): ParsedGuidelines {
        val lines = text.lines().map { it.replace(Regex("\\s+"), " ").trim() }
        var name: String? = null
        var category: Category? = null
        val details = mutableListOf<String>()
        val checks = mutableListOf<ParsedItem>()
        val questions = mutableListOf<ParsedItem>()
        val targets = linkedMapOf<String, Target>()
        val groups = mutableListOf<Pair<String, List<String>>>() // "Requested timestamps for bar: seated, …"
        var due: Int? = null
        var section = ""
        var form = false
        var writing = false
        var photosRequired = 0 // form lines ending "Photo Required"
        var formGuidelines = false // after a "Form Guidelines" heading, everything is about writing the report

        for ((i, t) in lines.withIndex()) {
            if (t.isEmpty() || t.equals("example", true)) continue
            val low = t.lowercase()
            val project = Regex("^Project Guidelines #?(\\d+)", I).find(t)
            if (project != null) {
                details += "Shop ID: ${project.groupValues[1]}"
                name = lines.drop(i + 1).firstOrNull { it.isNotEmpty() }
                continue
            }
            if ("bar evaluation" in low || "seated at the bar" in low) category = Category.Bar
            val email = EMAIL.find(t)?.value
            if (email != null && details.none { it.startsWith("Contact:") }) details += "Contact: $email"
            if (Regex("^https?://\\S+$").matches(t)) continue
            // A street line followed by "City, ST 12345".
            if (Regex("^\\d+ .+").matches(t) && details.none { it.startsWith("Address:") } &&
                Regex(", [A-Z]{2} \\d{5}").containsMatchIn(lines.getOrElse(i + 1) { "" })
            ) {
                details += "Address: $t, ${lines[i + 1]}"
                continue
            }
            val group = Regex("timestamps for ([\\w ]+?):\\s*(.+?)\\.?$", I).find(t)
            if (group != null) {
                val items = group.groupValues[2].split(Regex(",\\s*(?:and\\s+)?|\\s+and\\s+"))
                    .map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                groups += group.groupValues[1].trim().lowercase() to items
                continue
            }
            val time = TIME.find(t)
            val n = time?.let { num(it.groupValues[2]) }
            if (time != null && n != null) {
                val unit = time.groupValues[3].lowercase()
                if (unit.startsWith("h")) {
                    if (Regex("submit|survey|report").containsMatchIn(low)) due = n
                } else {
                    val s = subject(t)
                    if (s != null && s !in targets) {
                        val op = if (time.groupValues[1].equals("within", true)) "<=" else ">="
                        targets[s] = Target(op, n.toLong() * (if (unit.startsWith("s")) 1 else 60), t)
                    }
                }
            }
            if (t == "Form") { form = true; section = ""; continue }
            if (!form && labelLine(t, details)) continue
            if (isHeading(t)) {
                section = titled(t)
                if (Regex("form guidelines", I).containsMatchIn(t)) formGuidelines = true
                writing = formGuidelines || WRITING.containsMatchIn(t)
                continue
            }
            if (form) {
                if (t.endsWith("Photo Required", ignoreCase = true)) photosRequired++
                // "#3 Were the tables sanitized…? Yes | No" -> a question to watch for during the visit.
                val q = Regex("^#\\d+\\s+(.*)$").find(t)
                // Keeps the form's own "#8" so the Report lines up with the form.
                if (q != null && "Yes | No" in t) questions += ParsedItem(section, ANSWERS.replace(t, "").trim(), true)
                continue
            }
            if (Regex("\\b(arrive (after|before)|do not shop)\\b").containsMatchIn(low) && t.length < 80) {
                details += "Visit: " + t.trimEnd('.'); continue
            }
            if (due != null && "submit" in low && "hour" in low) continue
            if (email != null) continue // contact lines only feed the Contact detail
            val bullet = t.startsWith("- ")
            val body = t.replace(Regex("^[-•*]+\\s*"), "")
            if (bullet || KEY.containsMatchIn(body)) {
                var selected = body.length <= 240
                if (Regex("narrative|section of the report|subjective input", I).containsMatchIn(body)) selected = false
                if (writing && !Regex("reject|prohibit", I).containsMatchIn(body)) selected = false
                checks += ParsedItem(section, body, selected)
            }
        }

        // Suggestions build on the buttons and timings of the category the page is for.
        val cat = category ?: current
        val (buttons, timings) =
            if (groups.isNotEmpty()) fromTimestampLists(groups, targets)
            else fromTargets(targets, defaultButtons(cat), defaultTimings(cat), foodItems(checks.map { it.text }))
        due?.let { details += "Report due: within $it hours" }
        if (photosRequired > 0) details += "Photos required: $photosRequired"
        return ParsedGuidelines(name, category, details, checks, questions, buttons, timings, due)
    }

    /** Pages that list the timestamps to record ("Requested timestamps for bar: …"): ready-made quick buttons. */
    private fun fromTimestampLists(groups: List<Pair<String, List<String>>>, targets: Map<String, Target>): Pair<List<String>, String> {
        val buttons = mutableListOf<String>()
        val rules = mutableListOf<String>()
        val prefix = groups.count { it.second.size > 1 } > 1
        for ((groupName, items) in groups) {
            val g = cap(groupName.split(' ').first())
            fun lab(item: String) = if (prefix && items.size > 1) "$g: ${cap(item)}" else cap(item)
            items.forEach { item ->
                buttons += lab(item)
                // The staff button (name and description steps) right after that area's greeting.
                if (item == "greeting" && g == "Bar") buttons += "Bartender"
                if (item == "greeting" && g == "Table") buttons += "Server"
            }
            fun pair(a: String, b: String, label: String) {
                if (a in items && b in items) rules += "$label: ${lab(a)} -> ${lab(b)}"
            }
            pair("seated", "greeting", "$g greeting")
            items.forEach { item ->
                val thing = Regex("(.+) ordered$").find(item)?.groupValues?.get(1) ?: return@forEach
                items.firstOrNull { it == "$thing served" || it == "$thing delivered" }
                    ?.let { rules += "$g $thing: ${lab(item)} -> ${lab(it)}" }
            }
            pair("check requested", "check provided", "$g check")
            pair("check provided", "check settled", "$g payment")
            val bar = targets["bar"]
            if (g == "Bar" && bar != null && "seated" in items && "departure" in items) {
                rules += "Bar time: ${lab("seated")} -> ${lab("departure")} ${target(bar.op, bar.seconds)}"
            }
        }
        return buttons to rules.joinToString("\n")
    }

    /** Pages that put targets in their form questions ("within 5 minutes"): rules on top of the category's own. */
    private fun fromTargets(
        targets: Map<String, Target>, defaults: List<String>, defaultTimings: String, food: FoodItems,
    ): Pair<List<String>, String> {
        val buttons = defaults.toMutableList()
        val rules = mutableListOf<String>()
        val picker = buttons.any { it.equals("food arrived", true) } // the Food Arrived item picker (Snacks, Main…)
        fun add(b: String, after: String? = null) {
            if (buttons.any { it.equals(b, true) }) return
            val a = after?.let { x -> buttons.indexOfFirst { it.equals(x, true) } } ?: -1
            val beforeCheck = buttons.indexOfFirst { it.equals("Requested check", true) }
            when {
                a >= 0 -> buttons.add(a + 1, b)
                beforeCheck >= 0 -> buttons.add(beforeCheck, b)
                else -> buttons += b
            }
        }
        fun t(k: String) = targets[k]?.let { " " + target(it.op, it.seconds) } ?: ""
        // With the Food Arrived picker, "Food Arrived: Snacks" ends the appetizer wait and the required entrées
        // (from the purchase list, else "Main") end the entrée wait.
        val apps = food.all.filter { Regex("snack|appetizer|starter", I).containsMatchIn(it) }.ifEmpty { listOf("snack") }
        val appEnd = "App* arrived | App* served" +
            if (picker) apps.joinToString("") { " | Food arrived*${it.lowercase()}*" } else ""
        if ("servergreet" in targets) {
            add("Server greeted", after = if (buttons.any { it.equals("Sat down", true) }) "Sat down" else "Sat at bar")
            rules += "Server greeting: Sat down | Seated | Sat at bar -> Server greeted" + t("servergreet")
        }
        if ("greeting" in targets) rules += "Greeting: Entered -> Greeted" + t("greeting")
        if ("drinks" in targets) rules += "Drinks: Order* drink -> Drink* arrived | Drink* served" + t("drinks")
        if ("appetizer" in targets) {
            if (!picker) { add("Ordered Appetizer"); add("Appetizer Arrived") }
            rules += "Appetizer: Order* app* | Order* food -> $appEnd" + t("appetizer")
        }
        targets["checkback"]?.let { cb ->
            val start = if ("appetizer" in cb.line.lowercase()) appEnd else "*arrived"
            rules += "Check-back: $start -> Table visit | Checked on" + t("checkback")
        }
        if ("entree" in targets) {
            val mains = food.entrees.ifEmpty { listOf("main") }
            rules += "Entree: Order* food | Order* entr* -> Entr* arrived" +
                (if (picker) mains.joinToString("") { " | Food arrived*${it.lowercase()}*" } else " | Food arrived") + t("entree")
        }
        if ("dessert" in targets) {
            add("Ordered Dessert"); add("Dessert Arrived")
            rules += "Dessert: Order* dessert -> Dessert arrived" + t("dessert")
        }
        // Keep the category's own rules, except ones a targeted rule above replaces.
        val covered = setOfNotNull(
            "greeting".takeIf { "greeting" in targets }, "drinks".takeIf { "drinks" in targets },
            "food".takeIf { "entree" in targets }
        )
        defaultTimings.lines().filter { it.isNotBlank() }
            .filter { it.substringBefore(':').trim().lowercase() !in covered }
            .forEach { rules += it.trim() }
        return inVisitOrder(buttons) to rules.joinToString("\n")
    }
}
