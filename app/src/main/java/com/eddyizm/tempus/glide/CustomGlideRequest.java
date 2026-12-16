package com.eddyizm.tempus.glide;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import com.bumptech.glide.request.transition.DrawableCrossFadeFactory;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.signature.ObjectKey;
import com.eddyizm.tempus.App;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.ui.components.PiterfyCoverArtDrawable;
import com.eddyizm.tempus.ui.components.PiterfyCoverTileDrawable;
import com.eddyizm.tempus.util.PiterfyCoverArt;
import com.eddyizm.tempus.util.PiterfyCoverColors;
import com.eddyizm.tempus.util.PiterfyCoverRequestPlan;
import com.eddyizm.tempus.util.PiterfyCoverSize;
import com.eddyizm.tempus.util.PiterfyMotion;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.util.Util;
import com.google.android.material.elevation.SurfaceColors;

import java.util.Map;

public class CustomGlideRequest {
    private static final String TAG = "CustomGlideRequest";

    public static final int CORNER_RADIUS = Preferences.isCornerRoundingEnabled() ? Preferences.getRoundedCornerSize() : 1;

    public static final DiskCacheStrategy DEFAULT_DISK_CACHE_STRATEGY = DiskCacheStrategy.ALL;

    /** Czas płynnego pojawiania się okładki (ms). */
    private static final int COVER_FADE_MS = 180;

    public enum ResourceType {
        Unknown,
        Album,
        Artist,
        Folder,
        Directory,
        Playlist,
        Podcast,
        Radio,
        Song,
    }

    public static RequestOptions createRequestOptions(Context context, String item, ResourceType type) {
        return createRequestOptions(context, item, type, null, null);
    }

    /**
     * Piterfy: [title]/[subtitle] (np. tytuł albumu i wykonawca) pozwalają zastępczej okładce mieć monogram; bez nich
     * wygląd wynika z identyfikatora okładki albo z samego rodzaju.
     */
    public static RequestOptions createRequestOptions(Context context, String item, ResourceType type,
                                                      @Nullable String title, @Nullable String subtitle) {
        return createRequestOptions(context, item, type, title, subtitle, false);
    }

    /** [circle]: okładka będzie przycięta do koła (zdjęcia wykonawców), więc zamienniki też są kołem. */
    public static RequestOptions createRequestOptions(Context context, String item, ResourceType type,
                                                      @Nullable String title, @Nullable String subtitle, boolean circle) {
        // Jeden zamiennik dla fallback i error: w jednym żądaniu Glide pokazuje najwyżej jeden z nich naraz (fallback gdy
        // model jest pusty, error gdy ładowanie się nie udało), więc wspólny obiekt jest bezpieczny. Dotąd każdy bind
        // listy budował dwie identyczne okładki rysowane na Canvasie (po sześć Paintów każda), nawet gdy obraz był w cache.
        Drawable replacement = getPlaceholder(context, type, item, title, subtitle, circle);
        return new RequestOptions()
                .placeholder(coverPlaceholder(context, item, circle))
                .fallback(replacement)
                .error(replacement)
                .diskCacheStrategy(DEFAULT_DISK_CACHE_STRATEGY)
                .signature(new ObjectKey(item != null ? item : 0))
                .transform(new CenterCrop(), new PiterfyRoundedCorners(CustomGlideRequest.CORNER_RADIUS));
    }

    /**
     * Piterfy: placeholder w odcieniu okładki (kolor zapamiętany z poprzedniej wizyty), a gdy go nie znamy, neutralny kafel.
     * Kafel jest zaokrąglony tak samo jak gotowa okładka (koło dla wykonawcy), więc po załadowaniu nic nie „wskakuje”.
     */
    private static Drawable coverPlaceholder(Context context, @Nullable String coverId, boolean circle) {
        int surface = SurfaceColors.SURFACE_5.getColor(context);
        Integer average = PiterfyCoverColors.get(context, coverId);
        int color = average != null ? PiterfyCoverColors.tint(average, surface) : surface;
        return new PiterfyCoverTileDrawable(color, CORNER_RADIUS, circle);
    }

    @Nullable
    private static PiterfyCoverArt.Kind artKind(ResourceType type) {
        switch (type) {
            case Album:
                return PiterfyCoverArt.Kind.ALBUM;
            case Artist:
                return PiterfyCoverArt.Kind.ARTIST;
            case Playlist:
                return PiterfyCoverArt.Kind.PLAYLIST;
            case Podcast:
                return PiterfyCoverArt.Kind.PODCAST;
            case Radio:
                return PiterfyCoverArt.Kind.RADIO;
            case Song:
                return PiterfyCoverArt.Kind.SONG;
            default:
                return null;  // foldery i katalogi mają własne ikony, to nie okładki
        }
    }

    @Nullable
    private static Drawable getPlaceholder(Context context, ResourceType type, @Nullable String item,
                                           @Nullable String title, @Nullable String subtitle, boolean circle) {
        PiterfyCoverArt.Kind kind = artKind(type);
        if (kind != null) {
            // Piterfy: zamiast szarej ikony — deterministyczna, estetyczna okładka (gradient, wzór, monogram)
            return PiterfyCoverArtDrawable.create(context, kind, item, title, subtitle, CORNER_RADIUS, Preferences.isDarkThemeBlack(), circle);
        }
        switch (type) {
            case Folder:
                return AppCompatResources.getDrawable(context, R.drawable.ic_placeholder_folder);
            case Directory:
                return AppCompatResources.getDrawable(context, R.drawable.ic_placeholder_directory);
            default:
            case Unknown:
                return new PiterfyCoverTileDrawable(SurfaceColors.SURFACE_5.getColor(context), CORNER_RADIUS, circle);
        }
    }

    public static String createUrl(String item, int size) {
        // TODO Removed log statement but we should considering caching cover art using a hash
        Map<String, String> params = App.getSubsonicClientInstance(false).getParams();

        StringBuilder uri = new StringBuilder();

        uri.append(App.getSubsonicClientInstance(false).getUrl());
        uri.append("getCoverArt");

        if (params.containsKey("u") && params.get("u") != null)
            uri.append("?u=").append(Util.encode(params.get("u")));
        if (params.containsKey("p") && params.get("p") != null)
            uri.append("&p=").append(params.get("p"));
        if (params.containsKey("s") && params.get("s") != null)
            uri.append("&s=").append(params.get("s"));
        if (params.containsKey("t") && params.get("t") != null)
            uri.append("&t=").append(params.get("t"));
        if (params.containsKey("v") && params.get("v") != null)
            uri.append("&v=").append(params.get("v"));
        if (params.containsKey("c") && params.get("c") != null)
            uri.append("&c=").append(params.get("c"));
        if (size != -1)
            uri.append("&size=").append(size);

        uri.append("&id=").append(item);

        return uri.toString();
    }

    public static void loadAlbumArtBitmap(Context context,
                                          String coverId,
                                          int size,
                                          CustomTarget<Bitmap> target) {
        String url = createUrl(coverId, size);
        var builder = Glide.with(context)
                .asBitmap()
                .load(url)
                .apply(createRequestOptions(context, coverId, ResourceType.Album));
        if (Preferences.isDataSavingMode()) {
            builder = builder.onlyRetrieveFromCache(true);
        }
        builder.into(target);
    }

    public static class Builder {
        private final RequestManager requestManager;
        private final Context appContext;
        private final Context sourceContext;
        private final ResourceType type;
        private final String coverId;
        private String item;
        private String title;
        private String subtitle;
        private int targetDp = -1;
        private boolean circle;

        private Builder(Context context, String item, ResourceType type) {
            this.requestManager = Glide.with(context);
            this.appContext = context.getApplicationContext();
            this.sourceContext = context;
            this.type = type;
            this.coverId = item;

            if (PiterfyCoverRequestPlan.fetchesFromServer(type == ResourceType.Folder, item)) {
                this.item = createUrl(item, Preferences.getImageSize());
            }

            requestManager.applyDefaultRequestOptions(createRequestOptions(context, item, type));
        }

        public static Builder from(Context context, String item, ResourceType type) {
            return new Builder(context, item, type);
        }

        /** Piterfy: okładka będzie okrągła (zdjęcia wykonawców z circleCrop): zamienniki też są kołem. */
        public Builder round() {
            this.circle = true;
            return this;
        }

        /** Piterfy: tytuł (i podtytuł) dla monogramu zastępczej okładki, gdy serwer nie ma okładki. */
        public Builder label(@Nullable String title, @Nullable String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
            return this;
        }

        /**
         * Piterfy: bok miejsca na ekranie (dp). Pobiera okładkę w rozmiarze dobranym do niego (128…1024 px, ale nie więcej niż
         * wybrał użytkownik), zamiast oryginału 1500 px dla miniatury 52 dp.
         */
        public Builder size(int dp) {
            this.targetDp = dp;
            if (PiterfyCoverRequestPlan.fetchesFromServer(type == ResourceType.Folder, coverId)) {
                float density = appContext.getResources().getDisplayMetrics().density;
                this.item = createUrl(coverId, PiterfyCoverSize.pick(Preferences.getImageSize(), dp, density));
            }
            return this;
        }

        public RequestBuilder<Drawable> build() {
            RequestBuilder<Drawable> builder = requestManager
                    .load(item)
                    .apply(createRequestOptions(sourceContext, coverId, type, title, subtitle, circle))
                    .listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                            // Piterfy: uczy się koloru okładki dla placeholderów (raz na okładkę)
                            PiterfyCoverColors.learn(appContext, coverId, resource);
                            return false;
                        }
                    });
            // Piterfy: krótkie, płynne pojawianie się okładki zamiast twardego podmienienia (bez ruchu, gdy animacje są ograniczone)
            if (PiterfyMotion.enabled()) {
                builder = builder.transition(DrawableTransitionOptions.with(
                        new DrawableCrossFadeFactory.Builder(COVER_FADE_MS).setCrossFadeEnabled(true).build()));
            } else {
                builder = builder.transition(new DrawableTransitionOptions().dontTransition());
            }
            if (Preferences.isDataSavingMode()) {
                builder = builder.onlyRetrieveFromCache(true);
            }
            return builder;
        }
    }
}
