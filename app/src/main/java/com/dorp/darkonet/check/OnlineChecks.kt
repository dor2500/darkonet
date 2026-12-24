package com.dorp.darkonet.check

import android.annotation.SuppressLint
import android.net.DnsResolver
import android.net.Network
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Every probe is tied to the Wi-Fi itself, so mobile data can never answer in its place. */
class OnlineChecks(private val network: Network) {

    suspend fun portal(): Finding = coroutineScope {
        val google = async { get("http://connectivitycheck.gstatic.com/generate_204") }
        val mozilla = async { get("http://detectportal.firefox.com/success.txt") }
        Judge.portal(google.await(), mozilla.await())
    }

    /** Runs the rest side by side and reports each result as it lands. */
    suspend fun rest(report: (Finding) -> Unit) {
        coroutineScope {
            launch { report(tamper()) }
            launch { report(tls()) }
            launch { report(dns()) }
            launch { report(strip()) }
        }
    }

    private suspend fun tamper() = coroutineScope {
        val mozilla = async { get("http://detectportal.firefox.com/success.txt") }
        val apple = async { get("http://captive.apple.com/hotspot-detect.html") }
        Judge.tamper(mozilla.await(), apple.await())
    }

    private suspend fun tls() = coroutineScope {
        val hosts = listOf("www.google.com", "github.com", "www.wikipedia.org", "www.cloudflare.com")
        Judge.tls(hosts.zip(hosts.map { async { handshake(it) } }.awaitAll()).toMap())
    }

    private suspend fun dns() = coroutineScope {
        val names = Judge.dnsTruth.keys.toList()
        val answers = names.map { async { resolve(it) } }
        val ghost = async { resolve("zz" + List(18) { ('a'..'z').random() }.joinToString("") + ".com") }
        Judge.dns(names.zip(answers.awaitAll()).toMap(), ghost.await().isNotEmpty())
    }

    private suspend fun strip() = coroutineScope {
        val hosts = listOf("github.com", "wikipedia.org")
        Judge.strip(hosts.zip(hosts.map { async { get("http://$it/") } }.awaitAll()).toMap())
    }

    private suspend fun get(url: String): HttpReply? = bounded {
        val c = network.openConnection(URL(url)) as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = STEP_MS
            c.readTimeout = STEP_MS
            c.setRequestProperty("Accept-Encoding", "identity")
            val code = c.responseCode
            // The real pages are under 100 bytes, so whatever is longer is already a mismatch.
            val body = if (code == 200) c.inputStream.bufferedReader().use { r ->
                val chars = CharArray(4096)
                var size = 0
                while (size < chars.size) {
                    val n = r.read(chars, size, chars.size - size)
                    if (n < 0) break
                    size += n
                }
                String(chars, 0, size)
            } else ""
            HttpReply(code, c.getHeaderField("Location"), body)
        } finally {
            c.disconnect()
        }
    }

    /** Skips Android's DNS cache: old honest answers would hide a resolver that started lying a minute ago. */
    @SuppressLint("WrongConstant") // The flags are bits that combine, but their annotation does not say so.
    private suspend fun lookUp(host: String): List<InetAddress> {
        val result = CompletableDeferred<List<InetAddress>>()
        val callback = object : DnsResolver.Callback<List<InetAddress>> {
            override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                result.complete(answer)
            }

            override fun onError(error: DnsResolver.DnsException) {
                result.complete(emptyList())
            }
        }
        val fresh = DnsResolver.FLAG_NO_CACHE_LOOKUP or DnsResolver.FLAG_NO_CACHE_STORE
        DnsResolver.getInstance().query(network, host, fresh, Runnable::run, null, callback)
        return withTimeoutOrNull(TOTAL_MS) { result.await() }.orEmpty()
    }

    private suspend fun resolve(host: String) = lookUp(host).mapNotNull { it.hostAddress?.let(Judge::shortIp) }

    private suspend fun handshake(host: String): Handshake {
        val address = lookUp(host).firstOrNull() ?: return Handshake.UNREACHABLE
        return bounded { handshake(host, address) } ?: Handshake.UNREACHABLE
    }

    private fun handshake(host: String, address: InetAddress): Handshake =
        try {
            network.socketFactory.createSocket().use { plain ->
                plain.connect(InetSocketAddress(address, 443), STEP_MS)
                plain.soTimeout = STEP_MS
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, 443, true) as SSLSocket
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                Handshake.TRUSTED
            }
        } catch (e: Exception) {
            val causes = generateSequence<Throwable>(e) { it.cause }.take(10).toList()
            when {
                causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException } -> Handshake.BAD_DATE
                causes.any { it is CertificateException || it is CertPathValidatorException || it is SSLPeerUnverifiedException } ->
                    Handshake.BAD_CERT
                else -> Handshake.UNREACHABLE
            }
        }

    /** Blocking socket calls ignore cancellation, so they run detached and we stop waiting for them instead. */
    private suspend fun <T : Any> bounded(block: () -> T): T? {
        val result = CompletableDeferred<T?>()
        detached.launch { result.complete(runCatching(block).getOrNull()) }
        return withTimeoutOrNull(TOTAL_MS) { result.await() }
    }

    private companion object {
        const val STEP_MS = 5_000
        const val TOTAL_MS = 8_000L
        val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
