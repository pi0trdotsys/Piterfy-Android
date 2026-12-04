package com.eddyizm.tempus.ui.fragment;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.util.Log;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.ui.components.PiterfyLetterIndex;
import com.eddyizm.tempus.ui.components.PiterfyLibraryBar;
import com.eddyizm.tempus.util.FavoriteRegistry;
import com.eddyizm.tempus.util.PiterfyLibraryPlan;
import com.eddyizm.tempus.util.PiterfyLibraryPrefs;
import com.google.android.material.appbar.AppBarLayout;
import com.eddyizm.tempus.databinding.FragmentArtistCatalogueBinding;
import com.eddyizm.tempus.helper.recyclerview.GridItemDecoration;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.ArtistCatalogueAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.util.TileSizeManager;
import com.eddyizm.tempus.viewmodel.ArtistCatalogueViewModel;
import com.eddyizm.tempus.subsonic.models.ArtistID3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public class ArtistCatalogueFragment extends Fragment implements ClickCallback {
    private static final String TAG = "ArtistCatalogueFragment";

    private FragmentArtistCatalogueBinding bind;
    private MainActivity activity;
    private ArtistCatalogueViewModel artistCatalogueViewModel;

    private ArtistCatalogueAdapter artistAdapter;

    // Piterfy: pasek filtrów i przełącznik siatka/lista, pasek liter, zapamiętane sortowanie, filtry liczone poza głównym wątkiem
    private PiterfyLibraryBar libraryBar;
    private PiterfyLetterIndex letterIndex;
    private GridLayoutManager layoutManager;
    private GridItemDecoration gridDecoration;
    private PiterfyLibraryPlan.Layout layoutMode = PiterfyLibraryPlan.Layout.GRID;
    private PiterfyLibraryPlan.Sort sort = PiterfyLibraryPlan.Sort.NAME;
    private long randomSeed = System.nanoTime();
    private String searchQuery = "";
    private int refreshGeneration = 0;
    private final ExecutorService libraryWorker = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int spanCount = 2;
    private int tileSpacing = 20;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        layoutMode = PiterfyLibraryPrefs.layout(PiterfyLibraryPrefs.ARTISTS);
        sort = PiterfyLibraryPrefs.sort(PiterfyLibraryPrefs.ARTISTS,
                PiterfyLibraryPrefs.artistSortFromConstant(Preferences.getArtistSortOrder()));

        initData();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();

        bind = FragmentArtistCatalogueBinding.inflate(inflater, container, false);
        View view = bind.getRoot();

        TileSizeManager.getInstance().calculateTileSize( requireContext() );
        spanCount = TileSizeManager.getInstance().getTileSpanCount( requireContext() );
        tileSpacing = TileSizeManager.getInstance().getTileSpacing( requireContext() );

        initAppBar();
        initArtistCatalogueView();

        return view;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bind = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        libraryWorker.shutdownNow();
    }

    private void initData() {
        artistCatalogueViewModel = new ViewModelProvider(requireActivity()).get(ArtistCatalogueViewModel.class);
        artistCatalogueViewModel.loadArtists();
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

            if ((bind.artistInfoSector.getHeight() + verticalOffset) < (2 * ViewCompat.getMinimumHeight(bind.toolbar))) {
                bind.toolbar.setTitle(R.string.artist_catalogue_title);
            } else {
                bind.toolbar.setTitle(R.string.empty_string);
            }
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initArtistCatalogueView() {
        layoutManager = new GridLayoutManager(requireContext(), spanCount);
        bind.artistCatalogueRecyclerView.setLayoutManager(layoutManager);
        bind.artistCatalogueRecyclerView.setHasFixedSize(true);

        artistAdapter = new ArtistCatalogueAdapter(this);
        artistAdapter.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        bind.artistCatalogueRecyclerView.setAdapter(artistAdapter);
        artistAdapter.setOnListChanged(this::updateIndexAndCount);

        initLibraryBar();
        initLetterIndex();
        applyLayout();

        artistCatalogueViewModel.getArtistList().observe(getViewLifecycleOwner(), artistList -> refresh());

        bind.artistCatalogueRecyclerView.setOnTouchListener((v, event) -> {
            hideKeyboard(v);
            return false;
        });

        bind.artistListSortImageView.setOnClickListener(view -> showPopupMenu(view, R.menu.sort_artist_popup_menu));
    }

    // ── Piterfy: filtry, siatka/lista, pasek liter ──

    private void initLibraryBar() {
        libraryBar = new PiterfyLibraryBar(requireContext(), new PiterfyLibraryBar.Features(false, true, false, false, true));
        libraryBar.setLayout(layoutMode);
        libraryBar.setOnFiltersChanged(filters -> {
            refresh();
            return kotlin.Unit.INSTANCE;
        });
        libraryBar.setOnToggleLayout(() -> {
            layoutMode = layoutMode.toggled();
            PiterfyLibraryPrefs.setLayout(PiterfyLibraryPrefs.ARTISTS, layoutMode);
            applyLayout();
            return kotlin.Unit.INSTANCE;
        });
        AppBarLayout.LayoutParams lp = new AppBarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setScrollFlags(0);                                  // pasek zostaje przypięty pod zwiniętym nagłówkiem
        bind.appBarLayout.addView(libraryBar, lp);
    }

    private void initLetterIndex() {
        letterIndex = new PiterfyLetterIndex(requireContext());
        letterIndex.setOnJump(stop -> {
            bind.appBarLayout.setExpanded(false, true);         // lista ma dostać całą wysokość
            layoutManager.scrollToPositionWithOffset(stop.getPosition(), 0);
            return kotlin.Unit.INSTANCE;
        });
        CoordinatorLayout.LayoutParams lp = new CoordinatorLayout.LayoutParams(
                Math.round(26 * getResources().getDisplayMetrics().density), ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = android.view.Gravity.END | android.view.Gravity.TOP;
        lp.setBehavior(new AppBarLayout.ScrollingViewBehavior());   // pod nagłówkiem, jak sama lista
        ((ViewGroup) bind.artistCatalogueRecyclerView.getParent()).addView(letterIndex, lp);
        bind.artistCatalogueRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (letterIndex != null && layoutManager != null) letterIndex.highlight(layoutManager.findFirstVisibleItemPosition());
            }
        });
    }

    /** Siatka (kafle wg rozmiaru z ustawień) albo lista (wiersze; kolumny z szerokości ekranu: tablet, składany, poziom). */
    private void applyLayout() {
        if (bind == null) return;
        boolean list = layoutMode == PiterfyLibraryPlan.Layout.LIST;
        int columns = list ? PiterfyLibraryPlan.listColumns(getResources().getConfiguration().screenWidthDp) : spanCount;
        layoutManager.setSpanCount(columns);
        if (gridDecoration != null) bind.artistCatalogueRecyclerView.removeItemDecoration(gridDecoration);
        int spacing = list ? Math.round(8 * getResources().getDisplayMetrics().density) : tileSpacing;
        gridDecoration = (list && columns == 1) ? null : new GridItemDecoration(columns, spacing, false);
        if (gridDecoration != null) bind.artistCatalogueRecyclerView.addItemDecoration(gridDecoration);
        artistAdapter.setListMode(list);
        libraryBar.setLayout(layoutMode);
    }

    /**
     * Filtr gwiazdki, szukanie po nazwie i sortowanie liczone na osobnym wątku; starsze przeliczenia są porzucane (numer przebiegu).
     * Szukanie ignoruje wielkość liter i znaki diakrytyczne (Łona znajdzie się po "lona").
     */
    private void refresh() {
        if (bind == null || libraryBar == null) return;
        List<ArtistID3> loaded = artistCatalogueViewModel.getArtistList().getValue();
        if (loaded == null) return;
        final List<ArtistID3> source = new ArrayList<>(loaded);
        final PiterfyLibraryPlan.Filters filters = libraryBar.filters();
        final PiterfyLibraryPlan.Sort sortNow = sort;
        final long seed = randomSeed;
        final String query = PiterfyLibraryPlan.fold(searchQuery).trim();
        final int generation = ++refreshGeneration;
        try {
            libraryWorker.execute(() -> {
                List<PiterfyLibraryPlan.Entry> entries = new ArrayList<>(source.size());
                for (int i = 0; i < source.size(); i++) {
                    ArtistID3 a = source.get(i);
                    if (!query.isEmpty() && !PiterfyLibraryPlan.fold(a.getName()).contains(query)) continue;
                    entries.add(new PiterfyLibraryPlan.Entry(i, a.getName(), null, 0, null, 0L, 0L, 0L,
                            FavoriteRegistry.resolve(FavoriteRegistry.Kind.ARTIST, a.getId(), a.getStarred() != null), false, a.getAlbumCount()));
                }
                List<PiterfyLibraryPlan.Entry> sorted = PiterfyLibraryPlan.sort(
                        PiterfyLibraryPlan.filter(entries, filters, System.currentTimeMillis()), sortNow, seed, true);
                List<ArtistID3> result = new ArrayList<>(sorted.size());
                for (PiterfyLibraryPlan.Entry e : sorted) result.add(source.get(e.getRef()));
                mainHandler.post(() -> {
                    if (generation != refreshGeneration || bind == null || artistAdapter == null) return;
                    artistAdapter.setItems(result);      // woła updateIndexAndCount
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // fragment się zamyka
        }
    }

    private String sortLabel() {
        switch (sort) {
            case RANDOM:
                return getString(R.string.menu_sort_random);
            case ALBUM_COUNT:
                return getString(R.string.menu_sort_album_count);
            default:
                return getString(R.string.menu_sort_name);
        }
    }

    /** Pasek liter i licznik wyników według tego, co adapter faktycznie wyświetla (po filtrach i szukaniu). */
    private void updateIndexAndCount() {
        if (bind == null || artistAdapter == null) return;
        List<ArtistID3> shown = artistAdapter.getItems();
        List<String> labels = new ArrayList<>(shown.size());
        for (ArtistID3 a : shown) labels.add(a.getName());
        List<PiterfyLibraryPlan.Stop> stops = PiterfyLibraryPlan.stops(labels, sort, true);
        letterIndex.setStops(stops);
        float density = getResources().getDisplayMetrics().density;
        bind.artistCatalogueRecyclerView.setPaddingRelative(Math.round(16 * density), bind.artistCatalogueRecyclerView.getPaddingTop(),
                Math.round((stops.isEmpty() ? 16 : 36) * density), bind.artistCatalogueRecyclerView.getPaddingBottom());
        List<ArtistID3> loaded = artistCatalogueViewModel.getArtistList().getValue();
        libraryBar.setCount(shown.size(), loaded == null ? 0 : loaded.size(), sortLabel());
        if (layoutManager != null) letterIndex.highlight(layoutManager.findFirstVisibleItemPosition());
    }

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        inflater.inflate(R.menu.toolbar_menu, menu);

        MenuItem searchItem = menu.findItem(R.id.action_search);

        SearchView searchView = (SearchView) searchItem.getActionView();
        searchView.setImeOptions(EditorInfo.IME_ACTION_DONE);

        searchView.setQueryHint(getString(R.string.filter_artist));
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                // this toast may be overkill...
                Toast.makeText(requireContext(), "Search: " + query, Toast.LENGTH_SHORT).show();
                filterArtists(query);
                return true;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                filterArtists(newText);
                return true;
            }
        });

        searchView.setPadding(-32, 0, 0, 0);
    }

    private void filterArtists(String query) {
        searchQuery = query == null ? "" : query;
        refresh();
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void showPopupMenu(View view, int menuResource) {
        PopupMenu popup = new PopupMenu(requireContext(), view);
        popup.getMenuInflater().inflate(menuResource, popup.getMenu());

        popup.setOnMenuItemClickListener(menuItem -> {
            PiterfyLibraryPlan.Sort chosen = null;
            if (menuItem.getItemId() == R.id.menu_artist_sort_name) {
                chosen = PiterfyLibraryPlan.Sort.NAME;
            } else if (menuItem.getItemId() == R.id.menu_artist_sort_random) {
                chosen = PiterfyLibraryPlan.Sort.RANDOM;
                randomSeed = System.nanoTime();             // ponowny wybór losowego tasuje od nowa
            } else if (menuItem.getItemId() == R.id.menu_artist_sort_album_count) {
                chosen = PiterfyLibraryPlan.Sort.ALBUM_COUNT;
            }
            if (chosen == null) return false;
            sort = chosen;
            PiterfyLibraryPrefs.setSort(PiterfyLibraryPrefs.ARTISTS, chosen);     // zapamiętane dla tego ekranu
            refresh();
            return true;
        });

        popup.show();
    }

    @Override
    public void onArtistClick(Bundle bundle) {
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.artistPageFragment, bundle);
        hideKeyboard(requireView());
    }

    @Override
    public void onArtistLongClick(Bundle bundle) {
        Navigation.findNavController(requireView()).navigate(R.id.artistBottomSheetDialog, bundle);
    }
}