package com.example.shopnotes

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/** Returns a function that puts the keyboard away (and takes the cursor out of the text box). */
@Composable
fun rememberHideKeyboard(): () -> Unit {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    return { focus.clearFocus(); keyboard?.hide() }
}

/*
 * Quick buttons in the order things happen during a visit. Each pattern is a step; a button matching none
 * stays right after the button before it. Lists with "Area: step" buttons (straight from a guidelines page,
 * already in its order) are left alone.
 */
private val VISIT_ORDER = listOf(
    "^(entered|arrived|arrival|walked in)$",
    "^greet(ed|ing)$",
    "^(sat|seated)\\b|^sat at bar$|^check-in",
    "^server greeted$",
    "^(server|bartender)$",
    "^id checked$",
    "^order(ed)? (a )?drinks?$|^drinks? ordered$",
    "^drinks? (arrived|served|delivered)$",
    "^order(ed)? app|^appetizers? ordered$",
    "^appetizers? (arrived|served)$",
    "^order(ed)? (food|entr)|^(food|entr\\S*) ordered$",
    "^(food|entr\\S*) (arrived|served)$",
    "^table visit$|^checked on$|^check-?backs?$",
    "^order(ed)? dessert|^dessert ordered$",
    "^dessert (arrived|served)$",
    "^restroom",
    "^requested check$|^check requested$",
    "^check (received|provided)$",
    "^(paid|payment|check settled)",
    "^(left|departure|departed)$",
).map { Regex(it, RegexOption.IGNORE_CASE) }

fun inVisitOrder(buttons: List<String>): List<String> {
    if (buttons.any { ": " in it }) return buttons
    var last = -1.0
    // Like ORDER BY step, with unknown buttons given their neighbour's step (plus a little) so they keep their place.
    return buttons.mapIndexed { i, b ->
        val step = VISIT_ORDER.indexOfFirst { it.containsMatchIn(b.trim()) }
        last = if (step >= 0) step.toDouble() else last + 0.001
        Triple(b, last, i)
    }.sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
}
