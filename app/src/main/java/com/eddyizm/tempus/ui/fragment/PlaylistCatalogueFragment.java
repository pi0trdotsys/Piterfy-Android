package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.navigation.PiterfyNav;
import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.PopupMenu;
import android.widget.SearchView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.subsonic.models.Playlist;
import com.eddyizm.tempus.ui.components.PiterfyLetterIndex;
import com.eddyizm.tempus.ui.components.PiterfyLibraryBar;
import com.eddyizm.tempus.util.PiterfyLibraryPlan;
import com.eddyizm.tempus.util.Preferences;
import com.google.android.material.appbar.AppBarLayout;
import com.eddyizm.tempus.databinding.FragmentPlaylistCatalogueBinding;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.PlaylistHorizontalAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.viewmodel.PlaylistCatalogueViewModel;

@UnstableApi
public class PlaylistCatalogueFragment extends Fragment implements ClickCallback {
    private FragmentPlaylistCatalogueBinding bind;
    private com.eddyizm.tempus.ui.components.PiterfyStateView playlistsState;
    private MainActivity activity;
    private PlaylistCatalogueViewModel playlistCatalogueViewModel;

    private PlaylistHorizontalAdapter playlistHorizontalAdapter;

    // Piterfy: pasek liter (tylko przy sortowaniu po nazwie) i licznik wyników; reszta sortowań playlist zostaje jak była
    private PiterfyLetterIndex letterIndex;
    private PiterfyLibraryBar countBar;
    private LinearLayoutManager layoutManager;
    private int totalPlaylists = 0;
    private boolean playlistsLoaded = false;
    private String searchQuery = "";
    private SearchView searchView;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();

        bind = FragmentPlaylistCatalogueBinding.inflate(inflater, container, false);
        View view = bind.getRoot();
        playlistCatalogueViewModel = new ViewModelProvider(requireActivity()).get(PlaylistCatalogueViewModel.class);

        Bundle args = getArguments();
        if (args == null) {
            if (activity != null && activity.navController != null) activity.navController.navigateUp();
            return view;
        }

        init(args);
        initAppBar();
        initPlaylistCatalogueView();

        return view;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        searchView = null;
        bind = null;
    }

    private void init(Bundle args) {
        if (args.getString(Constants.PLAYLIST_ALL) != null) {
            playlistCatalogueViewModel.setType(Constants.PLAYLIST_ALL);
        } else if (args.getString(Constants.PLAYLIST_DOWNLOADED) != null) {
            playlistCatalogueViewModel.setType(Constants.PLAYLIST_DOWNLOADED);
        }
    }

    private void initAppBar() {
        activity.setSupportActionBar(bind.toolbar);

        if (activity.getSupportActionBar() != null) {
            activity.getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            activity.getSupportActionBar().setDisplayShowHomeEnabled(true);
        }

        bind.toolbar.setNavigationOnClickListener(v -> {
            hideKeyboard(v);
            activity.navController.navigateUp();
        });


        bind.appBarLayout.addOnOffsetChangedListener((appBarLayout, verticalOffset) -> {
            if (bind == null) return;

            if ((bind.albumInfoSector.getHeight() + verticalOffset) < (2 * ViewCompat.getMinimumHeight(bind.toolbar))) {
                bind.toolbar.setTitle(R.string.playlist_catalogue_title);
            } else {
                bind.toolbar.setTitle(R.string.empty_string);
            }
        });
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Piterfy: brak playlist w jednym wspólnym wyglądzie (PiterfyStateView)
        playlistsState = com.eddyizm.tempus.ui.components.PiterfyStateView.twin(bind.playlistCatalogueRecyclerView);
        playlistCatalogueViewModel.getSortedPlaylistList().observe(getViewLifecycleOwner(), playlists -> {
            if (playlists != null) {
                android.util.Log.d("TempusLog", "UI Update: Received " + playlists.size() + " items");
                totalPlaylists = playlists.size();
                playlistHorizontalAdapter.setItems(byNameIfNeeded(playlists));
                playlistHorizontalAdapter.notifyDataSetChanged(); 
                playlistsLoaded = true;
                updateState();
            }
        });
        playlistsState.setActionListener(action -> {
            if (bind == null) return;
            if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.CLEAR_SEARCH && searchView != null) searchView.setQuery("", false);
        });
    }

    /**
     * Wspólny stan ekranu (PiterfyStatePlan): lista z modelu jest pełna, a szukanie działa w adapterze, więc „brak playlist” to naprawdę brak
     * playlist, a pusty wynik szukania to „nic nie znaleziono” z akcją „Wyczyść szukanie”. Lista z treścią zawsze zostaje na wierzchu.
     */
    private void updateState() {
        if (bind == null || playlistsState == null || playlistHorizontalAdapter == null || !playlistsLoaded) return;
        com.eddyizm.tempus.util.PiterfyStatePlan.Narrowing narrowing = totalPlaylists > 0
                ? com.eddyizm.tempus.util.PiterfyStatePlan.Narrowing.Companion.of(false, !searchQuery.isEmpty())
                : com.eddyizm.tempus.util.PiterfyStatePlan.Narrowing.NONE;
        playlistsState.render(com.eddyizm.tempus.util.PiterfyStatePlan.decideNarrowed(
                playlistHorizontalAdapter.getItems() != null && !playlistHorizontalAdapter.getItems().isEmpty(), false, null,
                !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(),
                com.eddyizm.tempus.util.PiterfyStatePlan.Screen.PLAYLISTS, narrowing, 0));
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initPlaylistCatalogueView() {
        layoutManager = new LinearLayoutManager(requireContext());
        bind.playlistCatalogueRecyclerView.setLayoutManager(layoutManager);
        bind.playlistCatalogueRecyclerView.setHasFixedSize(true);

        playlistHorizontalAdapter = new PlaylistHorizontalAdapter(this);
        bind.playlistCatalogueRecyclerView.setAdapter(playlistHorizontalAdapter);
        playlistHorizontalAdapter.setOnListChanged(this::updateIndexAndCount);
        initCountBar();
        initLetterIndex();

        playlistCatalogueViewModel.getPlaylistList(getViewLifecycleOwner());

        bind.playlistCatalogueRecyclerView.setOnTouchListener((v, event) -> {
            hideKeyboard(v);
            return false;
        });

        bind.playlistListSortImageView.setOnClickListener(view -> showPopupMenu(view, R.menu.sort_playlist_popup_menu));
    }

    // ── Piterfy: licznik wyników i pasek liter ──

    private boolean sortedByName() {
        return Constants.PLAYLIST_ORDER_BY_NAME.equals(Preferences.getHomeSortPlaylists());
    }

    /**
     * Przy sortowaniu po nazwie układamy playlisty tą samą regułą co albumy (bez znaków diakrytycznych, bez "The ", cyfry i znaki na początku),
     * żeby kolejność zgadzała się z literami paska; pozostałe sortowania (przypięte, data, liczba utworów...) zostają z repozytorium.
     */
    private List<Playlist> byNameIfNeeded(List<Playlist> playlists) {
        if (!sortedByName()) return playlists;
        List<PiterfyLibraryPlan.Entry> entries = new ArrayList<>(playlists.size());
        for (int i = 0; i < playlists.size(); i++) entries.add(new PiterfyLibraryPlan.Entry(i, playlists.get(i).getName()));
        List<Playlist> sorted = new ArrayList<>(playlists.size());
        for (PiterfyLibraryPlan.Entry e : PiterfyLibraryPlan.sort(entries, PiterfyLibraryPlan.Sort.NAME, 0L, true)) sorted.add(playlists.get(e.getRef()));
        return sorted;
    }

    private String sortLabel() {
        String order = Preferences.getHomeSortPlaylists();
        if (order == null) return null;
        switch (order) {
            case Constants.PLAYLIST_ORDER_BY_NAME:
                return getString(R.string.menu_sort_name);
            case Constants.PLAYLIST_ORDER_BY_RANDOM:
                return getString(R.string.menu_sort_random);
            case Constants.PLAYLIST_ORDER_BY_PINNED:
                return getString(R.string.playlist_sort_pinned);
            case Constants.PLAYLIST_ORDER_BY_DATE:
                return getString(R.string.menu_sort_date_created);
            case Constants.PLAYLIST_ORDER_BY_SONGS:
                return getString(R.string.menu_sort_song_count);
            case Constants.PLAYLIST_ORDER_BY_LAST_PLAYED:
                return getString(R.string.playlist_sort_last_played);
            case Constants.PLAYLIST_ORDER_BY_LAST_UPDATED:
                return getString(R.string.playlist_sort_last_updated);
            case Constants.PLAYLIST_ORDER_BY_BOTH:
                return getString(R.string.playlist_sort_both);
            default:
                return null;
        }
    }

    private void initCountBar() {
        countBar = new PiterfyLibraryBar(requireContext(), new PiterfyLibraryBar.Features(false, false, false, false, false));
        AppBarLayout.LayoutParams lp = new AppBarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setScrollFlags(0);                                  // licznik zostaje przypięty pod zwiniętym nagłówkiem
        bind.appBarLayout.addView(countBar, lp);
    }

    private void initLetterIndex() {
        letterIndex = new PiterfyLetterIndex(requireContext());
        letterIndex.setOnJump(stop -> {
            bind.appBarLayout.setExpanded(false, true);         // lista ma dostać całą wysokość
            layoutManager.scrollToPositionWithOffset(stop.getPosition(), 0);
            return kotlin.Unit.INSTANCE;
        });
        CoordinatorLayout.LayoutParams lp = new CoordinatorLayout.LayoutParams(
                getResources().getDimensionPixelSize(R.dimen.piterfy_letter_index_width), ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = Gravity.END | Gravity.TOP;
        lp.setBehavior(new AppBarLayout.ScrollingViewBehavior());   // pod nagłówkiem, jak sama lista
        ((ViewGroup) bind.playlistCatalogueRecyclerView.getParent()).addView(letterIndex, lp);
        bind.playlistCatalogueRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (letterIndex != null && layoutManager != null) letterIndex.highlight(layoutManager.findFirstVisibleItemPosition());
            }
        });
    }

    private void updateIndexAndCount() {
        if (bind == null || playlistHorizontalAdapter == null || letterIndex == null) return;
        List<Playlist> shown = playlistHorizontalAdapter.getItems();
        List<PiterfyLibraryPlan.Stop> stops = java.util.Collections.emptyList();
        if (sortedByName()) {
            List<String> labels = new ArrayList<>(shown.size());
            for (Playlist p : shown) labels.add(p.getName());
            stops = PiterfyLibraryPlan.stops(labels, PiterfyLibraryPlan.Sort.NAME, true);
        }
        letterIndex.setStops(stops);
        // odstępy z tokenów: z paskiem liter prawy margines to jego szerokość plus mały odstęp
        int edge = getResources().getDimensionPixelSize(R.dimen.piterfy_space_xs);
        int indexSpace = getResources().getDimensionPixelSize(R.dimen.piterfy_letter_index_width) + edge;
        bind.playlistCatalogueRecyclerView.setPaddingRelative(edge, bind.playlistCatalogueRecyclerView.getPaddingTop(),
                stops.isEmpty() ? edge : indexSpace, bind.playlistCatalogueRecyclerView.getPaddingBottom());
        countBar.setCount(shown.size(), Math.max(totalPlaylists, shown.size()), sortLabel());
        if (layoutManager != null) letterIndex.highlight(layoutManager.findFirstVisibleItemPosition());
        updateState();
    }

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        inflater.inflate(R.menu.toolbar_menu, menu);

        MenuItem searchItem = menu.findItem(R.id.action_search);

        searchView = (SearchView) searchItem.getActionView();
        searchView.setImeOptions(EditorInfo.IME_ACTION_DONE);
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                searchView.clearFocus();
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                searchQuery = newText == null ? "" : newText.trim();
                playlistHorizontalAdapter.getFilter().filter(newText);
                return false;
            }
        });

        searchView.setPadding(-32, 0, 0, 0);
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void showPopupMenu(View view, int menuResource) {
        PopupMenu popup = new PopupMenu(requireContext(), view);
        popup.getMenuInflater().inflate(menuResource, popup.getMenu());

        popup.setOnMenuItemClickListener(menuItem -> {
            int id = menuItem.getItemId();
            if (id == R.id.menu_playlist_sort_name) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_NAME);
            } else if (id == R.id.menu_playlist_sort_pinned) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_PINNED);
            } else if (id == R.id.menu_playlist_sort_random) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_RANDOM);
            } else if (id == R.id.menu_playlist_sort_date) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_DATE);
            } else if (id == R.id.menu_playlist_sort_songs) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_SONGS);
            } else if (id == R.id.menu_playlist_sort_last_played) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_LAST_PLAYED);
            } else if (id == R.id.menu_playlist_sort_last_updated) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_LAST_UPDATED);
            } else if (id == R.id.menu_playlist_sort_both) {
                playlistCatalogueViewModel.setSortOrder(Constants.PLAYLIST_ORDER_BY_BOTH);
            }
            return true;
        });
        popup.show();
    }

    @Override
    public void onPlaylistClick(Bundle bundle) {
        bundle.putBoolean("is_offline", false);
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.playlistPageFragment, bundle);
        hideKeyboard(requireView());
    }

    @Override
    public void onPlaylistLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.playlistRowBottomSheetDialog, bundle);
    }
}