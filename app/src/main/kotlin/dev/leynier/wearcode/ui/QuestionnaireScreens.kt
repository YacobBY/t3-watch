package dev.leynier.wearcode.ui

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.auth.VoiceMode
import dev.leynier.wearcode.core.auth.VoiceRequest
import dev.leynier.wearcode.core.domain.Questionnaire
import dev.leynier.wearcode.core.domain.TimelineEntry
import dev.leynier.wearcode.data.AnswerSheet
import dev.leynier.wearcode.data.PageResult
import dev.leynier.wearcode.pages
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun rememberPage(environmentId: String, threadId: String, pageId: String, live: Boolean, anySize: Boolean): PageResult? {
    val pages = LocalContext.current.pages
    var result by remember(pageId) { mutableStateOf(pages.cached(pageId)) }
    LaunchedEffect(pageId, live, anySize) {
        if (result is PageResult.Read) return@LaunchedEffect
        result = null
        result = pages.load(environmentId, threadId, pageId, anySize)
    }
    return result
}

/** Below an agent's last answer, for a page with questions nobody has replied to yet. Shows nothing for other pages. */
@Composable
fun AnswerQuestionsButton(nav: NavHostController, environmentId: String, threadId: String, page: TimelineEntry.Page, live: Boolean) {
    var anySize by remember(page.pageId) { mutableStateOf(false) }
    val open = { nav.navigate(Routes.questions(environmentId, threadId, page.pageId, page.title)) }
    when (val result = rememberPage(environmentId, threadId, page.pageId, live, anySize)) {
        null -> CircularProgressIndicator(Modifier.size(20.dp))
        is PageResult.Read -> if (result.questionnaire != null) Button(
            onClick = open,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.answer_questions), maxLines = 2) },
            secondaryLabel = { Text("${result.questionnaire.questions.size} · ${page.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        is PageResult.Large -> FilledTonalButton(
            onClick = { anySize = true },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            secondaryLabel = { Text(stringResource(R.string.picture_load, Formatter.formatShortFileSize(LocalContext.current, result.bytes)), color = Muted) },
        )
        PageResult.Failed -> Unit
    }
}

/** A page's questions, one to a screen: swipe or answer to go on, and send them together at the end. */
@Composable
fun QuestionnaireScreen(nav: NavHostController, environmentId: String, threadId: String, pageId: String, title: String) {
    val context = LocalContext.current
    val page = rememberPage(environmentId, threadId, pageId, live = true, anySize = true) ?: return LoadingScreen(stringResource(R.string.questions_loading))
    val questionnaire = (page as? PageResult.Read)?.questionnaire ?: return ScreenList {
        item { ListHeader { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } }
        item { Note(stringResource(if (page is PageResult.Read) R.string.questions_none else R.string.questions_failed)) }
        item { OpenOnPhonePill(environmentId, threadId) }
    }
    val sheet = remember(pageId) { AnswerSheet(context, pageId) }
    val player = remember { SoundPlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    val scope = rememberCoroutineScope()
    val questions = questionnaire.questions
    val pager = rememberPagerState { questions.size + 1 }
    LaunchedEffect(pager.currentPage) { player.stop() }
    fun go(page: Int, after: Long = 0) {
        scope.launch {
            delay(after)
            pager.animateScrollToPage(page)
        }
    }
    HorizontalPagerScaffold(pagerState = pager) {
        HorizontalPager(state = pager) { index ->
            val question = questions.getOrNull(index)
            if (question == null) return@HorizontalPager AnswersPage(nav, environmentId, threadId, questionnaire, sheet, title) { go(it) }
            // A tap on a choice is the whole answer; a moment to see it land, then on to the next.
            QuestionPage(nav, environmentId, "page:$pageId:${question.id}", questionnaire, index, sheet, player, onAnswered = { go(index + 1, after = 400) }, onNext = { go(index + 1) })
        }
    }
}

@Composable
private fun QuestionPage(
    nav: NavHostController,
    environmentId: String,
    field: String,
    questionnaire: Questionnaire,
    index: Int,
    sheet: AnswerSheet,
    player: SoundPlayer,
    onAnswered: () -> Unit,
    onNext: () -> Unit,
) {
    val question = questionnaire.questions[index]
    val answer = sheet.answers[question.id] ?: Questionnaire.Answer()
    // The question goes along as context, so the cleanup reads the answer against it.
    val entry = rememberTextEntry(nav, environmentId, field, question.text, { VoiceRequest(VoiceMode.Answer, context = question.text) }) {
        sheet[question.id] = (sheet.answers[question.id] ?: Questionnaire.Answer()).copy(own = it.trim())
    }
    val play = { sound: String -> player.toggle(sound, questionnaire.sounds[sound]) }
    ScreenList {
        item(key = "n") { Text(stringResource(R.string.question_title, index + 1, questionnaire.questions.size), color = Muted, style = MaterialTheme.typography.labelMedium) }
        if (index == 0 && questionnaire.intro.isNotEmpty()) item(key = "intro") { Note(questionnaire.intro) }
        item(key = "q") { Text(question.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) }
        if (question.note.isNotEmpty()) item(key = "note") { Note(question.note) }
        question.rows.forEachIndexed { at, row ->
            item(key = "r$at") {
                when (row) {
                    is Questionnaire.Row.Option -> OptionRow(row, row.value in answer.picks, player.playing, play) {
                        val picked = row.value !in answer.picks
                        val picks = if (question.multi) (if (picked) answer.picks + row.value else answer.picks - row.value) else if (picked) listOf(row.value) else emptyList()
                        sheet[question.id] = answer.copy(picks = picks)
                        if (picked && question.single) onAnswered()
                    }
                    is Questionnaire.Row.Mark -> MarkRow(row, row.value in answer.marks, player.playing, play) {
                        sheet[question.id] = answer.copy(marks = if (row.value in answer.marks) answer.marks - row.value else answer.marks + row.value)
                    }
                    is Questionnaire.Row.Sound -> SoundButton(row.title, row.detail, row.sound == player.playing, Modifier.fillMaxWidth()) { play(row.sound) }
                }
            }
        }
        ownAnswer(question, answer, entry, sheet)
        item(key = "next") {
            FilledTonalButton(onClick = onNext, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.next)) })
        }
    }
}

private fun TransformingLazyColumnScope.ownAnswer(question: Questionnaire.Question, answer: Questionnaire.Answer, entry: TextEntry, sheet: AnswerSheet) {
    if (!question.own && question.rows.any { it !is Questionnaire.Row.Sound }) return
    if (answer.own.isNotEmpty()) item(key = "own") {
        // Like a picked choice: another tap takes it away.
        Button(onClick = { sheet[question.id] = answer.copy(own = "") }, modifier = Modifier.fillMaxWidth(), label = { Text("✓ " + answer.own, maxLines = 6, overflow = TextOverflow.Ellipsis) })
    }
    item(key = "say") {
        TextEntryRow(entry) {
            FilledTonalButton(onClick = entry.system, modifier = Modifier.weight(1f), label = { Centered(stringResource(R.string.dictate)) })
        }
    }
}

@Composable
private fun OptionRow(row: Questionnaire.Row.Option, picked: Boolean, playing: String?, play: (String) -> Unit, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        row.sound?.let { sound ->
            FilledTonalIconButton(onClick = { play(sound) }, modifier = Modifier.size(44.dp)) { PlayIcon(sound == playing) }
        }
        FilledTonalButton(
            onClick = onPick,
            modifier = Modifier.weight(1f).semantics { selected = picked },
            colors = if (picked) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
            label = { Text((if (picked) "✓ " else "") + row.title, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            secondaryLabel = row.detail.takeIf { it.isNotEmpty() }?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
        )
    }
}

/** The item itself plays its sound; the button beside it ticks it. */
@Composable
private fun MarkRow(row: Questionnaire.Row.Mark, marked: Boolean, playing: String?, play: (String) -> Unit, onMark: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val sound = row.sound
        SoundButton(row.value, "", sound != null && sound == playing, Modifier.weight(1f), icon = sound != null) { if (sound != null) play(sound) else onMark() }
        FilledTonalButton(
            onClick = onMark,
            modifier = Modifier.width(72.dp).semantics { selected = marked; contentDescription = "${row.value}: ${row.mark}" },
            colors = if (marked) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            label = { Centered(row.mark) },
        )
    }
}

@Composable
private fun SoundButton(title: String, detail: String, playing: Boolean, modifier: Modifier, icon: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        icon = if (icon) ({ PlayIcon(playing) }) else null,
        label = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = detail.takeIf { it.isNotEmpty() }?.let { { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis, color = Muted) } },
    )
}

@Composable
private fun PlayIcon(playing: Boolean) {
    Icon(
        painterResource(if (playing) R.drawable.ic_action_stop else R.drawable.ic_play),
        contentDescription = stringResource(if (playing) R.string.stop else R.string.play),
        tint = if (playing) WorkingColor else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(22.dp),
    )
}

/** All answers on one screen before they go; a tap goes back to a question. */
@Composable
private fun AnswersPage(
    nav: NavHostController,
    environmentId: String,
    threadId: String,
    questionnaire: Questionnaire,
    sheet: AnswerSheet,
    title: String,
    go: (Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val runner = remember(environmentId) { ActionRunner(context, scope, environmentId) { feedback = it } }
    val sent = stringResource(R.string.sent)
    val line = questionnaire.line(sheet.answers)
    FeedbackHaptics(feedback)
    ScreenList {
        item(key = "title") { ListHeader { Text(stringResource(R.string.your_answers), textAlign = TextAlign.Center) } }
        item(key = "send") {
            Button(
                onClick = {
                    if (line != null) runner.run(sent, after = {
                        sheet.clear()
                        delay(800)
                        nav.popBackStack(Routes.thread(environmentId, threadId), inclusive = false)
                    }) { sendReply(it, threadId, line) }
                },
                enabled = line != null && feedback != Feedback.Sending && feedback !is Feedback.Done,
                modifier = Modifier.fillMaxWidth(),
                label = { Centered(stringResource(R.string.send)) },
            )
        }
        when (val current = feedback) {
            Feedback.Sending -> item(key = "fb") { CircularProgressIndicator() }
            is Feedback.Failed -> item(key = "fb") { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
            is Feedback.Done -> item(key = "fb") { Text(current.text, color = WorkingColor, textAlign = TextAlign.Center) }
            null -> Unit
        }
        questionnaire.questions.forEachIndexed { index, question ->
            item(key = "a$index") {
                val answer = questionnaire.spoken(question, sheet.answers[question.id])
                FilledTonalButton(
                    onClick = { go(index) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(question.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) },
                    secondaryLabel = { Text(answer ?: stringResource(R.string.left_open), maxLines = 4, overflow = TextOverflow.Ellipsis, color = if (answer == null) Muted else UnreadColor) },
                )
            }
        }
        if (questionnaire.hasMore) {
            item(key = "more") { Note(stringResource(R.string.questions_more)) }
            item(key = "phone") { OpenOnPhonePill(environmentId, threadId) }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp))
}

/** Plays one of a page's sounds at a time. */
class SoundPlayer {
    /** The sound that is playing. */
    var playing by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null

    fun toggle(sound: String, data: ByteArray?) {
        val stopped = playing == sound
        stop()
        if (stopped || data == null) return
        try {
            val next = MediaPlayer().also { player = it }
            next.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            next.setDataSource(Bytes(data))
            next.setOnPreparedListener { it.start() }
            next.setOnCompletionListener { stop() }
            next.setOnErrorListener { _, _, _ -> stop(); true }
            next.prepareAsync()
            playing = sound
        } catch (e: Exception) {
            android.util.Log.w("SoundPlayer", "Could not play a sound: ${e.message}")
            stop()
        }
    }

    fun stop() {
        player?.release()
        player = null
        playing = null
    }

    private class Bytes(private val data: ByteArray) : MediaDataSource() {
        override fun getSize(): Long = data.size.toLong()
        override fun close() = Unit
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val count = minOf(size.toLong(), data.size - position).toInt()
            data.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            return count
        }
    }
}
