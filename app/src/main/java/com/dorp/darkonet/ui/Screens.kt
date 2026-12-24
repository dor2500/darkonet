package com.dorp.darkonet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorp.darkonet.BuildConfig
import com.dorp.darkonet.Entry
import com.dorp.darkonet.Stamp
import com.dorp.darkonet.check.Finding
import com.dorp.darkonet.check.Level
import com.dorp.darkonet.check.Stage
import com.dorp.darkonet.gate.GuardState
import com.dorp.darkonet.gate.Phase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything the screens can ask the activity to do. */
class Actions(
    val turnOn: () -> Unit,
    val turnOff: () -> Unit,
    val recheck: () -> Unit,
    val approve: () -> Unit,
    val signIn: () -> Unit,
    val pickWifi: () -> Unit,
    val trust: (String, Boolean) -> Unit,
    val clearHistory: () -> Unit,
    val fixLocation: () -> Unit,
    val vpnSettings: () -> Unit,
)

data class Local(
    val stamps: List<Stamp>,
    val trusted: List<String>,
    val canTrust: Boolean,
    /** Why the network name is hidden from us, or null when it is not. */
    val locationProblem: String?,
)

private enum class Tab(val title: String) { BOOTH("ביקורת"), PASSPORT("חותמות"), SETTINGS("הגדרות") }

@Composable
fun App(state: GuardState, stopped: Long, local: Local, actions: Actions) {
    val inks = LocalInks.current
    var tab by rememberSaveable { mutableStateOf(Tab.BOOTH) }
    Column(Modifier.fillMaxSize().background(inks.paper).guilloche(inks.pattern).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("דרכונט", Modifier.weight(1f).semantics { heading() }, fontFamily = Serif, fontWeight = FontWeight.Black, fontSize = 26.sp)
            val on = state.phase != Phase.OFF && state.phase != Phase.BROKEN
            Text(if (on) "השומר פעיל" else "השומר כבוי", Modifier.padding(end = 10.dp), color = inks.soft, fontSize = 14.sp)
            Switch(
                on, { if (it) actions.turnOn() else actions.turnOff() },
                Modifier.semantics { contentDescription = "שומר הרשת" },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = inks.green, checkedThumbColor = inks.paper, uncheckedTrackColor = inks.paper,
                    uncheckedThumbColor = inks.soft, uncheckedBorderColor = inks.soft,
                ),
            )
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.BOOTH -> Booth(state, stopped, local, actions)
                Tab.PASSPORT -> Passport(local.stamps)
                Tab.SETTINGS -> Settings(local, actions)
            }
        }
        HorizontalDivider(color = inks.line)
        Row(Modifier.fillMaxWidth()) {
            Tab.entries.forEach { t ->
                val selected = t == tab
                Box(
                    Modifier.weight(1f).heightIn(min = 54.dp).selectable(selected, role = Role.Tab) { tab = t },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth(0.5f).height(3.dp).background(inks.ink))
                    Text(t.title, color = if (selected) inks.ink else inks.soft, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun Booth(state: GuardState, stopped: Long, local: Local, actions: Actions) {
    when (state.phase) {
        Phase.OFF -> Message(
            "הטלפון עובר ביקורת גבולות",
            "כשמתחברים ל־Wi-Fi, דרכונט חוסם את האינטרנט לכל האפליקציות, בודק את הרשת ופותח רק כשהיא נקייה, או כשאתם מאשרים מה שנמצא.",
            listOf(
                "VPN" to "זה השער. הוא מקומי, ושום תעבורה לא עוברת דרך שרת.",
                "מיקום" to "אנדרואיד מסתיר בלעדיו את שם הרשת. המיקום עצמו לא נקרא ולא נשמר.",
                "התראות" to "כדי להודיע כשרשת נעצרה.",
            ),
        ) { ActionButton("להפעיל את השומר", onClick = actions.turnOn) }
        Phase.BROKEN -> Message(
            "השומר הפסיק לעבוד",
            "אנדרואיד מאפשר רק VPN אחד בכל רגע, ואפליקציה אחרת תפסה את המקום. עד ההפעלה מחדש אף רשת לא נבדקת.",
        ) { ActionButton("להפעיל מחדש", onClick = actions.turnOn) }
        Phase.NO_WIFI -> Message(
            "אין Wi-Fi כרגע",
            "ברגע שתתחברו לרשת השער ייסגר והבדיקה תתחיל לבד. הגלישה בסלולר לא מושפעת.",
        ) {
            LocationNotice(local, actions)
            ActionButton("לבחור רשת", onClick = actions.pickWifi)
        }
        else -> Inspection(state, stopped, local, actions)
    }
}

@Composable
private fun Message(title: String, text: String, points: List<Pair<String, String>> = emptyList(), action: @Composable () -> Unit) {
    val inks = LocalInks.current
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Spacer(Modifier.height(32.dp))
            Text(title, Modifier.semantics { heading() }, fontFamily = Serif, fontWeight = FontWeight.Black, fontSize = 38.sp, lineHeight = 42.sp)
            Text(text, Modifier.padding(top = 14.dp), fontSize = 18.sp, lineHeight = 27.sp)
            if (points.isNotEmpty()) {
                Text("אנדרואיד יבקש שלושה אישורים:", Modifier.padding(top = 28.dp, bottom = 4.dp), fontWeight = FontWeight.Bold)
                points.forEach { (name, why) ->
                    Column(Modifier.padding(vertical = 7.dp)) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text(why, color = inks.soft, fontSize = 15.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { action() }
    }
}

@Composable
private fun LocationNotice(local: Local, actions: Actions) {
    val inks = LocalInks.current
    if (local.locationProblem == null) return
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = actions.fixLocation).padding(vertical = 8.dp)) {
        Text(local.locationProblem, color = inks.amber, fontWeight = FontWeight.Medium)
        Text("בלי זה אי אפשר לזהות רשת מתחזה. ללחוץ כדי לתקן.", color = inks.soft, fontSize = 14.sp)
    }
}

@Composable
private fun Inspection(state: GuardState, stopped: Long, local: Local, actions: Actions) {
    val inks = LocalInks.current
    val done = state.findings.count { it.level != Level.PENDING }
    val (stamp, color) = when (state.phase) {
        Phase.OPEN -> (if (state.approvedByUser) "אושר בידי הנוסע" else "הכניסה אושרה") to inks.green
        Phase.DENIED -> "הכניסה נדחתה" to inks.red
        Phase.HELD -> "ממתין לאישור" to inks.amber
        Phase.SIGN_IN -> "נדרשת כניסה" to inks.amber
        else -> "בבדיקה" to inks.soft
    }
    val shut = state.phase != Phase.OPEN
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text(
                state.id.ssid ?: "רשת בלי שם", Modifier.padding(top = 10.dp).semantics { heading() },
                fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(if (state.trusted) "${state.id.security.label}, ברשימה המוכרת" else state.id.security.label, color = inks.soft)
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                StampSeal(
                    stamp,
                    if (state.phase == Phase.CHECKING) "$done / ${state.findings.size}" else time(state.checkedAt, "dd.MM.yyyy  HH:mm"),
                    color, inked = state.phase != Phase.CHECKING,
                )
            }
            Text(
                when {
                    !shut && stopped > 0 -> "השער פתוח. בזמן הבדיקה נעצרו ${count(stopped)}."
                    !shut -> "השער פתוח."
                    stopped > 0 -> "השער סגור. עד עכשיו נעצרו ${count(stopped)}."
                    else -> "השער סגור. שום אפליקציה לא יוצאת לרשת."
                },
                fontWeight = FontWeight.Medium,
            )
            if (state.lockdown) Text(
                "האפשרות \"חסימת חיבורים ללא VPN\" דולקת בהגדרות אנדרואיד וחוסמת גם את דרכונט. צריך לכבות אותה.",
                Modifier.padding(top = 8.dp), color = inks.red,
            )
            LocationNotice(local, actions)
            // Once the verdict is in, whatever decided it comes first.
            val stages = if (state.phase == Phase.CHECKING) Stage.entries else Stage.entries.sortedByDescending { stage ->
                state.findings.filter { it.check.stage == stage }.maxOfOrNull { it.level.ordinal } ?: 0
            }
            stages.forEach { Section(if (it == Stage.OFFLINE) "בלי אינטרנט" else "מול האינטרנט", state, it) }
            Mrz(state)
        }
        Column(
            Modifier.background(inks.paper).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state.phase) {
                Phase.HELD -> {
                    Text("האישור תקף עד שמתנתקים מהרשת.", color = inks.soft, fontSize = 14.sp)
                    HoldToApprove(actions.approve)
                    Pair("לבדוק שוב", actions.recheck, "רשת אחרת", actions.pickWifi)
                }
                Phase.DENIED -> {
                    ActionButton("לעבור לרשת אחרת", onClick = actions.pickWifi)
                    ActionButton("לבדוק שוב", filled = false, onClick = actions.recheck)
                }
                Phase.SIGN_IN -> {
                    ActionButton("לעמוד הכניסה של הרשת", onClick = actions.signIn)
                    Pair("לבדוק שוב", actions.recheck, "רשת אחרת", actions.pickWifi)
                }
                Phase.OPEN -> {
                    val ssid = state.id.ssid
                    if (local.canTrust && ssid != null && !state.trusted) {
                        Pair("לבדוק שוב", actions.recheck, "זו רשת מוכרת") { actions.trust(ssid, true) }
                    } else {
                        ActionButton("לבדוק שוב", filled = false, onClick = actions.recheck)
                    }
                }
                else -> ActionButton("רשת אחרת", filled = false, onClick = actions.pickWifi)
            }
        }
    }
}

private fun count(packets: Long) = if (packets == 1L) "ניסיון יציאה אחד" else "${"%,d".format(packets)} ניסיונות יציאה"

@Composable
private fun Pair(first: String, onFirst: () -> Unit, second: String, onSecond: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(first, Modifier.weight(1f), filled = false, onClick = onFirst)
        ActionButton(second, Modifier.weight(1f), filled = false, onClick = onSecond)
    }
}

@Composable
private fun Section(title: String, state: GuardState, stage: Stage) {
    val inks = LocalInks.current
    val rows: List<Finding> = state.findings.filter { it.check.stage == stage }
        .let { if (state.phase == Phase.CHECKING) it else it.sortedByDescending(Finding::level) }
    Text(title, Modifier.padding(top = 26.dp, bottom = 6.dp).semantics { heading() }, fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 21.sp)
    rows.forEach {
        HorizontalDivider(color = inks.line)
        FindingRow(it)
    }
}

/** The machine-readable strip at the foot of a passport page, spelling out this network. */
@Composable
private fun Mrz(state: GuardState) {
    val name = state.id.ssid.orEmpty().uppercase(Locale.ROOT).map { if (it in 'A'..'Z' || it in '0'..'9') it else '<' }
        .joinToString("").ifEmpty { "UNNAMED" }
    val passed = state.findings.count { it.level == Level.PASS }
    val first = "P<NET$name".padEnd(32, '<').take(32)
    val second = "${state.id.security.name}<<${time(state.checkedAt, "yyMMdd")}<<$passed".padEnd(32, '<').take(32)
    Text(
        "$first\n$second", Modifier.fillMaxWidth().padding(vertical = 26.dp).semantics { contentDescription = "" },
        color = LocalInks.current.soft, fontFamily = Mono, fontSize = 14.sp, lineHeight = 21.sp, maxLines = 2,
        softWrap = false, textAlign = TextAlign.Center, style = LocalLtr,
    )
}

@Composable
private fun Passport(stamps: List<Stamp>) {
    val inks = LocalInks.current
    if (stamps.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("הדרכון עוד ריק", fontFamily = Serif, fontWeight = FontWeight.Black, fontSize = 34.sp)
            Text("כל רשת שתיבדק תקבל כאן חותמת.", Modifier.padding(top = 10.dp), fontSize = 18.sp)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        items(stamps) { s ->
            val (label, color) = when (s.entry) {
                Entry.PASSED -> "אושרה" to inks.green
                Entry.APPROVED -> "אושרה על ידכם" to inks.green
                Entry.HELD -> "נעצרה" to inks.amber
                Entry.DENIED -> "נדחתה" to inks.red
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(s.ssid ?: "רשת בלי שם", fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text("${s.security.label}, ${time(s.time, "d.M.yyyy בשעה HH:mm")}", color = inks.soft, fontSize = 14.sp)
                    if (s.note.isNotEmpty()) Text(s.note, color = inks.soft, fontSize = 14.sp)
                }
                Text(label, color = color, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(color = inks.line)
        }
    }
}

@Composable
private fun Settings(local: Local, actions: Actions) {
    val inks = LocalInks.current

    @Composable
    fun title(text: String) =
        Text(text, Modifier.padding(top = 24.dp, bottom = 6.dp).semantics { heading() }, fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 21.sp)

    @Composable
    fun body(text: String) = Text(text, Modifier.padding(bottom = 10.dp), color = inks.soft, fontSize = 15.sp)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        title("רשתות מוכרות")
        body("רשת מוכרת עדיין נבדקת בכל חיבור, אבל אזהרות לא עוצרות אותה. סכנה כן. רק רשת עם סיסמה יכולה להיות מוכרת, כי כל אחד יכול להעתיק שם של רשת פתוחה.")
        if (local.trusted.isEmpty()) Text("עוד אין. אפשר להוסיף ממסך הביקורת אחרי שרשת אושרה.")
        local.trusted.forEach { ssid ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(ssid, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Box(
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { actions.trust(ssid, false) }.padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("להסיר", color = inks.red, fontWeight = FontWeight.Medium) }
            }
            HorizontalDivider(color = inks.line)
        }

        title("שהשומר תמיד יהיה ער")
        body("בהגדרות ה־VPN של אנדרואיד אפשר לסמן את דרכונט כ\"VPN תמיד פעיל\". את \"חסימת חיבורים ללא VPN\" להשאיר כבויה, כי היא חוסמת גם את הבדיקה עצמה.")
        ActionButton("להגדרות VPN", filled = false, onClick = actions.vpnSettings)

        title("מה דרכונט לא יכול להבטיח")
        body("חותמת ירוקה אומרת שאף אחת מ־11 הבדיקות לא מצאה בעיה. היא לא הוכחה שהרשת בטוחה לגמרי: אי אפשר לראות מהטלפון מי מאזין בלי להתערב, ונתב נגוע יכול להתנהג יפה בזמן הבדיקה.")
        body("כשאין שום חיבור השער סגור מראש. כשעוברים ל־Wi-Fi מתוך גלישה בסלולר הוא נסגר רק אחרי שאנדרואיד מדווח על הרשת, ובשבריר השנייה הזה חבילה בודדת יכולה לצאת.")
        body("השומר ו־VPN אחר לא יכולים לעבוד יחד. זו מגבלה של אנדרואיד.")

        title("היסטוריה")
        body("החותמות נשמרות רק בטלפון. מחיקה שלהן מוחקת גם את הזיכרון שעוזר לזהות רשת מתחזה.")
        ActionButton("למחוק את כל החותמות", filled = false, onClick = actions.clearHistory)
        Text("גרסה ${BuildConfig.VERSION_NAME}", Modifier.padding(vertical = 24.dp), color = inks.soft, fontSize = 14.sp)
    }
}

private fun time(at: Long, pattern: String) = SimpleDateFormat(pattern, Locale.ROOT).format(Date(if (at == 0L) System.currentTimeMillis() else at))
