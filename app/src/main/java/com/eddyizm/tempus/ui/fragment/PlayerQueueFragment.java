package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.util.PiterfyStrings;
import android.content.ComponentName;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.Observer;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaBrowser;
import androidx.media3.common.MediaItem;
import androidx.media3.session.SessionToken;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.InnerFragmentPlayerQueueBinding;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.service.DownloaderManager;
import com.eddyizm.tempus.service.MediaManager;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.subsonic.models.PlayQueue;
import com.eddyizm.tempus.ui.adapter.PlayerSongQueueAdapter;
import com.eddyizm.tempus.ui.dialog.PlaylistChooserDialog;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.DownloadUtil;
import com.eddyizm.tempus.util.ExternalAudioReader;
import com.eddyizm.tempus.util.ExternalAudioWriter;
import com.eddyizm.tempus.util.MappingUtil;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.viewmodel.PlaybackViewModel;
import com.eddyizm.tempus.viewmodel.PlayerBottomSheetViewModel;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

@UnstableApi
public class PlayerQueueFragment extends Fragment implements ClickCallback {
    private static final String TAG = "PlayerQueueFragment";

    private InnerFragmentPlayerQueueBinding bind;
    private com.eddyizm.tempus.ui.components.PiterfyStateView queueState;

    private PlayerBottomSheetViewModel playerBottomSheetViewModel;
    private PlaybackViewModel playbackViewModel;
    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;

    private PlayerSongQueueAdapter playerSongQueueAdapter;
    private List<Child> localQueue = new ArrayList<>();

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        bind = InnerFragmentPlayerQueueBinding.inflate(inflater, container, false);
        View view = bind.getRoot();

        playerBottomSheetViewModel = new ViewModelProvider(requireActivity()).get(PlayerBottomSheetViewModel.class);
        playbackViewModel = new ViewModelProvider(requireActivity()).get(PlaybackViewModel.class);

        bind.queueShuffleButton.setOnClickListener(v -> handleShuffleQueueClick());
        bind.queueSaveButton.setOnClickListener(v -> handleSaveToPlaylistClick());
        bind.queueMoreButton.setOnClickListener(this::showQueueMenu);

        initQueueRecyclerView();

        return view;
    }

    @Override
    public void onStart() {
        super.onStart();
        initializeBrowser();
        MediaManager.registerPlaybackObserver(mediaBrowserListenableFuture, playbackViewModel);
        observePlayback();
    }

    @Override
    public void onResume() {
        super.onResume();
        setMediaBrowserListenableFuture();
        updateNowPlayingItem();
        mediaBrowserListenableFuture.addListener(() -> {
            try {
                long position = com.eddyizm.tempus.lan.LanRemoteSession.isActive()
                        ? com.eddyizm.tempus.lan.LanRemoteSession.current().getIndex()
                        : mediaBrowserListenableFuture.get().getCurrentMediaItemIndex();
                requireActivity().runOnUiThread(() -> {
                    bind.playerQueueRecyclerView.scrollToPosition((int) position);
                });
            } catch (Exception e) {
                Log.e("PlayerQueueFragment", "Failed to get mediaBrowserListenableFuture in onResume", e);
            }
        }, MoreExecutors.directExecutor());
    }

    @Override
    public void onStop() {
        releaseBrowser();
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bind = null;
    }

    private void initializeBrowser() {
        mediaBrowserListenableFuture = new MediaBrowser.Builder(requireContext(), new SessionToken(requireContext(), new ComponentName(requireContext(), MediaService.class))).buildAsync();
    }

    private void releaseBrowser() {
        MediaBrowser.releaseFuture(mediaBrowserListenableFuture);
    }

    private void setMediaBrowserListenableFuture() {
        playerSongQueueAdapter.setMediaBrowserListenableFuture(mediaBrowserListenableFuture);
    }

    /** Pusta kolejka to stan ekranu (wspólny PiterfyStateView), niepusta pokazuje listę. */
    private void showQueueState(boolean hasItems) {
        if (queueState == null) return;
        queueState.bind(hasItems, false, null, !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(),
                com.eddyizm.tempus.util.PiterfyStatePlan.Screen.QUEUE);
    }

    private void initQueueRecyclerView() {
        bind.playerQueueRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.playerQueueRecyclerView.setHasFixedSize(true);

        // #883: the queue list draws to the bottom of the screen under the navigation bar (the
        // player sheet never gets a bottom inset). Pad the list by the bottom system bar inset,
        // read from the decor view, and let items scroll past it so the last row clears the bar.
        bind.playerQueueRecyclerView.setClipToPadding(false);
        bind.playerQueueRecyclerView.post(() -> {
            if (bind == null) return;
            WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(
                    requireActivity().getWindow().getDecorView());
            int navBottom = rootInsets == null ? 0
                    : rootInsets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            bind.playerQueueRecyclerView.setPadding(
                    bind.playerQueueRecyclerView.getPaddingLeft(),
                    bind.playerQueueRecyclerView.getPaddingTop(),
                    bind.playerQueueRecyclerView.getPaddingRight(),
                    navBottom);
        });

        playerSongQueueAdapter = new PlayerSongQueueAdapter(this);
        playerSongQueueAdapter.setQueueAction(this::queueAction);
        com.eddyizm.tempus.util.PiterfyLibrary.refresh(ignored -> { if(bind!=null)playerSongQueueAdapter.notifyDataSetChanged(); });
        bind.playerQueueRecyclerView.setAdapter(playerSongQueueAdapter);
        // Piterfy: pusta kolejka w jednym wspólnym wyglądzie (PiterfyStateView) zamiast pustej listy
        queueState = com.eddyizm.tempus.ui.components.PiterfyStateView.twin(bind.playerQueueRecyclerView);
        reapplyPlayback();

        playerBottomSheetViewModel.getQueueSong().observe(getViewLifecycleOwner(), queue -> {
            if (queue != null) {
                localQueue = queue.stream().map(item -> (Child) item).collect(Collectors.toList());
                if (!com.eddyizm.tempus.lan.LanRemoteSession.isActive()) {
                    playerSongQueueAdapter.setItems(new ArrayList<>(localQueue));
                    showQueueState(!localQueue.isEmpty());
                }
                reapplyPlayback();
            }
        });
        com.eddyizm.tempus.lan.LanRemoteSession.queueState().observe(getViewLifecycleOwner(), queue -> {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) {
                playerSongQueueAdapter.setItems(new ArrayList<>(queue));
                showQueueState(!queue.isEmpty());
                reapplyPlayback();
            }
        });
        com.eddyizm.tempus.lan.LanRemoteSession.state().observe(getViewLifecycleOwner(), state -> {
            if (!state.getActive()) {
                playerSongQueueAdapter.setItems(new ArrayList<>(localQueue));
                showQueueState(!localQueue.isEmpty());
            }
            reapplyPlayback();
        });

        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, ItemTouchHelper.LEFT) {
            int originalPosition = -1;
            int fromPosition = -1;
            int toPosition = -1;

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder, @NonNull RecyclerView.ViewHolder target) {
                if (originalPosition == -1) {
                    originalPosition = viewHolder.getBindingAdapterPosition();
                }

                fromPosition = viewHolder.getBindingAdapterPosition();
                toPosition = target.getBindingAdapterPosition();
                if(fromPosition<0||toPosition<0)return false;
                List<Child> items=playerSongQueueAdapter.getItems();
                items.add(toPosition,items.remove(fromPosition));
                recyclerView.getAdapter().notifyItemMoved(fromPosition, toPosition);
                com.eddyizm.tempus.util.PiterfyHaptics.tick(viewHolder.itemView);   // każde przeskoczenie o jedno miejsce „zatrzaskuje się”

                return true;
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder viewHolder, int actionState) {
                super.onSelectedChanged(viewHolder, actionState);
                if (viewHolder != null && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    com.eddyizm.tempus.util.PiterfyHaptics.heavy(viewHolder.itemView);   // chwycenie utworu do przeciągania
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);

                if (originalPosition != -1 && fromPosition != -1 && toPosition != -1) {
                    MediaManager.swap(mediaBrowserListenableFuture, playerSongQueueAdapter.getItems(), originalPosition, toPosition);
                    com.eddyizm.tempus.util.PiterfyHaptics.confirm(viewHolder.itemView);   // upuszczenie na nowym miejscu
                }

                originalPosition = -1;
                fromPosition = -1;
                toPosition = -1;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
                queueAction("remove",viewHolder.getBindingAdapterPosition());
            }
        }).attachToRecyclerView(bind.playerQueueRecyclerView);
    }

    private void updateNowPlayingItem() {
        playerSongQueueAdapter.notifyDataSetChanged();
    }

    private void queueAction(String action,int index) {
        if(bind==null||index<0||index>=playerSongQueueAdapter.getItems().size())return;
        Child song=playerSongQueueAdapter.getItem(index);
        if(action.equals("pin")){
            com.eddyizm.tempus.util.PiterfyLibrary.pin(song.getId(),!com.eddyizm.tempus.util.PiterfyLibrary.isPinned(song.getId()),ignored->{if(bind!=null)playerSongQueueAdapter.notifyDataSetChanged();},message->{if(bind!=null)PiterfyFeedback.infoLong(requireContext(), message);});return;
        }
        MediaManager.getCurrentIndex(mediaBrowserListenableFuture,new com.eddyizm.tempus.interfaces.MediaIndexCallback(){ @Override public void onRecovery(int current){
            if(bind==null||index>=playerSongQueueAdapter.getItems().size()||playerSongQueueAdapter.getItem(index)!=song)return;
            List<Child> items=playerSongQueueAdapter.getItems();
            if(index==current){com.eddyizm.tempus.util.PiterfyHaptics.reject(bind.getRoot());playerSongQueueAdapter.notifyDataSetChanged();PiterfyFeedback.info(requireContext(), PiterfyStrings.get(R.string.queue_keep_current));return;}
            if(action.equals("next")){
                int target=com.eddyizm.tempus.util.PiterfyQueuePlan.playNextTarget(index,current,items.size());
                if(target<0)return;
                items.add(target,items.remove(index));MediaManager.swap(mediaBrowserListenableFuture,items,index,target);playerSongQueueAdapter.notifyDataSetChanged();return;
            }
            boolean remote=com.eddyizm.tempus.lan.LanRemoteSession.isActive();
            if(remote&&com.eddyizm.tempus.lan.LanRemoteSession.isConnect()){
                com.eddyizm.tempus.connect.ConnectSession.removeUndoable(index,token->{if(bind!=null)com.google.android.material.snackbar.Snackbar.make(bind.getRoot(),PiterfyStrings.get(R.string.queue_removed,song.getTitle()),com.google.android.material.snackbar.Snackbar.LENGTH_LONG).setAction(R.string.song_bottom_sheet_undo,v->com.eddyizm.tempus.connect.ConnectSession.restoreRemoved(token)).show();});return;
            }
            List<String> expected=items.stream().map(Child::getId).collect(Collectors.toCollection(ArrayList::new));expected.remove(index);
            MediaManager.remove(mediaBrowserListenableFuture,items,index);playerSongQueueAdapter.notifyDataSetChanged();
            if(!remote)com.eddyizm.tempus.ui.components.PiterfyUndo.show(bind.getRoot(),PiterfyStrings.get(R.string.queue_removed,song.getTitle()),
                ()->MediaManager.restoreQueueItem(mediaBrowserListenableFuture,song,index,expected,()->{if(bind!=null)PiterfyFeedback.info(requireContext(), PiterfyStrings.get(R.string.queue_not_restored));}));
        }});
    }

    @Override
    public void onMediaClick(Bundle bundle) {
        MediaManager.startQueue(mediaBrowserListenableFuture, bundle.getParcelableArrayList(Constants.TRACKS_OBJECT), bundle.getInt(Constants.ITEM_POSITION));
    }

    private void observePlayback() {
        playbackViewModel.getCurrentSongId().observe(getViewLifecycleOwner(), id -> {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) { reapplyPlayback(); return; }
            if (playerSongQueueAdapter != null) {
                Boolean playing = playbackViewModel.getIsPlaying().getValue();
                playerSongQueueAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
        playbackViewModel.getIsPlaying().observe(getViewLifecycleOwner(), playing -> {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) { reapplyPlayback(); return; }
            if (playerSongQueueAdapter != null) {
                String id = playbackViewModel.getCurrentSongId().getValue();
                playerSongQueueAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
    }

    private void reapplyPlayback() {
        if (playerSongQueueAdapter != null) {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) {
                com.eddyizm.tempus.lan.LanRemoteState state = com.eddyizm.tempus.lan.LanRemoteSession.current();
                List<Child> queue = com.eddyizm.tempus.lan.LanRemoteSession.queueItems();
                String id = state.getIndex() >= 0 && state.getIndex() < queue.size() ? queue.get(state.getIndex()).getId() : null;
                playerSongQueueAdapter.setPlaybackState(id, state.getPlaying());
                return;
            }
            String id = playbackViewModel.getCurrentSongId().getValue();
            Boolean playing = playbackViewModel.getIsPlaying().getValue();
            playerSongQueueAdapter.setPlaybackState(id, playing != null && playing);
        }
    }

    /** Rzadsze akcje kolejki. „Wyczyść nadchodzące” jest na końcu i ma „Cofnij”; wczytanie z serwera tylko przy włączonej synchronizacji. */
    private void showQueueMenu(View anchor) {
        androidx.appcompat.widget.PopupMenu popup = new androidx.appcompat.widget.PopupMenu(requireContext(), anchor, android.view.Gravity.END);
        popup.getMenuInflater().inflate(R.menu.piterfy_queue_menu, popup.getMenu());
        popup.setForceShowIcon(true);
        popup.getMenu().findItem(R.id.queue_menu_load).setVisible(Preferences.isSyncronizationEnabled());
        popup.setOnMenuItemClickListener(item -> {
            if (bind == null) return true;
            int id = item.getItemId();
            if (id == R.id.queue_menu_energy) handleEnergyQueueClick();
            else if (id == R.id.queue_menu_history) handleHistoryClick();
            else if (id == R.id.queue_menu_download) {
                if (com.eddyizm.tempus.util.PiterfyOfflineGate.check(requireContext(), com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.DOWNLOAD)) handleDownloadAllClick();
            }
            else if (id == R.id.queue_menu_load) handleLoadQueueClick();
            else if (id == R.id.queue_menu_clear) handleClearQueueClick();
            return true;
        });
        popup.show();
    }

    private void handleShuffleQueueClick() {
        Log.d(TAG, "Shuffle Queue Clicked!");

        mediaBrowserListenableFuture.addListener(() -> {
            try {
                MediaBrowser mediaBrowser = mediaBrowserListenableFuture.get();
                int startPosition = (com.eddyizm.tempus.lan.LanRemoteSession.isActive()
                        ? com.eddyizm.tempus.lan.LanRemoteSession.current().getIndex() : mediaBrowser.getCurrentMediaItemIndex()) + 1;
                int endPosition = playerSongQueueAdapter.getItems().size() - 1;

                if (startPosition < endPosition) {
                    ArrayList<Integer> pool = new ArrayList<>();

                    for (int i = startPosition; i <= endPosition; i++) {
                        pool.add(i);
                    }

                    while (pool.size() >= 2) {
                        int fromPosition = (int) (Math.random() * (pool.size()));
                        int positionA = pool.get(fromPosition);
                        pool.remove(fromPosition);

                        int toPosition = (int) (Math.random() * (pool.size()));
                        int positionB = pool.get(toPosition);
                        pool.remove(toPosition);

                        Collections.swap(playerSongQueueAdapter.getItems(), positionA, positionB);
                        bind.playerQueueRecyclerView.getAdapter().notifyItemMoved(positionA, positionB);
                    }

                    MediaManager.shuffle(mediaBrowserListenableFuture, playerSongQueueAdapter.getItems(), startPosition, endPosition);
                }

            } catch (Exception e) {
                Log.e(TAG, "Error shuffling queue", e);
            }
        }, MoreExecutors.directExecutor());
    }

    /**
     * Piterfy: „Po energii” układa nadchodzące utwory tak, żeby energia, tempo i tonacja zmieniały się płynnie od bieżącego utworu
     * (cechy DJ z serwera; utwory bez cech i przypięte przez „Zagraj następny” zostają na miejscu). „Cofnij” przywraca poprzednią
     * kolejność, o ile kolejka nadal wygląda tak jak po ułożeniu.
     */
    private void handleEnergyQueueClick() {
        mediaBrowserListenableFuture.addListener(() -> {
            try {
                MediaBrowser mediaBrowser = mediaBrowserListenableFuture.get();
                boolean remote = com.eddyizm.tempus.lan.LanRemoteSession.isActive();
                int current = remote ? com.eddyizm.tempus.lan.LanRemoteSession.current().getIndex() : mediaBrowser.getCurrentMediaItemIndex();
                List<Child> items = playerSongQueueAdapter.getItems();
                int start = current + 1;
                if (current < 0 || start + 1 >= items.size()) {
                    PiterfyFeedback.info(requireContext(), R.string.piterfy_dj_energy_nothing);
                    return;
                }
                List<Child> before = new ArrayList<>(items);
                List<com.eddyizm.tempus.util.PiterfyEnergyQueue.Item> upcoming = new ArrayList<>();
                List<String> ids = new ArrayList<>();
                int known = 0;
                for (int i = start; i < before.size(); i++) {
                    String id = before.get(i).getId();
                    boolean pinned = com.eddyizm.tempus.util.PiterfyEnergyQueue.isPinned(id);
                    com.eddyizm.tempus.util.PiterfyDjModel.Features features = com.eddyizm.tempus.util.PiterfyDjFeatures.cached(id);
                    if (features != null && !pinned) known++;
                    upcoming.add(new com.eddyizm.tempus.util.PiterfyEnergyQueue.Item(id, features, pinned));
                    ids.add(id);
                }
                com.eddyizm.tempus.util.PiterfyDjFeatures.prefetch(ids);   // brakujące cechy na następny raz
                if (known < com.eddyizm.tempus.util.PiterfyEnergyQueue.MIN_MOVABLE) {
                    PiterfyFeedback.infoLong(requireContext(), R.string.piterfy_dj_energy_not_ready);
                    return;
                }
                final com.eddyizm.tempus.util.PiterfyDjModel.Features currentFeatures =
                        com.eddyizm.tempus.util.PiterfyDjFeatures.cached(before.get(current).getId());
                List<String> order = com.eddyizm.tempus.util.PiterfyEnergyQueue.order(currentFeatures, upcoming,
                        com.eddyizm.tempus.util.PiterfyDjFeatures.waveEnabled());
                if (order.equals(ids)) {
                    PiterfyFeedback.info(requireContext(), R.string.piterfy_dj_energy_already);
                    return;
                }
                java.util.Map<String, Child> byId = new java.util.HashMap<>();
                for (int i = start; i < before.size(); i++) byId.put(before.get(i).getId(), before.get(i));
                List<Child> after = new ArrayList<>(before.subList(0, start));
                for (String id : order) after.add(byId.get(id));
                List<String> beforeIds = new ArrayList<>();
                List<String> afterIds = new ArrayList<>();
                for (Child c : before) beforeIds.add(c.getId());
                for (Child c : after) afterIds.add(c.getId());
                final int from = start;
                MediaManager.reorderUpcoming(mediaBrowserListenableFuture, after, from, beforeIds, () -> {
                    if (bind == null) return;
                    applyQueueOrder(after, from);
                    com.eddyizm.tempus.util.PiterfyHaptics.confirm(bind.getRoot());
                    String jump = String.format(java.util.Locale.getDefault(), "%.2f → %.2f",
                            com.eddyizm.tempus.util.PiterfyEnergyQueue.averageJump(currentFeatures, ids, com.eddyizm.tempus.util.PiterfyDjFeatures::cached),
                            com.eddyizm.tempus.util.PiterfyEnergyQueue.averageJump(currentFeatures, order, com.eddyizm.tempus.util.PiterfyDjFeatures::cached));
                    if (remote) {
                        com.eddyizm.tempus.ui.components.PiterfyUndo.info(bind.getRoot(), getString(R.string.piterfy_dj_energy_done, jump));
                    } else {
                        com.eddyizm.tempus.ui.components.PiterfyUndo.show(bind.getRoot(), getString(R.string.piterfy_dj_energy_done, jump),
                                () -> MediaManager.reorderUpcoming(mediaBrowserListenableFuture, before, from, afterIds,
                                        () -> applyQueueOrder(before, from),
                                        () -> { if (bind != null) PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_undo_stale); }));
                    }
                }, () -> {
                    if (bind != null) PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_undo_stale);
                });
            } catch (Exception e) {
                Log.e(TAG, "Error ordering queue by energy", e);
            }
        }, MoreExecutors.directExecutor());
    }

    /** Podmienia nadchodzącą część listy w adapterze (bieżący utwór i to, co przed nim, zostają) po zmianie kolejności. */
    private void applyQueueOrder(List<Child> order, int from) {
        List<Child> items = playerSongQueueAdapter.getItems();
        if (items == null || order.size() != items.size()) return;
        for (int i = from; i < order.size(); i++) items.set(i, order.get(i));
        playerSongQueueAdapter.notifyItemRangeChanged(from, order.size() - from);
    }

    private void handleClearQueueClick() {
        Log.d(TAG, "Clear Queue Clicked!");

        mediaBrowserListenableFuture.addListener(() -> {
            try {
                MediaBrowser mediaBrowser = mediaBrowserListenableFuture.get();
                int startPosition = (com.eddyizm.tempus.lan.LanRemoteSession.isActive()
                        ? com.eddyizm.tempus.lan.LanRemoteSession.current().getIndex() : mediaBrowser.getCurrentMediaItemIndex()) + 1;
                int endPosition = playerSongQueueAdapter.getItems().size();

                // Piterfy: zanim lista się skurczy, zapamiętujemy usuwane utwory i to, jak kolejka ma wyglądać po usunięciu
                // (cofnięcie wstawi je z powrotem tylko wtedy, gdy kolejka nadal wygląda tak samo)
                boolean remote = com.eddyizm.tempus.lan.LanRemoteSession.isActive();
                List<Child> before = playerSongQueueAdapter.getItems();
                boolean anything = endPosition > startPosition && startPosition >= 0;
                List<Child> removed = anything ? new ArrayList<>(before.subList(startPosition, endPosition)) : new ArrayList<>();
                List<String> expected = new ArrayList<>();
                if (anything) for (int i = 0; i < startPosition; i++) expected.add(before.get(i).getId());
                final int restoreAt = startPosition;

                MediaManager.removeRange(mediaBrowserListenableFuture, playerSongQueueAdapter.getItems(), startPosition, endPosition);
                bind.playerQueueRecyclerView.getAdapter().notifyItemRangeRemoved(startPosition, endPosition - startPosition);

                if (anything && !remote) {
                    com.eddyizm.tempus.util.PiterfyHaptics.heavy(bind.getRoot());
                    com.eddyizm.tempus.ui.components.PiterfyUndo.show(bind.getRoot(),
                            getResources().getQuantityString(R.plurals.piterfy_queue_cleared, removed.size(), removed.size()),
                            () -> MediaManager.restoreQueueRange(mediaBrowserListenableFuture, removed, restoreAt, expected, () -> {
                                if (bind != null) PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_undo_stale);
                            }));
                }

            } catch (Exception e) {
                Log.e(TAG, "Error clearing queue", e);
            }
        }, MoreExecutors.directExecutor());
    }

    /** Piterfy: historia odtwarzania (ostatnie ~50 utworów, ponowne zagranie, „wróć do pominiętego”). */
    private void handleHistoryClick() {
        com.eddyizm.tempus.ui.dialog.PiterfyHistorySheet.show(requireActivity().getSupportFragmentManager());
    }

    private void handleSaveToPlaylistClick() {
        Log.d(TAG, "Save to Playlist Clicked!");

        List<Child> queueSongs = playerSongQueueAdapter.getItems();

        if (queueSongs == null || queueSongs.isEmpty()) {
            PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_empty);
            return;
        }

        Bundle bundle = new Bundle();
        bundle.putParcelableArrayList(Constants.TRACKS_OBJECT, new ArrayList<>(queueSongs));
        // Piterfy: nowa playlista z kolejki dostaje od razu nazwę z datą („Kolejka 2026-11-29 18:30”), do poprawienia
        bundle.putString(Constants.PLAYLIST_DEFAULT_NAME, com.eddyizm.tempus.util.PiterfyQueuePlan.defaultPlaylistName(
                getString(R.string.piterfy_queue_default_name), System.currentTimeMillis(), java.util.TimeZone.getDefault()));

        PlaylistChooserDialog dialog = new PlaylistChooserDialog();
        dialog.setArguments(bundle);
        dialog.show(requireActivity().getSupportFragmentManager(), null);
    }

    private void handleDownloadAllClick() {
        Log.d(TAG, "Download All Clicked!");

        List<Child> queueSongs = playerSongQueueAdapter.getItems();

        if (queueSongs == null || queueSongs.isEmpty()) {
            PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_empty);
            return;
        }

        int downloadCount = 0;
        
        if (Preferences.getDownloadDirectoryUri() == null) {
            List<MediaItem> mediaItemsToDownload = MappingUtil.mapMediaItems(queueSongs);
            List<com.eddyizm.tempus.model.Download> downloadModels = new ArrayList<>();

            for (Child child : queueSongs) {
                com.eddyizm.tempus.model.Download downloadModel =
                        new com.eddyizm.tempus.model.Download(child);
                downloadModel.setArtist(child.getArtist());
                downloadModel.setAlbum(child.getAlbum());
                downloadModel.setCoverArtId(child.getCoverArtId());
                downloadModels.add(downloadModel);
            }

            DownloaderManager downloaderManager = DownloadUtil.getDownloadTracker(requireContext());

            if (downloaderManager != null) {
                downloaderManager.download(mediaItemsToDownload, downloadModels);
                downloadCount = queueSongs.size();
                PiterfyFeedback.success(requireContext(), getResources().getQuantityString(R.plurals.songs_download_started, downloadCount, downloadCount));
                    
                new Handler().postDelayed(() -> {
                    if (playerSongQueueAdapter != null) {
                        playerSongQueueAdapter.notifyDataSetChanged();
                    }
                }, 1000);
            } else {
                Log.e(TAG, "DownloaderManager not initialized. Check DownloadUtil.");
                PiterfyFeedback.error(requireContext(), R.string.piterfy_queue_download_unavailable);
            }
        } else {
            for (Child song : queueSongs) {
                if (ExternalAudioReader.getUri(song) == null) {
                    ExternalAudioWriter.downloadToUserDirectory(requireContext(), song);
                    downloadCount++;
                }
            }
            
            if (downloadCount > 0) {
                PiterfyFeedback.success(requireContext(), getResources().getQuantityString(R.plurals.songs_download_started, downloadCount, downloadCount));
                    
                new Handler().postDelayed(() -> {
                    if (playerSongQueueAdapter != null) {
                        playerSongQueueAdapter.notifyDataSetChanged();
                    }
                }, 2000);
            } else {
                PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_all_downloaded);
            }
        }
    }

    private void handleLoadQueueClick() {
        Log.d(TAG, "Load Queue Clicked!");
        if (!Preferences.isSyncronizationEnabled()) {
            return;
        }

        PlayerBottomSheetViewModel playerBottomSheetViewModel = new ViewModelProvider(requireActivity()).get(PlayerBottomSheetViewModel.class);
        
        playerBottomSheetViewModel.getPlayQueue().observe(getViewLifecycleOwner(), new Observer<PlayQueue>() {
            @Override
            public void onChanged(PlayQueue playQueue) {
                playerBottomSheetViewModel.getPlayQueue().removeObserver(this);
                
                if (playQueue != null && playQueue.getEntries() != null && !playQueue.getEntries().isEmpty()) {
                    int currentIndex = 0;
                    for (int i = 0; i < playQueue.getEntries().size(); i++) {
                        if (playQueue.getEntries().get(i).getId().equals(playQueue.getCurrent())) {
                            currentIndex = i;
                            break;
                        }
                    }
                    
                    MediaManager.startQueue(mediaBrowserListenableFuture, playQueue.getEntries(), currentIndex);
                    
                    PiterfyFeedback.success(requireContext(), R.string.piterfy_queue_loaded);
                } else {
                    PiterfyFeedback.info(requireContext(), R.string.piterfy_queue_none_saved);
                }
            }
        });

    }
}
