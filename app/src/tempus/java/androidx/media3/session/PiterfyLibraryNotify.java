package androidx.media3.session;

import android.annotation.SuppressLint;

/**
 * Piterfy: tells every connected car that a list has changed. The public MediaLibrarySession.notifyChildrenChanged reaches only browsers
 * that subscribed through Media3 or the compat library; one using the platform MediaBrowser is never registered there. The legacy browser
 * service reaches both, but it is package-private, hence this package. If a Media3 update moves it, the build fails here.
 */
public final class PiterfyLibraryNotify {
    private PiterfyLibraryNotify() {}

    /** Call on the session's application thread. Does nothing until the first legacy browser has connected. */
    @SuppressLint("RestrictedApi") // deliberate: there is no public way to reach platform browsers (see above); covered by PiterfyAutoBrowseTest
    public static void childrenChanged(MediaLibraryService.MediaLibrarySession session, String parentId) {
        MediaLibraryServiceLegacyStub service = session.getImpl().getLegacyBrowserService();
        if (service != null) service.notifyChildrenChanged(parentId);
    }
}
