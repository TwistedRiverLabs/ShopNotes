package com.example.shopnotes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/* The extra steps some quick buttons open in the pop-up: Food Arrived (what came out) and Server/Bartender (who). */

/**
 * Pick one or more items that just arrived, and optionally type one that isn't a button.
 * Saves e.g. "Food Arrived: Main, Salad, Soup", or just "Food Arrived" if nothing is picked.
 * Anything typed before tapping Food Arrived starts out in the "Other item" box.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoodPicker(label: String, items: List<String>, initialOther: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var picked by remember { mutableStateOf(listOf<String>()) }
    var other by remember { mutableStateOf(initialOther) }
    Column(Modifier.padding(12.dp)) {
        Text("$label · what came out?", style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { f ->
                FilterChip(
                    selected = f in picked,
                    onClick = { picked = if (f in picked) picked - f else picked + f },
                    label = { Text(f) }
                )
            }
        }
        val hideKeyboard = rememberHideKeyboard()
        OutlinedTextField(
            other, { other = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Other item (optional)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { hideKeyboard() })
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.weight(1f))
            Button(onClick = {
                // Buttons in menu order (whatever order they were tapped in), then the typed item.
                val chosen = items.filter { it in picked } + listOf(other.trim()).filter { it.isNotEmpty() }
                onSave(if (chosen.isEmpty()) label else "$label: ${chosen.joinToString(", ")}")
            }) { Text("Save") }
        }
    }
}

private val NAME_SOURCES = listOf("name tag", "introduced", "on check", "overheard")

// Descriptor choices. Within a single-choice group, picking one clears the others.
private class DescGroup(val options: List<String>, val single: Boolean)
private val DESCRIPTORS = listOf(
    DescGroup(listOf("Male", "Female"), single = true),
    DescGroup(listOf("Teens", "20s", "30s", "40s", "50s+"), single = true),
    DescGroup(listOf("Under 5'4\"", "5'4\"-5'8\"", "5'8\"-6'0\"", "Over 6'0\""), single = true),
    DescGroup(listOf("Blonde", "Brown hair", "Black hair", "Red hair", "Gray hair"), single = true),
    DescGroup(listOf("Short hair", "Long hair", "Bald"), single = true),
    DescGroup(listOf("Glasses", "Beard", "Tattoos", "Piercings"), single = false),
)

/**
 * Three steps: name (and how you learned it), then descriptors, then anything else. Saves e.g.
 * "Server: Sarah (name tag) · Female, 30s, 5'4"-5'8", Blonde, Long hair, Glasses · rose tattoo on left wrist".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StaffSteps(role: String, initialName: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(initialName) }
    var source by remember { mutableStateOf<String?>(null) } // how the name was learned
    var picked by remember { mutableStateOf(listOf<String>()) }
    var extra by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val hideKeyboard = rememberHideKeyboard()
    LaunchedEffect(step) { if (step != 1) runCatching { focus.requestFocus() } else hideKeyboard() }

    fun finish() {
        // Keep the descriptors in the order they are shown, whatever order they were tapped in.
        val order = DESCRIPTORS.flatMap { it.options }
        val desc = picked.sortedBy { order.indexOf(it) }.joinToString(", ")
        val who = name.trim().let { n -> if (n.isNotEmpty() && source != null) "$n ($source)" else n }
        val body = listOf(who, desc, extra.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
        onSave(if (body.isEmpty()) role else "$role: $body")
    }

    Column(Modifier.padding(12.dp)) {
        Text("$role · step ${step + 1} of 3", style = MaterialTheme.typography.titleSmall)
        when (step) {
            0 -> Column {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
                    label = { Text("Name") }, singleLine = true,
                    // Enter goes to the descriptors (no typing there, so the keyboard goes away).
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { hideKeyboard(); step = 1 })
                )
                // Many companies want to know how you learned the name.
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NAME_SOURCES.forEach { o ->
                        FilterChip(selected = source == o, onClick = { source = if (source == o) null else o }, label = { Text(o) })
                    }
                }
            }
            1 -> DESCRIPTORS.forEachIndexed { i, g ->
                // A thin line between groups (gender, age, hair colour, hair length, other).
                if (i > 0) HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 0.5.dp)
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    g.options.forEach { o ->
                        FilterChip(
                            selected = o in picked,
                            onClick = {
                                picked = when {
                                    o in picked -> picked - o
                                    g.single -> picked.filterNot { it in g.options } + o
                                    else -> picked + o
                                }
                            },
                            label = { Text(o) }
                        )
                    }
                }
            }
            else -> OutlinedTextField(
                extra, { extra = it }, Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
                label = { Text("Anything else (tattoo details, uniform, accent…)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() })
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { if (step == 0) onCancel() else step-- }) { Text(if (step == 0) "Cancel" else "Back") }
            Spacer(Modifier.weight(1f))
            if (step < 2) {
                TextButton(onClick = { finish() }) { Text("Save now") }
                Button(onClick = { step++ }) { Text("Next") }
            } else Button(onClick = { finish() }) { Text("Save") }
        }
    }
}
