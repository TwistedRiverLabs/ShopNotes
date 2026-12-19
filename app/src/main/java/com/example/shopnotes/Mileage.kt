package com.example.shopnotes

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Route and mileage logic for a shop day. Plain Kotlin with no Android parts, so it is easy to read and test.
 *
 * The app has no internet permission, so it can't ask a map service for driving miles. Instead it measures the
 * straight line between two addresses (from their map coordinates) and multiplies by ROAD_FACTOR, because roads
 * are rarely straight. That is an estimate: each leg also has a box for the real miles (from Google Maps or the
 * odometer), and the log uses the real miles whenever they're filled in.
 */

/** A stop on the route: home, lodging or a shop. lat/lng are null when the address couldn't be found on the map. */
data class Place(val name: String, val address: String, val lat: Double?, val lng: Double?) {
    val located get() = lat != null && lng != null
}

/** One drive in a planned day, before it's saved to the log. */
data class Leg(val from: Place, val to: Place, val estMiles: Double?, val deductible: Boolean, val reason: String)

/** One drive saved in the mileage log. miles: the real miles typed in, or null to use the estimate. */
data class LogLeg(
    val id: Long, val date: String, val seq: Int, val fromName: String, val toName: String,
    val fromAddress: String, val toAddress: String, val estMiles: Double?, val miles: Double?,
    val deductible: Boolean, val reason: String
) {
    /** The miles the log counts: real if entered, else the estimate (like COALESCE(miles, est_miles, 0)). */
    val counted get() = miles ?: estMiles ?: 0.0
}

object Mileage {
    /** Roads run about a quarter longer than the straight line in most towns. Only used for the estimate. */
    const val ROAD_FACTOR = 1.25
    private const val EARTH_MILES = 3958.8
    /** Above this many shops in a day, trying every order gets slow, so the order you entered is kept. */
    private const val MAX_TO_ORDER = 7

    const val SHOP_TO_SHOP = "Shop to shop"
    const val COMMUTE = "Commuting from home (not counted)"
    const val NO_LOCATION = "Commuting from home (not counted; shop not found on the map)"
    const val LODGING = "Away from home overnight (from lodging)"
    fun outside(miles: Double) = "Outside local area (over ${fmtMiles(miles)} mi from home)"

    /** Straight-line miles between two places (the haversine formula), or null if either isn't on the map. */
    fun straightMiles(a: Place, b: Place): Double? {
        val lat1 = a.lat ?: return null; val lng1 = a.lng ?: return null
        val lat2 = b.lat ?: return null; val lng2 = b.lng ?: return null
        val r = Math.PI / 180
        val dLat = (lat2 - lat1) * r
        val dLng = (lng2 - lng1) * r
        val h = sin(dLat / 2).pow(2) + cos(lat1 * r) * cos(lat2 * r) * sin(dLng / 2).pow(2)
        return 2 * EARTH_MILES * asin(sqrt(h))
    }

    fun estMiles(a: Place, b: Place): Double? = straightMiles(a, b)?.times(ROAD_FACTOR)

    /**
     * The shortest loop start -> every shop -> start. With a handful of shops it simply tries every order
     * (7 shops = 5,040 orders, still instant), which always finds the best one. Shops not on the map can't be
     * measured, so they go last in the order you entered them.
     */
    fun bestOrder(start: Place, shops: List<Place>): List<Place> {
        val (onMap, offMap) = shops.partition { it.located }
        if (onMap.size < 2 || onMap.size > MAX_TO_ORDER || !start.located) return onMap + offMap
        var best = onMap
        var bestMiles = Double.MAX_VALUE
        permutations(onMap) { order ->
            val miles = loopMiles(start, order)
            if (miles < bestMiles) { bestMiles = miles; best = order.toList() }
        }
        return best + offMap
    }

    private fun loopMiles(start: Place, order: List<Place>): Double {
        var total = straightMiles(start, order.first())!! + straightMiles(order.last(), start)!!
        for (i in 0 until order.size - 1) total += straightMiles(order[i], order[i + 1])!!
        return total
    }

    /** Calls visit with every ordering of items (Heap's algorithm would also do; this is the plain recursive one). */
    private fun <T> permutations(items: List<T>, visit: (List<T>) -> Unit) {
        fun go(chosen: MutableList<T>, left: MutableList<T>) {
            if (left.isEmpty()) { visit(chosen); return }
            for (i in left.indices) {
                val x = left.removeAt(i)
                chosen += x
                go(chosen, left)
                chosen.removeAt(chosen.size - 1)
                left.add(i, x)
            }
        }
        go(mutableListOf(), items.toMutableList())
    }

    /**
     * The day's drives in order, each marked as business mileage or not:
     *  - shop to shop: always counted;
     *  - from lodging (away overnight): counted both ways;
     *  - from home: not counted (commuting), unless outsideMiles is set and the shop is farther than that from home
     *    in a straight line. outsideMiles is the user's own setting; the IRS doesn't set a number.
     */
    fun legs(start: Place, fromLodging: Boolean, ordered: List<Place>, outsideMiles: Double?): List<Leg> {
        if (ordered.isEmpty()) return emptyList()
        fun homeLeg(from: Place, to: Place, shop: Place): Leg {
            val est = estMiles(from, to)
            if (fromLodging) return Leg(from, to, est, true, LODGING)
            val away = straightMiles(start, shop)
            return when {
                away == null -> Leg(from, to, est, false, NO_LOCATION)
                outsideMiles != null && away > outsideMiles -> Leg(from, to, est, true, outside(outsideMiles))
                else -> Leg(from, to, est, false, COMMUTE)
            }
        }
        val out = mutableListOf(homeLeg(start, ordered.first(), ordered.first()))
        for (i in 0 until ordered.size - 1) {
            out += Leg(ordered[i], ordered[i + 1], estMiles(ordered[i], ordered[i + 1]), true, SHOP_TO_SHOP)
        }
        out += homeLeg(ordered.last(), start, ordered.last())
        return out
    }

    /** Business miles per year from the log, newest year first (like SUM ... WHERE deductible GROUP BY year). */
    fun yearTotals(log: List<LogLeg>): List<Pair<String, Double>> =
        log.filter { it.deductible }.groupBy { it.date.take(4) }
            .map { (year, legs) -> year to legs.sumOf { it.counted } }
            .sortedByDescending { it.first }

    /** The log as text for sharing with a tax preparer, oldest day first. */
    fun logText(log: List<LogLeg>): String = buildString {
        appendLine("Mileage log (ShopNotes)")
        appendLine("Date, From, To, Miles, Business, Reason")
        log.sortedWith(compareBy({ it.date }, { it.seq })).forEach { l ->
            val miles = l.miles?.let { fmtMiles(it) } ?: l.estMiles?.let { "${fmtMiles(it)} (est.)" } ?: "?"
            appendLine("${l.date}, ${l.fromName}, ${l.toName}, $miles, ${if (l.deductible) "Yes" else "No"}, ${l.reason}")
        }
        yearTotals(log).forEach { (year, miles) -> appendLine("Business miles $year: ${fmtMiles(miles)}") }
        append("Estimates are straight-line miles x $ROAD_FACTOR; replace them with real miles where you can.")
    }

    fun fmtMiles(m: Double): String = String.format(Locale.US, "%.1f", m)

    private val DATE_FORMATS = listOf("M/d/yyyy", "M/d/yy", "yyyy-M-d", "MMM d, yyyy", "MMMM d, yyyy", "MMM d yyyy", "MMMM d yyyy")
        .map { DateTimeFormatter.ofPattern(it, Locale.US) }
    private val DATE_IN_TEXT = Regex(
        """\d{4}-\d{1,2}-\d{1,2}|\d{1,2}/\d{1,2}/\d{2,4}|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\.? \d{1,2},? \d{4}""",
        RegexOption.IGNORE_CASE
    )

    /** The first date in a line of text, as yyyy-MM-dd (e.g. "Date: 12/20/2026" -> "2026-12-20"), or null. */
    fun findDate(text: String): String? {
        val m = DATE_IN_TEXT.find(text)?.value ?: return null
        val clean = m.replace(".", "").replace(Regex("\\bSept\\b", RegexOption.IGNORE_CASE), "Sep")
            .split(" ").joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
        return DATE_FORMATS.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(clean, f) }.getOrNull() }?.toString()
    }

    /** Checks a typed date is a real yyyy-MM-dd date. */
    fun isDate(s: String): Boolean = runCatching { LocalDate.parse(s) }.isSuccess
}
