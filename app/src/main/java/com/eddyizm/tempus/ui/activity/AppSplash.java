package com.eddyizm.tempus.ui.activity;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.os.Build;
import android.view.View;
import androidx.core.splashscreen.SplashScreen;

/**
 * Shows the splash screen, lets its short animation finish (0.9 s from its start at most) and fades it into the app.
 * With animations switched off in the system settings, and before Android 13, it goes away as soon as the app is ready.
 */
final class AppSplash {
    private static final long ANIMATION_MS = 900;
    private static final long EXIT_MS = 220;

    private AppSplash() {}

    /** Call it before {@code super.onCreate()}. */
    static void show(Activity activity) {
        SplashScreen screen = SplashScreen.installSplashScreen(activity);
        // On Android 12 a custom exit resets the colours of the system bars to those of the XML theme,
        // and MainActivity has already set its own (ManualEdgeToEdge).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        screen.setOnExitAnimationListener(splash -> {
            long started = splash.getIconAnimationStartMillis();
            if (!ValueAnimator.areAnimatorsEnabled() || started <= 0) {
                splash.remove();
                return;
            }
            long left = Math.max(0, Math.min(ANIMATION_MS, started + ANIMATION_MS - System.currentTimeMillis()));
            View view = splash.getView();
            view.postDelayed(() -> view.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(EXIT_MS)
                    .withEndAction(splash::remove).start(), left);
        });
    }
}
