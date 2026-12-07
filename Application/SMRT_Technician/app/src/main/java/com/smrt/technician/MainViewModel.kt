package com.smrt.technician

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smrt.technician.data.LoginResult
import com.smrt.technician.data.Prefs
import com.smrt.technician.data.Repository
import com.smrt.technician.data.SaveRequest
import com.smrt.technician.data.User
import com.smrt.technician.data.VehicleConfig
import com.smrt.technician.data.VehicleRow
import com.smrt.technician.data.VehicleType
import com.smrt.technician.data.deviceLabel
import com.smrt.technician.esp.EspEvent
import com.smrt.technician.esp.EspReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** A photo shown in the wizard. [jpeg] is null when it is the one already stored for an edit. */
class Photo(val bitmap: Bitmap, val jpeg: ByteArray?)

class ToastMessage(val text: String, val isError: Boolean, val id: Long = System.nanoTime())

/** Mirrors the page-level variables of technician.js. */
class WizardState(val editingId: String?) {
    var step by mutableIntStateOf(if (editingId != null) 2 else 1)
    var type by mutableStateOf<VehicleType?>(null)
    var routeType by mutableStateOf("feeder")
    var plate by mutableStateOf<Photo?>(null)
    var odometer by mutableStateOf<Photo?>(null)

    /** What is typed in each tyre box. */
    val tyreValues = mutableStateMapOf<String, String>()

    /** ESP32 tyres only: code -> [r1..rN, avg] (N varies, the last value is the average). Manual tyres have no entry. */
    val tyreReadings = mutableStateMapOf<String, List<Double>>()

    /** Per-tyre status chip: "listening" | "nodevice" | "received". Absent = none. */
    val espStatus = mutableStateMapOf<String, String>()

    var activeTyre by mutableStateOf<String?>(null)
    var listeningTyre by mutableStateOf<String?>(null)
    var focusRequest by mutableStateOf<String?>(null)
    var saving by mutableStateOf(false)
    var confirmManual by mutableStateOf(false)   // "Some tyres are manually added..." pop-up
    var loading by mutableStateOf(editingId != null)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = Prefs(app)

    var user by mutableStateOf(prefs.user?.takeIf { it.role == "technician" })
        private set

    var loginBusy by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
        private set

    var vehicles by mutableStateOf<List<VehicleRow>>(emptyList())
        private set
    var listLoading by mutableStateOf(false)
        private set
    var listError by mutableStateOf<String?>(null)
        private set

    var device by mutableStateOf(prefs.device)
        private set
    var exactTime by mutableStateOf(prefs.exactTime)
        private set

    var wizard by mutableStateOf<WizardState?>(null)
        private set
    var cameraMode by mutableStateOf<String?>(null)   // "plate" | "odometer"
        private set

    var toast by mutableStateOf<ToastMessage?>(null)
        private set
    var showTutorial by mutableStateOf(false)

    private var toastJob: Job? = null

    init {
        if (user != null) EspReceiver.start()
        viewModelScope.launch {
            EspReceiver.events.collect { onEspResult(it) }
        }
        if (user != null) refresh()
    }

    override fun onCleared() {
        EspReceiver.stop()
        super.onCleared()
    }

    // ------------------------------------------------------------------ toast

    fun showToast(text: String, isError: Boolean = false) {
        toastJob?.cancel()
        toast = ToastMessage(text, isError)
        toastJob = viewModelScope.launch {
            delay(2600)
            toast = null
        }
    }

    // ------------------------------------------------------------------- auth

    fun login(username: String, password: String) {
        if (loginBusy) return
        loginBusy = true
        loginError = null
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { Repository.login(username, password) }
                when (result) {
                    is LoginResult.Success -> {
                        prefs.user = result.user
                        user = result.user
                        EspReceiver.start()
                        refresh()
                    }
                    LoginResult.StaffBlocked ->
                        loginError = "This app is only for technicians."
                    LoginResult.Invalid ->
                        loginError = "Incorrect User ID or password."
                }
            } catch (e: Exception) {
                loginError = "Can't reach the server."
            } finally {
                loginBusy = false
            }
        }
    }

    fun clearLoginError() {
        loginError = null
    }

    fun logout() {
        stopEspListening()
        wizard = null
        cameraMode = null
        prefs.user = null
        user = null
        vehicles = emptyList()
        EspReceiver.stop()
    }

    // ------------------------------------------------------------------- list

    fun refresh() {
        val u = user ?: return
        listLoading = true
        listError = null
        viewModelScope.launch {
            try {
                vehicles = withContext(Dispatchers.IO) { Repository.todaysVehicles(u.username) }
            } catch (e: Exception) {
                listError = "Couldn't load inspections."
            } finally {
                listLoading = false
            }
        }
    }

    fun toggleTimeFormat() {
        exactTime = !exactTime
        prefs.exactTime = exactTime
    }

    fun deleteVehicle(id: String) {
        val u = user ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { Repository.delete(id, u) }
                vehicles = vehicles.filterNot { it.id == id }
                showToast("Inspection deleted")
            } catch (e: Exception) {
                showToast(e.message ?: "Delete failed", true)
            }
        }
    }

    // ---------------------------------------------------------------- tutorial

    private var tutJob: Job? = null
    private var tutSavedFl: String? = null

    /** Drives the real screens behind the tour: 0 = home, 1 = wizard step 1, 2 = wizard step 2 (bus demo). */
    fun tutorialShow(kind: Int) {
        when (kind) {
            0 -> if (wizard != null) closeWizard()
            1 -> {
                if (wizard == null) openAddWizard()
                wizard?.step = 1
            }
            else -> {
                if (wizard == null) openAddWizard()
                wizard?.let {
                    if (it.type == null || it.type?.key == "car") it.type = VehicleConfig.bus
                    it.step = 2
                }
            }
        }
    }

    fun tutorialRouteType(type: String) {
        wizard?.routeType = type
    }

    /** Step "Enter Tyre Tread Depths": the tyre dots light up one after another. */
    fun tutorialDotCycle(on: Boolean) {
        tutJob?.cancel(); tutJob = null
        val w = wizard ?: return
        if (on) {
            val codes = w.type?.allTyres?.map { it.code } ?: return
            tutJob = viewModelScope.launch {
                var i = 0
                while (true) {
                    w.activeTyre = codes[i % codes.size]
                    i++
                    delay(550)
                }
            }
        } else {
            w.activeTyre = null
        }
    }

    /** Step "Measure with the ESP32 Gauge": purely visual listening -> received demo on the first box. */
    fun tutorialEspDemo(on: Boolean) {
        tutJob?.cancel(); tutJob = null
        val w = wizard ?: return
        if (on) {
            tutSavedFl = w.tyreValues["FL"]
            tutJob = viewModelScope.launch {
                var phase = 0
                while (true) {
                    if (phase % 2 == 0) {
                        w.tyreValues["FL"] = ""
                        w.activeTyre = "FL"
                        w.espStatus["FL"] = "listening"
                    } else {
                        w.tyreValues["FL"] = "1.18"
                        w.espStatus["FL"] = "received"
                    }
                    phase++
                    delay(1900)
                }
            }
        } else {
            val saved = tutSavedFl
            if (saved == null) w.tyreValues.remove("FL") else w.tyreValues["FL"] = saved
            if (w.tyreReadings["FL"] != null) w.espStatus["FL"] = "received" else w.espStatus.remove("FL")
            w.activeTyre = null
            tutSavedFl = null
        }
    }

    fun endTutorial() {
        tutJob?.cancel(); tutJob = null
        wizard?.let { it.activeTyre = null }
        showTutorial = false
        closeWizard()
    }

    // ------------------------------------------------------------ ESP32 device

    @JvmName("selectDevice")
    fun setDevice(id: String) {
        device = id
        prefs.device = id
        showToast(if (id.isNotEmpty()) "${deviceLabel(id)} selected \u2714" else "Device cleared")
        // A listening box must follow the newly chosen gauge.
        val w = wizard
        val listening = w?.listeningTyre
        if (listening != null) {
            stopEspListening()
            startEspListening(listening)
        }
    }

    // ----------------------------------------------------------------- wizard

    fun openAddWizard() {
        stopEspListening()
        wizard = WizardState(null)
    }

    fun closeWizard() {
        stopEspListening()
        wizard = null
        cameraMode = null
    }

    fun selectType(type: VehicleType) {
        val w = wizard ?: return
        w.type = type
        viewModelScope.launch {
            delay(150)   // let the selection highlight show before advancing
            w.step = 2
        }
    }

    fun goBackStep() {
        wizard?.step = 1
    }

    fun openEditWizard(id: String) {
        val u = user ?: return
        val w = WizardState(id)
        stopEspListening()
        wizard = w
        viewModelScope.launch {
            try {
                val row = withContext(Dispatchers.IO) { Repository.getOwnVehicle(id, u) }
                w.type = VehicleConfig.byKey(row.vehicleType)
                w.routeType = if (row.routeType == "trunk") "trunk" else "feeder"
                Repository.parseTyres(row.tyresJson).forEach { (k, v) ->
                    w.tyreValues[k] = v.toString().removeSuffix(".0")
                }
                Repository.parseReadings(row.tyreReadingsJson).forEach { (k, v) ->
                    w.tyreReadings[k] = v
                    w.espStatus[k] = "received"
                }
                w.loading = false
                // Photos load in the background; the form is usable straight away.
                launch {
                    runCatching { withContext(Dispatchers.IO) { Repository.loadImage(row.plateImageKey) } }
                        .getOrNull()?.let { w.plate = Photo(it, null) }
                }
                launch {
                    runCatching { withContext(Dispatchers.IO) { Repository.loadImage(row.odometerImageKey) } }
                        .getOrNull()?.let { w.odometer = Photo(it, null) }
                }
            } catch (e: Exception) {
                showToast(e.message ?: "Could not load record", true)
                if (wizard === w) wizard = null
            }
        }
    }

    fun setRouteType(type: String) {
        wizard?.routeType = type
    }

    // ----------------------------------------------------------------- camera

    fun openCamera(mode: String) {
        cameraMode = mode
    }

    fun closeCamera() {
        cameraMode = null
    }

    fun onPhotoCaptured(bitmap: Bitmap, jpeg: ByteArray) {
        val w = wizard ?: return
        val photo = Photo(bitmap, jpeg)
        if (cameraMode == "plate") w.plate = photo else w.odometer = photo
        cameraMode = null
    }

    // -------------------------------------------------- ESP32 listening (box UX)

    fun onTyreFocus(code: String) {
        val w = wizard ?: return
        w.activeTyre = code
        startEspListening(code)
    }

    fun onTyreBlur(code: String) {
        val w = wizard ?: return
        if (w.espStatus[code] == "nodevice") setStatus(w, code, if (w.tyreReadings[code] != null) "received" else null)
        if (w.listeningTyre == code && w.tyreReadings[code] != null) stopEspListening()
    }

    fun onTyreInput(code: String, text: String) {
        val w = wizard ?: return
        w.tyreValues[code] = text
        // Typing by hand turns this tyre back into a plain manual entry.
        w.tyreReadings.remove(code)
        if (w.listeningTyre == code) stopEspListening()
        setStatus(w, code, null)
    }

    private fun setStatus(w: WizardState, code: String, state: String?) {
        if (state == null) w.espStatus.remove(code) else w.espStatus[code] = state
    }

    private fun startEspListening(code: String) {
        val w = wizard ?: return
        if (w.listeningTyre == code) return
        stopEspListening()                       // only one box listens at a time
        if (device.isEmpty()) {
            setStatus(w, code, "nodevice")
            return
        }
        EspReceiver.arm(code, device)
        w.listeningTyre = code
        setStatus(w, code, if (w.tyreReadings[code] != null) "received" else "listening")
    }

    fun stopEspListening() {
        val w = wizard
        EspReceiver.disarm()
        val code = w?.listeningTyre ?: return
        w.listeningTyre = null
        setStatus(w, code, if (w.tyreReadings[code] != null) "received" else null)
    }

    private fun onEspResult(e: EspEvent) {
        val w = wizard ?: return
        if (w.listeningTyre != e.tyre || e.values.isEmpty()) return
        val avg = String.format(Locale.US, "%.2f", e.values.last())
        val replaced = w.tyreReadings[e.tyre] != null
        w.tyreReadings[e.tyre] = e.values        // every value is kept and saved
        w.tyreValues[e.tyre] = avg               // only the last value (the average) is shown
        setStatus(w, e.tyre, "received")
        showToast("${if (replaced) "Reading updated" else "Reading received"} \u2714  $avg mm")
    }

    // ------------------------------------------------------------ submit/save

    /** Checks everything is filled in (shows the message and returns false when not). */
    private fun isComplete(w: WizardState): Boolean {
        val type = w.type
        if (type == null) { showToast("Choose a vehicle type.", true); return false }
        if (w.plate == null) { showToast("Take the license plate photo.", true); return false }
        if (w.odometer == null) { showToast("Take the odometer photo.", true); return false }
        for (t in type.allTyres) {
            val v = w.tyreValues[t.code]
            if (v.isNullOrBlank() || v.toDoubleOrNull() == null) {
                showToast("Enter the depth for ${t.label}.", true)
                w.activeTyre = t.code
                w.focusRequest = t.code
                return false
            }
        }
        return true
    }

    /** Complete button: validate, ask first if any tyre was typed by hand, then save. */
    fun onComplete() {
        val w = wizard ?: return
        stopEspListening()
        if (!isComplete(w)) return
        val anyManual = w.type?.allTyres?.any { w.tyreReadings[it.code] == null } == true
        if (anyManual) w.confirmManual = true else submit()
    }

    fun confirmManualSubmit() {
        wizard?.confirmManual = false
        submit()
    }

    fun cancelManualSubmit() {
        wizard?.confirmManual = false
    }

    private fun submit() {
        val w = wizard ?: return
        val u = user ?: return
        stopEspListening()
        if (!isComplete(w)) return
        val type = w.type ?: return
        val tyres = LinkedHashMap<String, Double>()
        w.tyreValues.forEach { (code, v) ->
            v.toDoubleOrNull()?.let { tyres[code] = Math.round(it * 100.0) / 100.0 }
        }
        val req = SaveRequest(
            id = w.editingId,
            type = type,
            plateJpeg = w.plate?.jpeg,
            odometerJpeg = w.odometer?.jpeg,
            routeType = w.routeType,
            tyres = tyres,
            tyreReadings = w.tyreReadings.toMap(),
        )
        w.saving = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { Repository.save(req, u) }
                showToast(if (w.editingId != null) "Inspection updated \u2714" else "Inspection added \u2714")
                closeWizard()
                refresh()
            } catch (e: Exception) {
                showToast(e.message ?: "Save failed", true)
            } finally {
                w.saving = false
            }
        }
    }
}
