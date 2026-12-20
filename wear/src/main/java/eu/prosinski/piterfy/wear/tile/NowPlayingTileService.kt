package eu.prosinski.piterfy.wear.tile

import android.content.ComponentName
import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Padding
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.TypeBuilders.StringProp
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import eu.prosinski.piterfy.wear.MainActivity
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.complication.TileModel
import eu.prosinski.piterfy.wear.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

/**
 * Kafelek „teraz gra”: tytuł, wykonawca i przyciski poprzedni / graj-pauza / następny. Przyciski wysyłają polecenie do
 * usługi odtwarzania, a odświeżenie przychodzi z usługi (migawka) albo z własnego żądania po kliknięciu.
 */
class NowPlayingTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<Tile> = scope.future {
        when (requestParams.currentState.lastClickableId) {
            ID_TOGGLE -> graph.player.also { it.connect() }.playPause()
            ID_NEXT -> graph.player.also { it.connect() }.next()
            ID_PREVIOUS -> graph.player.also { it.connect() }.previous()
        }
        val model = TileModel.from(graph.nowPlayingStore.load(), System.currentTimeMillis(), getString(R.string.app_name), getString(R.string.tile_idle))
        Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(TileModel.freshnessMs(model))
            .setTileTimeline(Timeline.fromLayoutElement(layout(model)))
            .build()
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> = scope.future {
        ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION)
            .addIdToImageMapping(IMG_PLAY, image(R.drawable.ic_play))
            .addIdToImageMapping(IMG_PAUSE, image(R.drawable.ic_pause))
            .addIdToImageMapping(IMG_NEXT, image(R.drawable.ic_next))
            .addIdToImageMapping(IMG_PREVIOUS, image(R.drawable.ic_previous))
            .build()
    }

    private fun image(res: Int) = ResourceBuilders.ImageResource.Builder()
        .setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(res).build()).build()

    private fun layout(model: TileModel): LayoutElementBuilders.LayoutElement {
        val open = Clickable.Builder().setId(ID_OPEN).setOnClick(
            ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(MainActivity::class.java.name)
                    .addKeyToExtraMapping(MainActivity.EXTRA_OPEN_NOW_PLAYING, ActionBuilders.booleanExtra(true)).build(),
            ).build(),
        ).build()
        val texts = Column.Builder()
            .setModifiers(Modifiers.Builder().setClickable(open).build())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(label(model.title, 16f, true, 2, 0xFFFFFFFF.toInt()))
            .apply { if (model.subtitle.isNotEmpty()) addContent(label(model.subtitle, 13f, false, 1, 0xFFB0B0B0.toInt())) }
            .build()
        val controls = Row.Builder()
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(button(ID_PREVIOUS, IMG_PREVIOUS, 40f, false))
            .addContent(spacer(10f))
            .addContent(button(ID_TOGGLE, if (model.isPlaying) IMG_PAUSE else IMG_PLAY, 56f, true))
            .addContent(spacer(10f))
            .addContent(button(ID_NEXT, IMG_NEXT, 40f, false))
            .build()
        return Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .addContent(
                Column.Builder().setWidth(expand()).setHeight(wrap())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .setModifiers(Modifiers.Builder().setPadding(Padding.Builder().setStart(dp(24f)).setEnd(dp(24f)).build()).build())
                    .addContent(texts).addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build()).addContent(controls).build(),
            ).build()
    }

    private fun label(text: String, sizeSp: Float, bold: Boolean, lines: Int, color: Int) = Text.Builder()
        .setText(text).setMaxLines(lines).setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(androidx.wear.protolayout.DimensionBuilders.sp(sizeSp)).setColor(argb(color))
            .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL).build())
        .build()

    private fun spacer(width: Float) = LayoutElementBuilders.Spacer.Builder().setWidth(dp(width)).build()

    private fun button(id: String, imageId: String, size: Float, primary: Boolean): LayoutElementBuilders.LayoutElement {
        val click = Clickable.Builder().setId(id).setOnClick(ActionBuilders.LoadAction.Builder().build()).build()
        val iconSize = size * 0.55f
        return Box.Builder().setWidth(dp(size)).setHeight(dp(size))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                Modifiers.Builder().setClickable(click)
                    .setBackground(Background.Builder().setColor(argb(if (primary) 0xFF1DB954.toInt() else 0xFF2A2A2A.toInt())).setCorner(Corner.Builder().setRadius(dp(size / 2)).build()).build())
                    .build(),
            )
            .addContent(
                Image.Builder().setResourceId(imageId).setWidth(dp(iconSize)).setHeight(dp(iconSize))
                    .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(if (primary) 0xFF00210C.toInt() else 0xFFFFFFFF.toInt())).build()).build(),
            ).build()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        const val ID_TOGGLE = "toggle"
        const val ID_NEXT = "next"
        const val ID_PREVIOUS = "previous"
        const val ID_OPEN = "open"
        private const val IMG_PLAY = "play"
        private const val IMG_PAUSE = "pause"
        private const val IMG_NEXT = "next"
        private const val IMG_PREVIOUS = "previous"

        fun requestUpdate(context: Context) {
            getUpdater(context).requestUpdate(NowPlayingTileService::class.java)
        }
    }
}
