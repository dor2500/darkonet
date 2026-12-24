package com.dorp.darkonet.gate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.dorp.darkonet.Store

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Store(context).enabled) return
        // Another VPN app may have taken the consent while we were not running. Say so instead of failing silently.
        if (VpnService.prepare(context) == null) GateService.start(context) else GateService.alert(context, Phase.BROKEN)
    }
}
