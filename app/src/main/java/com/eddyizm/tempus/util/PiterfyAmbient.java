package com.eddyizm.tempus.util;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.MutableLiveData;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.eddyizm.tempus.glide.CustomGlideRequest;

import java.util.function.IntConsumer;

/**
 * Piterfy: kolor "z okladki" jak w Spotify. Wylicza sredni kolor okladki granego utworu, sciemnia go do
 * poziomu, na ktorym bialy tekst jest czytelny, i udostepnia jako LiveData - na nim opieraja sie tlo
 * mini-odtwarzacza i gradient pelnego odtwarzacza.
 */
public final class PiterfyAmbient {
    public static final int DEFAULT = 0xFF2A2A2A;
    public static final int SURFACE = 0xFF121212;
    public static final MutableLiveData<Integer> COLOR = new MutableLiveData<>(DEFAULT);
    private static String lastCover;
    private static boolean lastEnabled = true;

    private PiterfyAmbient() {
    }

    /** Ustawienie Wygladu "Kolory z okladek" (bez aplikacji, np. w testach, kolory sa wlaczone). */
    private static boolean enabled() {
        try {
            return com.eddyizm.tempus.appearance.PiterfyAppearance.coverColorsEnabled();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** Wywolaj przy zmianie utworu; ten sam utwor nie pobiera okladki drugi raz, a znane okladki wracaja z pamieci. */
    public static void update(Context context, @Nullable String coverId) {
        update(context, coverId, null);
    }

    /**
     * Wariant z kolorem zastępczej okładki: gdy utwór nie ma okładki, tło odtwarzacza ma odcień wygenerowanego kafla
     * (PiterfyCoverArt), a nie neutralny szary, więc cała karta jest spójna.
     */
    public static void update(Context context, @Nullable String coverId, @Nullable Integer fallbackColor) {
        boolean enabled = enabled();
        if (coverId == null || !enabled) {
            lastCover = coverId;
            lastEnabled = enabled;
            COLOR.postValue(enabled && fallbackColor != null ? fallbackColor : DEFAULT);
            return;
        }
        if (coverId.equals(lastCover) && lastEnabled) return;
        lastCover = coverId;
        lastEnabled = true;
        Integer cached = PiterfyAmbientCache.get(context, coverId);
        if (cached != null) {
            COLOR.postValue(cached);
            return;
        }
        Glide.with(context.getApplicationContext())
                .asBitmap()
                .load(CustomGlideRequest.createUrl(coverId, 64))
                .into(new CustomTarget<Bitmap>(32, 32) {
                    @Override
                    public void onResourceReady(@NonNull Bitmap bitmap, @Nullable Transition<? super Bitmap> transition) {
                        int color = fromBitmap(bitmap);
                        PiterfyAmbientCache.put(context, coverId, color);
                        if (coverId.equals(lastCover)) COLOR.postValue(color);
                    }

                    @Override
                    public void onLoadFailed(@Nullable Drawable errorDrawable) {
                        if (coverId.equals(lastCover)) COLOR.postValue(DEFAULT);
                    }

                    @Override
                    public void onLoadCleared(@Nullable Drawable placeholder) {
                    }
                });
    }

    /**
     * Dominujacy, zywy kolor okladki jak w Spotify: piksele trafiaja do 12 koszykow odcieni, wazone
     * nasyceniem i jasnoscia (szarosci i czerni sie nie licza); wygrywa najciezszy koszyk. Kolor jest potem
     * sciemniony do poziomu, na ktorym bialy tekst jest czytelny.
     */
    static int fromBitmap(Bitmap bitmap) {
        int side = PiterfyPlayerPalette.SAMPLE_SIDE;
        Bitmap small = Bitmap.createScaledBitmap(bitmap, side, side, true);
        int[] pixels = new int[side * side];
        small.getPixels(pixels, 0, side, 0, 0, side, side);
        return PiterfyPlayerPalette.dominant(pixels);  // czysta logika (testy JVM): PiterfyPlayerPalette
    }

    /** Po zmianie ustawienia "Kolory z okladek": ponownie stosuje (albo zdejmuje) kolor aktualnej okladki. */
    public static void refresh(Context context) {
        update(context, lastCover);
    }

    /** Jednorazowo: kolor okladki podanego albumu/playlisty (np. dla gradientu strony albumu). */
    public static void forCover(Context context, @Nullable String coverId, IntConsumer done) {
        if (coverId == null) return;
        Glide.with(context.getApplicationContext())
                .asBitmap()
                .load(CustomGlideRequest.createUrl(coverId, 64))
                .into(new CustomTarget<Bitmap>(32, 32) {
                    @Override
                    public void onResourceReady(@NonNull Bitmap bitmap, @Nullable Transition<? super Bitmap> transition) {
                        done.accept(fromBitmap(bitmap));
                    }

                    @Override
                    public void onLoadCleared(@Nullable Drawable placeholder) {
                    }
                });
    }

    /**
     * Tlo strony jak w Spotify: kolor okladki u gory, plynnie przechodzacy w czern powierzchni. Kolor jest korygowany
     * tak, zeby bialy tekst mial kontrast co najmniej 4,5 (PiterfyCoverTheme), a przy wlaczonym Liquid Glass gradient jest
     * polprzezroczysty, zeby pod spodem bylo widac poswiaty szkla.
     */
    public static Drawable pageGradient(int color) {
        boolean glass = false;
        try {
            glass = com.eddyizm.tempus.appearance.PiterfyAppearance.glassEnabled();
        } catch (RuntimeException ignored) {
            // bez aplikacji (np. w testach) zwykly, nieprzezroczysty gradient
        }
        return new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                PiterfyCoverTheme.headerGradient(color, SURFACE, glass));
    }

    /**
     * Subskrybuje kolor i przekazuje go do {@code apply}, plynnie (ok. 500 ms) przechodzac od poprzedniego do nowego.
     * Nowy kolor w trakcie przejscia przerywa poprzednia animacje (zaczyna od koloru, ktory w tej chwili widac),
     * a subskrypcja i animacja koncza sie razem z {@code owner}.
     */
    public static void observe(LifecycleOwner owner, IntConsumer apply) {
        final int[] current = {COLOR.getValue() == null ? DEFAULT : COLOR.getValue()};
        final ValueAnimator[] running = {null};
        apply.accept(current[0]);
        COLOR.observe(owner, target -> {
            if (target == null) return;
            if (running[0] != null) running[0].cancel();
            if (target == current[0]) return;
            if (!PiterfyMotion.enabled()) {  // "ogranicz ruch" (ustawienie Wygladu albo systemowe): zmiana koloru bez animacji
                current[0] = target;
                apply.accept(target);
                return;
            }
            // postęp liniowy, łagodzenie i mieszanie robi PiterfyCoverTheme.fade (czysta funkcja: kontrast nie spada w trakcie)
            final int from = current[0];
            ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(com.eddyizm.tempus.util.PiterfyCoverTheme.FADE_MS);
            animator.setInterpolator(new android.view.animation.LinearInterpolator());
            animator.addUpdateListener(a -> {
                current[0] = PiterfyCoverTheme.fade(from, target, (float) a.getAnimatedValue());
                apply.accept(current[0]);
            });
            running[0] = animator;
            animator.start();
        });
        owner.getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner o) {
                if (running[0] != null) running[0].cancel();
                o.getLifecycle().removeObserver(this);
            }
        });
    }
}
