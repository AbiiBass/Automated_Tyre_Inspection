package com.smrt.technician

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smrt.technician.esp.EspReceiver
import com.smrt.technician.ui.CameraScreen
import com.smrt.technician.ui.HomeScreen
import com.smrt.technician.ui.Ink
import com.smrt.technician.ui.LocalTutorialRegistry
import com.smrt.technician.ui.TutorialRegistry
import com.smrt.technician.ui.LoginScreen
import com.smrt.technician.ui.Red
import com.smrt.technician.ui.SmrtTheme
import com.smrt.technician.ui.TutorialOverlay
import com.smrt.technician.ui.WizardScreen

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SmrtTheme {
                AppRoot(vm)
            }
        }
    }
}

@Composable
private fun AppRoot(vm: MainViewModel) {
    // Refresh today's list whenever the app comes back to the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && vm.user != null) {
                EspReceiver.ensureConnected()
                if (vm.wizard == null) vm.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val user = vm.user
    val registry = remember { TutorialRegistry() }
    SideEffect { registry.active = vm.showTutorial }
    CompositionLocalProvider(LocalTutorialRegistry provides registry) {
    Box(Modifier.fillMaxSize()) {
        if (user == null) {
            LoginScreen(
                error = vm.loginError,
                busy = vm.loginBusy,
                onSubmit = vm::login,
                onEdit = vm::clearLoginError,
            )
        } else {
            HomeScreen(
                user = user,
                vehicles = vm.vehicles,
                loading = vm.listLoading,
                error = vm.listError,
                device = vm.device,
                exactTime = vm.exactTime,
                onToggleTime = vm::toggleTimeFormat,
                onTutorial = { vm.showTutorial = true },
                onLogout = vm::logout,
                onRefresh = vm::refresh,
                onDevice = vm::setDevice,
                onAdd = vm::openAddWizard,
                onEdit = vm::openEditWizard,
                onDelete = vm::deleteVehicle,
            )

            vm.wizard?.let { w ->
                WizardScreen(
                    w = w,
                    device = vm.device,
                    onClose = vm::closeWizard,
                    onSelectType = vm::selectType,
                    onBack = vm::goBackStep,
                    onOpenCamera = vm::openCamera,
                    onRouteType = vm::setRouteType,
                    onTyreFocus = vm::onTyreFocus,
                    onTyreBlur = vm::onTyreBlur,
                    onTyreInput = vm::onTyreInput,
                    onComplete = vm::onComplete,
                    onConfirmManual = vm::confirmManualSubmit,
                    onCancelManual = vm::cancelManualSubmit,
                )
            }

            vm.cameraMode?.let { mode ->
                CameraScreen(
                    mode = mode,
                    onCaptured = vm::onPhotoCaptured,
                    onCancel = vm::closeCamera,
                    onError = { vm.showToast(it, true) },
                )
            }

            if (vm.showTutorial) {
                TutorialOverlay(vm)
            }
        }

        ToastHost(vm.toast)
    }
    }
}

@Composable
private fun ToastHost(toast: ToastMessage?) {
    if (toast == null) return
    Box(Modifier.fillMaxSize().padding(bottom = 110.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            toast.text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .widthIn(max = 340.dp)
                .background(if (toast.isError) Red else Ink, RoundedCornerShape(24.dp))
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}
