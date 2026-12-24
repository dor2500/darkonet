package com.dorp.darkonet.gate

import android.net.Network
import com.dorp.darkonet.check.Check
import com.dorp.darkonet.check.Finding
import com.dorp.darkonet.check.Level
import com.dorp.darkonet.check.NetworkId
import com.dorp.darkonet.check.Security
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase { OFF, NO_WIFI, CHECKING, HELD, SIGN_IN, DENIED, OPEN, BROKEN }

data class GuardState(
    val phase: Phase = Phase.OFF,
    val id: NetworkId = NetworkId(null, Security.UNKNOWN),
    val findings: List<Finding> = emptyList(),
    val trusted: Boolean = false,
    val approvedByUser: Boolean = false,
    val checkedAt: Long = 0,
    val lockdown: Boolean = false,
    val network: Network? = null,
)

/** Shared between the service, which writes it, and the screens, which read it. */
object Guard {
    val state = MutableStateFlow(GuardState())

    /** Packets other apps tried to send while the gate was shut on this network. */
    val stopped = MutableStateFlow(0L)

    @Volatile
    var screenOpen = false

    fun pending() = Check.entries.map { Finding(it, Level.PENDING, "") }
}
