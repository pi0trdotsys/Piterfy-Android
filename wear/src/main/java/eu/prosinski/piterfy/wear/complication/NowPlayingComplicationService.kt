package eu.prosinski.piterfy.wear.complication

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import eu.prosinski.piterfy.wear.MainActivity
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph

/** Komplikacja „teraz gra” na tarczę: krótki tytuł, tytuł i wykonawca albo pasek postępu. Dotknięcie otwiera odtwarzacz. */
class NowPlayingComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? = when (type) {
        ComplicationType.SHORT_TEXT -> build(type, ComplicationModel("Piterfy", "Piterfy", "", true, 0f, 0f, ""))
        ComplicationType.LONG_TEXT -> build(type, ComplicationModel("Piterfy", "Piterfy", getString(R.string.complication_preview_artist), true, 0f, 0f, ""))
        ComplicationType.RANGED_VALUE -> build(type, ComplicationModel("Piterfy", "Piterfy", "", true, 90f, 240f, "1:30"))
        else -> null
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val model = ComplicationModel.from(graph.nowPlayingStore.load(), System.currentTimeMillis(), getString(R.string.app_name))
        return build(request.complicationType, model)
    }

    private fun build(type: ComplicationType, m: ComplicationModel): ComplicationData? {
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, if (m.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)).build()
        val description = PlainComplicationText.Builder(getString(R.string.complication_description, m.longTitle)).build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(PlainComplicationText.Builder(m.shortText).build(), description)
                .setMonochromaticImage(icon).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(PlainComplicationText.Builder(m.longText.ifEmpty { m.longTitle }).build(), description)
                .setTitle(if (m.longText.isEmpty()) null else PlainComplicationText.Builder(m.longTitle).build())
                .setMonochromaticImage(icon).setTapAction(tap).build()
            ComplicationType.RANGED_VALUE -> if (!m.hasProgress) {
                // bez znanej długości (radio, cisza) pasek nie ma sensu: pokazujemy krótki tekst
                ShortTextComplicationData.Builder(PlainComplicationText.Builder(m.shortText).build(), description).setMonochromaticImage(icon).setTapAction(tap).build()
            } else RangedValueComplicationData.Builder(m.valueSec, 0f, m.maxSec, description)
                .setText(PlainComplicationText.Builder(m.elapsedText).build()).setMonochromaticImage(icon).setTapAction(tap).build()
            else -> null
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, NowPlayingComplicationService::class.java)).requestUpdateAll()
        }
    }
}
