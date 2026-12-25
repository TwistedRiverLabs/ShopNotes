package com.example.shopnotes

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

/**
 * Map position of a typed address, or null if there's no match or no connection. Like lookUpAddress in Stamp.kt,
 * this is Android's own Geocoder, so the app itself still has no internet permission. Run it off the main thread.
 */
@Suppress("DEPRECATION") // The newer callback version is Android 13+ only; this app supports Android 11+.
fun findOnMap(c: Context, address: String): Pair<Double, Double>? = runCatching {
    if (!Geocoder.isPresent()) null
    else Geocoder(c, Locale.US).getFromLocationName(address, 1)?.firstOrNull()?.let { it.latitude to it.longitude }
}.getOrNull()

/** Opens Google Maps (or the browser) with driving directions start -> stops -> start. */
fun openInMaps(c: Context, start: Place, stops: List<Place>) {
    val uri = Uri.parse("https://www.google.com/maps/dir/").buildUpon()
        .appendQueryParameter("api", "1")
        .appendQueryParameter("origin", start.address)
        .appendQueryParameter("destination", start.address)
        .appendQueryParameter("waypoints", stops.joinToString("|") { it.address })
        .appendQueryParameter("travelmode", "driving")
        .build()
    try {
        c.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(c, "No maps app or browser found", Toast.LENGTH_LONG).show()
    }
}

/** The "Date:" and "Address:" lines the guidelines reader found, to fill in the visit dialog. */
private fun fromGuidelines(items: List<ShopItem>): Pair<String?, String?> {
    val details = items.filter { it.kind == "detail" }.map { it.text }
    val date = details.filter { it.startsWith("date", ignoreCase = true) || it.startsWith("detailed dates", ignoreCase = true) }
        .firstNotNullOfOrNull { Mileage.findDate(it) }
    val address = details.firstOrNull { it.startsWith("Address:") }?.removePrefix("Address:")?.trim()
    return date to address
}

/** Sets a shop's visit date and address. The address is looked up on the map when saved. */
@Composable
fun VisitDialog(shop: Shop, items: List<ShopItem>, db: Db, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val (gDate, gAddress) = remember(items) { fromGuidelines(items) }
    var date by remember { mutableStateOf(shop.visitDate ?: gDate ?: "") }
    var address by remember { mutableStateOf(shop.address ?: gAddress ?: "") }
    var saving by remember { mutableStateOf(false) }
    val dateOk = date.isBlank() || Mileage.isDate(date.trim())
    AlertDialog(
        onDismissRequest = { if (!saving) onDone() },
        title = { Text("Visit date & address") },
        text = {
            Column {
                Text("Shops with the same date are put on one route in Mileage.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    date, { date = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Date (yyyy-mm-dd)") }, singleLine = true, isError = !dateOk,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                Row {
                    TextButton(onClick = { date = LocalDate.now().toString() }) { Text("Today") }
                    TextButton(onClick = { date = LocalDate.now().plusDays(1).toString() }) { Text("Tomorrow") }
                }
                OutlinedTextField(
                    address, { address = it }, Modifier.fillMaxWidth(),
                    label = { Text("Street, city, state ZIP") }, minLines = 2
                )
                if (gAddress != null && address != gAddress)
                    TextButton(onClick = { address = gAddress }) { Text("Use the guidelines' address") }
                if (saving) Text("Finding it on the map…", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(enabled = dateOk && !saving, onClick = {
                saving = true
                val d = date.trim().ifEmpty { null }
                val a = address.trim().ifEmpty { null }
                scope.launch {
                    // Only look it up again if the address changed; keeps the old position otherwise.
                    val pos = when {
                        a == null -> null
                        a == shop.address && shop.lat != null && shop.lng != null -> shop.lat to shop.lng
                        else -> withContext(Dispatchers.IO) { findOnMap(ctx, a) }
                    }
                    db.setVisit(shop.id, d, a, pos?.first, pos?.second)
                    if (a != null && pos == null) Toast.makeText(ctx,
                        "Saved, but the address wasn't found on the map (no connection?). Miles can't be estimated for it.",
                        Toast.LENGTH_LONG).show()
                    onDone()
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDone) { Text("Cancel") } }
    )
}

/** One line under the shop's buttons: its visit date and address, if set. */
fun visitLine(shop: Shop): String? =
    listOfNotNull(shop.visitDate, shop.address).takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** How many days Mileage lists before "Show all". */
private const val RECENT_DAYS = 14

/**
 * Mileage: home address and the "outside local area" setting, each day's route, and the saved mileage log.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MileageScreen(db: Db, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hideKeyboard = rememberHideKeyboard()
    BackHandler { onBack() }
    var tick by remember { mutableIntStateOf(0) }

    // Settings
    var home by remember { mutableStateOf(Prefs.home(ctx)) }
    var homeText by remember { mutableStateOf(home?.address ?: "") }
    var outsideText by remember { mutableStateOf(Prefs.outsideMiles(ctx)?.let { Mileage.fmtMiles(it) } ?: "") }
    var savingHome by remember { mutableStateOf(false) }

    // The day being planned or looked at
    val dates = remember(tick) { db.mileageDates() }
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    var showAllDays by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(dates) { if (date == null || date !in dates) date = dates.firstOrNull() }
    val day = date
    val shops = remember(day, tick) { day?.let { db.shopsOn(it) }.orEmpty() }
    var overnight by remember(day) { mutableStateOf(false) }
    var lodgingText by remember(day) { mutableStateOf("") }
    var planned by remember(day) { mutableStateOf<List<Leg>?>(null) }
    val saved = remember(day, tick) { day?.let { db.legs(it) }.orEmpty() }

    // The whole log
    val log = remember(tick) { db.legs() }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    fun places() = shops.map { Place(it.name, it.address ?: "", it.lat, it.lng) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Mileage", style = MaterialTheme.typography.titleLarge)
        }

        // --- Settings ---
        Text("Home", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        OutlinedTextField(
            homeText, { homeText = it }, Modifier.fillMaxWidth(),
            label = { Text("Home address") }, singleLine = true,
            supportingText = {
                Text(when {
                    home == null -> "Not set. Routes start and end here."
                    !home!!.located -> "Saved, but not found on the map. Check it and save again."
                    else -> "Saved and found on the map."
                })
            }
        )
        OutlinedTextField(
            outsideText, { outsideText = it.filter { ch -> ch.isDigit() || ch == '.' } }, Modifier.fillMaxWidth(),
            label = { Text("Count home trips when a shop is over … miles away") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { hideKeyboard() }),
            supportingText = {
                Text("Leave blank to never count trips to and from home. The IRS doesn't set a number; it counts " +
                    "trips to temporary work locations outside the metropolitan area where you live and work. " +
                    "Check the right distance with a tax preparer.")
            }
        )
        Button(enabled = !savingHome, onClick = {
            hideKeyboard()
            savingHome = true
            val a = homeText.trim()
            Prefs.setOutsideMiles(ctx, outsideText.toDoubleOrNull())
            scope.launch {
                val pos = if (a.isEmpty()) null else withContext(Dispatchers.IO) { findOnMap(ctx, a) }
                Prefs.setHome(ctx, a, pos?.first, pos?.second)
                home = Prefs.home(ctx)
                savingHome = false
                planned = null
                Toast.makeText(ctx, if (a.isEmpty() || pos != null) "Saved" else "Saved, but not found on the map",
                    Toast.LENGTH_SHORT).show()
            }
        }) { Text(if (savingHome) "Saving…" else "Save settings") }

        HorizontalDivider(Modifier.padding(vertical = 12.dp))

        // --- One day's route ---
        Text("Plan a day", style = MaterialTheme.typography.titleSmall)
        if (dates.isEmpty()) {
            Text("No shops have a visit date yet. Open a shop and tap Visit date & address.",
                style = MaterialTheme.typography.bodySmall)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val shown = if (showAllDays) dates else dates.take(RECENT_DAYS)
                shown.forEach { d -> FilterChip(selected = d == day, onClick = { date = d }, label = { Text(d) }) }
            }
            if (dates.size > RECENT_DAYS) TextButton(onClick = { showAllDays = !showAllDays }) {
                Text(if (showAllDays) "Show recent days only" else "Show all ${dates.size} days")
            }
        }
        if (day != null) {
            if (shops.isEmpty()) Text("No shops in the app for this day, only its saved drives.",
                style = MaterialTheme.typography.bodySmall)
            shops.forEach { s ->
                Text("• ${s.name}" + when {
                    s.address == null -> "  (no address)"
                    s.lat == null -> "  (not found on the map)"
                    else -> ""
                }, style = MaterialTheme.typography.bodyMedium)
            }
            // A day whose shops are gone has nothing to plan, and "Replace" would wipe its saved drives.
            if (shops.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Away from home overnight", Modifier.weight(1f))
                    Switch(checked = overnight, onCheckedChange = { overnight = it; planned = null })
                }
                if (overnight) OutlinedTextField(
                    lodgingText, { lodgingText = it; planned = null }, Modifier.fillMaxWidth(),
                    label = { Text("Hotel or lodging address") }, singleLine = true,
                    supportingText = { Text("When you're traveling overnight, drives start and end here and all of them count.") }
                )
                Row(Modifier.padding(top = 4.dp)) {
                    Button(onClick = {
                        hideKeyboard()
                        scope.launch {
                            val start = if (overnight) {
                                val a = lodgingText.trim()
                                if (a.isEmpty()) { Toast.makeText(ctx, "Enter the lodging address", Toast.LENGTH_SHORT).show(); return@launch }
                                val pos = withContext(Dispatchers.IO) { findOnMap(ctx, a) }
                                Place("Lodging", a, pos?.first, pos?.second)
                            } else home ?: run {
                                Toast.makeText(ctx, "Save your home address first", Toast.LENGTH_SHORT).show(); return@launch
                            }
                            val order = Mileage.bestOrder(start, places())
                            planned = Mileage.legs(start, overnight, order, Prefs.outsideMiles(ctx))
                        }
                    }) { Text("Plan route") }
                    Spacer(Modifier.width(8.dp))
                    planned?.let { p ->
                        OutlinedButton(onClick = {
                            openInMaps(ctx, p.first().from, p.dropLast(1).map { it.to })
                        }) { Text("Open in Maps") }
                    }
                }
                planned?.let { p ->
                    Text("Planned route (best order)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    p.forEachIndexed { i, l -> LegRow(i + 1, l.from.name, l.to.name, l.estMiles, null, l.deductible, l.reason) }
                    val business = p.filter { it.deductible }.sumOf { it.estMiles ?: 0.0 }
                    Text("Business miles (estimate): ${Mileage.fmtMiles(business)}", style = MaterialTheme.typography.bodyMedium)
                    Text("Open in Maps shows the real route. It sends these addresses to Google; nothing else leaves the app.",
                        style = MaterialTheme.typography.labelSmall)
                    Button(onClick = { db.saveDay(day, p); planned = null; tick++ }, Modifier.padding(top = 4.dp)) {
                        Text(if (saved.isEmpty()) "Save to mileage log" else "Replace this day in the log")
                    }
                }
            }
            if (saved.isNotEmpty()) {
                Text("Saved in the log", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Text("Type the real miles (from Maps or your odometer) to replace an estimate.", style = MaterialTheme.typography.labelSmall)
                saved.forEach { l ->
                    LegRow(l.seq + 1, l.fromName, l.toName, l.estMiles, l, l.deductible, l.reason,
                        onMiles = { m -> db.setLegMiles(l.id, m); tick++ })
                }
                Text("Business miles: ${Mileage.fmtMiles(saved.filter { it.deductible }.sumOf { it.counted })}",
                    style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { confirmDelete = day }) { Text("Remove this day from the log") }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 12.dp))

        // --- The log ---
        Text("Mileage log", style = MaterialTheme.typography.titleSmall)
        Text("Kept separately from shops, so it stays after shops are deleted automatically.",
            style = MaterialTheme.typography.labelSmall)
        if (log.isEmpty()) Text("Nothing saved yet.", style = MaterialTheme.typography.bodySmall)
        Mileage.yearTotals(log).forEach { (year, miles) ->
            Text("$year: ${Mileage.fmtMiles(miles)} business miles", style = MaterialTheme.typography.bodyMedium)
        }
        if (log.isNotEmpty()) TextButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Mileage log").putExtra(Intent.EXTRA_TEXT, Mileage.logText(log))
            ctx.startActivity(Intent.createChooser(send, "Share mileage log"))
        }) { Text("Share log") }
    }

    confirmDelete?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Remove $d from the mileage log?") },
            text = { Text("The shops aren't touched. You can plan and save the day again as long as its shops are still in the app.") },
            confirmButton = { TextButton(onClick = { db.deleteDay(d); confirmDelete = null; tick++ }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}

/** One drive: "2. Shop A → Shop B  ≈ 3.1 mi", whether it counts and why, and (for saved drives) the real-miles box. */
@Composable
private fun LegRow(
    n: Int, from: String, to: String, est: Double?, saved: LogLeg?, deductible: Boolean, reason: String,
    onMiles: (Double?) -> Unit = {}
) {
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(10.dp)) {
            Text("$n. $from → $to" + (est?.let { "  ≈ ${Mileage.fmtMiles(it)} mi" } ?: "  (miles unknown)"))
            Text((if (deductible) "Counts · " else "Doesn't count · ") + reason, style = MaterialTheme.typography.labelSmall,
                color = if (deductible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (saved != null) {
                var text by remember(saved.id) { mutableStateOf(saved.miles?.let { Mileage.fmtMiles(it) } ?: "") }
                OutlinedTextField(
                    text, { t ->
                        text = t.filter { it.isDigit() || it == '.' }
                        if (text.isEmpty()) onMiles(null) else text.toDoubleOrNull()?.let(onMiles)
                    },
                    Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Real miles") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
        }
    }
}
