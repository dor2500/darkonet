package com.dorp.darkonet.check

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.net.Inet4Address
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.X509Certificate

data class NetworkId(val ssid: String?, val security: Security)

/** Reads what the phone already knows about the network, without sending a single packet. */
object OfflineChecks {

    @Suppress("DEPRECATION")
    fun identify(context: Context, caps: NetworkCapabilities?): NetworkId {
        val info = caps?.transportInfo as? WifiInfo ?: context.getSystemService(WifiManager::class.java).connectionInfo
        val ssid = info?.ssid?.takeIf { it != WifiManager.UNKNOWN_SSID && it.isNotBlank() }?.removeSurrounding("\"")
        val reported = if (Build.VERSION.SDK_INT >= 31 && info != null) fromType(info.currentSecurityType) else Security.UNKNOWN
        if (reported != Security.UNKNOWN) return NetworkId(ssid, reported)
        val scanned = scan(context)?.firstOrNull { it.BSSID.equals(info?.bssid, ignoreCase = true) }
        return NetworkId(ssid, scanned?.let { Judge.securityOf(it.capabilities) } ?: Security.UNKNOWN)
    }

    fun run(context: Context, id: NetworkId, link: LinkProperties?, before: Security?): List<Finding> {
        val sameName = freshScan(context)?.filter { name(it) == id.ssid }?.map { Judge.securityOf(it.capabilities) }
        return listOf(
            Judge.encryption(id.security),
            Judge.twin(id.ssid, id.security, sameName, before),
            Judge.address(
                link?.linkAddresses.orEmpty().mapNotNull { it.address.hostAddress },
                ipv4First(link?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway }.filterNot { it.isAnyLocalAddress })
                    .firstOrNull(),
                ipv4First(link?.dnsServers.orEmpty()),
            ),
            Judge.proxy(link?.httpProxy?.let { it.host?.takeIf(String::isNotBlank) ?: it.pacFileUrl.toString() }),
            Judge.certs(userCertificates()),
            Judge.debug(Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1),
        )
    }

    private fun ipv4First(addresses: List<InetAddress>) = addresses.sortedBy { it !is Inet4Address }.mapNotNull { it.hostAddress }

    /** Null when Android withholds the list (no permission, or location is off). */
    @SuppressLint("MissingPermission")
    private fun scan(context: Context): List<ScanResult>? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching { context.getSystemService(WifiManager::class.java).scanResults }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private var lastScan = emptyList<ScanResult>()
    private var lastScanAt = 0L

    /**
     * Android forgets nearby networks after a while, so ask for a new scan when the list is empty.
     * Scans are rationed; when this one is refused, the last list still counts for half an hour.
     */
    @Suppress("DEPRECATION")
    @Synchronized
    private fun freshScan(context: Context): List<ScanResult>? {
        var found = scan(context)
        if (found == null && runCatching { context.getSystemService(WifiManager::class.java).startScan() }.getOrDefault(false)) {
            for (i in 1..SCAN_TRIES) {
                Thread.sleep(500)
                found = scan(context)
                if (found != null) break
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (found != null) {
            lastScan = found
            lastScanAt = now
        }
        return found ?: lastScan.takeIf { it.isNotEmpty() && now - lastScanAt < SCAN_KEPT_MS }
    }

    private const val SCAN_TRIES = 16
    private const val SCAN_KEPT_MS = 30 * 60_000L

    @Suppress("DEPRECATION")
    private fun name(r: ScanResult) =
        if (Build.VERSION.SDK_INT >= 33) r.wifiSsid?.toString()?.removeSurrounding("\"") else r.SSID

    private fun fromType(type: Int) = when (type) {
        WifiInfo.SECURITY_TYPE_OPEN -> Security.OPEN
        WifiInfo.SECURITY_TYPE_OWE -> Security.OWE
        WifiInfo.SECURITY_TYPE_WEP -> Security.WEP
        WifiInfo.SECURITY_TYPE_PSK -> Security.WPA2
        WifiInfo.SECURITY_TYPE_SAE -> Security.WPA3
        WifiInfo.SECURITY_TYPE_EAP, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
        WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT, WifiInfo.SECURITY_TYPE_PASSPOINT_R1_R2,
        WifiInfo.SECURITY_TYPE_PASSPOINT_R3 -> Security.ENTERPRISE
        else -> Security.UNKNOWN
    }

    private fun userCertificates(): List<String>? = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        store.aliases().toList().filter { it.startsWith("user:") }.map { alias ->
            val subject = (store.getCertificate(alias) as? X509Certificate)?.subjectX500Principal?.name.orEmpty()
            Regex("(?:CN|O)=([^,]+)").find(subject)?.groupValues?.get(1) ?: "גורם לא ידוע"
        }
    }.getOrNull()
}
