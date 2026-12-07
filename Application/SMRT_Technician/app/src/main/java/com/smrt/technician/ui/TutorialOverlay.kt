package com.smrt.technician.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smrt.technician.MainViewModel
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Placement { TOP, BOTTOM, LEFT, RIGHT }
private enum class Demo { NONE, PLATE, ODOMETER, DEVICE }
private enum class Mode { HIDDEN, COACH, MODAL }

/** One tour step - same fields as the objects in window.TUTORIAL_STEPS on the web page. */
private class TutStep(
    val title: String,
    val text: String,                       // <b>..</b> = <strong>
    val icon: ImageVector? = null,          // used by the centred fallback modal
    val target: String? = null,             // id registered with tutorialTarget()
    val scroller: String? = null,           // "home" | "wizard": scroll the target to the centre
    val placement: Placement = Placement.BOTTOM,
    val demo: Demo = Demo.NONE,
    val enter: (MainViewModel) -> Unit = {},
    val exit: (MainViewModel) -> Unit = {},
)

private val STEPS = listOf(
    TutStep(
        icon = Icons.Filled.PhoneAndroid,
        title = "Welcome, Technician!",
        text = "This app records each vehicle's tyre tread depth, odometer reading, and license plate photo " +
            "during your inspection. Let's walk through how it works, step by step, pointing out exactly what to tap.",
    ),
    TutStep(
        title = "Your Inspection List",
        text = "This is your home screen. It lists inspections <b>you personally logged today</b> \u2014 other " +
            "technicians' entries and older ones aren't shown here, but they're always safe on the SMRT Staff dashboard.",
        target = "vehicle-list", scroller = "home", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(0) },
    ),
    TutStep(
        title = "Choose Your Device",
        text = "Pick the ESP32 gauge you're using from this drop-down \u2014 <b>Device 1, 2 or 3</b> (it's printed on " +
            "your gauge). You only do this <b>once</b>: it stays selected for every vehicle you add, and the app " +
            "remembers it next time you log in on this phone. The panel turns green once you're linked. No gauge today? " +
            "Leave it empty and type the readings instead.",
        target = "device-panel", scroller = "home", placement = Placement.BOTTOM, demo = Demo.DEVICE,
        enter = { it.tutorialShow(0) },
    ),
    TutStep(
        title = "Add a New Vehicle",
        text = "Tap this red button to start a new inspection.",
        target = "fab", placement = Placement.TOP,
        enter = { it.tutorialShow(0) },
    ),
    TutStep(
        title = "Choose the Vehicle Type",
        text = "Pick <b>Car</b>, <b>Bus</b>, or <b>Double Decker Bus</b>. Each type has a different number of tyres, " +
            "and the form adjusts automatically.",
        target = "type-grid", scroller = "wizard", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(1) },
    ),
    TutStep(
        title = "Photograph the License Plate",
        text = "Tap this button, then line up the plate inside the gold rectangle and tap the shutter. Only the area " +
            "inside the rectangle is saved \u2014 like this:",
        target = "plate-btn", scroller = "wizard", placement = Placement.BOTTOM, demo = Demo.PLATE,
        enter = { it.tutorialShow(2) },
    ),
    TutStep(
        title = "Photograph the Odometer",
        text = "Tap here to take a picture of the odometer display. The camera frame is fixed at a 4:3 ratio for consistency.",
        target = "odometer-btn", scroller = "wizard", placement = Placement.BOTTOM, demo = Demo.ODOMETER,
        enter = { it.tutorialShow(2) },
    ),
    TutStep(
        title = "Bus Route Type",
        text = "For buses and double decker buses only, choose whether this trip is a <b>Feeder</b> or <b>Trunk</b> " +
            "route. Feeder is selected by default. Cars skip this question entirely.",
        target = "route-section", scroller = "wizard", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(2); it.tutorialRouteType("feeder") },
    ),
    TutStep(
        title = "Enter Tyre Tread Depths",
        text = "Tap into any tyre's box \u2014 or tap a tyre on the diagram to jump to its box \u2014 and watch the matching tyre light up gold, like it's doing " +
            "now. That's how you always know which tyre you're measuring. You can <b>type</b> the depth in millimetres " +
            "(up to 2 decimal places) or <b>measure it with the ESP32 gauge</b> \u2014 the next two steps show both.",
        target = "tyre-diagram", scroller = "wizard", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(2); it.tutorialDotCycle(true) },
        exit = { it.tutorialDotCycle(false) },
    ),
    TutStep(
        title = "Measure with the ESP32 Gauge",
        text = "Instead of typing, just <b>tap the tyre's box</b> and measure with the ESP32 gauge. The box shows " +
            "<b>\u201CListening\u2026\u201D</b> with a pulsing dot; when the gauge sends its readings, the box " +
            "fills in by itself with the <b>average</b> and turns green \u2014 like the first box is doing now. Only the " +
            "average is shown here, but every reading is saved for the staff team. (It listens to the device you " +
            "chose on the home screen.) <b>The box keeps listening while you stay in it</b>: measure again and the new " +
            "reading <b>replaces</b> the old one. Tap away (or tap another tyre) when you're happy with the value.",
        target = "tyre-first-box", scroller = "wizard", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(2); it.tutorialEspDemo(true) },
        exit = { it.tutorialEspDemo(false) },
    ),
    TutStep(
        title = "Typing Still Works",
        text = "No gauge, or it isn't connecting? Just type the depth yourself. The moment you type in a box, it stops " +
            "listening and the entry is saved as a <b>manual</b> value (one number, no 5-reading spread). Editing an " +
            "ESP32 value by hand does the same \u2014 it becomes a manual entry. Each tyre is independent, so you can mix " +
            "both methods on the same vehicle.",
        target = "tyre-inputs", scroller = "wizard", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(2) },
    ),
    TutStep(
        title = "Complete the Inspection",
        text = "Tap <b>Complete</b> once everything is filled in. The last-edited date and time is stamped " +
            "automatically \u2014 you never need to enter it yourself.",
        target = "complete-btn", placement = Placement.TOP,
        enter = { it.tutorialShow(2) },
    ),
    TutStep(
        title = "Edit or Delete Later",
        text = "Tap the three dots on any card to edit its details or delete the entry if a mistake was made \u2014 " +
            "the menu pops up right there, like this:",
        target = "card-menu", scroller = "home", placement = Placement.BOTTOM,
        enter = { it.tutorialShow(0) },
    ),
    TutStep(
        icon = Icons.Filled.ThumbUp,
        title = "You're All Set!",
        text = "That's everything you need to know. Tap <b>Finish</b> or <b>Close Tutorial</b> any time to get back to work.",
        enter = { it.tutorialShow(0) },
    ),
)

private fun styled(html: String) = buildAnnotatedString {
    var rest = html
    while (true) {
        val a = rest.indexOf("<b>")
        if (a < 0) { append(rest); break }
        append(rest.substring(0, a))
        val b = rest.indexOf("</b>", a)
        if (b < 0) { append(rest.substring(a + 3)); break }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = InkSoft)) { append(rest.substring(a + 3, b)) }
        rest = rest.substring(b + 4)
    }
}

private val DimCoach = Color(0x9E14100D)   // rgba(20,16,13,0.62)
private val DimModal = Color(0xA614100D)   // rgba(20,16,13,0.65)

@Composable
fun TutorialOverlay(vm: MainViewModel) {
    val registry = LocalTutorialRegistry.current
    val density = LocalDensity.current
    fun px0(v: Float) = with(density) { v.dp.toPx() }

    var index by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf(Mode.HIDDEN) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var cmSize by remember { mutableStateOf(IntSize.Zero) }
    var shown by remember { mutableStateOf<Rect?>(null) }       // last known target bounds
    var hasShownBefore by remember { mutableStateOf(false) }
    val step = STEPS[index]
    val last = STEPS.lastIndex

    // The "card-menu" step spotlights the first card's three-dots button AND the pop-up menu under it.
    val menuW = px0(140f)
    val menuH = px0(100f)
    fun popover(): Rect? {
        val b = registry.rects["card-menu-btn"] ?: return null
        return Rect(b.right - menuW, b.bottom + px0(6f), b.right, b.bottom + px0(6f) + menuH)
    }
    fun resolve(id: String?): Rect? {
        if (id == null) return null
        if (id == "card-menu") {
            val b = registry.rects["card-menu-btn"] ?: return null
            val p = popover() ?: return null
            return Rect(p.left, b.top, b.right, p.bottom)
        }
        return registry.rects[id]
    }

    // Very tall targets are spotlit only in part, so the pop-up always has room beside them.
    fun capRect(r: Rect, placement: Placement): Rect {
        val vh = rootSize.height.toFloat()
        if (vh <= 0f) return r
        val top = max(r.top, 0f)
        val bottom = min(r.bottom, vh)
        if (bottom <= top) return r
        val maxH = vh * 0.38f
        return if (bottom - top > maxH) {
            if (placement == Placement.TOP) Rect(r.left, bottom - maxH, r.right, bottom)
            else Rect(r.left, top, r.right, top + maxH)
        } else Rect(r.left, top, r.right, bottom)
    }

    fun close() {
        STEPS.getOrNull(index)?.exit?.invoke(vm)
        vm.endTutorial()
    }

    fun go(to: Int) {
        STEPS[index].exit(vm)
        index = to
    }

    // Same sequence as renderTutorialStep(): run enter(), let the UI settle, then spotlight or fall back.
    LaunchedEffect(index) {
        step.enter(vm)
        delay(220)
        var rect = resolve(step.target)
        if (step.target != null && rect == null) {
            repeat(8) {
                if (rect == null) { delay(100); rect = resolve(step.target) }
            }
        }
        val r = rect
        if (r == null) {
            mode = Mode.MODAL
            return@LaunchedEffect
        }
        mode = Mode.COACH
        // Scroll so the target sits at the edge opposite to the pop-up, leaving room for the message.
        val sc = step.scroller?.let { registry.scrollers[it] }
        val vp = step.scroller?.let { registry.rects["$it-viewport"] }
        if (sc != null && vp != null) {
            val margin = px0(12f)
            val delta = if (step.placement == Placement.TOP) r.bottom - (vp.bottom - margin)
            else r.top - (vp.top + margin)
            if (kotlin.math.abs(delta) > 2f) runCatching { sc.animateScrollBy(delta) }
        }
        delay(260)
        resolve(step.target)?.let { shown = it }
    }
    // Keep the spotlight glued to the element while it moves (scrolling, keyboard, layout changes).
    val live = resolve(step.target)
    LaunchedEffect(live, mode) {
        if (mode == Mode.COACH && live != null) shown = live
    }
    LaunchedEffect(shown) { if (shown != null) hasShownBefore = true }

    BackHandler(onBack = ::close)

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it }
            .pointerInput(Unit) { detectTapGestures { } },        // click catcher
    ) {
        when (mode) {
            Mode.HIDDEN -> Box(Modifier.fillMaxSize().background(DimCoach))
            Mode.MODAL -> {
                Box(Modifier.fillMaxSize().background(DimModal))
                FallbackModal(
                    index = index, count = STEPS.size, step = step,
                    onBack = { if (index > 0) go(index - 1) },
                    onNext = { if (index < last) go(index + 1) else close() },
                    onClose = ::close,
                )
            }
            Mode.COACH -> {
                val target = shown
                if (target != null) {
                    val pad = px0(8f)
                    val spot = capRect(target, step.placement)
                    val animRect by animateRectAsState(
                        targetValue = spot,
                        animationSpec = if (hasShownBefore) tween(250, easing = FastOutSlowInEasing) else snap(),
                        label = "spotlight",
                    )
                    Spotlight(animRect, pad)

                    if (step.target == "card-menu") {
                        popover()?.let { FakeCardMenu(it) }
                    }

                    CoachmarkHost(
                        step = step, index = index, count = STEPS.size,
                        spot = spot, rootSize = rootSize, pad = pad,
                        cmSize = cmSize, onCmSize = { cmSize = it },
                        onBack = { if (index > 0) go(index - 1) },
                        onNext = { if (index < last) go(index + 1) else close() },
                        onClose = ::close,
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(DimCoach))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------- spotlight

@Composable
private fun Spotlight(rect: Rect, pad: Float) {
    val t = rememberInfiniteTransition(label = "pulse")
    val ring by t.animateFloat(
        initialValue = 4f, targetValue = 7f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring",
    )
    Canvas(Modifier.fillMaxSize()) {
        val hole = Rect(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad)
        val radius = CornerRadius(14.dp.toPx())
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(androidx.compose.ui.geometry.RoundRect(hole, radius))
        }
        drawPath(path, DimCoach)
        val w = ring.dp.toPx()
        drawRoundRect(
            Gold,
            topLeft = Offset(hole.left - w / 2, hole.top - w / 2),
            size = Size(hole.width + w, hole.height + w),
            cornerRadius = CornerRadius(14.dp.toPx() + w / 2),
            style = Stroke(w),
        )
    }
}

/** The pop-up menu of the first card, drawn where the real one would appear. */
@Composable
private fun FakeCardMenu(rect: Rect) {
    val d = LocalDensity.current
    Column(
        Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .width(with(d) { rect.width.toDp() })
            .shadow(12.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White),
    ) {
        Row(
            Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Edit, null, tint = InkSoft, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text("Edit", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkSoft)
        }
        Row(
            Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Delete, null, tint = Red, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text("Delete", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Red)
        }
    }
}

// ------------------------------------------------------------------------- coachmark

@Composable
private fun CoachmarkHost(
    step: TutStep,
    index: Int,
    count: Int,
    spot: Rect,
    rootSize: IntSize,
    pad: Float,
    cmSize: IntSize,
    onCmSize: (IntSize) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val d = LocalDensity.current
    fun px(v: Float) = with(d) { v.dp.toPx() }

    val vw = rootSize.width.toFloat()
    val vh = rootSize.height.toFloat()
    val cmW = min(px(320f), vw - px(24f))
    val gap = px(14f)
    val margin = px(12f)

    // Free space above / below the spotlight (the pop-up must never sit on top of it).
    val spaceBelow = vh - spot.bottom - pad - gap - margin
    val spaceAbove = spot.top - pad - gap - margin

    var placement = step.placement
    if (placement == Placement.LEFT && spot.left - cmW - pad - gap < margin) {
        placement = if (spaceBelow >= spaceAbove) Placement.BOTTOM else Placement.TOP
    }
    if (placement == Placement.RIGHT && spot.right + pad + gap + cmW > vw - margin) {
        placement = if (spaceBelow >= spaceAbove) Placement.BOTTOM else Placement.TOP
    }
    if (placement == Placement.BOTTOM || placement == Placement.TOP) {
        val pref = if (placement == Placement.BOTTOM) spaceBelow else spaceAbove
        val other = if (placement == Placement.BOTTOM) spaceAbove else spaceBelow
        if (pref < px(330f) && other > pref) {
            placement = if (placement == Placement.BOTTOM) Placement.TOP else Placement.BOTTOM
        }
    }
    val room = when (placement) {
        Placement.BOTTOM -> spaceBelow
        Placement.TOP -> spaceAbove
        else -> vh - 2 * margin
    }
    // The card never grows past the free space; long text scrolls inside it instead.
    val maxH = room.coerceIn(px(230f), vh * 0.85f)
    val cmH = min(cmSize.height.toFloat(), maxH)

    var left = when (placement) {
        Placement.BOTTOM, Placement.TOP -> spot.center.x - cmW / 2
        Placement.LEFT -> spot.left - cmW - pad - gap
        Placement.RIGHT -> spot.right + pad + gap
    }
    left = max(margin, min(left, vw - cmW - margin))
    var top = when (placement) {
        Placement.BOTTOM -> spot.bottom + pad + gap
        Placement.TOP -> spot.top - pad - gap - cmH
        Placement.LEFT, Placement.RIGHT -> spot.center.y - cmH / 2
    }
    top = max(margin, min(top, vh - cmH - margin))

    val offset by animateIntOffsetAsState(
        IntOffset(left.roundToInt(), top.roundToInt()),
        animationSpec = tween(250, easing = FastOutSlowInEasing),
        label = "coachmark",
    )
    val arrowX = max(px(20f), min(spot.center.x - left, cmW - px(20f)))
    val textScroll = remember(index) { ScrollState(0) }

    Box(
        Modifier
            .offset { offset }
            .width(with(d) { cmW.toDp() })
            .onSizeChanged(onCmSize)
            .alpha(if (cmSize.height == 0) 0f else 1f),
    ) {
        // Pointer: drawn BEFORE the card so only its outer corner shows, with a thin dark outline so it
        // stays visible even when it points at something white.
        val arrowMod = when (placement) {
            Placement.BOTTOM -> Modifier.offset { IntOffset((arrowX - px(8f)).roundToInt(), -px(8f).roundToInt()) }
            Placement.TOP -> Modifier.offset { IntOffset((arrowX - px(8f)).roundToInt(), (cmH - px(8f)).roundToInt()) }
            Placement.LEFT -> Modifier.offset { IntOffset((cmW - px(8f)).roundToInt(), (cmH / 2 - px(8f)).roundToInt()) }
            Placement.RIGHT -> Modifier.offset { IntOffset(-px(8f).roundToInt(), (cmH / 2 - px(8f)).roundToInt()) }
        }
        Box(
            arrowMod.size(16.dp).rotate(45f)
                .background(Paper)
                .border(1.dp, Color(0xB3000000)),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = with(d) { maxH.toDp() })
                .shadow(14.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Paper)
                .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "STEP ${index + 1} OF $count", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                    color = Red, letterSpacing = 0.6.sp, modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(26.dp).clip(CircleShape).background(Color(0xFFF1EDE4)).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Close tutorial", tint = GreyText, modifier = Modifier.size(13.dp)) }
            }
            Spacer(Modifier.height(6.dp))
            Text(step.title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = InkSoft)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(textScroll)) {
                Text(styled(step.text), fontSize = 13.5.sp, color = GreyText, lineHeight = 21.sp)
                if (step.demo != Demo.NONE) {
                    Spacer(Modifier.height(12.dp))
                    DemoView(step.demo)
                }
            }
            Spacer(Modifier.height(14.dp))
            Dots(index, count, small = true)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CmButton(
                    outline = true, modifier = Modifier.weight(1f).alpha(if (index == 0) 0f else 1f),
                    enabled = index > 0, onClick = onBack,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = InkSoft, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Back", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = InkSoft)
                }
                CmButton(outline = false, modifier = Modifier.weight(1f), onClick = onNext) {
                    if (index == count - 1) {
                        Icon(Icons.Filled.Check, null, tint = Paper, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Finish", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Paper)
                    } else {
                        Text("Next", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Paper)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Paper, modifier = Modifier.size(14.dp))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp).clickable(onClick = onClose),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Cancel, null, tint = GreyText, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    "Close Tutorial", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = GreyText,
                    textDecoration = TextDecoration.Underline,
                )
            }
        }
    }
}

@Composable
private fun CmButton(
    outline: Boolean,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .clip(shape)
            .background(if (outline) Color.Transparent else Red)
            .then(if (outline) Modifier.border(2.dp, Hairline, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Dots(index: Int, count: Int, small: Boolean) {
    val h = if (small) 6.dp else 8.dp
    val activeW = if (small) 16.dp else 22.dp
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (small) 5.dp else 6.dp, Alignment.CenterHorizontally),
    ) {
        repeat(count) { i ->
            Box(
                Modifier
                    .height(h).width(if (i == index) activeW else h)
                    .clip(if (i == index) RoundedCornerShape(4.dp) else CircleShape)
                    .background(if (i == index) Red else Hairline),
            )
        }
    }
}

// ------------------------------------------------------------------------- fallback modal

@Composable
private fun FallbackModal(
    index: Int,
    count: Int,
    step: TutStep,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .shadow(24.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(Paper),
        ) {
            Row(
                Modifier.fillMaxWidth().background(Ink).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.School, null, tint = Gold, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Tutorial", color = Paper, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color(0x22FFFFFF)).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Close tutorial", tint = Paper, modifier = Modifier.size(16.dp)) }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 30.dp, end = 30.dp, top = 34.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(GoldLight),
                    contentAlignment = Alignment.Center,
                ) { Icon(step.icon ?: Icons.Filled.Info, null, tint = GoldDeep, modifier = Modifier.size(32.dp)) }
                Spacer(Modifier.height(18.dp))
                Text(
                    "STEP ${index + 1} OF $count", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = Red, letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(step.title, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = InkSoft, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text(styled(step.text), fontSize = 15.sp, color = GreyText, lineHeight = 25.sp, textAlign = TextAlign.Center)
                if (step.demo != Demo.NONE) {
                    Spacer(Modifier.height(12.dp))
                    DemoView(step.demo)
                }
            }
            Spacer(Modifier.height(18.dp))
            Dots(index, count, small = false)
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 26.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.weight(1f).height(50.dp).alpha(if (index == 0) 0f else 1f)
                            .clip(shape).border(2.dp, Ink, shape)
                            .clickable(enabled = index > 0, onClick = onBack),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Ink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Back", fontWeight = FontWeight.Bold, color = Ink)
                    }
                    Row(
                        Modifier.weight(1f).height(50.dp).clip(shape).background(Red).clickable(onClick = onNext),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (index == count - 1) {
                            Icon(Icons.Filled.Check, null, tint = Paper, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Finish", fontWeight = FontWeight.Bold, color = Paper)
                        } else {
                            Text("Next", fontWeight = FontWeight.Bold, color = Paper)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Paper, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onClose).padding(4.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Cancel, null, tint = GreyText, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Close Tutorial", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = GreyText,
                        textDecoration = TextDecoration.Underline,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------------- demo illustration

@Composable
private fun DemoView(demo: Demo) {
    when (demo) {
        Demo.PLATE -> DemoCameraFrame(false)
        Demo.ODOMETER -> DemoCameraFrame(true)
        Demo.DEVICE -> DemoDeviceToApp()
        Demo.NONE -> {}
    }
}

/** The little camera animation shown inside the plate/odometer steps (.demo-camera-frame). */
@Composable
private fun DemoCameraFrame(odometer: Boolean) {
    val t = rememberInfiniteTransition(label = "demo")
    val p by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart),
        label = "p",
    )
    // demo-plate-slide: -60% -> 22% (38%), hold until 60%, back to -60%
    val startPct = if (odometer) -50f else -60f
    val leftPct = when {
        p < 0.38f -> startPct + (22f - startPct) * (p / 0.38f)
        p < 0.60f -> 22f
        else -> 22f + (startPct - 22f) * ((p - 0.60f) / 0.40f)
    }
    // demo-flash: 0 until 42%, up to .85 at 50%, back to 0 at 62%
    val flash = when {
        p < 0.42f -> 0f
        p < 0.50f -> 0.85f * ((p - 0.42f) / 0.08f)
        p < 0.62f -> 0.85f * (1f - (p - 0.50f) / 0.12f)
        else -> 0f
    }
    val shape = RoundedCornerShape(10.dp)
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxWidth().height(110.dp).clip(shape).background(Ink),
    ) {
        val w = maxWidth
        val h = maxHeight
        // gold guide rectangle
        Box(
            Modifier.align(Alignment.Center).width(w * 0.68f).height(h * 0.42f)
                .border(3.dp, Gold, RoundedCornerShape(8.dp)),
        )
        // the plate / odometer sliding in
        Box(
            Modifier
                .offset(x = w * (leftPct / 100f))
                .align(Alignment.CenterStart)
                .width(w * (if (odometer) 0.40f else 0.55f))
                .height(h * 0.28f)
                .clip(RoundedCornerShape(4.dp))
                .background(if (odometer) Color(0xFF7FE0C4) else Color(0xFFF5C400)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (odometer) "65,560 km" else "SBA 1234A",
                fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp,
                color = if (odometer) Color(0xFF0C2E24) else Ink,
            )
        }
        // camera flash
        Box(Modifier.fillMaxSize().alpha(flash).background(Paper))
    }
}


/**
 * "Choose Your Device" animation: one hand holds the ESP32 gauge, the other holds the phone running the
 * app. The thumb presses the gauge's button, a message travels over the internet and the tyre box in
 * the app fills in with the reading.
 */
@Composable
private fun DemoDeviceToApp() {
    val t = rememberInfiniteTransition(label = "device")
    val p by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5600, easing = LinearEasing), RepeatMode.Restart),
        label = "p",
    )
    val tm = rememberTextMeasurer()

    Canvas(
        Modifier.fillMaxWidth().aspectRatio(284f / 150f)
            .clip(RoundedCornerShape(10.dp)).background(Color(0xFFF1EDE4)),
    ) {
        val u = size.width / 284f
        fun o(x: Float, y: Float) = Offset(x * u, y * u)
        fun sz(w: Float, h: Float) = Size(w * u, h * u)
        fun ramp(a: Float, b: Float) = ((p - a) / (b - a)).coerceIn(0f, 1f)
        fun label(text: String, cx: Float, cy: Float, size: Float, color: Color, weight: FontWeight = FontWeight.Bold) {
            val layout = tm.measure(text, TextStyle(fontSize = (size * u).toSp(), color = color, fontWeight = weight))
            drawText(layout, topLeft = Offset(cx * u - layout.size.width / 2f, cy * u - layout.size.height / 2f))
        }

        val skin = Color(0xFFF1C6A1)
        val skinDark = Color(0xFFDDA67C)
        val press = ramp(0.18f, 0.24f) - ramp(0.30f, 0.36f)        // 0 -> 1 -> 0 (thumb pressing)
        val travel = ramp(0.32f, 0.66f)                              // message flight 0 -> 1
        val flying = p in 0.32f..0.66f
        val received = p in 0.66f..0.95f
        val lcdOn = p in 0.24f..0.95f

        // ---- left hand + ESP32 gauge --------------------------------------------------------
        drawRoundRect(skin, o(38f, 98f), sz(56f, 38f), CornerRadius(16f * u))           // palm
        drawRoundRect(skin, o(44f, 120f), sz(42f, 40f), CornerRadius(12f * u))          // forearm
        drawRoundRect(Ink, o(36f, 26f), sz(58f, 86f), CornerRadius(11f * u))            // body
        drawRoundRect(Gold, o(36f, 62f), sz(58f, 4f * 1f), CornerRadius(2f * u))        // stripe
        drawRoundRect(Color(0xFFB8E6C9), o(43f, 33f), sz(44f, 22f), CornerRadius(4f * u)) // LCD
        label(if (lcdOn) "1.18" else "--.--", 65f, 44f, 13f, if (lcdOn) Ink else Color(0xFF6E8F7B))
        label("ESP32", 65f, 74f, 8f, Color(0xFFB9B1A3))
        // button
        val br = 9f * (1f - 0.18f * press)
        drawCircle(Color(0xFF5C0A17), br * u + 2f * u, o(65f, 92f))
        drawCircle(lerp(Red, RedDark, press), br * u, o(65f, 92f))
        // ripple when pressed
        if (p in 0.22f..0.44f) {
            val k = ramp(0.22f, 0.44f)
            drawCircle(
                Gold.copy(alpha = 0.55f * (1f - k)), (10f + 30f * k) * u, o(65f, 92f),
                style = Stroke(2.5f * u),
            )
        }
        // fingers wrapped round the right edge, thumb that presses the button
        listOf(86f, 98f, 110f).forEach { y ->
            drawLine(skin, o(104f, y), o(88f, y), strokeWidth = 10f * u, cap = StrokeCap.Round)
        }
        val tipRest = Offset(48f, 104f)
        val tipDown = Offset(63f, 93f)
        val tip = Offset(
            tipRest.x + (tipDown.x - tipRest.x) * press,
            tipRest.y + (tipDown.y - tipRest.y) * press,
        )
        drawLine(skinDark, o(34f, 118f), o(tip.x, tip.y), strokeWidth = 13f * u, cap = StrokeCap.Round)
        drawLine(skin, o(34f, 118f), o(tip.x, tip.y), strokeWidth = 11f * u, cap = StrokeCap.Round)

        // ---- right hand + phone ----------------------------------------------------------------
        drawRoundRect(skin, o(206f, 100f), sz(46f, 56f), CornerRadius(12f * u))         // forearm / palm
        drawRoundRect(Ink, o(190f, 6f), sz(64f, 114f), CornerRadius(11f * u))           // phone body
        drawRoundRect(Color.White, o(194f, 13f), sz(56f, 100f), CornerRadius(6f * u))   // screen
        drawRect(Ink, o(194f, 13f), sz(56f, 9f))
        drawRect(Red, o(194f, 22f), sz(56f, 2f))
        drawRoundRect(Hairline, o(199f, 30f), sz(26f, 4f), CornerRadius(2f * u))        // label line
        // tyre box
        val boxBorder = when {
            received -> Success
            else -> Gold.copy(alpha = if ((p * 10f).toInt() % 2 == 0) 1f else 0.45f)
        }
        drawRoundRect(
            if (received) Color(0xFFF4FAF6) else Color(0xFFFFFCF5),
            o(199f, 38f), sz(46f, 22f), CornerRadius(5f * u),
        )
        drawRoundRect(boxBorder, o(199f, 38f), sz(46f, 22f), CornerRadius(5f * u), style = Stroke(1.6f * u))
        label(if (received) "1.18" else "...", 222f, 49f, 12f, if (received) Success else GoldDeep)
        label(if (received) "mm" else "", 236f, 49f, 7f, GreyText, FontWeight.Normal)
        // status line under the box
        drawRoundRect(
            if (received) Success else Gold, o(199f, 65f), sz(if (received) 38f else 30f, 3.5f), CornerRadius(2f * u),
        )
        drawRoundRect(Hairline, o(199f, 76f), sz(46f, 4f), CornerRadius(2f * u))
        drawRoundRect(Hairline, o(199f, 84f), sz(36f, 4f), CornerRadius(2f * u))
        drawRoundRect(Red, o(199f, 97f), sz(46f, 11f), CornerRadius(4f * u))
        // fingers round the left edge, thumb on the right edge
        listOf(78f, 90f, 102f).forEach { y ->
            drawLine(skin, o(176f, y), o(194f, y), strokeWidth = 10f * u, cap = StrokeCap.Round)
        }
        drawLine(skinDark, o(262f, 112f), o(251f, 92f), strokeWidth = 13f * u, cap = StrokeCap.Round)
        drawLine(skin, o(262f, 112f), o(251f, 92f), strokeWidth = 11f * u, cap = StrokeCap.Round)

        // ---- the message travelling through the internet -------------------------------------
        val a = Offset(100f, 42f)
        val c = Offset(142f, -8f)
        val b = Offset(186f, 42f)
        fun at(k: Float): Offset {
            val m = 1f - k
            return Offset(
                m * m * a.x + 2f * m * k * c.x + k * k * b.x,
                m * m * a.y + 2f * m * k * c.y + k * k * b.y,
            )
        }
        for (i in 1..9) {                                            // faint dotted route
            val q = at(i / 10f)
            drawCircle(Color(0x33000000), 1.6f * u, o(q.x, q.y))
        }
        val cloud = Color(0xFFD9D2C3)
        drawCircle(cloud, 7f * u, o(133f, 17f))
        drawCircle(cloud, 9f * u, o(142f, 12f))
        drawCircle(cloud, 7f * u, o(151f, 17f))
        drawRoundRect(cloud, o(133f, 15f), sz(18f, 9f), CornerRadius(4f * u))
        label("internet", 142f, 30f, 7f, GreyText, FontWeight.SemiBold)
        if (flying) {
            for (i in 4 downTo 1) {                                  // fading trail
                val q = at((travel - i * 0.035f).coerceAtLeast(0f))
                drawCircle(Gold.copy(alpha = 0.5f - i * 0.1f), 4.2f * u, o(q.x, q.y))
            }
            val q = at(travel)
            drawCircle(Gold, 6f * u, o(q.x, q.y))
            drawCircle(Color.White, 2.4f * u, o(q.x, q.y))
        }
    }
}
