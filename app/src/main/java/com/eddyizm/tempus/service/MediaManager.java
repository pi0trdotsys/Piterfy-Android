package com.eddyizm.tempus.service;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaBrowser;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;

import com.eddyizm.tempus.database.dao.QueueDao;
import com.eddyizm.tempus.lan.LanRemoteSession;
import com.eddyizm.tempus.interfaces.MediaIndexCallback;
import com.eddyizm.tempus.model.Chronology;
import com.eddyizm.tempus.model.Queue;
import com.eddyizm.tempus.repository.ChronologyRepository;
import com.eddyizm.tempus.repository.QueueRepository;
import com.eddyizm.tempus.repository.SongRepository;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.subsonic.models.InternetRadioStation;
import com.eddyizm.tempus.subsonic.models.PodcastEpisode;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MappingUtil;
import com.eddyizm.tempus.util.ConnectionUtil;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.viewmodel.PlaybackViewModel;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@OptIn(markerClass = UnstableApi.class)
public class MediaManager {
    private static final String TAG = "MediaManager";
    private static WeakReference<MediaBrowser> attachedBrowserRef = new WeakReference<>(null);
    public static AtomicBoolean justStarted = new AtomicBoolean(false);
    public static AtomicBoolean continuousPlayIsRunning = new AtomicBoolean(false);

    private static final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();

    /**
     * Where a queue edit is applied: the service's own player, or a session controller.
     * The service returns null from livePlayer() once it is destroyed, so an edit that
     * arrives after that is dropped instead of reaching a released player; the check and the
     * edit both run on the app's main thread, which is also where the service is destroyed.
     * A controller always returns itself, which leaves the browser paths exactly as they
     * were: nothing on them was ever guarded by a release check.
     */
    public interface QueueTarget {
        @Nullable
        Player livePlayer();

        void requestPlayNextFixup(int insertPos, int count, int targetCount);
    }

    private static QueueTarget queueTargetFor(MediaBrowser browser) {
        return new QueueTarget() {
            @Override
            public Player livePlayer() {
                return browser;
            }

            @Override
            public void requestPlayNextFixup(int insertPos, int count, int targetCount) {
                Bundle args = new Bundle();
                args.putInt(Constants.PLAY_NEXT_INSERT_POS, insertPos);
                args.putInt(Constants.PLAY_NEXT_COUNT, count);
                args.putInt(Constants.PLAY_NEXT_TARGET_COUNT, targetCount);
                ListenableFuture<SessionResult> fixup = browser.sendCustomCommand(
                        new SessionCommand(Constants.CUSTOM_COMMAND_PLAY_NEXT, Bundle.EMPTY), args);
                Futures.addCallback(fixup, new FutureCallback<SessionResult>() {
                    @Override
                    public void onSuccess(SessionResult result) {
                        if (result.resultCode != SessionResult.RESULT_SUCCESS) {
                            Log.e(TAG, "insertPlayNext: play-next fixup rejected with code " + result.resultCode);
                        }
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        Log.e(TAG, "insertPlayNext: play-next fixup command failed", t);
                    }
                }, MoreExecutors.directExecutor());
            }
        };
    }

    public static void registerPlaybackObserver(
            ListenableFuture<MediaBrowser> browserFuture,
            PlaybackViewModel playbackViewModel
    ) {
        if (browserFuture == null) return;

        Futures.addCallback(browserFuture, new FutureCallback<MediaBrowser>() {
            @Override
            public void onSuccess(MediaBrowser browser) {
                MediaBrowser current = attachedBrowserRef.get();
                if (current != browser) {
                    browser.addListener(new Player.Listener() {
                        @Override
                        public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
                            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
                                    || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)
                                    || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {

                                String mediaId = player.getCurrentMediaItem() != null
                                        ? player.getCurrentMediaItem().mediaId
                                        : null;

                                boolean playing = player.getPlaybackState() == Player.STATE_READY
                                        && player.getPlayWhenReady();

                                playbackViewModel.update(mediaId, playing);
                            }
                        }
                    });

                    String mediaId = browser.getCurrentMediaItem() != null
                            ? browser.getCurrentMediaItem().mediaId
                            : null;
                    boolean playing = browser.getPlaybackState() == Player.STATE_READY && browser.getPlayWhenReady();
                    playbackViewModel.update(mediaId, playing);

                    attachedBrowserRef = new WeakReference<>(browser);
                } else {
                    String mediaId = browser.getCurrentMediaItem() != null
                            ? browser.getCurrentMediaItem().mediaId
                            : null;
                    boolean playing = browser.getPlaybackState() == Player.STATE_READY && browser.getPlayWhenReady();
                    playbackViewModel.update(mediaId, playing);
                }
            }

            @Override
            public void onFailure(@NonNull Throwable t) {
                Log.e(TAG, "Failed to get MediaBrowser instance", t);
            }
        }, MoreExecutors.directExecutor());
    }

    public static void onBrowserReleased(@Nullable MediaBrowser released) {
        MediaBrowser attached = attachedBrowserRef.get();
        if (attached == released) {
            attachedBrowserRef.clear();
        }
    }

    public static void reset(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture) {
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (mediaBrowserListenableFuture.get().isPlaying()) {
                            mediaBrowserListenableFuture.get().pause();
                        }

                        mediaBrowserListenableFuture.get().stop();
                        mediaBrowserListenableFuture.get().clearMediaItems();
                        clearDatabase();
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void hide(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture) {
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (mediaBrowserListenableFuture.get().isPlaying()) {
                            mediaBrowserListenableFuture.get().pause();
                        }
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void check(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture) {
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (mediaBrowserListenableFuture.get().getMediaItemCount() < 1) {
                            // The service restores this same queue and waits for the pings first,
                            // and reaching a browser means that restore is already in flight.
                            if (ConnectionUtil.pingsOutstanding()) return;

                            List<Child> media = getQueueRepository().getMedia();
                            if (media != null && media.size() >= 1) {
                                init(mediaBrowserListenableFuture, media);
                            }
                        }
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void init(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media) {
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        final MediaBrowser browser = mediaBrowserListenableFuture.get();

                        backgroundExecutor.execute(() -> {
                            final List<MediaItem> items = MappingUtil.mapMediaItems(media);
                            final Queue lastPlayed = getQueueRepository().getLastPlayedMedia();
                            final int found = lastPlayed != null
                                    ? MappingUtil.indexOfMediaId(items, lastPlayed.getId())
                                    : -1;

                            final int index = found >= 0 ? found : 0;
                            final long position = found >= 0 ? resumePosition(lastPlayed) : 0;

                            new Handler(Looper.getMainLooper()).post(() -> {
                                if (LanRemoteSession.isActive()) return;
                                // The user can start something while we map, and check() only
                                // tested this before the mapping began. Do not stomp their pick.
                                if (browser.getMediaItemCount() > 0) return;
                                browser.clearMediaItems();
                                browser.setMediaItems(items);
                                browser.seekTo(index, position);
                                browser.prepare();
                            });
                        });
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    public static void startQueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int startIndex) {
        long position = 0L;
        if (media != null && startIndex >= 0 && startIndex < media.size()) {
            Child selected = media.get(startIndex);
            if (com.eddyizm.tempus.util.PiterfyMedia.isPodcast(selected) || Constants.MEDIA_TYPE_PODCAST.equals(selected.getType())) {
                position = Preferences.getResumePoint(selected.getId());
                if (position == 0 && selected.getBookmarkPosition() != null) position = selected.getBookmarkPosition();
            }
        }
        startQueue(mediaBrowserListenableFuture, media, startIndex, position);
    }

    @OptIn(markerClass = UnstableApi.class)
    public static void startQueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int startIndex, long startPositionMs) {
        List<Child> partitioned = com.eddyizm.tempus.util.PiterfyQueues.partition(media, startIndex);
        if (partitioned.isEmpty()) return;
        if (partitioned.size() != media.size()) {
            int index = 0;
            for (int i = 0; i < startIndex; i++)
                if (com.eddyizm.tempus.util.PiterfyQueues.podcast(media.get(i)) == com.eddyizm.tempus.util.PiterfyQueues.podcast(media.get(startIndex))) index++;
            startQueue(mediaBrowserListenableFuture, partitioned, index, startPositionMs);
            return;
        }
        if (LanRemoteSession.routeSongs(media, "replace", startIndex, startPositionMs)) return;
        if (mediaBrowserListenableFuture != null) {

            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        final MediaBrowser browser = mediaBrowserListenableFuture.get();

                        // Map off the caller thread. getUri does a blocking DB lookup per song
                        // (each one spawns a Thread and joins it), and this listener runs via
                        // directExecutor on the click thread, so a large list froze the UI.
                        // Only the player calls go back to main.
                        backgroundExecutor.execute(() -> {
                            final List<MediaItem> items = MappingUtil.mapMediaItems(media);

                            new Handler(Looper.getMainLooper()).post(() -> {
                                if (LanRemoteSession.isActive()) return;
                                justStarted.set(true);
                                com.eddyizm.tempus.util.PiterfyQueues.save(browser);
                                final boolean djIntro = PiterfyDJSession.holdQueue(media, startIndex);
                                if (djIntro) browser.pause();
                                browser.setMediaItems(items, startIndex, startPositionMs);
                                browser.prepare();

                                Player.Listener timelineListener = new Player.Listener() {
                                    @Override
                                    public void onTimelineChanged(Timeline timeline, int reason) {
                                        int itemCount = browser.getMediaItemCount();
                                        if (itemCount > 0 && startIndex >= 0 && startIndex < itemCount) {
                                            if (LanRemoteSession.isActive()) { browser.removeListener(this); return; }
                                            if (!djIntro) browser.seekTo(startIndex, startPositionMs);
                                            if (!PiterfyDJSession.startCurrentIntroduction()) browser.play();
                                            browser.removeListener(this);
                                        } else {
                                            Log.d(TAG, "Cannot start playback: itemCount=" + itemCount + ", startIndex=" + startIndex);
                                        }
                                    }
                                };

                                browser.addListener(timelineListener);
                            });

                            if (!LanRemoteSession.isActive()) enqueueDatabase(media, true, 0);
                        });
                    }
                } catch (ExecutionException | InterruptedException e) {
                    Log.e(TAG, "Error in startQueue: " + e.getMessage(), e);
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void startQueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, Child media) {
        if (LanRemoteSession.routeSongs(Collections.singletonList(media), "replace", 0)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        MediaBrowser browser = mediaBrowserListenableFuture.get();
                        justStarted.set(true);
                        com.eddyizm.tempus.util.PiterfyQueues.save(browser);
                        browser.setMediaItem(MappingUtil.mapMediaItem(media));
                        browser.prepare();
                        browser.play();
                        enqueueDatabase(media, true, 0);
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void playDownloadedMediaItem(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, MediaItem mediaItem) {
        if (mediaItem != null && LanRemoteSession.routeSongs(Collections.singletonList(MappingUtil.mapToChild(mediaItem)), "replace", 0)) return;
        if (mediaBrowserListenableFuture != null && mediaItem != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        MediaBrowser mediaBrowser = mediaBrowserListenableFuture.get();
                        justStarted.set(true);
                        com.eddyizm.tempus.util.PiterfyQueues.save(mediaBrowser);
                        mediaBrowser.setMediaItem(mediaItem);
                        mediaBrowser.prepare();
                        mediaBrowser.play();
                        clearDatabase();
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void startRadio(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, InternetRadioStation internetRadioStation) {
        if (LanRemoteSession.rejectUnsupported()) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        MediaBrowser browser = mediaBrowserListenableFuture.get();
                        justStarted.set(true);
                        browser.setMediaItem(MappingUtil.mapInternetRadioStation(internetRadioStation));
                        browser.prepare();
                        browser.play();
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void startPodcast(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, PodcastEpisode podcastEpisode) {
        if (LanRemoteSession.rejectUnsupported()) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        MediaBrowser browser = mediaBrowserListenableFuture.get();
                        justStarted.set(true);
                        browser.setMediaItem(MappingUtil.mapMediaItem(podcastEpisode));
                        browser.prepare();
                        browser.play();
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    /**
     * Piterfy: kolejka odcinków podcastów od pierwszego („Poranny przegląd”). Zastępuje bieżącą kolejkę (poprzednia zostaje zapisana
     * w PiterfyQueues, jak przy startQueue). [resumeMs] to pozycje (ms) zaczętych odcinków po id: pierwszy odcinek startuje od swojej,
     * a pozostałe są przewijane do swojej pozycji, gdy dojdzie ich kolej. Mapowanie na elementy mediów (dostęp do bazy pobrań) idzie poza
     * wątkiem wywołującym, tak jak w startQueue.
     */
    @OptIn(markerClass = UnstableApi.class)
    public static void startPodcastQueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<PodcastEpisode> episodes, java.util.Map<String, Long> resumeMs) {
        if (episodes == null || episodes.isEmpty() || mediaBrowserListenableFuture == null) return;
        if (LanRemoteSession.rejectUnsupported()) return;
        final List<PodcastEpisode> list = new java.util.ArrayList<>(episodes);
        final java.util.Map<String, Long> resume = resumeMs == null ? new java.util.HashMap<>() : new java.util.HashMap<>(resumeMs);
        mediaBrowserListenableFuture.addListener(() -> {
            try {
                if (!mediaBrowserListenableFuture.isDone() || LanRemoteSession.isActive()) return;
                final MediaBrowser browser = mediaBrowserListenableFuture.get();
                backgroundExecutor.execute(() -> {
                    final List<MediaItem> items = new java.util.ArrayList<>();
                    for (PodcastEpisode episode : list) items.add(MappingUtil.mapMediaItem(episode));
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (LanRemoteSession.isActive() || items.isEmpty()) return;
                        justStarted.set(true);
                        com.eddyizm.tempus.util.PiterfyQueues.save(browser);
                        Long first = resume.remove(items.get(0).mediaId);
                        long start = first != null && first > 0L ? first : Math.max(0L, Preferences.getResumePoint(items.get(0).mediaId));
                        browser.setMediaItems(items, 0, start);
                        browser.prepare();
                        browser.play();
                        com.eddyizm.tempus.ui.components.PiterfyMorningBrief.attachResume(browser, items, resume);
                    });
                });
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error in startPodcastQueue: " + e.getMessage(), e);
            }
        }, MoreExecutors.directExecutor());
    }

    public static void enqueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, boolean playImmediatelyAfter) {
        if (LanRemoteSession.routeSongs(media, playImmediatelyAfter ? "next" : "append", 0)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        enqueue(queueTargetFor(mediaBrowserListenableFuture.get()), media, playImmediatelyAfter);
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void enqueue(QueueTarget queueTarget, List<Child> media, boolean playImmediatelyAfter) {
        Player player = queueTarget.livePlayer();
        if (player == null) {
            Log.d(TAG, "enqueue: queue target gone, dropping " + media.size() + " items");
            return;
        }

        Log.d(TAG, "enqueue");
        media = com.eddyizm.tempus.util.PiterfyQueues.routeEnqueue(player, media);
        if (media.isEmpty()) return;
        int current = player.getCurrentMediaItemIndex();
        if (playImmediatelyAfter && current != C.INDEX_UNSET) {
            enqueueDatabase(media, false, current + 1);
            insertPlayNext(queueTarget, player, MappingUtil.mapMediaItems(media));
        } else {
            enqueueDatabase(media, false, player.getMediaItemCount());
            player.addMediaItems(MappingUtil.mapMediaItems(media));
        }
    }

    public static void enqueue(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, Child media, boolean playImmediatelyAfter) {
        if (LanRemoteSession.routeSongs(Collections.singletonList(media), playImmediatelyAfter ? "next" : "append", 0)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        if (LanRemoteSession.isActive()) return;
                        Log.e(TAG, "enqueue");
                        MediaBrowser browser = mediaBrowserListenableFuture.get();
                        enqueue(queueTargetFor(browser), Collections.singletonList(media), playImmediatelyAfter);
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    // "Play next": insert the items right after the current item on the timeline, then —
    // once the insert has actually applied — ask the service to move them next in the
    // ExoPlayer shuffle order too. The shuffle order fixup must run on the service (only it
    // can setShuffleOrder), and it cannot run until the insert is visible on the timeline
    // (from a controller, addMediaItems updates the controller optimistically before the
    // session's async onAddMediaItems even runs), so the service stashes the request and
    // applies it from its own onTimelineChanged once the target count is reached, otherwise
    // the fixup would be clobbered by addMediaItems' own internal shuffle insert. The fixup
    // is a no-op when shuffle is off.
    private static void insertPlayNext(QueueTarget queueTarget, Player player, List<MediaItem> items) {
        if (items.isEmpty()) return;
        int insertPos = player.getCurrentMediaItemIndex() + 1;
        int targetCount = player.getMediaItemCount() + items.size();
        queueTarget.requestPlayNextFixup(insertPos, items.size(), targetCount);
        player.addMediaItems(insertPos, items);
    }

    public static void requestPlayNextFixup(MediaBrowser browser, int insertPos, int count, int targetCount) {
        queueTargetFor(browser).requestPlayNextFixup(insertPos, count, targetCount);
    }

    public static void shuffle(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int startIndex, int endIndex) {
        if (LanRemoteSession.routeSongs(media, "reorder", 0)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        Log.e(TAG, "shuffle");
                        final MediaBrowser browser = mediaBrowserListenableFuture.get();

                        backgroundExecutor.execute(() -> {
                            final List<MediaItem> mapped = MappingUtil.mapMediaItems(media);

                            new Handler(Looper.getMainLooper()).post(() -> {
                                browser.removeMediaItems(startIndex, endIndex + 1);
                                browser.addMediaItems(mapped.subList(startIndex, endIndex + 1));
                            });

                            swapDatabase(media);
                        });
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void swap(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int from, int to) {
        if (LanRemoteSession.routeEdit("move", from, to)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        Log.e(TAG, "swap");
                        mediaBrowserListenableFuture.get().moveMediaItem(from, to);
                        swapDatabase(media);
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void remove(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int toRemove) {
        if (LanRemoteSession.routeEdit("remove", toRemove, toRemove + 1)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        Log.e(TAG, "remove");
                        if (mediaBrowserListenableFuture.get().getMediaItemCount() > 1 && mediaBrowserListenableFuture.get().getCurrentMediaItemIndex() != toRemove) {
                            mediaBrowserListenableFuture.get().removeMediaItem(toRemove);
                            removeDatabase(media, toRemove);
                        } else {
                            removeDatabase(media, -1);
                        }
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    /** Undo a non-current removal only while the exact remaining timeline is unchanged. */
    public static void restoreQueueItem(ListenableFuture<MediaBrowser> future, Child song, int at, List<String> expected, Runnable stale) {
        if (LanRemoteSession.isActive() || future == null) { stale.run(); return; }
        future.addListener(() -> {
            try {
                MediaBrowser browser = future.get();
                List<String> actual = new ArrayList<>();
                for (int i=0;i<browser.getMediaItemCount();i++) actual.add(browser.getMediaItemAt(i).mediaId);
                if (LanRemoteSession.isActive() || !actual.equals(expected) || at < 0 || at > actual.size()) { stale.run(); return; }
                browser.addMediaItem(at, MappingUtil.mapMediaItems(Collections.singletonList(song)).get(0));
                enqueueDatabase(song, false, at);
            } catch (Exception e) { stale.run(); }
        }, androidx.core.content.ContextCompat.getMainExecutor(com.eddyizm.tempus.App.getContext()));
    }

    /** Piterfy: cofnięcie „Wyczyść kolejkę” — tylko gdy kolejka jest dokładnie taka, jak tuż po czyszczeniu (PiterfyQueuePlan). */
    public static void restoreQueueRange(ListenableFuture<MediaBrowser> future, List<Child> songs, int at, List<String> expected, Runnable stale) {
        if (LanRemoteSession.isActive() || future == null || songs.isEmpty()) { stale.run(); return; }
        future.addListener(() -> {
            try {
                MediaBrowser browser = future.get();
                List<String> actual = new ArrayList<>();
                for (int i = 0; i < browser.getMediaItemCount(); i++) actual.add(browser.getMediaItemAt(i).mediaId);
                if (LanRemoteSession.isActive() || !com.eddyizm.tempus.util.PiterfyQueuePlan.canRestore(actual, expected, at)) { stale.run(); return; }
                browser.addMediaItems(at, MappingUtil.mapMediaItems(songs));
                enqueueDatabase(songs, false, at);
            } catch (Exception e) { stale.run(); }
        }, androidx.core.content.ContextCompat.getMainExecutor(com.eddyizm.tempus.App.getContext()));
    }

    /**
     * Piterfy: nowa kolejność nadchodzących utworów („Po energii”) albo cofnięcie takiego ułożenia. [full] to cała kolejka w
     * docelowej kolejności (zmieniamy tylko część od [start], bieżący utwór gra dalej bez przerwy). Działa tylko wtedy, gdy kolejka
     * wygląda dokładnie tak, jak oczekiwano ([expectedIds], kolejność przed zmianą) — inaczej wołamy [stale] i niczego nie ruszamy.
     */
    public static void reorderUpcoming(ListenableFuture<MediaBrowser> future, List<Child> full, int start, List<String> expectedIds,
                                       Runnable done, Runnable stale) {
        if (full == null || start < 0 || start >= full.size()) { stale.run(); return; }
        if (LanRemoteSession.isActive()) {
            if (LanRemoteSession.routeSongs(full, "reorder", 0)) done.run(); else stale.run();
            return;
        }
        if (future == null) { stale.run(); return; }
        future.addListener(() -> {
            try {
                MediaBrowser browser = future.get();
                List<String> actual = new ArrayList<>();
                for (int i = 0; i < browser.getMediaItemCount(); i++) actual.add(browser.getMediaItemAt(i).mediaId);
                if (LanRemoteSession.isActive() || actual.size() != full.size() || !actual.equals(expectedIds)) { stale.run(); return; }
                List<MediaItem> mapped = MappingUtil.mapMediaItems(new ArrayList<>(full.subList(start, full.size())));
                browser.removeMediaItems(start, browser.getMediaItemCount());
                browser.addMediaItems(start, mapped);
                swapDatabase(new ArrayList<>(full));
                done.run();
            } catch (Exception e) { stale.run(); }
        }, androidx.core.content.ContextCompat.getMainExecutor(com.eddyizm.tempus.App.getContext()));
    }

    /**
     * Piterfy: cofnięcie „Zagraj następny” / „Dodaj na koniec” dla jednego utworu — usuwa go tylko, jeśli nadal leży tam, gdzie
     * go wstawiliśmy (zaraz po bieżącym albo na końcu) i nie jest właśnie grany.
     */
    public static void undoEnqueue(ListenableFuture<MediaBrowser> future, String songId, boolean next, Runnable stale) {
        if (LanRemoteSession.isActive() || future == null) { stale.run(); return; }
        future.addListener(() -> {
            try {
                MediaBrowser browser = future.get();
                List<String> actual = new ArrayList<>();
                for (int i = 0; i < browser.getMediaItemCount(); i++) actual.add(browser.getMediaItemAt(i).mediaId);
                int index = com.eddyizm.tempus.util.PiterfyQueuePlan.undoEnqueueIndex(actual, songId, next, browser.getCurrentMediaItemIndex());
                if (LanRemoteSession.isActive() || index < 0) { stale.run(); return; }
                browser.removeMediaItem(index);
                getQueueRepository().deleteRange(index, index + 1);
            } catch (Exception e) { stale.run(); }
        }, androidx.core.content.ContextCompat.getMainExecutor(com.eddyizm.tempus.App.getContext()));
    }

    /**
     * Piterfy: ponowne zagranie utworu z historii albo „Cofnij pominięcie” (plan: PiterfyQueuePlan.replayPlan). Utwór, który nadal
     * jest w kolejce (typowo właśnie pominięty), dostaje skok na jego miejsce, bez dubli; brakujący wchodzi zaraz po bieżącym i
     * reszta kolejki zostaje nietknięta. [positionMs] to miejsce, od którego wznowić (0 = od początku; odcinek bez własnej pozycji
     * wznawia się tam, gdzie skończyłeś). Utwór innego rodzaju niż bieżący (muzyka/podcast) trafia do swojej osobnej kolejki.
     */
    public static void replay(ListenableFuture<MediaBrowser> future, Child song, long positionMs) {
        if (song == null || future == null) return;
        if (LanRemoteSession.isActive()) { startQueue(future, song); return; }
        future.addListener(() -> {
            try {
                MediaBrowser browser = future.get();
                if (LanRemoteSession.isActive()) return;
                boolean podcast = com.eddyizm.tempus.util.PiterfyQueues.podcast(song);
                long start = Math.max(0L, positionMs);
                if (start == 0L && podcast) start = Math.max(0L, Preferences.getResumePoint(song.getId()));
                int count = browser.getMediaItemCount();
                MediaItem playing = browser.getCurrentMediaItem();
                if (count == 0 || playing == null) {
                    startQueue(future, Collections.singletonList(song), 0, start);
                    return;
                }
                if (com.eddyizm.tempus.util.PiterfyQueues.podcast(MappingUtil.mapToChild(playing)) != podcast) {
                    enqueue(future, song, true);   // routeEnqueue odkłada go do osobnej kolejki drugiego rodzaju
                    return;
                }
                List<String> ids = new ArrayList<>();
                for (int i = 0; i < count; i++) ids.add(browser.getMediaItemAt(i).mediaId);
                com.eddyizm.tempus.util.PiterfyQueuePlan.Replay plan =
                        com.eddyizm.tempus.util.PiterfyQueuePlan.replayPlan(ids, song.getId(), browser.getCurrentMediaItemIndex());
                if (plan.getInsertAt() >= 0) {
                    MediaItem item = MappingUtil.mapMediaItems(Collections.singletonList(song)).get(0);
                    requestPlayNextFixup(browser, plan.getInsertAt(), 1, count + 1);
                    browser.addMediaItem(plan.getInsertAt(), item);
                    enqueueDatabase(song, false, plan.getInsertAt());
                }
                browser.seekTo(plan.getSeekIndex(), start);
                browser.play();
            } catch (Exception e) {
                Log.e(TAG, "replay failed", e);
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(com.eddyizm.tempus.App.getContext()));
    }

    public static void removeRange(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, List<Child> media, int fromItem, int toItem) {
        if (LanRemoteSession.routeEdit("remove", fromItem, toItem)) return;
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        Log.e(TAG, "remove range");
                        mediaBrowserListenableFuture.get().removeMediaItems(fromItem, toItem);
                        removeRangeDatabase(media, fromItem, toItem);
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void removeRange(QueueTarget queueTarget, int fromItem, int toItem) {
        Player player = queueTarget.livePlayer();
        if (player == null) {
            Log.d(TAG, "removeRange: queue target gone");
            return;
        }

        player.removeMediaItems(fromItem, toItem);
        getQueueRepository().deleteRange(fromItem, toItem);
    }

    public static void getCurrentIndex(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture, MediaIndexCallback callback) {
        if (LanRemoteSession.isActive()) { callback.onRecovery(LanRemoteSession.current().getIndex()); return; }
        if (mediaBrowserListenableFuture != null) {
            mediaBrowserListenableFuture.addListener(() -> {
                try {
                    if (mediaBrowserListenableFuture.isDone()) {
                        callback.onRecovery(mediaBrowserListenableFuture.get().getCurrentMediaItemIndex());
                    }
                } catch (ExecutionException | InterruptedException e) {
                    e.printStackTrace();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    public static void setLastPlayedTimestamp(MediaItem mediaItem) {
        if (mediaItem != null) getQueueRepository().setLastPlayedTimestamp(mediaItem.mediaId);
    }

    public static void setResumePoint(MediaItem mediaItem, long ms) {
        if (mediaItem == null) return;
        MediaMetadata metadata = mediaItem.mediaMetadata;
        String type = metadata.extras != null ? metadata.extras.getString("type") : null;
        long durationMs = (metadata.extras != null ? metadata.extras.getInt("duration") : 0) * 1000L;

        // Radio/video are live or non-addressable - never write a position for them.
        if (Constants.MEDIA_TYPE_RADIO.equals(type) || Constants.MEDIA_TYPE_VIDEO.equals(type)) {
            return;
        }

        // Queue-row restore (#1055): the position that brings a song back where it stopped on
        // the next play-from-queue. Applies to every ordinary track, short or long.
        getQueueRepository().setResumePoint(mediaItem.mediaId, ms);

        // DSub model: don't auto-bookmark radio/video; the durable Continue-listening surface
        // (store + server bookmark) is scoped to podcasts, audiobooks, and long music tracks
        // (>10 min). No position cutoff here - the point is re-persisted periodically during
        // playback (see BaseMediaService) and cleared when the track plays to completion.
        if (!isResumable(type, durationMs)) {
            return;
        }

        String title = metadata.title != null ? metadata.title.toString() : null;
        String album = metadata.albumTitle != null ? metadata.albumTitle.toString() : null;
        String artist = metadata.artist != null ? metadata.artist.toString() : null;
        String albumId = metadata.extras != null ? metadata.extras.getString("albumId") : null;
        String coverArtId = metadata.extras != null ? metadata.extras.getString("coverArtId") : null;
        Preferences.saveResumePoint(mediaItem.mediaId, ms, title, album, artist, albumId, coverArtId, type, durationMs);
        // Mirror the resume point to the server bookmark so it syncs across devices.
        getQueueRepository().createServerBookmark(mediaItem.mediaId, ms);
    }

    static boolean isResumable(String type, long durationMs) {
        if (Constants.MEDIA_TYPE_PODCAST.equals(type) || Constants.MEDIA_TYPE_AUDIOBOOK.equals(type)) {
            return true;
        }
        // Only long music tracks; radio/video are live or not resumable.
        return Constants.MEDIA_TYPE_MUSIC.equals(type) && durationMs > 10L * 60L * 1000L;
    }

    /**
     * Clears the resume point + server bookmark for a song that played to completion, so a
     * fully-finished track no longer appears in "Continue listening".
     */
    public static void deleteResumePoint(MediaItem mediaItem) {
        if (mediaItem != null) {
            getQueueRepository().deleteServerBookmark(mediaItem.mediaId);
        }
    }

    /**
     * Saved resume position for a song, falling back to the legacy queue-row position
     * (playing_changed) so an upgrade from a pre-resume-point build keeps its spot.
     */
    public static long resumePosition(Queue lastPlayed) {
        long saved = Preferences.getResumePoint(lastPlayed.getId());
        return saved != 0 ? saved : Math.max(0L, lastPlayed.getPlayingChanged());
    }

    public static void scrobble(MediaItem mediaItem, boolean submission) {
        if (mediaItem != null && mediaItem.mediaMetadata.extras != null && Preferences.isScrobblingEnabled()) {
            getSongRepository().scrobble(mediaItem.mediaMetadata.extras.getString("id"), submission);
        }
    }

    // Last.fm rule: a play counts once it has passed half the track or 4 minutes, whichever comes first; never under 30 seconds.
    public static boolean meetsScrobbleThreshold(long positionMs, long durationMs) {
        if (durationMs <= 30_000L) return false;
        return positionMs >= Math.min(durationMs / 2, 240_000L);
    }

    @OptIn(markerClass = UnstableApi.class)
    public static void continuousPlay(MediaItem mediaItem,
                                      QueueTarget queueTarget) {
        continuousPlay(mediaItem, queueTarget, null);
    }
    @OptIn(markerClass = UnstableApi.class)
    public static void continuousPlay(MediaItem mediaItem,
                                      QueueTarget queueTarget,
                                      @Nullable Runnable onComplete) {
        if (continuousPlayIsRunning.get() || !Preferences.isInstantMixUsable()) {
            Log.d(TAG, "Continuous Play: already running");
            if (onComplete != null) onComplete.run();
            return;
        }
        Player player = queueTarget.livePlayer();
        if (player == null) {
            Log.d(TAG, "Continuous Play: queue target gone");
            if (onComplete != null) onComplete.run();
            return;
        }
        Log.d(TAG, "Continuous Play");

        Preferences.setLastInstantMix();
        continuousPlayIsRunning.set(true);

        // keep only NUMBER_TRACKS_KEEP_IN_QUEUE items in queue before starting continuous play
        int numberOfTracksKeepInQueue = Preferences.getNumberOfTracksKeepInQueue();
        int currentIndex = player.getCurrentMediaItem() != null
                ? player.getCurrentMediaItemIndex()
                : 0;
        int firstToKeep = Math.max(0, currentIndex - numberOfTracksKeepInQueue);
        if (firstToKeep > 0) {
            Log.d(TAG, "Continuous Play: purging " + firstToKeep + " old items from queue");
            removeRange(queueTarget, 0, firstToKeep);
        }
        String trackId = mediaItem.mediaId;

        // Piterfy: inteligentne odtwarzanie - wzorem jest kilka ostatnio granych utworow, a nie tylko biezacy,
        // z pamiecia zagranych, rankingiem gustu i roznorodnoscia wykonawcow (PiterfySmartPlayback).
        PiterfySmartPlayback.recommend(queueTarget, 8, filtered -> {
            Player live = queueTarget.livePlayer();
            boolean stillCurrent = live != null && live.getCurrentMediaItem() != null
                    && trackId.equals(live.getCurrentMediaItem().mediaId);
            if (!filtered.isEmpty()) {
                Log.d(TAG, "Continuous Play: adding " + filtered.size() + " similar tracks");
                if (stillCurrent) {
                    PiterfySmartPlayback.remember(filtered);
                    enqueue(queueTarget, filtered, true);
                }
                continuousPlayIsRunning.set(false);
                return;
            }
            if (Preferences.isFallbackToRandomTracksEnabled()) {
                Log.w(TAG, "Continuous Play: no new similar tracks, falling back to random songs");
                LiveData<List<Child>> randomSongs = getSongRepository().getRandomSample(25, null, null);
                randomSongs.observeForever(new Observer<List<Child>>() {
                    @Override
                    public void onChanged(List<Child> random) {
                        randomSongs.removeObserver(this);
                        if (random != null && !random.isEmpty()) {
                            List<Child> fresh = dedupAgainstQueue(random, queueTarget);
                            if (!fresh.isEmpty()) {
                                com.eddyizm.tempus.util.PiterfyLibrary.rankSongs(fresh, ranked -> {
                                    Player current = queueTarget.livePlayer();
                                    if (current != null && current.getCurrentMediaItem() != null && trackId.equals(current.getCurrentMediaItem().mediaId)) {
                                        PiterfySmartPlayback.remember(ranked);
                                        enqueue(queueTarget, ranked, true);
                                    }
                                    continuousPlayIsRunning.set(false);
                                });
                                return;
                            }
                        }
                        continuousPlayIsRunning.set(false);
                    }
                });
            } else {
                Log.w(TAG, "Continuous Play: no new similar tracks, random fallback disabled");
                continuousPlayIsRunning.set(false);
            }
        });
    }

    private static List<Child> dedupAgainstQueue(List<Child> candidates,
                                                  QueueTarget queueTarget) {
        Player player = queueTarget.livePlayer();
        if (player == null) return new ArrayList<>(candidates);

        Set<String> currentIds = new HashSet<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            currentIds.add(player.getMediaItemAt(i).mediaId);
        }

        return candidates.stream()
                .filter(child -> !currentIds.contains(child.getId()))
                .collect(Collectors.toList());
    }

    public static void saveChronology(MediaItem mediaItem) {
        if (mediaItem != null) {
            getChronologyRepository().insert(new Chronology(mediaItem));
        }
    }

    private static QueueRepository getQueueRepository() {
        return new QueueRepository();
    }

    private static SongRepository getSongRepository() {
        return new SongRepository();
    }

    private static ChronologyRepository getChronologyRepository() {
        return new ChronologyRepository();
    }

    private static void enqueueDatabase(List<Child> media, boolean reset, int afterIndex) {
        getQueueRepository().insertAll(media, reset, afterIndex);
    }

    private static void enqueueDatabase(Child media, boolean reset, int afterIndex) {
        getQueueRepository().insert(media, reset, afterIndex);
    }

    private static void swapDatabase(List<Child> media) {
        getQueueRepository().insertAll(media, true, 0);
    }

    private static void removeDatabase(List<Child> media, int toRemove) {
        if (toRemove != -1) {
            media.remove(toRemove);
            getQueueRepository().insertAll(media, true, 0);
        }
    }

    private static void removeRangeDatabase(List<Child> media, int fromItem, int toItem) {
        List<Child> toRemove = media.subList(fromItem, toItem);

        media.removeAll(toRemove);

        getQueueRepository().insertAll(media, true, 0);
    }

    public static void clearDatabase() {
        getQueueRepository().deleteAll();
    }
}
