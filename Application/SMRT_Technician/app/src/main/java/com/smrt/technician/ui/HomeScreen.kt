package com.smrt.technician.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smrt.technician.BuildConfig
import com.smrt.technician.data.ESP_DEVICES
import com.smrt.technician.data.Repository
import com.smrt.technician.data.User
import com.smrt.technician.data.VehicleConfig
import com.smrt.technician.data.VehicleRow
import com.smrt.technician.data.deviceLabel
import com.smrt.technician.esp.EspReceiver
import com.smrt.technician.esp.LinkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToLong

@Composable
fun HomeScreen(
    user: User,
    vehicles: List<VehicleRow>,
    loading: Boolean,
    error: String?,
    device: String,
    exactTime: Boolean,
    onToggleTime: () -> Unit,
    onTutorial: () -> Unit,
    onLogout: () -> Unit,
    onRefresh: () -> Unit,
    onDevice: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    val link by EspReceiver.link.collectAsState()
    val serverState = when {
        error != null || link == LinkState.OFFLINE -> ServerState.ERROR
        link == LinkState.CONNECTING -> ServerState.CONNECTING
        else -> ServerState.OK
    }
    // Re-render relative times ("5 mins ago") every 30 s, like timeformat.js does.
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }

    Box(Modifier.fillMaxSize().background(Color(0xFFF7F4EE))) {
        Column(Modifier.fillMaxSize()) {
            HazardRail()
            TopBar(user, exactTime, onToggleTime, onTutorial, onLogout)

            val scroll = rememberScrollState()
            val tutorial = LocalTutorialRegistry.current
            SideEffect { tutorial.scrollers["home"] = scroll }
            Column(
                Modifier.weight(1f).fillMaxWidth().tutorialTarget("home-viewport").verticalScroll(scroll)
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
            ) {
                DevicePanel(
                    device, serverState, onDevice,
                    onRetry = { EspReceiver.ensureConnected(); onRefresh() },
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Today's Vehicle Inspections",
                        fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = InkSoft,
                        modifier = Modifier.weight(1f),
                    )
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Red, strokeWidth = 2.5.dp)
                    } else {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Filled.Refresh, "Refresh", tint = GreyText)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().tutorialTarget("vehicle-list")) {
                    if (vehicles.isEmpty() && !loading && error == null) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "No inspections today",
                                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkSoft,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("Tap Add Vehicle to start.", color = GreyText, fontSize = 14.sp)
                        }
                    }
                    vehicles.forEachIndexed { i, v ->
                        VehicleCard(
                            v, exactTime, tick, first = i == 0,
                            onEdit = { onEdit(v.id) }, onDelete = { pendingDelete = v.id },
                        )
                    }
                }
            }
        }

        // Add Vehicle button
        Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier
                    .tutorialTarget("fab")
                    .shadow(10.dp, RoundedCornerShape(40.dp))
                    .clip(RoundedCornerShape(40.dp))
                    .background(Red)
                    .clickable(onClick = onAdd)
                    .padding(horizontal = 32.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Add, null, tint = Paper)
                Text("Add Vehicle", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }

    pendingDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete this inspection?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; onDelete(id) }) {
                    Text("Delete", color = Red, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = GreyText) } },
        )
    }
}

@Composable
private fun TopBar(
    user: User,
    exactTime: Boolean,
    onToggleTime: () -> Unit,
    onTutorial: () -> Unit,
    onLogout: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Ink).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip(onClick = onToggleTime, highlighted = exactTime) {
            Icon(Icons.Filled.Schedule, null, tint = Paper, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(if (exactTime) "Exact Time" else "Relative Time", color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Chip(onClick = onTutorial, highlighted = true) {
            Icon(Icons.Filled.School, null, tint = Paper, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text("Tutorial", color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.weight(1f))
        Box {
            Chip(onClick = { menu = true }) {
                Icon(Icons.Filled.AccountCircle, null, tint = Paper, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(user.name, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.widthIn(max = 110.dp))
                Icon(Icons.Filled.ArrowDropDown, null, tint = Paper)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Log Out") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                    onClick = { menu = false; onLogout() },
                )
            }
        }
    }
}

@Composable
private fun Chip(onClick: () -> Unit, highlighted: Boolean = false, content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (highlighted) Gold else Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

private enum class ServerState { OK, CONNECTING, ERROR }

@Composable
private fun DevicePanel(
    device: String,
    server: ServerState,
    onDevice: (String) -> Unit,
    onRetry: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val linked = device.isNotEmpty()
    Column(
        Modifier
            .fillMaxWidth()
            .tutorialTarget("device-panel")
            .shadow(3.dp, RoundedCornerShape(14.dp))
            .background(Color.White, RoundedCornerShape(14.dp))
            .border(2.dp, if (linked) Color(0xFF9CC5AC) else Hairline, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (linked) Color(0xFFDDEFE3) else GoldLight),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Memory, null, tint = if (linked) Success else GoldDeep) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("ESP32 Gauge", fontWeight = FontWeight.ExtraBold, color = InkSoft, fontSize = 15.sp)
                Text(
                    if (linked) deviceLabel(device) else "No device selected",
                    fontSize = 13.sp, color = GreyText,
                )
            }
            Box {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.5.dp, Hairline, RoundedCornerShape(8.dp))
                        .clickable { open = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (linked) deviceLabel(device) else "Select\u2026", fontSize = 13.sp, color = InkSoft)
                    Icon(Icons.Filled.ArrowDropDown, null, tint = GreyText)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(text = { Text("None") }, onClick = { open = false; onDevice("") })
                    ESP_DEVICES.forEach { d ->
                        DropdownMenuItem(text = { Text(d.label) }, onClick = { open = false; onDevice(d.id) })
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // One indicator light: green = running, red = problem (tap to retry)
        val lightColor = when (server) {
            ServerState.OK -> Success
            ServerState.CONNECTING -> Gold
            ServerState.ERROR -> Red
        }
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = server == ServerState.ERROR, onClick = onRetry),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(lightColor.copy(alpha = 0.22f)))
                Box(Modifier.size(10.dp).clip(CircleShape).background(lightColor))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                when (server) {
                    ServerState.OK -> "Server is running"
                    ServerState.CONNECTING -> "Connecting\u2026"
                    ServerState.ERROR -> "Server error"
                },
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = lightColor,
            )
        }
    }
}

@Composable
private fun VehicleCard(
    v: VehicleRow,
    exactTime: Boolean,
    tick: Long,
    first: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cfg = VehicleConfig.byKey(v.vehicleType)
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .shadow(3.dp, RoundedCornerShape(14.dp))
            .background(Color.White, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(GoldLight), contentAlignment = Alignment.Center) {
            if (cfg != null) {
                Image(painterResource(cfg.iconRes), cfg.label, Modifier.size(40.dp), contentScale = ContentScale.Fit)
            }
        }
        Spacer(Modifier.width(12.dp))
        PlateThumb(v.plateImageKey)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(cfg?.label ?: v.vehicleType, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = InkSoft)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Schedule, null, tint = GreyText, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    if (exactTime || tick < 0) v.lastEdited else formatRelativeTime(v.lastEdited),
                    fontSize = 13.sp, color = GreyText,
                )
            }
        }
        Box {
            Box(
                Modifier
                    .then(if (first) Modifier.tutorialTarget("card-menu-btn") else Modifier)
                    .size(40.dp).clip(CircleShape).background(Color(0xFFF1EDE4)).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.MoreVert, "Menu", tint = InkSoft) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = { Icon(Icons.Filled.Edit, null) },
                    onClick = { menu = false; onEdit() },
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = Red) },
                    leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Red) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun PlateThumb(key: String) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, key) {
        value = if (key.isBlank()) null
        else runCatching { withContext(Dispatchers.IO) { Repository.loadImage(key) } }.getOrNull()
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.size(width = 92.dp, height = 60.dp).clip(shape).background(Ink).border(2.dp, Hairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bmp.asImageBitmap(), "Plate", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text("No\nPhoto", color = Color(0xFF8B8378), fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** Port of formatRelativeTime() in timeformat.js. */
fun formatRelativeTime(dateStr: String): String {
    val then = runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(dateStr)
    }.getOrNull() ?: return dateStr
    var diffSec = ((System.currentTimeMillis() - then.time) / 1000.0).roundToLong()
    if (diffSec < 0) diffSec = 0
    if (diffSec < 45) return "Just now"
    val min = (diffSec / 60.0).roundToLong()
    if (min < 60) return "$min min${if (min == 1L) "" else "s"} ago"
    val hr = (min / 60.0).roundToLong()
    if (hr < 24) return "$hr hour${if (hr == 1L) "" else "s"} ago"
    val day = (hr / 24.0).roundToLong()
    if (day == 1L) return "Yesterday"
    if (day < 7) return "$day days ago"
    val week = (day / 7.0).roundToLong()
    if (week < 5) return "$week week${if (week == 1L) "" else "s"} ago"
    val month = (day / 30.0).roundToLong()
    if (month < 12) return "$month month${if (month == 1L) "" else "s"} ago"
    val year = (day / 365.0).roundToLong()
    return "$year year${if (year == 1L) "" else "s"} ago"
}
