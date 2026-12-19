package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.navigation.PiterfyNav;
import android.os.Bundle;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.os.Handler;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.Navigation;


import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentLibraryBinding;
import com.eddyizm.tempus.helper.recyclerview.CustomLinearSnapHelper;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.navigation.NavigationController;
import com.eddyizm.tempus.repository.PlaylistRepository;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.AlbumAdapter;
import com.eddyizm.tempus.ui.adapter.ArtistAdapter;
import com.eddyizm.tempus.ui.adapter.GenreAdapter;
import com.eddyizm.tempus.ui.adapter.MusicFolderAdapter;
import com.eddyizm.tempus.ui.adapter.PlaylistHorizontalAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.viewmodel.LibraryViewModel;
import com.eddyizm.tempus.viewmodel.MainViewModel;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.List;
import java.util.Objects;

@UnstableApi
public class LibraryFragment extends Fragment implements ClickCallback {
    private static final String TAG = "LibraryFragment";

    private FragmentLibraryBinding bind;
    private MainActivity activity;
    private NavigationController navigationController;
    private LibraryViewModel libraryViewModel;
    private MainViewModel mainViewModel;

    private MusicFolderAdapter musicFolderAdapter;
    private AlbumAdapter albumAdapter;
    private ArtistAdapter artistAdapter;
    private GenreAdapter genreAdapter;
    private PlaylistHorizontalAdapter playlistHorizontalAdapter;

    private MaterialToolbar materialToolbar;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();
        navigationController = activity.getNavigationController();

        bind = FragmentLibraryBinding.inflate(inflater, container, false);
        View view = bind.getRoot();
        libraryViewModel = new ViewModelProvider(requireActivity()).get(LibraryViewModel.class);
        mainViewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);

        libraryViewModel.clearCacheIfMusicFolderChanged();

        init();

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        initAppBar();
        initMusicFolderView();
        initAlbumView();
        initArtistView();
        initGenreView();
        initPlaylistView();
        initSwipeToRefresh();
        initMusicFolderChangeListener();
        initSkeleton();
        initShortcuts();
        initEmptyState();
    }

    /** Piterfy: szkielet, dopóki żadna sekcja biblioteki nie ma treści; sam się pokazuje (po chwili) i chowa. */
    private void initSkeleton() {
        bind.librarySkeleton.setRows(2);
        bind.librarySkeleton.watch(() -> bind == null
                || bind.libraryAlbumSector.getVisibility() == View.VISIBLE
                || bind.libraryArtistSector.getVisibility() == View.VISIBLE
                || bind.libraryGenresSector.getVisibility() == View.VISIBLE
                || bind.libraryPlaylistSector.getVisibility() == View.VISIBLE);
    }

    private com.eddyizm.tempus.ui.components.PiterfyStateView libraryState;
    private long libraryStartedAt;

    /** Piterfy: chipy „Albumy · Wykonawcy · Gatunki” przewijają stronę do półki; chip jest widoczny tylko, gdy jego półka ma treść. */
    private void initShortcuts() {
        bind.libraryShortcutAlbums.setOnClickListener(v -> scrollToSector(bind.libraryAlbumSector));
        bind.libraryShortcutArtists.setOnClickListener(v -> scrollToSector(bind.libraryArtistSector));
        bind.libraryShortcutGenres.setOnClickListener(v -> scrollToSector(bind.libraryGenresSector));
        updateShortcutRow();
    }

    private void scrollToSector(View sector) {
        if (bind == null || sector.getVisibility() != View.VISIBLE) return;
        bind.fragmentLibraryNestedScrollView.smoothScrollTo(0, sector.getTop());
    }

    private void updateShortcutRow() {
        if (bind == null) return;
        bind.libraryShortcutAlbums.setVisibility(bind.libraryAlbumSector.getVisibility());
        bind.libraryShortcutArtists.setVisibility(bind.libraryArtistSector.getVisibility());
        bind.libraryShortcutGenres.setVisibility(bind.libraryGenresSector.getVisibility());
        int shown = (bind.libraryAlbumSector.getVisibility() == View.VISIBLE ? 1 : 0)
                + (bind.libraryArtistSector.getVisibility() == View.VISIBLE ? 1 : 0)
                + (bind.libraryGenresSector.getVisibility() == View.VISIBLE ? 1 : 0);
        // jeden chip nic nie skraca, więc rząd pokazujemy od dwóch półek
        bind.libraryShortcutScroll.setVisibility(shown >= 2 ? View.VISIBLE : View.GONE);
        updateEmptyState();
    }

    /**
     * Piterfy: pusta biblioteka (żadna sekcja nie ma treści) jako wspólny stan zamiast białej strony. Nie dokłada żadnych zapytań: czyta tylko widoczność
     * sekcji, którą i tak ustawiają obserwatory danych (także z pamięci podręcznej), więc nie miga, gdy dane są od razu. Dopóki trwa ładowanie
     * (sieć jest, nie minął limit szkieletu), stan czeka, a pokazuje go szkielet.
     */
    private void initEmptyState() {
        libraryState = new com.eddyizm.tempus.ui.components.PiterfyStateView(requireContext());
        libraryState.setActionListener(action -> {
            if (bind == null) return;
            if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.REFRESH || action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.RETRY) {
                libraryStartedAt = android.os.SystemClock.elapsedRealtime();
                pullToRefresh();
                updateEmptyState();
            }
        });
        bind.libraryLinearLayoutContainer.addView(libraryState, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        libraryStartedAt = android.os.SystemClock.elapsedRealtime();
        // po limicie czasu bez treści „ładowanie” przechodzi w „biblioteka jest pusta” (sekcje nie mają jednego sygnału „załadowano”)
        bind.getRoot().postDelayed(this::updateEmptyState, com.eddyizm.tempus.util.PiterfyStatePlan.HOME_SETTLE_MS + 200L);
    }

    private void updateEmptyState() {
        if (bind == null || libraryState == null) return;
        boolean hasContent = bind.libraryMusicFolderSector.getVisibility() == View.VISIBLE
                || bind.libraryAlbumSector.getVisibility() == View.VISIBLE
                || bind.libraryArtistSector.getVisibility() == View.VISIBLE
                || bind.libraryGenresSector.getVisibility() == View.VISIBLE
                || bind.libraryPlaylistSector.getVisibility() == View.VISIBLE;
        boolean online = !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable();
        long elapsed = android.os.SystemClock.elapsedRealtime() - libraryStartedAt;
        boolean settled = hasContent || com.eddyizm.tempus.util.PiterfyStatePlan.homeLoading(elapsed, online, false);
        libraryState.render(com.eddyizm.tempus.util.PiterfyStatePlan.decide(settled, false, null, online,
                com.eddyizm.tempus.util.PiterfyStatePlan.Screen.LIBRARY));
    }

    private void initMusicFolderChangeListener() {
        mainViewModel.getActiveMusicFolderId().observe(getViewLifecycleOwner(), musicFolderId ->
                libraryViewModel.reloadIfMusicFolderChanged(getViewLifecycleOwner()));
    }

    @Override
    public void onStart() {
        super.onStart();
        activity.toggleBottomNavigationBarVisibilityOnOrientationChange();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshPlaylistView();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        libraryState = null;
        bind = null;
    }

    private void init() {
        bind.albumCatalogueTextViewClickable.setOnClickListener(v -> PiterfyNav.go(activity.navController, R.id.action_libraryFragment_to_albumCatalogueFragment));
        bind.artistCatalogueTextViewClickable.setOnClickListener(v -> PiterfyNav.go(activity.navController, R.id.action_libraryFragment_to_artistCatalogueFragment));
        bind.genreCatalogueTextViewClickable.setOnClickListener(v -> PiterfyNav.go(activity.navController, R.id.action_libraryFragment_to_genreCatalogueFragment));
        bind.playlistCatalogueTextViewClickable.setOnClickListener(v -> {
            Bundle bundle = new Bundle();
            bundle.putString(Constants.PLAYLIST_ALL, Constants.PLAYLIST_ALL);
            PiterfyNav.go(activity.navController, R.id.action_libraryFragment_to_playlistCatalogueFragment, bundle);
        });

        // Album
        bind.albumCatalogueSampleTextViewRefreshable.setOnLongClickListener(view -> {
            libraryViewModel.refreshAlbumSample(getViewLifecycleOwner());
            return true;
        });
        bind.albumCatalogueSampleTextViewRefreshable.setOnClickListener( v ->
            PiterfyFeedback.info(requireContext(), R.string.library_toast_long_press_to_refresh)
        );

        // Artist
        bind.artistCatalogueSampleTextViewRefreshable.setOnLongClickListener(view -> {
            libraryViewModel.refreshArtistSample(getViewLifecycleOwner());
            return true;
        });
        bind.artistCatalogueSampleTextViewRefreshable.setOnClickListener( v ->
            PiterfyFeedback.info(requireContext(), R.string.library_toast_long_press_to_refresh)
        );

        // Genre
        bind.genreCatalogueSampleTextViewRefreshable.setOnLongClickListener(view -> {
            libraryViewModel.refreshGenreSample(getViewLifecycleOwner());
            return true;
        });
        bind.genreCatalogueSampleTextViewRefreshable.setOnClickListener(v ->
            PiterfyFeedback.info(requireContext(), R.string.library_toast_long_press_to_refresh)
        );

        // Playlist
        bind.playlistCatalogueSampleTextViewRefreshable.setOnLongClickListener(view -> {
            libraryViewModel.refreshPlaylistSample(getViewLifecycleOwner());
            return true;
        });
        bind.playlistCatalogueSampleTextViewRefreshable.setOnClickListener( v ->
            PiterfyFeedback.info(requireContext(), R.string.library_toast_long_press_to_refresh)
        );
    }

    private void initAppBar() {
        materialToolbar = bind.getRoot().findViewById(R.id.toolbar);

        activity.setSupportActionBar(materialToolbar);
        navigationController.setHamburgerMenuForLandscape(activity, materialToolbar);

        Objects.requireNonNull(materialToolbar.getOverflowIcon()).setTint(requireContext().getResources().getColor(R.color.titleTextColor, null));
    }

    private void initMusicFolderView() {
        if (!Preferences.isMusicDirectorySectionVisible()) {
            bind.libraryMusicFolderSector.setVisibility(View.GONE);
            return;
        }

        bind.musicFolderRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.musicFolderRecyclerView.setHasFixedSize(true);

        musicFolderAdapter = new MusicFolderAdapter(this);
        bind.musicFolderRecyclerView.setAdapter(musicFolderAdapter);
        libraryViewModel.getMusicFolders(getViewLifecycleOwner()).observe(getViewLifecycleOwner(), musicFolders -> {
            if (musicFolders == null) {
                if (bind != null) { bind.libraryMusicFolderSector.setVisibility(View.GONE); updateEmptyState(); }
            } else {
                if (bind != null)
                    bind.libraryMusicFolderSector.setVisibility(!musicFolders.isEmpty() ? View.VISIBLE : View.GONE);
                updateEmptyState();

                musicFolderAdapter.setItems(musicFolders);
            }
        });
    }

    private void initAlbumView() {
        bind.albumRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.albumRecyclerView.setHasFixedSize(true);

        albumAdapter = new AlbumAdapter(this);
        albumAdapter.setMaxCoverSizePx(requireContext().getResources().getDimensionPixelSize(R.dimen.piterfy_library_cover));
        bind.albumRecyclerView.setAdapter(albumAdapter);
        libraryViewModel.getAlbumSample(getViewLifecycleOwner()).observe(getViewLifecycleOwner(), albums -> {
            if (albums == null) {
                if (bind != null) { bind.libraryAlbumSector.setVisibility(View.GONE); updateShortcutRow(); }
            } else {
                if (bind != null)
                    bind.libraryAlbumSector.setVisibility(!albums.isEmpty() ? View.VISIBLE : View.GONE);
                updateShortcutRow();

                albumAdapter.setItems(albums);
            }
        });

        CustomLinearSnapHelper albumSnapHelper = new CustomLinearSnapHelper();
        albumSnapHelper.attachToRecyclerView(bind.albumRecyclerView);
    }

    private void initArtistView() {
        bind.artistRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.artistRecyclerView.setHasFixedSize(true);

        artistAdapter = new ArtistAdapter(this, false, false);
        artistAdapter.setMaxCoverSizePx(requireContext().getResources().getDimensionPixelSize(R.dimen.piterfy_library_cover));
        bind.artistRecyclerView.setAdapter(artistAdapter);
        libraryViewModel.getArtistSample(getViewLifecycleOwner()).observe(getViewLifecycleOwner(), artists -> {
            if (artists == null) {
                if (bind != null) { bind.libraryArtistSector.setVisibility(View.GONE); updateShortcutRow(); }
            } else {
                if (bind != null)
                    bind.libraryArtistSector.setVisibility(!artists.isEmpty() ? View.VISIBLE : View.GONE);
                updateShortcutRow();

                artistAdapter.setItems(artists);
            }
        });

        CustomLinearSnapHelper artistSnapHelper = new CustomLinearSnapHelper();
        artistSnapHelper.attachToRecyclerView(bind.artistRecyclerView);
    }

    private void initGenreView() {
        bind.genreRecyclerView.setLayoutManager(new GridLayoutManager(requireContext(), 3, GridLayoutManager.HORIZONTAL, false));
        bind.genreRecyclerView.setHasFixedSize(true);

        genreAdapter = new GenreAdapter(this);
        bind.genreRecyclerView.setAdapter(genreAdapter);

        libraryViewModel.getGenreSample(getViewLifecycleOwner()).observe(getViewLifecycleOwner(), genres -> {
            if (genres == null) {
                if (bind != null) { bind.libraryGenresSector.setVisibility(View.GONE); updateShortcutRow(); }
            } else {
                if (bind != null)
                    bind.libraryGenresSector.setVisibility(!genres.isEmpty() ? View.VISIBLE : View.GONE);
                updateShortcutRow();

                genreAdapter.setItems(genres);
            }
        });

        CustomLinearSnapHelper genreSnapHelper = new CustomLinearSnapHelper();
        genreSnapHelper.attachToRecyclerView(bind.genreRecyclerView);
    }

    private void initPlaylistView() {
        bind.playlistRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.playlistRecyclerView.setHasFixedSize(true);

        playlistHorizontalAdapter = new PlaylistHorizontalAdapter(this);
        bind.playlistRecyclerView.setAdapter(playlistHorizontalAdapter);
        libraryViewModel.getPlaylistSample(getViewLifecycleOwner()).observe(getViewLifecycleOwner(), playlists -> {
            if (playlists == null) {
                if (bind != null) { bind.libraryPlaylistSector.setVisibility(View.GONE); updateEmptyState(); }
            } else {
                if (bind != null)
                    bind.libraryPlaylistSector.setVisibility(!playlists.isEmpty() ? View.VISIBLE : View.GONE);
                updateEmptyState();

                playlistHorizontalAdapter.setItems(playlists);
            }
        });
    }

    private void refreshPlaylistView() {
        final Handler handler = new Handler();

        final Runnable runnable = () -> {
            if (getView() != null && bind != null && libraryViewModel != null)
                libraryViewModel.refreshPlaylistSample(getViewLifecycleOwner());
        };

        handler.postDelayed(runnable, 100);
    }

    @Override
    public void onAlbumClick(Bundle bundle) {
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.albumPageFragment, bundle);
    }

    @Override
    public void onAlbumLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.albumBottomSheetDialog, bundle);
    }

    @Override
    public void onArtistClick(Bundle bundle) {
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.artistPageFragment, bundle);
    }

    @Override
    public void onArtistLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.artistBottomSheetDialog, bundle);
    }

    @Override
    public void onGenreClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.songListPageFragment, bundle);
    }

    @Override
    public void onPlaylistClick(Bundle bundle) {
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.playlistPageFragment, bundle);
    }

    @Override
    public void onPlaylistLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.playlistRowBottomSheetDialog, bundle);
    }

    @Override
    public void onMusicFolderClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.indexFragment, bundle);
    }

    public void initSwipeToRefresh() {
        bind.swipeLibraryToRefresh.setOnRefreshListener(() -> {
            pullToRefresh();
            bind.swipeLibraryToRefresh.setRefreshing(false);
        });
    }

    private void pullToRefresh() {
        LifecycleOwner lifecycleOwner = getViewLifecycleOwner();
        libraryViewModel.refreshAlbumSample(lifecycleOwner);
        libraryViewModel.refreshGenreSample(lifecycleOwner);
        libraryViewModel.refreshArtistSample(lifecycleOwner);
        libraryViewModel.refreshPlaylistSample(lifecycleOwner);

    }
}
