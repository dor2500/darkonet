package com.dorp.darkonet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dorp.darkonet.gate.GateService
import com.dorp.darkonet.gate.Guard
import com.dorp.darkonet.gate.GuardState
import com.dorp.darkonet.gate.Phase
import com.dorp.darkonet.ui.Actions
import com.dorp.darkonet.ui.App
import com.dorp.darkonet.ui.DarkonetTheme
import com.dorp.darkonet.ui.Local
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {
    private val store by lazy { Store(this) }

    /** Bumped whenever something outside the guard state may have changed. */
    private val refresh = mutableIntStateOf(0)

    private val vpnConsent = registerForActivityResult(StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) GateService.start(this)
    }
    private val permissions = registerForActivityResult(RequestMultiplePermissions()) { askForVpn() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val actions = Actions(
            turnOn = ::turnOn,
            turnOff = { GateService.stop(this) },
            recheck = { GateService.recheck(this) },
            approve = { GateService.approve(this) },
            signIn = { startActivity(Intent(this, PortalActivity::class.java)) },
            pickWifi = { startActivity(Intent(Settings.Panel.ACTION_WIFI)) },
            trust = ::trust,
            clearHistory = { store.clearHistory(); refresh.intValue++ },
            fixLocation = ::fixLocation,
            vpnSettings = { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) },
        )
        setContent {
            val state by Guard.state.collectAsStateWithLifecycle()
            val stopped by Guard.stopped.collectAsStateWithLifecycle()
            val local = remember(state.phase, state.id, refresh.intValue) { local(state) }
            DarkonetTheme { App(state, stopped, local, actions) }
        }
    }

    override fun onResume() {
        super.onResume()
        Guard.screenOpen = true
        refresh.intValue++
        if (!store.enabled) return
        // Starting again from the foreground is what lets the service read the network name.
        if (VpnService.prepare(this) == null) GateService.start(this) else Guard.state.value = GuardState(Phase.BROKEN)
    }

    override fun onPause() {
        Guard.screenOpen = false
        super.onPause()
    }

    private fun local(state: GuardState) = Local(
        stamps = store.stamps,
        trusted = store.trusted.sorted(),
        canTrust = store.canTrust(state.id),
        locationProblem = when {
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) -> "חסרה הרשאת מיקום מדויק"
            !getSystemService(LocationManager::class.java).isLocationEnabled -> "המיקום כבוי בטלפון"
            else -> null
        },
    )

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun turnOn() {
        val missing = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::granted)
        if (missing.isEmpty()) askForVpn() else permissions.launch(missing.toTypedArray())
    }

    /** The guard works without the other permissions, only with fewer answers, so just this one is a must. */
    private fun askForVpn() {
        val consent = VpnService.prepare(this)
        if (consent == null) GateService.start(this) else vpnConsent.launch(consent)
    }

    private fun trust(ssid: String, on: Boolean) {
        store.setTrusted(ssid, on)
        Guard.state.update { if (it.id.ssid == ssid) it.copy(trusted = on && store.canTrust(it.id)) else it }
        refresh.intValue++
    }

    private fun fixLocation() {
        val intent = if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        }
        startActivity(intent)
    }
}
