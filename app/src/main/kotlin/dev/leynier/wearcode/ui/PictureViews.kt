package dev.leynier.wearcode.ui

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.Media
import dev.leynier.wearcode.core.domain.MediaSource
import dev.leynier.wearcode.data.Phone
import dev.leynier.wearcode.data.PictureResult
import dev.leynier.wearcode.pictures
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.hypot

/** Whose pictures the messages below show, and what a tap on one does. Without it only their names appear. */
class PictureHost(val environmentId: String, val threadId: String, val live: Boolean, val open: (MediaSource, String) -> Unit)

val LocalPictureHost = staticCompositionLocalOf<PictureHost?> { null }

/** The screen is 438 pixels wide, so a thumbnail needs no more. */
private const val THUMBNAIL_PX = 400
private const val FULL_PX = 1_600

/** A picture inside a message: small, a tap opens it. */
@Composable
fun PictureView(label: String, source: MediaSource, video: Boolean, modifier: Modifier = Modifier) {
    val host = LocalPictureHost.current
    val name = label.ifEmpty { stringResource(if (video) R.string.video else R.string.picture) }
    if (host == null) return Text(name, style = MaterialTheme.typography.bodySmall, color = Muted, modifier = modifier)
    val open = { host.open(source, label) }
    if (video) return PictureChip(name, stringResource(R.string.video), open, modifier)
    val pictures = LocalContext.current.pictures
    var result by remember(source) {
        mutableStateOf<PictureResult?>(pictures.cached(host.environmentId, host.threadId, source, THUMBNAIL_PX)?.let(PictureResult::Shown))
    }
    var anySize by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, host.live, anySize) {
        if (result is PictureResult.Shown) return@LaunchedEffect
        if (result != null) result = null
        result = pictures.load(host.environmentId, host.threadId, source, THUMBNAIL_PX, anySize)
    }
    when (val current = result) {
        null -> Box(modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(12.dp)).background(CodeContainer), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(20.dp))
        }
        is PictureResult.Shown -> Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                current.bitmap.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.heightIn(max = 130.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = open),
            )
        }
        is PictureResult.Large -> PictureChip(name, stringResource(R.string.picture_load, Formatter.formatShortFileSize(LocalContext.current, current.bytes)), { anySize = true }, modifier)
        PictureResult.NoAccess -> PictureChip(name, stringResource(R.string.picture_no_access), open, modifier)
        PictureResult.Failed -> PictureChip(name, stringResource(R.string.picture_failed), open, modifier)
    }
}

@Composable
private fun PictureChip(name: String, detail: String, onClick: () -> Unit, modifier: Modifier) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        icon = { Icon(painterResource(R.drawable.ic_picture), contentDescription = null, modifier = Modifier.size(20.dp)) },
        label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) },
        secondaryLabel = { Text(detail, maxLines = 2, color = Muted) },
    )
}

/** The names of files that came with a message and are no pictures. */
@Composable
fun AttachedFile(name: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_attachment), contentDescription = null, tint = Muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(name, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One picture on the whole screen. Videos, and what cannot be shown here, lead to the phone. */
@Composable
fun PictureScreen(nav: NavHostController, environmentId: String, threadId: String, source: MediaSource, label: String) {
    val context = LocalContext.current
    val video = Media.isVideo(source)
    var result by remember { mutableStateOf<PictureResult?>(null) }
    LaunchedEffect(source) {
        if (!video) result = context.pictures.load(environmentId, threadId, source, FULL_PX, anySize = true)
    }
    val shown = result
    if (!video && shown == null) return LoadingScreen(stringResource(R.string.loading_picture))
    if (shown is PictureResult.Shown) return ZoomablePicture(shown.bitmap, label.ifEmpty { stringResource(R.string.picture) })

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val opened = stringResource(R.string.opened_on_phone)
    val unreachable = stringResource(R.string.phone_unavailable)
    ScreenList {
        item { ListHeader { Text(label.ifEmpty { stringResource(if (video) R.string.video else R.string.picture) }, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } }
        item {
            Text(
                stringResource(if (video) R.string.video_on_phone else if (shown == PictureResult.NoAccess) R.string.picture_no_access_hint else R.string.picture_failed),
                color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        item {
            Button(
                onClick = { scope.launch { feedback = if (Phone.openThread(context, environmentId, threadId)) Feedback.Done(opened) else Feedback.Failed(unreachable) } },
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(painterResource(R.drawable.ic_action_phone), contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Centered(stringResource(R.string.open_on_phone)) },
            )
        }
        if (shown == PictureResult.NoAccess) item {
            FilledTonalButton(onClick = { nav.navigate(Routes.add(environmentId)) }, modifier = Modifier.fillMaxWidth(), label = { Centered(stringResource(R.string.pair_again)) })
        }
        when (val current = feedback) {
            is Feedback.Done -> item { Text(current.text, color = WorkingColor, textAlign = TextAlign.Center) }
            is Feedback.Failed -> item { Text(current.text, color = ErrorColor, textAlign = TextAlign.Center) }
            else -> Unit
        }
    }
}

private const val MAX_ZOOM = 8f

/**
 * Starts small enough that the round edge cuts nothing off. The bezel, a pinch or a double tap zooms and a
 * finger moves the enlarged picture; at the starting size a swipe to the right still leaves the screen.
 */
@Composable
private fun ZoomablePicture(bitmap: Bitmap, label: String) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var screen by remember { mutableStateOf(IntSize.Zero) }
    val fit = if (screen == IntSize.Zero) 0f else screen.width / hypot(bitmap.width.toFloat(), bitmap.height.toFloat())

    /** Keeps the picture from being dragged off the screen. */
    fun place(to: Offset): Offset {
        val x = ((bitmap.width * fit * zoom - screen.width) / 2).coerceAtLeast(0f) + if (zoom > 1f) screen.width * 0.15f else 0f
        val y = ((bitmap.height * fit * zoom - screen.height) / 2).coerceAtLeast(0f) + if (zoom > 1f) screen.height * 0.15f else 0f
        return Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
    }
    fun zoomTo(value: Float, around: Offset = Offset.Zero) {
        val next = value.coerceIn(1f, MAX_ZOOM)
        // The point under the finger stays where it is.
        val moved = around - (around - offset) * (next / zoom)
        zoom = next
        offset = if (next == 1f) Offset.Zero else place(moved)
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black).onSizeChanged { screen = it }
            .requestFocusOnHierarchyActive()
            .onRotaryScrollEvent { zoomTo(zoom * exp(it.verticalScrollPixels / 400f)); true }
            .focusable()
            .pointerInput(bitmap) {
                detectTapGestures(onDoubleTap = { at ->
                    if (zoom > 1f) zoomTo(1f) else zoomTo(3f, at - Offset(size.width / 2f, size.height / 2f))
                })
            }
            .pointerInput(bitmap) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pinch = event.calculateZoom()
                        if (zoom > 1f || pinch != 1f) {
                            if (pinch != 1f) zoomTo(zoom * pinch)
                            offset = place(offset + event.calculatePan())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (fit > 0f) Image(
            bitmap.asImageBitmap(),
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = Modifier.padding(0.dp).fillMaxSize().graphicsLayer {
                // Fit has already made the longer side touch the screen's edge.
                val drawn = minOf(screen.width / bitmap.width.toFloat(), screen.height / bitmap.height.toFloat())
                scaleX = fit / drawn * zoom
                scaleY = fit / drawn * zoom
                translationX = offset.x
                translationY = offset.y
            },
        )
    }
}
