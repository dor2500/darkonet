package com.dorp.darkonet

import com.dorp.darkonet.check.Check
import com.dorp.darkonet.check.Finding
import com.dorp.darkonet.check.Handshake
import com.dorp.darkonet.check.HttpReply
import com.dorp.darkonet.check.Judge
import com.dorp.darkonet.check.Level
import com.dorp.darkonet.check.Security
import com.dorp.darkonet.check.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class JudgeTest {
    private val clean = Check.entries.map { Finding(it, Level.PASS, "") }
    private fun with(check: Check, level: Level) = clean.map { if (it.check == check) it.copy(level = level) else it }

    private val google = HttpReply(204, null, "")
    private val mozilla = HttpReply(200, null, "success\n")
    private val apple = HttpReply(200, null, "<HTML><HEAD><TITLE>Success</TITLE></HEAD><BODY>Success</BODY></HTML>")

    @Test
    fun `only a full clean sheet passes`() {
        assertEquals(Verdict.PASS, Judge.verdict(clean))
        assertEquals(Verdict.REVIEW, Judge.verdict(clean.drop(1)))
        assertEquals(Verdict.REVIEW, Judge.verdict(emptyList()))
        for (check in Check.entries) {
            assertEquals(Verdict.REVIEW, Judge.verdict(with(check, Level.PENDING)))
            assertEquals(Verdict.REVIEW, Judge.verdict(with(check, Level.UNKNOWN)))
            assertEquals(Verdict.REVIEW, Judge.verdict(with(check, Level.WARN)))
            assertEquals(Verdict.DENY, Judge.verdict(with(check, Level.FAIL)))
        }
    }

    @Test
    fun `danger outranks a login page`() {
        val both = with(Check.PORTAL, Level.SIGN_IN).map { if (it.check == Check.TWIN) it.copy(level = Level.FAIL) else it }
        assertEquals(Verdict.DENY, Judge.verdict(both))
        assertEquals(Verdict.SIGN_IN, Judge.verdict(with(Check.PORTAL, Level.SIGN_IN)))
    }

    @Test
    fun `encryption levels`() {
        assertEquals(Level.WARN, Judge.encryption(Security.OPEN).level)
        assertEquals(Level.FAIL, Judge.encryption(Security.WEP).level)
        assertEquals(Level.UNKNOWN, Judge.encryption(Security.UNKNOWN).level)
        for (s in listOf(Security.OWE, Security.WPA2, Security.WPA3, Security.ENTERPRISE)) assertEquals(Level.PASS, Judge.encryption(s).level)
    }

    @Test
    fun `evil twins`() {
        fun twin(now: Security, nearby: List<Security>?, before: Security? = null) = Judge.twin("Cafe", now, nearby, before).level
        assertEquals(Level.PASS, twin(Security.OPEN, listOf(Security.OPEN, Security.OPEN)))
        assertEquals(Level.PASS, twin(Security.WPA2, listOf(Security.WPA2, Security.WPA3)))
        assertEquals(Level.FAIL, twin(Security.OPEN, listOf(Security.OPEN, Security.WPA2)))
        assertEquals(Level.WARN, twin(Security.WPA2, listOf(Security.WPA2, Security.OPEN)))
        assertEquals(Level.FAIL, twin(Security.OPEN, listOf(Security.OPEN), before = Security.WPA2))
        assertEquals(Level.UNKNOWN, twin(Security.WPA2, null))
        assertEquals(Level.UNKNOWN, Judge.twin(null, Security.WPA2, listOf(Security.WPA2), null).level)
        // A hotspot that moves between open and encrypted-open is an upgrade, not an attack.
        assertEquals(Level.PASS, twin(Security.OPEN, listOf(Security.OPEN, Security.OWE), before = Security.OWE))
    }

    @Test
    fun `scan capability strings`() {
        assertEquals(Security.WPA2, Judge.securityOf("[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals(Security.WPA3, Judge.securityOf("[RSN-SAE-CCMP][ESS][MFPR]"))
        assertEquals(Security.ENTERPRISE, Judge.securityOf("[RSN-EAP/SHA1-CCMP][ESS]"))
        assertEquals(Security.WEP, Judge.securityOf("[WEP][ESS]"))
        assertEquals(Security.OWE, Judge.securityOf("[RSN-OWE-CCMP][ESS]"))
        assertEquals(Security.OPEN, Judge.securityOf("[RSN-OWE_TRANSITION-CCMP][ESS]"))
        assertEquals(Security.OPEN, Judge.securityOf("[ESS]"))
    }

    @Test
    fun `address needs an ip, a gateway and a resolver`() {
        assertEquals(Level.PASS, Judge.address(listOf("fe80::1", "192.168.1.20"), "192.168.1.1", listOf("192.168.1.1")).level)
        assertEquals(Level.UNKNOWN, Judge.address(listOf("fe80::1", "169.254.3.4"), "192.168.1.1", listOf("1.1.1.1")).level)
        assertEquals(Level.UNKNOWN, Judge.address(listOf("10.0.0.2"), null, listOf("1.1.1.1")).level)
        assertEquals(Level.UNKNOWN, Judge.address(listOf("10.0.0.2"), "10.0.0.1", emptyList()).level)
    }

    @Test
    fun `login pages`() {
        assertEquals(Level.PASS, Judge.portal(google, mozilla).level)
        assertEquals(Level.PASS, Judge.portal(google, null).level)
        assertEquals(Level.UNKNOWN, Judge.portal(null, null).level)
        assertEquals(Level.UNKNOWN, Judge.portal(HttpReply(500, null, ""), null).level)
        assertEquals(Level.SIGN_IN, Judge.portal(HttpReply(302, "http://10.0.0.1/login", ""), null).level)
        assertEquals(Level.SIGN_IN, Judge.portal(HttpReply(200, null, "<html>"), mozilla).level)
        assertEquals(Level.SIGN_IN, Judge.portal(HttpReply(511, null, ""), null).level)
        // A hotspot that lets only Google's check through is still a login page.
        assertEquals(Level.SIGN_IN, Judge.portal(google, HttpReply(302, "http://10.0.0.1/login", "")).level)
    }

    @Test
    fun `rewritten pages`() {
        assertEquals(Level.PASS, Judge.tamper(mozilla, apple).level)
        assertEquals(Level.PASS, Judge.tamper(null, apple).level)
        assertEquals(Level.UNKNOWN, Judge.tamper(null, null).level)
        assertEquals(Level.FAIL, Judge.tamper(mozilla.copy(body = "success<script src=ad.js></script>"), apple).level)
        assertEquals(Level.FAIL, Judge.tamper(mozilla, apple.copy(body = apple.body + "<script/>")).level)
    }

    @Test
    fun `one forged certificate is enough`() {
        fun tls(vararg h: Handshake) = Judge.tls(h.withIndex().associate { "site${it.index}" to it.value }).level
        assertEquals(Level.PASS, tls(Handshake.TRUSTED, Handshake.UNREACHABLE))
        assertEquals(Level.FAIL, tls(Handshake.TRUSTED, Handshake.TRUSTED, Handshake.BAD_CERT))
        assertEquals(Level.FAIL, tls(Handshake.BAD_DATE, Handshake.BAD_DATE))
        assertEquals(Level.UNKNOWN, tls(Handshake.UNREACHABLE, Handshake.UNREACHABLE))
    }

    @Test
    fun `dns answers`() {
        val good = mapOf("one.one.one.one" to listOf("1.0.0.1", "1.1.1.1"), "dns.google" to listOf("8.8.8.8"), "dns.quad9.net" to emptyList())
        assertEquals(Level.PASS, Judge.dns(good, false).level)
        assertEquals(Level.WARN, Judge.dns(good, true).level)
        assertEquals(Level.FAIL, Judge.dns(good + ("dns.google" to listOf("8.8.8.8", "10.0.0.5")), false).level)
        // An ad blocker that refuses the name is not a forger.
        assertEquals(Level.PASS, Judge.dns(good + ("dns.google" to listOf("0.0.0.0")), false).level)
        assertEquals(Level.UNKNOWN, Judge.dns(good.mapValues { emptyList<String>() }, false).level)
    }

    @Test
    fun `java ipv6 spelling matches the known answers`() {
        assertEquals("2606:4700:4700::1111", Judge.shortIp("2606:4700:4700:0:0:0:0:1111"))
        assertEquals("2620:fe::fe", Judge.shortIp("2620:fe:0:0:0:0:0:fe"))
        assertEquals("::1", Judge.shortIp("0:0:0:0:0:0:0:1"))
        assertEquals("1.1.1.1", Judge.shortIp("1.1.1.1"))
    }

    @Test
    fun `https downgrade`() {
        fun strip(reply: HttpReply?) = Judge.strip(mapOf("github.com" to reply)).level
        assertEquals(Level.PASS, strip(HttpReply(301, "https://github.com/", "")))
        assertEquals(Level.PASS, strip(HttpReply(301, "https://www.github.com/", "")))
        assertEquals(Level.FAIL, strip(HttpReply(200, null, "<html>")))
        assertEquals(Level.FAIL, strip(HttpReply(302, "http://github.com/", "")))
        assertEquals(Level.FAIL, strip(HttpReply(302, "https://github.com.evil.example/", "")))
        assertEquals(Level.FAIL, strip(HttpReply(302, "https://evilgithub.com/", "")))
        assertEquals(Level.UNKNOWN, strip(HttpReply(503, null, "")))
        assertEquals(Level.UNKNOWN, strip(null))
    }
}
