package com.dorp.darkonet.gate

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.dorp.darkonet.Entry
import com.dorp.darkonet.MainActivity
import com.dorp.darkonet.R
import com.dorp.darkonet.Stamp
import com.dorp.darkonet.Store
import com.dorp.darkonet.check.Check
import com.dorp.darkonet.check.Finding
import com.dorp.darkonet.check.Judge
import com.dorp.darkonet.check.Judge.holdsGate
import com.dorp.darkonet.check.Level
import com.dorp.darkonet.check.OfflineChecks
import com.dorp.darkonet.check.OnlineChecks
import com.dorp.darkonet.check.Verdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Watches for Wi-Fi. The moment one connects the gate shuts, and it opens only on a clean result
 * or when the user approves what was found.
 */
class GateService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { Store(this) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    private val main = Handler(Looper.getMainLooper())
    private var callback: NetworkCallback? = null
    private var callbackSeesLocation = false
    private var barrier: Barrier? = null

    private var network: Network? = null
    private var caps: NetworkCapabilities? = null
    private var link: LinkProperties? = null
    private var approved = emptySet<Check>()
    private var stamped = false
    private var checkJob: Job? = null

    /** Mobile data and cables: networks the guard leaves alone. */
    private val others = mutableSetOf<Network>()
    private val othersCallback = object : NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
            if (!c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && others.add(n)) settle()
        }

        override fun onLost(n: Network) {
            if (others.remove(n)) settle()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            shutDown(Phase.BROKEN)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_OFF -> {
                store.enabled = false
                shutDown(Phase.OFF)
                return START_NOT_STICKY
            }
            ACTION_RECHECK -> check(quiet = false)
            ACTION_APPROVE -> approve()
            else -> store.enabled = true
        }
        watch()
        return START_STICKY
    }

    private fun watch() {
        val seesLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // After a reboot the name stays hidden until the app is opened, so a held network gets a second look then.
        val state = Guard.state.value
        val nameless = seesLocation && state.id.ssid == null && state.phase in listOf(Phase.HELD, Phase.DENIED)
        if (callback != null && seesLocation == callbackSeesLocation && !nameless) return
        if (callback == null) {
            val internet = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            connectivity.registerNetworkCallback(internet, othersCallback, main)
            // Give the networks that already exist a second to be reported.
            scope.launch { delay(1_000); settle() }
        }
        callback?.let(connectivity::unregisterNetworkCallback)
        network = null
        callbackSeesLocation = seesLocation
        if (Guard.state.value.phase in listOf(Phase.OFF, Phase.BROKEN)) publish(GuardState(Phase.NO_WIFI))

        // Android includes the network name only when asked, and only from version 12.
        val cb = if (Build.VERSION.SDK_INT >= 31) {
            object : NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(n: Network) = arrived(n)
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = described(n, c)
                override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) = linked(n, l)
                override fun onLost(n: Network) = left(n)
            }
        } else {
            object : NetworkCallback() {
                override fun onAvailable(n: Network) = arrived(n)
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = described(n, c)
                override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) = linked(n, l)
                override fun onLost(n: Network) = left(n)
            }
        }
        callback = cb
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, cb, main)
    }

    /**
     * Between Wi-Fi networks: with no connection at all the gate shuts ahead of time, so the next Wi-Fi
     * finds it already closed. It costs nothing, and mobile data opens it again.
     */
    private fun settle() {
        if (callback == null || network != null) return
        if (others.isEmpty()) shutGate() else liftGate()
    }

    private fun arrived(n: Network) {
        if (n == network) return
        val started = SystemClock.elapsedRealtime()
        network = n
        caps = null
        link = null
        approved = emptySet()
        stamped = false
        Guard.stopped.value = 0
        val early = barrier != null
        check(quiet = false)
        Log.i(TAG, if (early) "gate was already shut" else "gate shut ${SystemClock.elapsedRealtime() - started} ms after Wi-Fi was reported")
    }

    private fun described(n: Network, c: NetworkCapabilities) {
        if (n == network) caps = c
    }

    private fun linked(n: Network, l: LinkProperties) {
        if (n != network) return
        val previous = link
        link = l
        // Someone swapped the resolver or the proxy in the middle of a session: start over.
        if (previous != null && (previous.dnsServers.toSet() != l.dnsServers.toSet() || previous.httpProxy != l.httpProxy)) {
            approved = emptySet()
            check(quiet = false)
        }
    }

    private fun left(n: Network) {
        if (n != network) return
        checkJob?.cancel()
        network = null
        settle()
        notifications.cancel(ALERT_ID)
        if (callback != null) publish(GuardState(Phase.NO_WIFI))
    }

    /** A quiet check runs behind an open gate and shuts it only if something new turns up. */
    private fun check(quiet: Boolean) {
        val n = network ?: return
        checkJob?.cancel()
        if (!quiet && !shutGate()) return
        checkJob = scope.launch {
            // Android sends both right after onAvailable; give them a moment.
            repeat(40) { if (caps == null || link == null) delay(50) }
            val id = withContext(Dispatchers.IO) { OfflineChecks.identify(this@GateService, caps) }
            val results = Guard.pending().associateBy { it.check }.toMutableMap()
            fun report(f: Finding) {
                results[f.check] = f
                if (!quiet) Guard.state.update { it.copy(findings = results.values.toList()) }
            }
            if (!quiet) {
                publish(
                    GuardState(
                        Phase.CHECKING, id, results.values.toList(),
                        trusted = store.isTrusted(id), lockdown = isLockdownEnabled, network = n,
                    ),
                )
            }

            withContext(Dispatchers.IO) { OfflineChecks.run(this@GateService, id, link, store.securityBefore(id.ssid)) }
                .forEach(::report)
            val online = OnlineChecks(n)
            val portal = online.portal()
            report(portal)
            if (portal.level == Level.PASS) {
                online.rest(::report)
            } else {
                val why = if (portal.level == Level.SIGN_IN) "ייבדק אחרי הכניסה." else "אין אינטרנט ברשת, אז אי אפשר לבדוק."
                results.values.filter { it.level == Level.PENDING }.forEach { report(Finding(it.check, Level.UNKNOWN, why)) }
            }
            decide(results.values.toList(), quiet)
        }
    }

    private fun decide(findings: List<Finding>, quiet: Boolean) {
        val state = Guard.state.value
        // A single timeout must not cut a session that already passed.
        val holding = findings.filter { it.level.holdsGate && !(quiet && it.level == Level.UNKNOWN) }.map { it.check }
        val verdict = Judge.verdict(findings)
        val phase = when {
            verdict == Verdict.DENY -> Phase.DENIED
            verdict == Verdict.SIGN_IN -> Phase.SIGN_IN
            state.trusted || approved.containsAll(holding) -> Phase.OPEN
            else -> Phase.HELD
        }
        val now = System.currentTimeMillis()
        if (quiet && phase == Phase.OPEN) {
            Guard.state.update { it.copy(checkedAt = now) }
            return keepWatching()
        }
        val byUser = phase == Phase.OPEN && verdict != Verdict.PASS && !state.trusted
        if (phase == Phase.OPEN) liftGate() else if (!shutGate()) return
        publish(state.copy(phase = phase, findings = findings, approvedByUser = byUser, checkedAt = now))
        val entry = when (phase) {
            Phase.OPEN -> if (byUser) Entry.APPROVED else Entry.PASSED
            Phase.DENIED -> Entry.DENIED
            else -> Entry.HELD
        }
        val note = findings.filter { it.level != Level.PASS }.sortedByDescending { it.level }.joinToString { it.check.title }
        store.add(Stamp(state.id.ssid, state.id.security, entry, now, note), sameVisit = stamped)
        stamped = true
        if (phase == Phase.OPEN) {
            notifications.cancel(ALERT_ID)
            keepWatching()
        } else {
            // The open screen already shows all of this.
            if (!Guard.screenOpen) alert(this, phase)
        }
    }

    private fun approve() {
        val state = Guard.state.value
        if (state.phase != Phase.HELD) return
        approved = state.findings.filter { it.level.holdsGate }.map { it.check }.toSet()
        decide(state.findings, quiet = false)
    }

    private fun keepWatching() {
        checkJob = scope.launch {
            delay(REPEAT_MS)
            // check() replaces this job, so it has to run outside of it.
            scope.launch { check(quiet = true) }
        }
    }

    /** False when Android refuses, which means another VPN app has taken the slot. */
    private fun shutGate(): Boolean {
        if (barrier != null) return true
        val tun = runCatching {
            Builder()
                .setSession(getString(R.string.app_name))
                .addAddress("10.215.0.1", 32)
                .addAddress("fd15:da2c::1", 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                // A resolver inside the tunnel, otherwise lookups would still leave through the Wi-Fi.
                .addDnsServer("10.215.0.2")
                .addDisallowedApplication(packageName)
                .setMetered(false)
                .setConfigureIntent(openApp(this))
                .establish()
        }.onFailure { Log.e(TAG, "establish failed", it) }.getOrNull()
        if (tun == null) {
            shutDown(Phase.BROKEN)
            return false
        }
        barrier = Barrier(tun) { Guard.stopped.update { it + 1 } }
        return true
    }

    private fun liftGate() {
        barrier?.lift()
        barrier = null
    }

    override fun onRevoke() = shutDown(Phase.BROKEN)

    private fun shutDown(phase: Phase) {
        checkJob?.cancel()
        stopWatching()
        network = null
        liftGate()
        Guard.state.value = GuardState(phase)
        notifications.cancel(ALERT_ID)
        if (phase == Phase.BROKEN) alert(this, phase)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopWatching() {
        if (callback == null) return
        callback?.let(connectivity::unregisterNetworkCallback)
        connectivity.unregisterNetworkCallback(othersCallback)
        callback = null
        others.clear()
    }

    override fun onDestroy() {
        stopWatching()
        liftGate()
        scope.cancel()
        if (Guard.state.value.phase != Phase.BROKEN) Guard.state.value = GuardState()
        super.onDestroy()
    }

    private fun publish(state: GuardState) {
        Guard.state.value = state
        notifications.notify(STATUS_ID, status())
    }

    /** False when the VPN consent is gone, because then Android refuses this kind of service altogether. */
    private fun goForeground(): Boolean {
        createChannels(this)
        val exempt = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        // After a reboot Android refuses the location type until the app is opened; the gate must still run.
        return listOf(exempt or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, exempt).any { type ->
            runCatching { startForeground(STATUS_ID, status(), type) }.isSuccess
        }
    }

    private fun status(): Notification {
        val state = Guard.state.value
        val name = state.id.ssid ?: "הרשת"
        val title = when (state.phase) {
            Phase.CHECKING -> "השער סגור, בודק את $name"
            Phase.OPEN -> "הכניסה אושרה: $name"
            Phase.HELD, Phase.SIGN_IN, Phase.DENIED -> "השער סגור: $name"
            else -> "השומר מחכה לרשת הבאה"
        }
        return Notification.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle(title)
            .setContentIntent(openApp(this))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "Darkonet"
        private const val STATUS_CHANNEL = "status"
        private const val ALERT_CHANNEL = "alert"
        private const val STATUS_ID = 1
        private const val ALERT_ID = 2
        private const val REPEAT_MS = 5 * 60_000L
        private const val ACTION_OFF = "off"
        private const val ACTION_RECHECK = "recheck"
        private const val ACTION_APPROVE = "approve"

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        private fun createChannels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(STATUS_CHANNEL, "מצב השער", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ALERT_CHANNEL, "רשת שנעצרה", NotificationManager.IMPORTANCE_HIGH),
            ),
        )

        fun alert(context: Context, phase: Phase) {
            val name = Guard.state.value.id.ssid ?: "הרשת"
            val (title, text) = when (phase) {
                Phase.DENIED -> "הכניסה ל־$name נדחתה" to "נמצאה סכנה. האינטרנט חסום עד שעוברים לרשת אחרת."
                Phase.SIGN_IN -> "נדרשת כניסה ל־$name" to "אפשר לעבור את עמוד הכניסה מתוך דרכונט, כששאר האפליקציות חסומות."
                Phase.BROKEN -> "השומר הפסיק לעבוד" to "אפליקציית VPN אחרת תפסה את מקומו. צריך להפעיל אותו מחדש."
                else -> "השער נסגר מול $name" to "יש ממצאים שצריך לאשר לפני הגלישה."
            }
            createChannels(context)
            context.getSystemService(NotificationManager::class.java).notify(
                ALERT_ID,
                Notification.Builder(context, ALERT_CHANNEL)
                    .setSmallIcon(R.drawable.ic_status)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(openApp(context))
                    .setAutoCancel(true)
                    .build(),
            )
        }

        private fun send(context: Context, action: String?) {
            context.startForegroundService(Intent(context, GateService::class.java).setAction(action))
        }

        fun start(context: Context) = send(context, null)
        fun stop(context: Context) = send(context, ACTION_OFF)
        fun recheck(context: Context) = send(context, ACTION_RECHECK)
        fun approve(context: Context) = send(context, ACTION_APPROVE)
    }
}
