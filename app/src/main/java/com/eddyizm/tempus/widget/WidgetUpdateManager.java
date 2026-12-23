package com.eddyizm.tempus.widget;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;

import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.R;

import androidx.media3.common.C;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.service.PiterfyPodcastTransport;
import com.eddyizm.tempus.util.AssetLinkUtil;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.PiterfyChapterHub;
import com.eddyizm.tempus.util.PiterfyWidgetPlan;
import com.eddyizm.tempus.util.PiterfyWidgetPrefs;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.concurrent.ExecutionException;

public final class WidgetUpdateManager {

    private static final int WIDGET_SAFE_ART_SIZE = 512;

    /** Jak długo pamiętamy, czy na ekranie głównym jest jakikolwiek nasz widżet (pytanie o nie nie jest darmowe). */
    private static final long HAS_WIDGETS_TTL_MS = 30_000L;
    private static volatile long hasWidgetsCheckedAt = 0L;
    private static volatile boolean hasWidgetsCached = false;

    /** Ostatnia okładka widżetu: ta sama okładka nie jest ładowana ponownie przy każdym odświeżeniu postępu. */
    private static String lastCoverId;
    private static Bitmap lastArt;
    private static Integer lastAmbient;

    /**
     * Czy na ekranie są nasze widżety. Bez nich serwis mediów nie robi żadnej pracy na widżet (dotąd budził się co sekundę
     * także wtedy, gdy nikt widżetu nie dodał). Wynik pamiętany [HAS_WIDGETS_TTL_MS]; [invalidateWidgetCache] czyści go po dodaniu widżetu.
     */
    public static boolean hasWidgets(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (hasWidgetsCheckedAt != 0L && now - hasWidgetsCheckedAt < HAS_WIDGETS_TTL_MS) return hasWidgetsCached;
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            hasWidgetsCached = mgr != null && mgr.getAppWidgetIds(new ComponentName(ctx, WidgetProvider4x1.class)).length > 0;
        } catch (RuntimeException e) {
            hasWidgetsCached = true;  // w razie wątpliwości odświeżamy jak dotąd
        }
        hasWidgetsCheckedAt = now;
        return hasWidgetsCached;
    }

    public static void invalidateWidgetCache() {
        hasWidgetsCheckedAt = 0L;
    }

    public static void updateFromState(Context ctx,
                                       String title,
                                       String artist,
                                       String album,
                                       Bitmap art,
                                       boolean playing,
                                       boolean shuffleEnabled,
                                       int repeatMode,
                                       long positionMs,
                                       long durationMs,
                                       String songLink,
                                       String albumLink,
                                       String artistLink) {
        if (TextUtils.isEmpty(title)) title = ctx.getString(R.string.widget_not_playing);
        if (TextUtils.isEmpty(artist)) artist = ctx.getString(R.string.widget_placeholder_subtitle);
        if (TextUtils.isEmpty(album)) album = "";

        final TimingInfo timing = createTimingInfo(positionMs, durationMs);

        applyToAll(ctx, title, artist, album, art, playing, timing, shuffleEnabled, repeatMode,
                false, null, positionMs, null, songLink, albumLink, artistLink);
    }

    public static void pushNow(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        if (mgr == null) return; // urządzenie bez obsługi widżetów (zegarek, część systemów samochodowych)
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, WidgetProvider4x1.class));
        for (int id : ids) {
            android.widget.RemoteViews rv = chooseBuild(ctx, id);
            WidgetProvider.attachIntents(ctx, rv, id, null, null, null);
            mgr.updateAppWidget(id, rv);
        }
    }

    public static void updateFromState(Context ctx,
                                       String title,
                                       String artist,
                                       String album,
                                       String coverArtId,
                                       boolean playing,
                                       boolean shuffleEnabled,
                                       int repeatMode,
                                       long positionMs,
                                       long durationMs,
                                       String songLink,
                                       String albumLink,
                                       String artistLink) {
        updateFromState(ctx, title, artist, album, coverArtId, playing, shuffleEnabled, repeatMode, positionMs, durationMs,
                songLink, albumLink, artistLink, false, null);
    }

    /**
     * Odświeża widżety. [podcast] i [episodeId] (id elementu mediów) włączają przyciski ±10 s i wiersz rozdziału; okładka jest
     * ładowana tylko wtedy, gdy się zmieniła, a kolor widżetu pochodzi z koloru okładki (pamięć podręczna lub próbka 24 × 24 px).
     */
    public static void updateFromState(Context ctx,
                                       String title,
                                       String artist,
                                       String album,
                                       String coverArtId,
                                       boolean playing,
                                       boolean shuffleEnabled,
                                       int repeatMode,
                                       long positionMs,
                                       long durationMs,
                                       String songLink,
                                       String albumLink,
                                       String artistLink,
                                       boolean podcast,
                                       String episodeId) {
        final Context appCtx = ctx.getApplicationContext();
        final String t = TextUtils.isEmpty(title) ? appCtx.getString(R.string.widget_not_playing) : title;
        final String a = TextUtils.isEmpty(artist) ? appCtx.getString(R.string.widget_placeholder_subtitle) : artist;
        final String alb = !TextUtils.isEmpty(album) ? album : "";
        final boolean p = playing;
        final boolean sh = shuffleEnabled;
        final int rep = repeatMode;
        final TimingInfo timing = createTimingInfo(positionMs, durationMs);
        final String songLinkFinal = songLink;
        final String albumLinkFinal = albumLink;
        final String artistLinkFinal = artistLink;
        final long position = positionMs;
        final boolean isPodcast = podcast;
        final String episode = episodeId;

        if (!TextUtils.isEmpty(coverArtId)) {
            final String coverId = coverArtId;
            if (coverId.equals(lastCoverId) && lastArt != null && !lastArt.isRecycled()) {
                applyToAll(appCtx, t, a, alb, lastArt, p, timing, sh, rep, isPodcast, episode, position, lastAmbient,
                        songLinkFinal, albumLinkFinal, artistLinkFinal);
                return;
            }
            CustomGlideRequest.loadAlbumArtBitmap(
                    appCtx,
                    coverId,
                    WIDGET_SAFE_ART_SIZE,
                    new CustomTarget<Bitmap>() {
                        @Override
                        public void onResourceReady(Bitmap resource, Transition<? super Bitmap> transition) {
                            Integer ambient = PiterfyWidgetArt.ambientColor(appCtx, coverId, resource);
                            lastCoverId = coverId;
                            lastArt = resource;
                            lastAmbient = ambient;
                            applyToAll(appCtx, t, a, alb, resource, p, timing, sh, rep, isPodcast, episode, position, ambient,
                                    songLinkFinal, albumLinkFinal, artistLinkFinal);
                        }

                        @Override
                        public void onLoadCleared(Drawable placeholder) {
                            applyToAll(appCtx, t, a, alb, null, p, timing, sh, rep, isPodcast, episode, position,
                                    PiterfyWidgetArt.ambientColor(appCtx, coverId, null),
                                    songLinkFinal, albumLinkFinal, artistLinkFinal);
                        }
                    }
            );
        } else {
            lastCoverId = null;
            lastArt = null;
            lastAmbient = null;
            applyToAll(appCtx, t, a, alb, null, p, timing, sh, rep, isPodcast, episode, position, null,
                    songLinkFinal, albumLinkFinal, artistLinkFinal);
        }
    }

    /** Buduje i wysyła widok dla każdego widżetu (układ zależy od jego rozmiaru). */
    private static void applyToAll(Context ctx,
                                   String title,
                                   String artist,
                                   String album,
                                   Bitmap art,
                                   boolean playing,
                                   TimingInfo timing,
                                   boolean shuffleEnabled,
                                   int repeatMode,
                                   boolean podcast,
                                   String episodeId,
                                   long positionMs,
                                   Integer ambient,
                                   String songLink,
                                   String albumLink,
                                   String artistLink) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        if (mgr == null) return; // urządzenie bez obsługi widżetów (zegarek, część systemów samochodowych)
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, WidgetProvider4x1.class));
        if (ids.length == 0) return;
        final boolean chapterEnabled = PiterfyWidgetPrefs.showChapter();
        final PiterfyWidgetPlan.Colors colors = PiterfyWidgetPlan.colors(ambient);
        final java.util.List<com.eddyizm.tempus.util.PiterfyChapters.Chapter> chapters =
                podcast ? PiterfyChapterHub.forEpisode(episodeId) : java.util.Collections.emptyList();
        for (int id : ids) {
            PiterfyWidgetPlan.Layout layout = resolveLayout(ctx, id);
            String chapterLine = PiterfyWidgetPlan.chapterLine(layout, podcast, chapterEnabled, chapters, positionMs);
            WidgetViewsFactory.Extra extra = new WidgetViewsFactory.Extra(podcast, chapterLine, colors, episodeId);
            android.widget.RemoteViews rv = choosePopulate(ctx, layout, title, artist, album, art, playing,
                    timing.elapsedText, timing.totalText, timing.progress, shuffleEnabled, repeatMode, extra);
            WidgetProvider.attachIntents(ctx, rv, id, songLink, albumLink, artistLink);
            mgr.updateAppWidget(id, rv);
        }
    }

    public static void refreshFromController(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        SessionToken token = new SessionToken(appCtx, new ComponentName(appCtx, MediaService.class));
        ListenableFuture<MediaController> future = new MediaController.Builder(appCtx, token).buildAsync();
        future.addListener(() -> {
            try {
                if (!future.isDone()) return;
                MediaController c = future.get();
                androidx.media3.common.MediaItem mi = c.getCurrentMediaItem();
                String title = null, artist = null, album = null, coverId = null;
                String songLink = null, albumLink = null, artistLink = null;
                boolean podcast = false;
                String episodeId = null;
                if (mi != null && mi.mediaMetadata != null) {
                    if (mi.mediaMetadata.title != null) title = mi.mediaMetadata.title.toString();
                    if (mi.mediaMetadata.artist != null)
                        artist = mi.mediaMetadata.artist.toString();
                    if (mi.mediaMetadata.albumTitle != null)
                        album = mi.mediaMetadata.albumTitle.toString();
                    podcast = PiterfyPodcastTransport.isPodcast(mi);
                    episodeId = mi.mediaId;
                    if (mi.mediaMetadata.extras != null) {
                        Bundle extras = mi.mediaMetadata.extras;
                        if (title == null) title = mi.mediaMetadata.extras.getString("title");
                        if (artist == null) artist = mi.mediaMetadata.extras.getString("artist");
                        if (album == null) album = mi.mediaMetadata.extras.getString("album");
                        coverId = extras.getString("coverArtId");

                        songLink = extras.getString("assetLinkSong");
                        if (songLink == null) {
                            songLink = AssetLinkUtil.buildLink(AssetLinkUtil.TYPE_SONG, extras.getString("id"));
                        }

                        albumLink = extras.getString("assetLinkAlbum");
                        if (albumLink == null) {
                            albumLink = AssetLinkUtil.buildLink(AssetLinkUtil.TYPE_ALBUM, extras.getString("albumId"));
                        }

                        artistLink = extras.getString("assetLinkArtist");
                        if (artistLink == null) {
                            artistLink = AssetLinkUtil.buildLink(AssetLinkUtil.TYPE_ARTIST, extras.getString("artistId"));
                        }
                    }
                }
                long position = c.getCurrentPosition();
                long duration = c.getDuration();
                if (position == C.TIME_UNSET) position = 0;
                if (duration == C.TIME_UNSET) duration = 0;
                updateFromState(appCtx,
                        title != null ? title : appCtx.getString(R.string.widget_not_playing),
                        artist != null ? artist : appCtx.getString(R.string.widget_placeholder_subtitle),
                        album,
                        coverId,
                        c.isPlaying(),
                        c.getShuffleModeEnabled(),
                        c.getRepeatMode(),
                        position,
                        duration,
                        songLink,
                        albumLink,
                        artistLink,
                        podcast,
                        episodeId);
                c.release();
            } catch (ExecutionException | InterruptedException ignored) {
            }
        }, MoreExecutors.directExecutor());
    }

    private static TimingInfo createTimingInfo(long positionMs, long durationMs) {
        long safePosition = Math.max(0L, positionMs);
        long safeDuration = durationMs > 0 ? durationMs : 0L;
        if (safeDuration > 0 && safePosition > safeDuration) {
            safePosition = safeDuration;
        }

        String elapsed = (safeDuration > 0 || safePosition > 0)
                ? MusicUtil.getReadableDurationString(safePosition, true)
                : null;
        String total = safeDuration > 0
                ? MusicUtil.getReadableDurationString(safeDuration, true)
                : null;

        int progress = 0;
        if (safeDuration > 0) {
            long scaled = safePosition * WidgetViewsFactory.PROGRESS_MAX;
            long progressLong = scaled / safeDuration;
            if (progressLong < 0) {
                progress = 0;
            } else if (progressLong > WidgetViewsFactory.PROGRESS_MAX) {
                progress = WidgetViewsFactory.PROGRESS_MAX;
            } else {
                progress = (int) progressLong;
            }
        }

        return new TimingInfo(elapsed, total, progress);
    }

    public static android.widget.RemoteViews chooseBuild(Context ctx, int appWidgetId) {
        switch (resolveLayout(ctx, appWidgetId)) {
            case SMALL:
                return WidgetViewsFactory.buildSmall(ctx);
            case MEDIUM:
                return WidgetViewsFactory.buildMedium(ctx);
            case LARGE:
                return WidgetViewsFactory.buildLarge(ctx);
            case EXPANDED:
                return WidgetViewsFactory.buildExpanded(ctx);
            case COMPACT:
            default:
                return WidgetViewsFactory.buildCompact(ctx);
        }
    }

    private static android.widget.RemoteViews choosePopulate(Context ctx,
                                                             PiterfyWidgetPlan.Layout layout,
                                                             String title,
                                                             String artist,
                                                             String album,
                                                             Bitmap art,
                                                             boolean playing,
                                                             String elapsedText,
                                                             String totalText,
                                                             int progress,
                                                             boolean shuffleEnabled,
                                                             int repeatMode,
                                                             WidgetViewsFactory.Extra extra) {
        switch (layout) {
            case SMALL:
                return WidgetViewsFactory.populateSmall(ctx, title, art, playing, extra);
            case MEDIUM:
                return WidgetViewsFactory.populateMedium(ctx, title, artist, album, art, playing,
                        elapsedText, totalText, progress, shuffleEnabled, repeatMode, extra);
            case LARGE:
                return WidgetViewsFactory.populateLarge(ctx, title, artist, album, art, playing,
                        elapsedText, totalText, progress, shuffleEnabled, repeatMode, extra);
            case EXPANDED:
                return WidgetViewsFactory.populateExpanded(ctx, title, artist, album, art, playing,
                        elapsedText, totalText, progress, shuffleEnabled, repeatMode, extra);
            case COMPACT:
            default:
                return WidgetViewsFactory.populateCompact(ctx, title, artist, album, art, playing,
                        elapsedText, totalText, progress, shuffleEnabled, repeatMode, extra);
        }
    }

    /** Układ z rozmiaru widżetu (minimalna szerokość i wysokość, które podaje launcher); progi z zasobów, reguły w [PiterfyWidgetPlan]. */
    private static PiterfyWidgetPlan.Layout resolveLayout(Context ctx, int appWidgetId) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        android.os.Bundle opts = mgr.getAppWidgetOptions(appWidgetId);
        int minW = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) : 0;
        int minH = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) : 0;
        return PiterfyWidgetPlan.layoutFor(minW, minH,
                ctx.getResources().getInteger(R.integer.widget_medium_min_height_dp),
                ctx.getResources().getInteger(R.integer.widget_large_min_height_dp),
                ctx.getResources().getInteger(R.integer.widget_expanded_min_height_dp),
                PiterfyWidgetPlan.SMALL_MAX_WIDTH_DP);
    }

    private static final class TimingInfo {
        final String elapsedText;
        final String totalText;
        final int progress;

        TimingInfo(String elapsedText, String totalText, int progress) {
            this.elapsedText = elapsedText;
            this.totalText = totalText;
            this.progress = progress;
        }
    }

}
