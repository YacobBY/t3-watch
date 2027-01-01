package dev.leynier.wearcode.ui

import android.app.RemoteInput
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.input.RemoteInputIntentHelper
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.client.ConnectionStatus
import dev.leynier.wearcode.core.domain.SnoozePreset
import dev.leynier.wearcode.core.domain.ThreadStatus
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Colour carries state only: amber waits for the user, blue is a result not read yet, green is running, red failed.
val Accent = Color(0xFFFFB74D)
val UnreadColor = Color(0xFFA8C7FA)
val WorkingColor = Color(0xFF7DD3A0)
val ErrorColor = Color(0xFFF28B82)
val Muted = Color(0xFFA9ADB6)
val UrgentContainer = Color(0xFF3A290F)
val CodeContainer = Color(0xFF17191D)
val UserBubble = Color(0xFF18212F)

/**
 * Quiet near-black surfaces on the OLED panel and one bright colour, kept for the single main
 * action of a screen (Dictate, Start, Allow once).
 */
private val WatchColors = androidx.wear.compose.material3.ColorScheme(
    primary = Color(0xFFA8C7FA),
    primaryDim = Color(0xFF86A9E8),
    primaryContainer = Color(0xFF1E3A66),
    onPrimary = Color(0xFF071E3D),
    onPrimaryContainer = Color(0xFFD7E3FF),
    surfaceContainerLow = Color(0xFF121316),
    surfaceContainer = Color(0xFF1D1F24),
    surfaceContainerHigh = Color(0xFF292C32),
    onSurface = Color(0xFFF1F2F5),
    onSurfaceVariant = Color(0xFFA9ADB6),
    outline = Color(0xFF555A64),
    outlineVariant = Color(0xFF33363D),
)

@Composable
fun statusText(status: ThreadStatus): String = stringResource(
    when (status) {
        ThreadStatus.Approval -> R.string.status_approval
        ThreadStatus.Input -> R.string.status_input
        ThreadStatus.GuestRequest -> R.string.status_guest
        ThreadStatus.BlockedOnThread -> R.string.status_blocked
        ThreadStatus.Working -> R.string.status_working
        ThreadStatus.Waiting -> R.string.status_waiting
        ThreadStatus.Limited -> R.string.status_limited
        ThreadStatus.Failed -> R.string.status_failed
        ThreadStatus.Ready -> R.string.status_ready
    },
)

fun statusColor(status: ThreadStatus): Color = when {
    status.needsAttention -> Accent
    status == ThreadStatus.Working || status == ThreadStatus.BlockedOnThread -> WorkingColor
    status == ThreadStatus.Failed || status == ThreadStatus.Limited -> ErrorColor
    else -> Muted
}

@Composable
fun StatusDot(color: Color) {
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

@Composable
fun connectionText(status: ConnectionStatus): String = stringResource(
    when (status) {
        ConnectionStatus.Live -> R.string.conn_live
        ConnectionStatus.Connecting -> R.string.conn_connecting
        ConnectionStatus.Offline -> R.string.conn_offline
        ConnectionStatus.AuthExpired -> R.string.conn_auth
        ConnectionStatus.Incompatible -> R.string.conn_incompatible
        ConnectionStatus.Stopped -> R.string.conn_stopped
    },
)

@Composable
fun relativeTime(epochMs: Long): String =
    if (System.currentTimeMillis() - epochMs < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
    else DateUtils.getRelativeTimeSpanString(epochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

fun approvalKindRes(kind: String): Int = when (kind) {
    "command" -> R.string.approval_command
    "file-read" -> R.string.approval_file_read
    "file-change" -> R.string.approval_file_change
    "mcp-elicitation" -> R.string.approval_mcp
    else -> R.string.approval_permission
}

@Composable
fun approvalKindText(kind: String): String = stringResource(approvalKindRes(kind))

@Composable
fun decisionText(decision: String): String = stringResource(
    when (decision) {
        "accept" -> R.string.decision_accept
        "acceptForSession" -> R.string.decision_accept_session
        "acceptAlways" -> R.string.decision_accept_always
        "decline" -> R.string.decision_decline
        else -> R.string.decision_cancel
    },
)

@Composable
fun modeText(mode: String): String = stringResource(
    when (mode) {
        "approval-required" -> R.string.mode_approval_required
        "auto-accept-edits" -> R.string.mode_auto_accept_edits
        "auto" -> R.string.mode_auto
        else -> R.string.mode_full_access
    },
)

@Composable
fun snoozeText(preset: SnoozePreset, wakeAt: ZonedDateTime): String {
    val time = wakeAt.format(DateTimeFormatter.ofPattern("HH:mm", currentLocale()))
    return when (preset) {
        is SnoozePreset.After -> {
            val span = if (preset.minutes % 60 == 0) stringResource(R.string.snooze_hours, preset.minutes / 60)
            else stringResource(R.string.snooze_minutes, preset.minutes)
            "$span · $time"
        }
        is SnoozePreset.At -> wakeAt.format(DateTimeFormatter.ofPattern("EEE HH:mm", currentLocale()))
    }
}

/** Agent messages are markdown; the watch shows plain text. */
fun plainText(markdown: String, limit: Int = 600): Pair<String, Boolean> {
    val text = markdown
        .replace(Regex("```[\\s\\S]*?```"), " … ")
        .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        // Tables: drop the |---| rule, turn cell borders into separators.
        .replace(Regex("(?m)^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$\\n?"), "")
        .replace(Regex("(?m)^\\s*\\|\\s*|\\s*\\|\\s*$"), "")
        .replace(Regex("\\s*\\|\\s*"), " · ")
        .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+\\.)\\s+"), "")
        .replace(Regex("[*_`~]{1,3}"), "")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
    return if (text.length <= limit) text to false else text.take(limit).trimEnd() + "…" to true
}

private const val INPUT_KEY = "wearcode_text"

/** Opens the system input (voice, keyboard, or typing on the phone) and returns the text. */
@Composable
fun rememberTextInput(label: String, onResult: (String) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(INPUT_KEY)?.toString()?.trim()
        if (!text.isNullOrEmpty()) callback.value(text)
    }
    return {
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(RemoteInput.Builder(INPUT_KEY).setLabel(label).build()))
        launcher.launch(intent)
    }
}

/** How long ago, as short as the locale allows ("5m", "3h", "2d"); null for less than a minute, which is not worth the room. */
@Composable
fun shortAge(instant: java.time.Instant, now: java.time.Instant): String? {
    val minutes = java.time.Duration.between(instant, now).toMinutes()
    if (minutes < 1) return null
    val (amount, unit) = when {
        minutes < 60 -> minutes to android.icu.util.MeasureUnit.MINUTE
        minutes < 24 * 60 -> minutes / 60 to android.icu.util.MeasureUnit.HOUR
        else -> minutes / (24 * 60) to android.icu.util.MeasureUnit.DAY
    }
    return android.icu.text.MeasureFormat.getInstance(currentLocale(), android.icu.text.MeasureFormat.FormatWidth.NARROW)
        .format(android.icu.util.Measure(amount, unit))
}

/** A tap on the wrist when an action lands or fails, so the result is felt without looking. */
@Composable
fun FeedbackHaptics(feedback: Feedback?) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.LaunchedEffect(feedback) {
        when (feedback) {
            is Feedback.Done -> view.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            is Feedback.Failed -> view.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
            else -> Unit
        }
    }
}

/** The UI locale, read so Compose recomposes when it changes. */
@Composable
fun currentLocale(): java.util.Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

/**
 * Every button label in the app: centred, so one-line and wrapped labels line up the same way
 * on a round screen.
 */
@Composable
fun Centered(
    text: String,
    maxLines: Int = Int.MAX_VALUE,
    color: Color = Color.Unspecified,
    style: androidx.compose.ui.text.TextStyle = androidx.wear.compose.material3.LocalTextStyle.current,
) {
    androidx.wear.compose.material3.Text(
        text,
        maxLines = maxLines,
        color = color,
        style = style,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The app theme with Wear's type scale shrunk or grown by the user's text size. Buttons, rows and
 * messages all read these styles, so one setting sizes everything.
 */
@Composable
fun WearTheme(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val size = DisplayPrefs.textSize.value ?: DisplayPrefs.currentTextSize(context)
    val base = androidx.wear.compose.material3.Typography()
    fun androidx.compose.ui.text.TextStyle.scaled() = copy(
        fontSize = fontSize * size.scale,
        lineHeight = if (lineHeight.isSp) lineHeight * size.scale else lineHeight,
    )
    val typography = base.copy(
        displayLarge = base.displayLarge.scaled(),
        displayMedium = base.displayMedium.scaled(),
        displaySmall = base.displaySmall.scaled(),
        titleLarge = base.titleLarge.scaled(),
        titleMedium = base.titleMedium.scaled(),
        titleSmall = base.titleSmall.scaled(),
        labelLarge = base.labelLarge.scaled(),
        labelMedium = base.labelMedium.scaled(),
        labelSmall = base.labelSmall.scaled(),
        bodyLarge = base.bodyLarge.scaled(),
        bodyMedium = base.bodyMedium.scaled(),
        bodySmall = base.bodySmall.scaled(),
        bodyExtraSmall = base.bodyExtraSmall.scaled(),
    )
    androidx.wear.compose.material3.MaterialTheme(colorScheme = WatchColors, typography = typography) {
        androidx.compose.runtime.CompositionLocalProvider(LocalMessageSize provides size, content = content)
    }
}
