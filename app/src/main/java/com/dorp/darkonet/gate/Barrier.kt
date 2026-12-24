package com.dorp.darkonet.gate

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlin.concurrent.thread

/**
 * The shut gate: a VPN interface that takes every app's packets and drops them.
 * A read in progress would keep the interface alive after close, so a pipe wakes the reader first.
 */
class Barrier(private val tun: ParcelFileDescriptor, onPacket: () -> Unit) {
    private val pipe = Os.pipe()

    private val reader = thread(name = "barrier") {
        val buffer = ByteArray(32 * 1024)
        val packets = StructPollfd().apply { fd = tun.fileDescriptor; events = OsConstants.POLLIN.toShort() }
        val wake = StructPollfd().apply { fd = pipe[0]; events = OsConstants.POLLIN.toShort() }
        try {
            while (true) {
                Os.poll(arrayOf(packets, wake), -1)
                if (wake.revents.toInt() != 0) break
                if (Os.read(tun.fileDescriptor, buffer, 0, buffer.size) > 0) onPacket()
            }
        } catch (_: Exception) {
            // The system took the interface away; GateService.onRevoke reports it.
        } finally {
            runCatching { tun.close() }
            runCatching { Os.close(pipe[0]) }
        }
    }

    fun lift() {
        runCatching { Os.write(pipe[1], byteArrayOf(1), 0, 1) }
        reader.join(1_000)
        runCatching { Os.close(pipe[1]) }
    }
}
