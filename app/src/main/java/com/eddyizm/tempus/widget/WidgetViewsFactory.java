package com.eddyizm.tempus.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.media3.common.Player;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.util.PiterfyWidgetPlan;

public final class WidgetViewsFactory {

    static final int PROGRESS_MAX = 1000;
    private static final float ALBUM_ART_CORNER_RADIUS_DP = 6f;

    /** Przezroczystość tła z zasobów (kolor motywu systemu ma alfę, a filtr koloru jej nie niesie). */
    private static final int BACKGROUND_ALPHA_THEME = 0xCC;
    private static final int BACKGROUND_ALPHA_COVER = 0xF2;

    private WidgetViewsFactory() {
    }

    /**
     * Piterfy: dodatkowy stan widżetu: czy gra podcast (przyciski ±10 s, wiersz rozdziału), wiersz rozdziału do pokazania
     * (liczony dla układu, wcześniej) i kolory z okładki (null: kolory motywu systemu).
     */
    public static final class Extra {
        final boolean podcast;
        @Nullable final String chapterLine;
        @Nullable final PiterfyWidgetPlan.Colors colors;
        @Nullable final String episodeId;

        public Extra(boolean podcast, @Nullable String chapterLine, @Nullable PiterfyWidgetPlan.Colors colors, @Nullable String episodeId) {
            this.podcast = podcast;
            this.chapterLine = chapterLine;
            this.colors = colors;
            this.episodeId = episodeId;
        }

        static final Extra NONE = new Extra(false, null, null, null);
    }

    public static RemoteViews buildSmall(Context ctx) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_layout_small);
        rv.setImageViewResource(R.id.btn_play_pause, R.drawable.ic_play);
        rv.setImageViewResource(R.id.album_art, R.drawable.ic_splash_logo);
        applyBackground(ctx, rv, null);
        return rv;
    }

    public static RemoteViews buildCompact(Context ctx) {
        return build(ctx, R.layout.widget_layout_compact, false, false);
    }

    public static RemoteViews buildMedium(Context ctx) {
        return build(ctx, R.layout.widget_layout_medium, false, false);
    }

    public static RemoteViews buildLarge(Context ctx) {
        return build(ctx, R.layout.widget_layout_large_short, true, true);
    }

    public static RemoteViews buildExpanded(Context ctx) {
        return build(ctx, R.layout.widget_layout_large, true, true);
    }

    private static RemoteViews build(Context ctx,
                                     int layoutRes,
                                     boolean showAlbum,
                                     boolean showSecondaryControls) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutRes);
        rv.setTextViewText(R.id.title, ctx.getString(R.string.widget_not_playing));
        rv.setTextViewText(R.id.subtitle, ctx.getString(R.string.widget_placeholder_subtitle));
        rv.setTextViewText(R.id.album, "");
        rv.setViewVisibility(R.id.album, showAlbum ? View.INVISIBLE : View.GONE);
        rv.setViewVisibility(R.id.chapter_line, View.GONE);
        rv.setTextViewText(R.id.time_elapsed, ctx.getString(R.string.widget_time_elapsed_placeholder));
        rv.setTextViewText(R.id.time_total, ctx.getString(R.string.widget_time_duration_placeholder));
        rv.setProgressBar(R.id.progress, PROGRESS_MAX, 0, false);
        rv.setImageViewResource(R.id.btn_play_pause, R.drawable.ic_play);
        rv.setImageViewResource(R.id.album_art, R.drawable.ic_splash_logo);
        applyBackground(ctx, rv, null);
        applySecondaryControlsDefaults(ctx, rv, showSecondaryControls);
        return rv;
    }

    private static void applySecondaryControlsDefaults(Context ctx,
                                                       RemoteViews rv,
                                                       boolean show) {
        int visibility = show ? View.VISIBLE : View.GONE;
        rv.setViewVisibility(R.id.controls_secondary, visibility);
        rv.setViewVisibility(R.id.btn_shuffle, visibility);
        rv.setViewVisibility(R.id.btn_repeat, visibility);
        if (show) {
            int defaultColor = ContextCompat.getColor(ctx, R.color.widget_icon_tint);
            rv.setImageViewResource(R.id.btn_shuffle, R.drawable.ic_shuffle);
            rv.setImageViewResource(R.id.btn_repeat, R.drawable.ic_repeat);
            rv.setInt(R.id.btn_shuffle, "setColorFilter", defaultColor);
            rv.setInt(R.id.btn_repeat, "setColorFilter", defaultColor);
        }
    }

    /** Warstwa tła: kolor okładki (ciemny, z kontrastem białego tekstu) albo kolor motywu systemu z zasobów (jasny/ciemny). */
    private static void applyBackground(Context ctx, RemoteViews rv, @Nullable PiterfyWidgetPlan.Colors colors) {
        int color;
        int alpha;
        if (colors != null) {
            color = colors.getBackground();
            alpha = BACKGROUND_ALPHA_COVER;
        } else {
            int theme = ContextCompat.getColor(ctx, R.color.widget_bg);
            color = theme | 0xFF000000;
            int themeAlpha = Color.alpha(theme);
            alpha = themeAlpha > 0 ? themeAlpha : BACKGROUND_ALPHA_THEME;
        }
        rv.setInt(R.id.widget_bg, "setColorFilter", color);
        rv.setInt(R.id.widget_bg, "setImageAlpha", alpha);
    }

    public static RemoteViews populateSmall(Context ctx,
                                            String title,
                                            Bitmap art,
                                            boolean playing,
                                            Extra extra) {
        Extra e = extra != null ? extra : Extra.NONE;
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_layout_small);
        if (art != null) {
            Bitmap rounded = maybeRoundBitmap(ctx, art);
            rv.setImageViewBitmap(R.id.album_art, rounded != null ? rounded : art);
        } else {
            rv.setImageViewBitmap(R.id.album_art, maybeRoundBitmap(ctx,
                    com.eddyizm.tempus.widget.PiterfyWidgetArt.placeholder(ctx, e.podcast, e.episodeId, title, null)));
        }
        rv.setImageViewResource(R.id.btn_play_pause, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        rv.setInt(R.id.btn_play_pause, "setColorFilter", Color.WHITE);
        applyBackground(ctx, rv, e.colors);
        return rv;
    }

    public static RemoteViews populateCompact(Context ctx,
                                              String title,
                                              String subtitle,
                                              String album,
                                              Bitmap art,
                                              boolean playing,
                                              String elapsedText,
                                              String totalText,
                                              int progress,
                                              boolean shuffleEnabled,
                                              int repeatMode,
                                              Extra extra) {
        return populateWithLayout(ctx, title, subtitle, album, art, playing, elapsedText, totalText,
                progress, R.layout.widget_layout_compact, false, false, shuffleEnabled, repeatMode, extra);
    }

    public static RemoteViews populateMedium(Context ctx,
                                             String title,
                                             String subtitle,
                                             String album,
                                             Bitmap art,
                                             boolean playing,
                                             String elapsedText,
                                             String totalText,
                                             int progress,
                                             boolean shuffleEnabled,
                                             int repeatMode,
                                             Extra extra) {
        return populateWithLayout(ctx, title, subtitle, album, art, playing, elapsedText, totalText,
                progress, R.layout.widget_layout_medium, true, true, shuffleEnabled, repeatMode, extra);
    }

    public static RemoteViews populateLarge(Context ctx,
                                            String title,
                                            String subtitle,
                                            String album,
                                            Bitmap art,
                                            boolean playing,
                                            String elapsedText,
                                            String totalText,
                                            int progress,
                                            boolean shuffleEnabled,
                                            int repeatMode,
                                            Extra extra) {
        return populateWithLayout(ctx, title, subtitle, album, art, playing, elapsedText, totalText,
                progress, R.layout.widget_layout_large_short, true, true, shuffleEnabled, repeatMode, extra);
    }

    public static RemoteViews populateExpanded(Context ctx,
                                               String title,
                                               String subtitle,
                                               String album,
                                               Bitmap art,
                                               boolean playing,
                                               String elapsedText,
                                               String totalText,
                                               int progress,
                                               boolean shuffleEnabled,
                                               int repeatMode,
                                               Extra extra) {
        return populateWithLayout(ctx, title, subtitle, album, art, playing, elapsedText, totalText,
                progress, R.layout.widget_layout_large, true, true, shuffleEnabled, repeatMode, extra);
    }

    private static RemoteViews populateWithLayout(Context ctx,
                                                  String title,
                                                  String subtitle,
                                                  String album,
                                                  Bitmap art,
                                                  boolean playing,
                                                  String elapsedText,
                                                  String totalText,
                                                  int progress,
                                                  int layoutRes,
                                                  boolean showAlbum,
                                                  boolean showSecondaryControls,
                                                  boolean shuffleEnabled,
                                                  int repeatMode,
                                                  Extra extra) {
        final Extra e = extra != null ? extra : Extra.NONE;
        final PiterfyWidgetPlan.Colors colors = e.colors;
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutRes);
        rv.setTextViewText(R.id.title, title);
        rv.setTextViewText(R.id.subtitle, subtitle);

        if (showAlbum && !TextUtils.isEmpty(album)) {
            rv.setTextViewText(R.id.album, album);
            rv.setViewVisibility(R.id.album, View.VISIBLE);
        } else {
            rv.setTextViewText(R.id.album, "");
            rv.setViewVisibility(R.id.album, View.GONE);
        }

        // Piterfy: bieżący rozdział podcastu (tylko duże układy, wiersz policzony wcześniej przez PiterfyWidgetPlan)
        if (!TextUtils.isEmpty(e.chapterLine)) {
            rv.setTextViewText(R.id.chapter_line, e.chapterLine);
            rv.setViewVisibility(R.id.chapter_line, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.chapter_line, View.GONE);
        }

        Bitmap shown = art;
        if (shown == null) {
            // Piterfy: brak okładki: ten sam estetyczny zamiennik co w aplikacji zamiast logo
            shown = PiterfyWidgetArt.placeholder(ctx, e.podcast, e.episodeId, title, subtitle);
        }
        Bitmap rounded = maybeRoundBitmap(ctx, shown);
        rv.setImageViewBitmap(R.id.album_art, rounded != null ? rounded : shown);

        rv.setImageViewResource(R.id.btn_play_pause,
                playing ? R.drawable.ic_pause : R.drawable.ic_play);

        String elapsed = !TextUtils.isEmpty(elapsedText)
                ? elapsedText
                : ctx.getString(R.string.widget_time_elapsed_placeholder);
        String total = !TextUtils.isEmpty(totalText)
                ? totalText
                : ctx.getString(R.string.widget_time_duration_placeholder);

        int safeProgress = progress;
        if (safeProgress < 0) safeProgress = 0;
        if (safeProgress > PROGRESS_MAX) safeProgress = PROGRESS_MAX;

        rv.setTextViewText(R.id.time_elapsed, elapsed);
        rv.setTextViewText(R.id.time_total, total);
        rv.setProgressBar(R.id.progress, PROGRESS_MAX, safeProgress, false);

        applyBackground(ctx, rv, colors);
        applyProgressArt(ctx, rv, safeProgress, colors);
        applyTransport(ctx, rv, e.podcast);
        applySecondaryControls(ctx, rv, showSecondaryControls, shuffleEnabled, repeatMode, colors);
        if (colors != null) applyColors(rv, colors);

        return rv;
    }

    /** Pasek postępu rysowany bitmapą: dowolne kolory (kolor akcentu okładki) bez ryzykownych metod RemoteViews. */
    private static void applyProgressArt(Context ctx, RemoteViews rv, int progress, @Nullable PiterfyWidgetPlan.Colors colors) {
        int fill = colors != null ? colors.getAccent() : ContextCompat.getColor(ctx, R.color.widget_icon_tint);
        int base = colors != null ? colors.getText() : ContextCompat.getColor(ctx, R.color.widget_subtitle);
        int track = (0x40 << 24) | (base & 0x00FFFFFF);
        rv.setImageViewBitmap(R.id.progress_art, PiterfyWidgetArt.progressBitmap(progress, PROGRESS_MAX, track, fill | 0xFF000000));
        rv.setViewVisibility(R.id.progress, View.GONE);
        rv.setViewVisibility(R.id.progress_art, View.VISIBLE);
    }

    /**
     * Podcast: „poprzedni” i „następny” przewijają o 10 s (od 4.29.0-piterfy.40 robi to sesja multimediów), więc przyciski dostają
     * ikony przewijania i opisy „−10 s” / „+10 s”. Muzyka zostaje przy zwykłych ikonach.
     */
    private static void applyTransport(Context ctx, RemoteViews rv, boolean podcast) {
        if (podcast) {
            rv.setImageViewResource(R.id.btn_prev, R.drawable.ic_replay);
            rv.setImageViewResource(R.id.btn_next, R.drawable.ic_forward);
            rv.setContentDescription(R.id.btn_prev, ctx.getString(R.string.widget_content_desc_back_10));
            rv.setContentDescription(R.id.btn_next, ctx.getString(R.string.widget_content_desc_forward_10));
        } else {
            rv.setImageViewResource(R.id.btn_prev, R.drawable.ic_skip_previous);
            rv.setImageViewResource(R.id.btn_next, R.drawable.ic_skip_next);
            rv.setContentDescription(R.id.btn_prev, ctx.getString(R.string.widget_content_desc_prev));
            rv.setContentDescription(R.id.btn_next, ctx.getString(R.string.widget_content_desc_next));
        }
    }

    /** Kolory zabarwione okładką: tekst biały i drugorzędny, ikony białe (na ciemnym tle o kontraście co najmniej 4,5). */
    private static void applyColors(RemoteViews rv, PiterfyWidgetPlan.Colors colors) {
        int[] texts = {R.id.title};
        int[] subtexts = {R.id.subtitle, R.id.album, R.id.chapter_line, R.id.time_elapsed, R.id.time_total};
        for (int id : texts) rv.setTextColor(id, colors.getText());
        for (int id : subtexts) rv.setTextColor(id, colors.getSubtext());
        rv.setInt(R.id.btn_play_pause, "setColorFilter", colors.getIcon());
        rv.setInt(R.id.btn_prev, "setColorFilter", colors.getIcon());
        rv.setInt(R.id.btn_next, "setColorFilter", colors.getIcon());
    }

    private static Bitmap maybeRoundBitmap(Context ctx, Bitmap source) {
        if (source == null || source.isRecycled()) {
            return null;
        }

        try {
            int width = source.getWidth();
            int height = source.getHeight();
            if (width <= 0 || height <= 0) {
                return null;
            }

            Bitmap output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);

            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));

            float radiusPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    ALBUM_ART_CORNER_RADIUS_DP,
                    ctx.getResources().getDisplayMetrics());
            float maxRadius = Math.min(width, height) / 2f;
            float safeRadius = Math.min(radiusPx, maxRadius);

            canvas.drawRoundRect(new RectF(0f, 0f, width, height), safeRadius, safeRadius, paint);
            return output;
        } catch (RuntimeException | OutOfMemoryError e) {
            android.util.Log.w("TempoWidget", "Failed to round album art", e);
            return null;
        }
    }

    private static void applySecondaryControls(Context ctx,
                                               RemoteViews rv,
                                               boolean show,
                                               boolean shuffleEnabled,
                                               int repeatMode,
                                               @Nullable PiterfyWidgetPlan.Colors colors) {
        if (!show) {
            rv.setViewVisibility(R.id.controls_secondary, View.GONE);
            rv.setViewVisibility(R.id.btn_shuffle, View.GONE);
            rv.setViewVisibility(R.id.btn_repeat, View.GONE);
            return;
        }

        // nieaktywny przycisk na tle okładki: biel zmieszana z tłem (kolor filtra musi być nieprzezroczysty)
        int inactiveColor = colors != null
                ? androidx.core.graphics.ColorUtils.blendARGB(colors.getBackground(), Color.WHITE, 0.62f)
                : ContextCompat.getColor(ctx, R.color.widget_icon_tint);
        int activeColor = colors != null ? colors.getAccent() : ContextCompat.getColor(ctx, R.color.widget_icon_tint_active);

        rv.setViewVisibility(R.id.controls_secondary, View.VISIBLE);
        rv.setViewVisibility(R.id.btn_shuffle, View.VISIBLE);
        rv.setViewVisibility(R.id.btn_repeat, View.VISIBLE);
        rv.setImageViewResource(R.id.btn_shuffle, R.drawable.ic_shuffle);
        rv.setImageViewResource(R.id.btn_repeat,
                repeatMode == Player.REPEAT_MODE_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        rv.setInt(R.id.btn_shuffle, "setColorFilter", shuffleEnabled ? activeColor : inactiveColor);
        rv.setInt(R.id.btn_repeat, "setColorFilter",
                repeatMode == Player.REPEAT_MODE_OFF ? inactiveColor : activeColor);
    }
}
