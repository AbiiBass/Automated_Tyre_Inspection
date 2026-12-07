package com.smrt.technician.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smrt.technician.Photo
import com.smrt.technician.WizardState
import com.smrt.technician.data.Tyre
import com.smrt.technician.data.VehicleConfig
import com.smrt.technician.data.VehicleType
import com.smrt.technician.data.deviceLabel

@Composable
fun WizardScreen(
    w: WizardState,
    device: String,
    onClose: () -> Unit,
    onSelectType: (VehicleType) -> Unit,
    onBack: () -> Unit,
    onOpenCamera: (String) -> Unit,
    onRouteType: (String) -> Unit,
    onTyreFocus: (String) -> Unit,
    onTyreBlur: (String) -> Unit,
    onTyreInput: (String, String) -> Unit,
    onComplete: () -> Unit,
    onConfirmManual: () -> Unit,
    onCancelManual: () -> Unit,
) {
    val tutorial = LocalTutorialRegistry.current
    BackHandler(enabled = !tutorial.active, onBack = onClose)

    // Keep the screen awake while measuring so the ESP32 can still reach the phone.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().background(Paper).statusBarsPadding().imePadding()) {
        // Header
        Row(
            Modifier.fillMaxWidth().background(Ink).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (w.editingId != null) "Edit Inspection" else "New Inspection",
                color = Paper, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Paper) }
        }
        // Step progress
        Row(
            Modifier.fillMaxWidth().background(Ink).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            (1..2).forEach { s ->
                Box(
                    Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(
                        when {
                            w.step == s -> Gold
                            s < w.step -> Red
                            else -> Color(0x33FFFFFF)
                        },
                    ),
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().tutorialTarget("wizard-viewport")) {
            val scroll = rememberScrollState()
            SideEffect { tutorial.scrollers["wizard"] = scroll }
            LaunchedEffect(w.step) { scroll.scrollTo(0) }
            when {
                w.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Red)
                }
                w.step == 1 -> Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp)) {
                    StepOne(w, onSelectType)
                }
                else -> Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp)) {
                    StepTwo(w, device, onOpenCamera, onRouteType, onTyreFocus, onTyreBlur, onTyreInput)
                }
            }
        }

        // Footer
        if (w.step == 2 && !w.loading) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !w.saving,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(2.dp, Ink),
                    modifier = Modifier.height(52.dp),
                ) { Text("Back", color = Ink, fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onComplete,
                    enabled = !w.saving,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Paper),
                    modifier = Modifier.weight(1f).height(52.dp).tutorialTarget("complete-btn"),
                ) {
                    Text(if (w.saving) "Saving..." else "\u2713 Complete", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }

    if (w.confirmManual) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onCancelManual,
            text = { Text("Some tyres are manually added, are you sure to continue?") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = onConfirmManual) {
                    Text("Continue", color = Red, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = onCancelManual) {
                    Text("Cancel", color = GreyText)
                }
            },
        )
    }
}

// --------------------------------------------------------------------------- step 1

@Composable
private fun StepOne(w: WizardState, onSelect: (VehicleType) -> Unit) {
    SectionTitle(null, "Choose the vehicle type")
    Spacer(Modifier.height(12.dp))
    Column(Modifier.tutorialTarget("type-grid")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TypeCard(VehicleConfig.car, w.type == VehicleConfig.car, Modifier.weight(1f), onSelect)
            TypeCard(VehicleConfig.bus, w.type == VehicleConfig.bus, Modifier.weight(1f), onSelect)
        }
        Spacer(Modifier.height(16.dp))
        TypeCard(VehicleConfig.doubleDecker, w.type == VehicleConfig.doubleDecker, Modifier.fillMaxWidth(), onSelect)
    }
}

@Composable
private fun TypeCard(type: VehicleType, selected: Boolean, modifier: Modifier, onSelect: (VehicleType) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) Color(0xFFFDECEC) else Color.White)
            .border(3.dp, if (selected) Red else Hairline, shape)
            .clickable { onSelect(type) }
            .padding(vertical = 24.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Image(painterResource(type.iconRes), type.label, Modifier.size(64.dp), contentScale = ContentScale.Fit)
        Text(type.label, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = InkSoft)
        Text("${type.tyreCount} tyres", fontSize = 12.sp, color = GreyText)
    }
}

// --------------------------------------------------------------------------- step 2

@Composable
private fun StepTwo(
    w: WizardState,
    device: String,
    onOpenCamera: (String) -> Unit,
    onRouteType: (String) -> Unit,
    onTyreFocus: (String) -> Unit,
    onTyreBlur: (String) -> Unit,
    onTyreInput: (String, String) -> Unit,
) {
    val type = w.type ?: return
    val showRoute = type.hasRouteType

    // 1 - plate photo
    SectionTitle("1", "License Plate Photo")
    Spacer(Modifier.height(8.dp))
    CaptureBox(w.plate, plateRatio = true, label = "\uD83D\uDCF7 Take Plate Photo", btnId = "plate-btn") { onOpenCamera("plate") }
    Spacer(Modifier.height(28.dp))

    // 2 - odometer photo
    SectionTitle("2", "Odometer Photo")
    Spacer(Modifier.height(8.dp))
    CaptureBox(w.odometer, plateRatio = false, label = "\uD83D\uDCF7 Take Odometer Photo", btnId = "odometer-btn") { onOpenCamera("odometer") }
    Spacer(Modifier.height(28.dp))

    // 3 - route type (buses only)
    if (showRoute) {
        Column(Modifier.tutorialTarget("route-section")) {
            SectionTitle("3", "Route Type")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val trunk = w.routeType == "trunk"
                Text(
                    "Feeder", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = if (!trunk) RedDark else GreyText,
                    modifier = Modifier.clickable { onRouteType("feeder") },
                )
                Spacer(Modifier.width(16.dp))
                Switch(
                    checked = trunk,
                    onCheckedChange = { onRouteType(if (it) "trunk" else "feeder") },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Paper, checkedTrackColor = GoldDeep, checkedBorderColor = GoldDeep,
                        uncheckedThumbColor = Paper, uncheckedTrackColor = Red, uncheckedBorderColor = Red,
                    ),
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    "Trunk", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = if (trunk) GoldDeep else GreyText,
                    modifier = Modifier.clickable { onRouteType("trunk") },
                )
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    // 3/4 - tyre tread
    Column(Modifier.tutorialTarget("tyre-section")) {
        SectionTitle(if (showRoute) "4" else "3", "Tyre Tread Depth (mm)")
        Spacer(Modifier.height(12.dp))
        TyreDiagram(type, w) { w.focusRequest = it }
        Spacer(Modifier.height(16.dp))
        Column(Modifier.tutorialTarget("tyre-inputs")) {
            type.rows.forEach { row ->
                Text(
                    "${row.name} Axle".uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = GreyText, letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.left.forEachIndexed { i, t -> TyreField(t, w, device, onTyreFocus, onTyreBlur, onTyreInput, targetId = if (row === type.rows.first() && i == 0) "tyre-first-box" else null) }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.right.forEach { TyreField(it, w, device, onTyreFocus, onTyreBlur, onTyreInput) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun SectionTitle(num: String?, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (num != null) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(Red),
                contentAlignment = Alignment.Center,
            ) { Text(num, color = Paper, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp) }
            Spacer(Modifier.width(10.dp))
        }
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = InkSoft)
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 13.sp, color = GreyText)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun CaptureBox(photo: Photo?, plateRatio: Boolean, label: String, btnId: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (photo != null) {
            val shape = RoundedCornerShape(10.dp)
            if (plateRatio) {
                Image(
                    photo.bitmap.asImageBitmap(), "Plate preview",
                    Modifier.fillMaxWidth().heightIn(max = 160.dp).clip(shape).border(2.dp, Hairline, shape),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Image(
                    photo.bitmap.asImageBitmap(), "Odometer preview",
                    Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(shape).border(2.dp, Hairline, shape),
                    contentScale = ContentScale.Crop,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().height(52.dp).tutorialTarget(btnId),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Paper),
        ) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
}

// --------------------------------------------------------------------- tyre diagram

@Composable
private fun TyreDiagram(type: VehicleType, w: WizardState, onTap: (String) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .tutorialTarget("tyre-diagram")
                .width(170.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(InkSoft)
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            type.rows.forEachIndexed { i, row ->
                Text(row.name.uppercase(), color = Color(0xFFB9B1A3), fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.left.forEach { TyreDot(it.code, w, onTap) }
                    }
                    Box(
                        Modifier.weight(1f).height(40.dp).padding(horizontal = 8.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color(0xFF3A3129)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.right.forEach { TyreDot(it.code, w, onTap) }
                    }
                }
                if (i < type.rows.lastIndex) Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun TyreDot(code: String, w: WizardState, onTap: (String) -> Unit) {
    val active = w.activeTyre == code
    val filled = w.tyreValues[code]?.toDoubleOrNull() != null
    val bg = when {
        active -> Gold
        filled -> Color(0xFF7A8A6C)
        else -> Color(0xFF58503F)
    }
    val border = when {
        active -> GoldLight
        filled -> Color(0xFF93A683)
        else -> Color(0xFF6B6252)
    }
    Box(
        Modifier
            .then(if (active) Modifier.border(4.dp, Color(0x59A9772C), RoundedCornerShape(8.dp)) else Modifier)
            .size(width = 26.dp, height = 40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(2.dp, border, RoundedCornerShape(6.dp))
            .clickable { onTap(code) },
    )
}

// --------------------------------------------------------------------- tyre input

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TyreField(
    tyre: Tyre,
    w: WizardState,
    device: String,
    onFocus: (String) -> Unit,
    onBlur: (String) -> Unit,
    onInput: (String, String) -> Unit,
    targetId: String? = null,
) {
    val code = tyre.code
    val hasValue = w.tyreValues[code]?.toDoubleOrNull() != null
    val status = w.espStatus[code] ?: if (hasValue && w.tyreReadings[code] == null) "manual" else null
    val requester = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }

    // Validation failure asks us to focus the first empty box.
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(w.focusRequest) {
        if (w.focusRequest == code) {
            runCatching { bringIntoView.bringIntoView() }
            runCatching { requester.requestFocus() }
            w.focusRequest = null
        }
    }

    val borderColor = when (status) {
        "listening" -> Gold
        "received" -> Color(0xFF9CC5AC)
        else -> Hairline
    }
    val container = when (status) {
        "listening" -> Color(0xFFFFFCF5)
        "received" -> Color(0xFFF4FAF6)
        else -> Color.White
    }

    Column((if (targetId != null) Modifier.tutorialTarget(targetId) else Modifier).bringIntoViewRequester(bringIntoView)) {
        Text(tyre.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = w.tyreValues[code].orEmpty(),
            onValueChange = { raw ->
                val text = raw.replace(',', '.')
                if (text.all { it.isDigit() || it == '.' } && text.count { it == '.' } <= 1) onInput(code, text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(requester)
                .onFocusChanged {
                    if (it.isFocused) {
                        hadFocus = true
                        onFocus(code)
                    } else if (hadFocus) {
                        hadFocus = false
                        onBlur(code)
                    }
                },
            singleLine = true,
            placeholder = { Text("0.00", color = Color(0xFFB9B1A3)) },
            suffix = { Text("mm", color = GreyText, fontSize = 13.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = if (status == null || status == "manual") Red else borderColor,
                unfocusedBorderColor = borderColor,
                cursorColor = Red,
                focusedContainerColor = container,
                unfocusedContainerColor = container,
            ),
        )
        when (status) {
            "listening" -> StatusLine(GoldDeep) {
                PulseDot()
                Spacer(Modifier.width(6.dp))
                Text(
                    "Listening\u2026",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = GoldDeep,
                    maxLines = 1,
                )
            }
            "nodevice" -> StatusLine(RedDark) {
                Icon(Icons.Filled.Warning, null, tint = RedDark, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "No device selected",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = RedDark,
                    maxLines = 1,
                )
            }
            "manual" -> StatusLine(Orange) {
                Icon(Icons.Filled.Check, null, tint = Orange, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    "Manually Added",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Orange,
                    maxLines = 1, softWrap = false,
                )
            }
            "received" -> StatusLine(Success) {
                Icon(Icons.Filled.Check, null, tint = Success, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    "Received",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Success,
                    maxLines = 1, softWrap = false,
                )
                if (w.listeningTyre == code) {
                    // Still listening: a measure-again reading would replace this one.
                    Spacer(Modifier.width(8.dp))
                    PulseDot(7.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "listening",
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = GoldDeep,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(color: Color, content: @Composable () -> Unit) {
    Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}
