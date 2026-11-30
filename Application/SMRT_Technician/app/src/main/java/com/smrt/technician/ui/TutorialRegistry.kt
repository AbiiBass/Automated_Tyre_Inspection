package com.smrt.technician.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * The web tutorial looks elements up with document.querySelector(...) and measures them with
 * getBoundingClientRect(). The native equivalent: every element the tour can point at tags
 * itself here with a short id and reports its on-screen bounds.
 */
class TutorialRegistry {
    /** id -> bounds in the root coordinate space (same space the tutorial overlay draws in). */
    val rects = mutableStateMapOf<String, Rect>()

    /** Scrollable containers ("home", "wizard") so the tour can scroll a target to the centre. */
    val scrollers = HashMap<String, ScrollState>()

    /** True while the tour is running (so the wizard's own Back handler stays out of the way). */
    var active by mutableStateOf(false)
}

val LocalTutorialRegistry = compositionLocalOf { TutorialRegistry() }

/** Marks this element as something the tutorial can spotlight. */
@Composable
fun Modifier.tutorialTarget(id: String): Modifier {
    val registry = LocalTutorialRegistry.current
    DisposableEffect(id) { onDispose { registry.rects.remove(id) } }
    return this.onGloballyPositioned { registry.rects[id] = it.boundsInRoot() }
}
