package com.dorp.darkonet.check

enum class Stage { OFFLINE, ONLINE }

enum class Check(val stage: Stage, val title: String) {
    ENCRYPTION(Stage.OFFLINE, "הצפנת הרשת"),
    TWIN(Stage.OFFLINE, "רשת מתחזה"),
    ADDRESS(Stage.OFFLINE, "כתובת ונתב"),
    PROXY(Stage.OFFLINE, "פרוקסי"),
    CERTS(Stage.OFFLINE, "תעודות זרות בטלפון"),
    DEBUG(Stage.OFFLINE, "ניפוי באגים אלחוטי"),
    PORTAL(Stage.ONLINE, "עמוד כניסה"),
    TAMPER(Stage.ONLINE, "שינוי תוכן בדרך"),
    TLS(Stage.ONLINE, "יירוט חיבור מאובטח"),
    DNS(Stage.ONLINE, "זיוף כתובות אתרים"),
    STRIP(Stage.ONLINE, "ביטול HTTPS"),
}

/** UNKNOWN is a check that could not finish. It holds the gate shut just like WARN does. */
enum class Level { PENDING, PASS, WARN, UNKNOWN, SIGN_IN, FAIL }

data class Finding(val check: Check, val level: Level, val detail: String)

enum class Verdict { PASS, REVIEW, SIGN_IN, DENY }

enum class Security(val label: String, val isProtected: Boolean) {
    OPEN("רשת פתוחה", false),
    OWE("פתוחה עם הצפנה", false),
    WEP("WEP", false),
    WPA2("WPA2", true),
    WPA3("WPA3", true),
    ENTERPRISE("WPA ארגוני", true),
    UNKNOWN("הצפנה לא ידועה", false),
}

data class HttpReply(val code: Int, val location: String?, val body: String)

enum class Handshake { TRUSTED, BAD_CERT, BAD_DATE, UNREACHABLE }

/** Decides what every measurement means. No Android types here, so all of it runs in unit tests. */
object Judge {

    val Level.holdsGate get() = this == Level.WARN || this == Level.UNKNOWN || this == Level.PENDING

    fun verdict(findings: Collection<Finding>): Verdict = when {
        findings.any { it.level == Level.FAIL } -> Verdict.DENY
        findings.any { it.level == Level.SIGN_IN } -> Verdict.SIGN_IN
        // A check that never reported must not count as a pass.
        Check.entries.any { c -> findings.none { it.check == c } } -> Verdict.REVIEW
        findings.any { it.level.holdsGate } -> Verdict.REVIEW
        else -> Verdict.PASS
    }

    fun encryption(security: Security) = when (security) {
        Security.OPEN -> Finding(
            Check.ENCRYPTION, Level.WARN,
            "הרשת פתוחה. מי שנמצא בסביבה יכול לראות לאילו אתרים נכנסים, ולקרוא כל מה שלא עובר ב־HTTPS.",
        )
        Security.WEP -> Finding(Check.ENCRYPTION, Level.FAIL, "הצפנת WEP נפרצת תוך דקות.")
        Security.UNKNOWN -> Finding(Check.ENCRYPTION, Level.UNKNOWN, "הטלפון לא מסר את סוג ההצפנה.")
        Security.OWE -> Finding(Check.ENCRYPTION, Level.PASS, "אין סיסמה, אבל התעבורה באוויר מוצפנת.")
        else -> Finding(Check.ENCRYPTION, Level.PASS, "התעבורה באוויר מוצפנת ב־${security.label}.")
    }

    /**
     * @param nearby security of every access point in range with the same name, or null when the scan is unavailable
     * @param before security this name had on earlier visits
     */
    fun twin(ssid: String?, now: Security, nearby: List<Security>?, before: Security?): Finding {
        fun f(level: Level, detail: String) = Finding(Check.TWIN, level, detail)
        if (ssid == null) return f(Level.UNKNOWN, "אי אפשר לזהות את הרשת בלי הרשאת מיקום ומיקום פעיל.")
        val known = nearby.orEmpty().filter { it != Security.UNKNOWN }
        return when {
            now == Security.OPEN && before?.isProtected == true ->
                f(Level.FAIL, "בביקור קודם הרשת הזאת הייתה מוצפנת, ועכשיו היא פתוחה. ככה נראית רשת מתחזה.")
            now == Security.OPEN && known.any { it.isProtected } ->
                f(Level.FAIL, "יש כאן שתי רשתות באותו שם, אחת מוצפנת ואחת פתוחה, והטלפון על הפתוחה.")
            now.isProtected && known.any { it == Security.OPEN } ->
                f(Level.WARN, "בסביבה משדרת גם רשת פתוחה באותו שם. ייתכן שמישהו מתחזה אליה.")
            known.isEmpty() -> f(Level.UNKNOWN, "רשימת הרשתות בסביבה לא זמינה כרגע.")
            else -> f(Level.PASS, "אין בסביבה רשת אחרת עם אותו שם והצפנה שונה.")
        }
    }

    fun address(addresses: List<String>, gateway: String?, dns: List<String>): Finding {
        fun f(level: Level, detail: String) = Finding(Check.ADDRESS, level, detail)
        return when {
            addresses.none { !it.startsWith("169.254.") && !it.startsWith("fe80") } ->
                f(Level.UNKNOWN, "הרשת לא חילקה לטלפון כתובת תקינה.")
            gateway == null -> f(Level.UNKNOWN, "לא נמצא נתב ברשת.")
            dns.isEmpty() -> f(Level.UNKNOWN, "הרשת לא מסרה שרת DNS.")
            else -> f(Level.PASS, "נתב $gateway, שרת DNS ${dns.first()}.")
        }
    }

    fun proxy(host: String?) = if (host == null) {
        Finding(Check.PROXY, Level.PASS, "אין מתווך מוגדר ברשת.")
    } else {
        Finding(Check.PROXY, Level.WARN, "הגלישה עוברת דרך $host. אם זה לא שרת מוכר, לא להמשיך.")
    }

    fun certs(names: List<String>?) = when {
        names == null -> Finding(Check.CERTS, Level.UNKNOWN, "אי אפשר לקרוא את מאגר התעודות.")
        names.isEmpty() -> Finding(Check.CERTS, Level.PASS, "אין תעודות אבטחה מעבר לאלה של המערכת.")
        else -> Finding(
            Check.CERTS, Level.WARN,
            "מותקנת תעודה של ${names.take(2).joinToString(" ושל ")}. מי שמחזיק בה יכול לפענח חלק מהגלישה.",
        )
    }

    fun debug(wireless: Boolean) = if (wireless) {
        Finding(Check.DEBUG, Level.WARN, "דולק, והטלפון מקבל חיבורים מהרשת. כדאי לכבות באפשרויות המפתחים.")
    } else {
        Finding(Check.DEBUG, Level.PASS, "כבוי.")
    }

    private fun HttpReply.redirects() = code in 300..399 && location != null

    /** [google] should be an empty 204, [mozilla] the word "success". */
    fun portal(google: HttpReply?, mozilla: HttpReply?): Finding {
        fun f(level: Level, detail: String) = Finding(Check.PORTAL, level, detail)
        val signIn = f(Level.SIGN_IN, "הרשת מבקשת לעבור בעמוד משלה לפני הגלישה.")
        return when {
            google == null && mozilla == null -> f(Level.UNKNOWN, "אין תשובה מהאינטרנט.")
            google != null && google.code != 204 && google.code < 400 -> signIn
            mozilla?.redirects() == true || google?.code == 511 || mozilla?.code == 511 -> signIn
            google?.code == 204 || mozilla?.code == 200 -> f(Level.PASS, "אין עמוד כניסה, או שכבר עברתם אותו.")
            else -> f(Level.UNKNOWN, "שרתי הבדיקה החזירו שגיאה.")
        }
    }

    private const val APPLE_PAGE = "<HTML><HEAD><TITLE>Success</TITLE></HEAD><BODY>Success</BODY></HTML>"

    fun tamper(mozilla: HttpReply?, apple: HttpReply?): Finding {
        val intact = listOfNotNull(
            mozilla?.takeIf { it.code == 200 }?.let { it.body.trim() == "success" },
            apple?.takeIf { it.code == 200 }?.let { it.body.filterNot(Char::isWhitespace) == APPLE_PAGE },
        )
        return when {
            intact.any { !it } -> Finding(Check.TAMPER, Level.FAIL, "דף בדיקה הגיע שונה ממה שנשלח. משהו ברשת משכתב תוכן.")
            intact.isEmpty() -> Finding(Check.TAMPER, Level.UNKNOWN, "דפי הבדיקה לא הגיעו.")
            else -> Finding(Check.TAMPER, Level.PASS, "דפי הבדיקה הגיעו בלי שינוי.")
        }
    }

    fun tls(results: Map<String, Handshake>): Finding {
        fun f(level: Level, detail: String) = Finding(Check.TLS, level, detail)
        val forged = results.filterValues { it == Handshake.BAD_CERT }.keys
        val ok = results.values.count { it == Handshake.TRUSTED }
        return when {
            forged.isNotEmpty() -> f(Level.FAIL, "במקום ${forged.first()} ענה מישהו עם תעודה מזויפת. החיבור המאובטח מיורט.")
            results.values.any { it == Handshake.BAD_DATE } ->
                f(Level.FAIL, "תוקף התעודות לא מסתדר עם השעון. לבדוק את התאריך בטלפון ולנסות שוב.")
            ok == 0 -> f(Level.UNKNOWN, "לא נוצר אף חיבור מאובטח.")
            else -> f(Level.PASS, "$ok אתרים הציגו תעודה אמיתית.")
        }
    }

    /** Public resolvers whose own names never move, so any other answer is a lie. */
    val dnsTruth = mapOf(
        "one.one.one.one" to setOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
        "dns.google" to setOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844"),
        "dns.quad9.net" to setOf("9.9.9.9", "149.112.112.112", "2620:fe::9", "2620:fe::fe"),
    )

    /** What ad blockers return for a name they refuse. */
    private val refusals = setOf("0.0.0.0", "::", "127.0.0.1", "::1")

    /**
     * @param answers name to resolved addresses, empty when it did not resolve
     * @param ghostResolved whether a random name that does not exist got an address
     */
    fun dns(answers: Map<String, List<String>>, ghostResolved: Boolean): Finding {
        fun f(level: Level, detail: String) = Finding(Check.DNS, level, detail)
        val real = answers.mapValues { it.value - refusals }.filterValues { it.isNotEmpty() }
        val forged = real.filter { (name, ips) -> !dnsTruth.getValue(name).containsAll(ips) }.keys
        return when {
            forged.isNotEmpty() -> f(Level.FAIL, "הרשת נתנה כתובת שגויה עבור ${forged.first()}. ככה מפנים לאתרים מזויפים.")
            real.isEmpty() -> f(Level.UNKNOWN, "שרת ה־DNS של הרשת לא ענה על שאלות הבדיקה.")
            ghostResolved -> f(Level.WARN, "הרשת ממציאה כתובות לאתרים שלא קיימים, בדרך כלל כדי להציג פרסומות.")
            else -> f(Level.PASS, "${real.size} כתובות ידועות מראש חזרו נכונות.")
        }
    }

    /** Each site must answer plain HTTP by sending the visitor to HTTPS on its own domain. */
    fun strip(replies: Map<String, HttpReply?>): Finding {
        fun f(level: Level, detail: String) = Finding(Check.STRIP, level, detail)
        val answered = replies.filterValues { it != null && it.code < 400 }
        val stripped = answered.filter { (host, reply) ->
            val target = reply!!.location?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?.substring(8)?.substringBefore('/')?.substringBefore(':')?.lowercase()
            !reply.redirects() || !(target == host || target?.endsWith(".$host") == true)
        }.keys
        return when {
            stripped.isNotEmpty() -> f(Level.FAIL, "${stripped.first()} הוגש בלי HTTPS, למרות שהאתר תמיד דורש אותו.")
            answered.isEmpty() -> f(Level.UNKNOWN, "אתרי הבדיקה לא ענו.")
            else -> f(Level.PASS, "אתרים מאובטחים נשארים מאובטחים.")
        }
    }

    /** Reads the capability string of a scan result, such as "[WPA2-PSK-CCMP][ESS]". */
    fun securityOf(capabilities: String) = when {
        "WEP" in capabilities -> Security.WEP
        "EAP" in capabilities -> Security.ENTERPRISE
        "PSK" in capabilities -> Security.WPA2
        "SAE" in capabilities -> Security.WPA3
        "OWE_TRANSITION" in capabilities -> Security.OPEN
        "OWE" in capabilities -> Security.OWE
        else -> Security.OPEN
    }

    /** Java prints IPv6 without "::", so rebuild the short form used in [dnsTruth]. */
    fun shortIp(ip: String): String {
        if (':' !in ip) return ip
        val plain = ip.substringBefore('%').lowercase()
        return if ("::" in plain) plain else plain.replaceFirst(Regex("(^|:)0(:0)+(:|$)"), "::")
    }
}
