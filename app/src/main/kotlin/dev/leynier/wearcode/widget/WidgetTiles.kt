package dev.leynier.wearcode.widget

import android.content.Context
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import dev.leynier.wearcode.R
import dev.leynier.wearcode.core.domain.Summary
import dev.leynier.wearcode.data.SummaryStore
import dev.leynier.wearcode.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

private const val RESOURCES_VERSION = "1"

/** Shared plumbing: every tile renders from the stored summary and never opens a socket. */
abstract class SummaryTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    abstract fun layout(context: Context, summary: Summary): LayoutElementBuilders.LayoutElement

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = scope.future {
        val summary = SummaryStore(this@SummaryTileService).load()
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(30 * 60 * 1000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(this@SummaryTileService, summary)))
            .build()
    }

    @Deprecated("Kept for hosts that still request resources separately")
    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        scope.future { ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build() }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** The two threads that need the user most (then the busiest working ones), each one tap away, and how old this is. */
class NeedsYouTileService : SummaryTileService() {
    override fun layout(context: Context, summary: Summary): LayoutElementBuilders.LayoutElement {
        val column = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        if (summary.environmentsTotal == 0 && summary.updatedAtEpochMs == 0L) {
            column.addContent(TileUi.text(context.getString(R.string.tile_no_data), 14f, TileUi.MUTED, maxLines = 3))
            return TileUi.root(column.build(), Launch.clickable(context, "open"))
        }
        val waiting = summary.needsUser
        column.addContent(
            TileUi.row(
                TileUi.text(waiting.toString(), 22f, if (waiting > 0) TileUi.ACCENT else TileUi.WORKING, bold = true),
                TileUi.text(context.getString(R.string.section_needs), 13f, TileUi.MUTED),
                gap = 6f,
            ),
        )
        column.addContent(TileUi.spacer(6f))
        val threads = summary.top.take(2)
        if (threads.isEmpty()) {
            column.addContent(TileUi.text(context.getString(R.string.no_threads), 13f, TileUi.MUTED, maxLines = 2))
            column.addContent(TileUi.spacer(8f))
            column.addContent(TileUi.roundAction(context, "new", "+", context.getString(R.string.new_task), MainActivity.ROUTE_NEW_THREAD, TileUi.PRIMARY, TileUi.ON_PRIMARY))
        } else {
            threads.forEachIndexed { index, thread ->
                if (index > 0) column.addContent(TileUi.spacer(6f))
                column.addContent(TileUi.threadChip(context, thread, width = 176f))
            }
            column.addContent(TileUi.spacer(6f))
        }
        if (threads.isNotEmpty() && summary.updatedAtEpochMs > 0) column.addContent(TileUi.text(TileUi.age(context, summary.updatedAtEpochMs), 12f, TileUi.MUTED))
        return TileUi.root(column.build(), Launch.clickable(context, "open"))
    }
}

/** Start a thread, answer the most urgent one by voice, or open the app: the wrist's shortcuts. */
class QuickActionsTileService : SummaryTileService() {
    override fun layout(context: Context, summary: Summary): LayoutElementBuilders.LayoutElement {
        val urgent = summary.top.firstOrNull { TileUi.isUrgent(it) } ?: summary.top.firstOrNull()
        val column = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        column.addContent(TileUi.text(context.getString(R.string.app_name), 13f, TileUi.MUTED))
        column.addContent(TileUi.spacer(8f))
        val newThread = TileUi.roundAction(context, "new", "+", context.getString(R.string.new_task), MainActivity.ROUTE_NEW_THREAD, TileUi.PRIMARY, TileUi.ON_PRIMARY)
        val actions = if (urgent != null) {
            val voice = TileUi.roundAction(
                context, "voice", "●", context.getString(R.string.voice_reply), MainActivity.ROUTE_VOICE_REPLY, TileUi.SURFACE, 0xFFF28B82.toInt(),
                environmentId = urgent.environmentId, threadId = urgent.threadId,
            )
            TileUi.row(newThread, voice, gap = 18f)
        } else {
            TileUi.row(newThread)
        }
        column.addContent(actions)
        if (urgent != null) {
            column.addContent(TileUi.spacer(10f))
            column.addContent(TileUi.threadChip(context, urgent, width = 160f))
        }
        return TileUi.root(column.build())
    }
}
