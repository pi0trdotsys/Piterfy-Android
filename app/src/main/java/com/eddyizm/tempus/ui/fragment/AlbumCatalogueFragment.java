package com.eddyizm.tempus.ui.fragment;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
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
import androidx.annotation.OptIn;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.database.AppDatabase;
import com.eddyizm.tempus.model.Download;
import com.eddyizm.tempus.subsonic.models.AlbumID3;
import com.eddyizm.tempus.ui.components.PiterfyLetterIndex;
import com.eddyizm.tempus.ui.components.PiterfyLibraryBar;
import com.eddyizm.tempus.ui.components.PiterfyStateView;
import com.eddyizm.tempus.util.PiterfyConnectionMonitor;
import com.eddyizm.tempus.util.PiterfyErrorExplainer;
import com.eddyizm.tempus.util.PiterfyStatePlan;
import com.eddyizm.tempus.util.DownloadUtil;
import com.eddyizm.tempus.util.FavoriteRegistry;
import com.eddyizm.tempus.util.PiterfyLibraryPlan;
import com.eddyizm.tempus.util.PiterfyLibraryPrefs;
import com.google.android.material.appbar.AppBarLayout;
import com.eddyizm.tempus.databinding.FragmentAlbumCatalogueBinding;
import com.eddyizm.tempus.helper.recyclerview.GridItemDecoration;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.AlbumCatalogueAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.util.TileSizeManager;
import com.eddyizm.tempus.viewmodel.AlbumCatalogueViewModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@OptIn(markerClass = UnstableApi.class)
public class AlbumCatalogueFragment extends Fragment implements ClickCallback {
    private static final String TAG = "AlbumCatalogueFragment";

    private FragmentAlbumCatalogueBinding bind;
    private MainActivity activity;
    private AlbumCatalogueViewModel albumCatalogueViewModel;
    private int spanCount = 2;
    private int tileSpacing = 20;
    private AlbumCatalogueAdapter albumAdapter;
    private String currentSortOrder;
    private List<com.eddyizm.tempus.subsonic.models.AlbumID3> originalAlbums;

    // Piterfy: pasek filtrów i przełącznik siatka/lista, pasek liter, sortowanie i filtry liczone poza głównym wątkiem
    private PiterfyLibraryBar libraryBar;
    private PiterfyLetterIndex letterIndex;
    // Piterfy: pusto, filtr bez wyników, błąd i offline w jednym wspólnym wyglądzie (PiterfyStateView); ładowanie zostaje szkieletem siatki
    private PiterfyStateView albumsState;
    private SearchView searchView;
    private String searchQuery = "";
    private boolean catalogueFailed = false;
    private GridLayoutManager layoutManager;
    private GridItemDecoration gridDecoration;
    private PiterfyLibraryPlan.Layout layoutMode = PiterfyLibraryPlan.Layout.GRID;
    private PiterfyLibraryPlan.Sort sort = PiterfyLibraryPlan.Sort.NAME;
    private long randomSeed = System.nanoTime();
    private List<PiterfyLibraryPlan.Genre> genreList = Collections.emptyList();
    private int refreshGeneration = 0;
    private int deliveredGeneration = 0;      // ostatni przebieg filtrów, którego wynik trafił już do adaptera
    private final ExecutorService libraryWorker = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        currentSortOrder = Preferences.getAlbumSortOrder();
        sort = PiterfyLibraryPrefs.albumSortFromConstant(currentSortOrder);
        layoutMode = PiterfyLibraryPrefs.layout(PiterfyLibraryPrefs.ALBUMS);

        initData();
    }

    @Override
    public void onResume() {
        super.onResume();
        String latestSort = Preferences.getAlbumSortOrder();

        boolean changed = !latestSort.equals(currentSortOrder);
        if (changed) {
            currentSortOrder = latestSort;
            sort = PiterfyLibraryPrefs.albumSortFromConstant(currentSortOrder);
        }
        // Wracając na ekran odświeżamy listę, gdy zmieniło się sortowanie albo działa filtr "Pobrane" (pobrania mogły się zmienić).
        // Przy zwykłym powrocie kolejność nie zmienia się sama (losowa zostaje przy tym samym ziarnie).
        if (originalAlbums != null && libraryBar != null && (changed || libraryBar.filters().getDownloaded())) {
            refresh();
            updateSortIndicator();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        libraryWorker.shutdownNow();
        albumCatalogueViewModel.stopLoading();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();

        bind = FragmentAlbumCatalogueBinding.inflate(inflater, container, false);
        View view = bind.getRoot();

        TileSizeManager.getInstance().calculateTileSize( requireContext() );
        spanCount = TileSizeManager.getInstance().getTileSpanCount( requireContext() );
        tileSpacing = TileSizeManager.getInstance().getTileSpacing( requireContext() );

        initAppBar();
        initAlbumCatalogueView();
        initProgressLoader();

        return view;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        albumsState = null;
        searchView = null;
        bind = null;
    }

    private void initData() {
        albumCatalogueViewModel = new ViewModelProvider(requireActivity()).get(AlbumCatalogueViewModel.class);
        albumCatalogueViewModel.loadAlbums();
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
                bind.toolbar.setTitle(R.string.album_catalogue_title);
            } else {
                bind.toolbar.setTitle(R.string.empty_string);
            }
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initAlbumCatalogueView() {
        layoutManager = new GridLayoutManager(requireContext(), spanCount);
        bind.albumCatalogueRecyclerView.setLayoutManager(layoutManager);
        bind.albumCatalogueRecyclerView.setHasFixedSize(true);

        albumAdapter = new AlbumCatalogueAdapter(this, true);
        albumAdapter.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        bind.albumCatalogueRecyclerView.setAdapter(albumAdapter);
        albumsState = PiterfyStateView.twin(bind.albumCatalogueRecyclerView);
        albumsState.setActionListener(this::onStateAction);
        // po każdej zmianie wyświetlanej listy (filtry, szukanie, sortowanie) odświeżamy pasek liter i licznik
        albumAdapter.setOnListChanged(this::updateIndexAndCount);

        initLibraryBar();
        initLetterIndex();
        applyLayout();

        albumCatalogueViewModel.getAlbumList().observe(getViewLifecycleOwner(), albums -> {
            originalAlbums = albums;
            currentSortOrder = Preferences.getAlbumSortOrder();
            sort = PiterfyLibraryPrefs.albumSortFromConstant(currentSortOrder);
            refresh();
            updateSortIndicator();
        });

        bind.albumCatalogueRecyclerView.setOnTouchListener((v, event) -> {
            hideKeyboard(v);
            return false;
        });

        bind.albumListSortImageView.setOnClickListener(view -> showPopupMenu(view, R.menu.sort_album_popup_menu));
    }

    // ── Piterfy: filtry, siatka/lista, pasek liter ──

    private void initLibraryBar() {
        libraryBar = new PiterfyLibraryBar(requireContext(), new PiterfyLibraryBar.Features(true, true, true, true, true));
        libraryBar.setLayout(layoutMode);
        libraryBar.setGenreProvider(() -> genreList);
        libraryBar.setOnFiltersChanged(filters -> {
            refresh();
            return kotlin.Unit.INSTANCE;
        });
        libraryBar.setOnToggleLayout(() -> {
            layoutMode = layoutMode.toggled();
            PiterfyLibraryPrefs.setLayout(PiterfyLibraryPrefs.ALBUMS, layoutMode);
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
                getResources().getDimensionPixelSize(R.dimen.piterfy_letter_index_width), ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = android.view.Gravity.END | android.view.Gravity.TOP;
        lp.setBehavior(new AppBarLayout.ScrollingViewBehavior());   // pod nagłówkiem, jak sama lista
        ((ViewGroup) bind.albumCatalogueRecyclerView.getParent()).addView(letterIndex, lp);
        bind.albumCatalogueRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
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
        if (gridDecoration != null) bind.albumCatalogueRecyclerView.removeItemDecoration(gridDecoration);
        int spacing = list ? getResources().getDimensionPixelSize(R.dimen.piterfy_space_s) : tileSpacing;
        gridDecoration = (list && columns == 1) ? null : new GridItemDecoration(columns, spacing, false);
        if (gridDecoration != null) bind.albumCatalogueRecyclerView.addItemDecoration(gridDecoration);
        albumAdapter.setListMode(list);
        libraryBar.setLayout(layoutMode);
    }

    /**
     * Filtry, sortowanie i lista gatunków liczone na osobnym wątku (biblioteki mają tysiące albumów); wynik trafia do adaptera, który
     * dalej stosuje tekst z wyszukiwarki. Starsze przeliczenia są porzucane (numer przebiegu).
     */
    private void refresh() {
        if (bind == null || originalAlbums == null || libraryBar == null) return;
        final List<AlbumID3> source = new ArrayList<>(originalAlbums);
        final PiterfyLibraryPlan.Filters filters = libraryBar.filters();
        final PiterfyLibraryPlan.Sort sortNow = sort;
        final long seed = randomSeed;
        final Context appContext = requireContext().getApplicationContext();
        final int generation = ++refreshGeneration;
        try {
            libraryWorker.execute(() -> {
                Set<String> downloaded = filters.getDownloaded() ? downloadedAlbumIds(appContext) : Collections.<String>emptySet();
                List<PiterfyLibraryPlan.Entry> entries = new ArrayList<>(source.size());
                for (int i = 0; i < source.size(); i++) {
                    AlbumID3 a = source.get(i);
                    entries.add(new PiterfyLibraryPlan.Entry(i, a.getName(), a.getArtist(), a.getYear(), a.getGenre(),
                            time(a.getCreated()), time(a.getPlayed()), a.getPlayCount() != null ? a.getPlayCount() : 0L,
                            FavoriteRegistry.resolve(FavoriteRegistry.Kind.ALBUM, a.getId(), a.getStarred() != null),
                            a.getId() != null && downloaded.contains(a.getId()), 0));
                }
                List<PiterfyLibraryPlan.Genre> genres = PiterfyLibraryPlan.genres(entries);
                List<PiterfyLibraryPlan.Entry> sorted = PiterfyLibraryPlan.sort(
                        PiterfyLibraryPlan.filter(entries, filters, System.currentTimeMillis()), sortNow, seed, true);
                List<AlbumID3> result = new ArrayList<>(sorted.size());
                for (PiterfyLibraryPlan.Entry e : sorted) result.add(source.get(e.getRef()));
                mainHandler.post(() -> {
                    if (generation != refreshGeneration || bind == null || albumAdapter == null) return;
                    deliveredGeneration = generation;
                    genreList = genres;
                    albumAdapter.setItems(result);   // adapter dokłada szukanie tekstowe i woła updateIndexAndCount
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // fragment się zamyka
        }
    }

    private static long time(Date date) {
        return date == null ? 0L : date.getTime();
    }

    /**
     * Albumy z co najmniej jednym pobranym utworem. "Pobrany" musi się zgadzać z indeksem Media3 (jak na stronie albumu): sam wiersz
     * w bazie nie wystarcza, bo plik mógł zostać usunięty poza aplikacją.
     */
    private static Set<String> downloadedAlbumIds(Context context) {
        Set<String> ids = new HashSet<>();
        try {
            var tracker = DownloadUtil.getDownloadTracker(context);
            for (Download download : AppDatabase.getInstance().downloadDao().getAllSync()) {
                if (download.getAlbumId() != null && tracker.isDownloaded(download.getId())) ids.add(download.getAlbumId());
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Nie udało się odczytać pobranych albumów", e);
        }
        return ids;
    }

    /** Pasek liter i licznik wyników według tego, co adapter faktycznie wyświetla (po filtrach i szukaniu). */
    private void updateIndexAndCount() {
        if (bind == null || albumAdapter == null) return;
        List<AlbumID3> shown = albumAdapter.getItems();
        List<String> labels = new ArrayList<>(shown.size());
        boolean byArtist = sort == PiterfyLibraryPlan.Sort.ARTIST;
        for (AlbumID3 a : shown) labels.add(byArtist ? a.getArtist() : a.getName());
        List<PiterfyLibraryPlan.Stop> stops = PiterfyLibraryPlan.stops(labels, sort, true);
        letterIndex.setStops(stops);
        // odstępy z tokenów: z paskiem liter prawy margines to jego szerokość plus mały odstęp
        int edge = getResources().getDimensionPixelSize(R.dimen.piterfy_space_l);
        int indexSpace = getResources().getDimensionPixelSize(R.dimen.piterfy_letter_index_width) + getResources().getDimensionPixelSize(R.dimen.piterfy_space_s);
        bind.albumCatalogueRecyclerView.setPaddingRelative(edge, bind.albumCatalogueRecyclerView.getPaddingTop(),
                stops.isEmpty() ? edge : indexSpace, bind.albumCatalogueRecyclerView.getPaddingBottom());
        libraryBar.setCount(shown.size(), originalAlbums == null ? 0 : originalAlbums.size(), getSortDisplayText(currentSortOrder));
        if (layoutManager != null) letterIndex.highlight(layoutManager.findFirstVisibleItemPosition());
        updateState();
    }

    /**
     * Jeden wybór stanu ekranu (PiterfyStatePlan): lista ma treść (stan się chowa), brak albumów, filtr albo szukanie bez wyników
     * („Wyczyść filtry” / „Wyczyść szukanie”), błąd z opisem z PiterfyErrorExplainer albo offline. Dopóki trwa ładowanie, stan się nie
     * pokazuje, bo pusty ekran zasłania szkielet siatki.
     */
    private void updateState() {
        if (bind == null || albumsState == null || albumAdapter == null || libraryBar == null) return;
        boolean online = !PiterfyConnectionMonitor.isUnavailable();
        PiterfyErrorExplainer.Explanation why = catalogueFailed
                ? PiterfyErrorExplainer.explain(PiterfyErrorExplainer.failureOf(PiterfyErrorExplainer.Source.LIST, null, online)) : null;
        boolean libraryHasAlbums = originalAlbums != null && !originalAlbums.isEmpty();
        PiterfyStatePlan.Narrowing narrowing = libraryHasAlbums
                ? PiterfyStatePlan.Narrowing.Companion.of(libraryBar.filters().getActive(), !searchQuery.isEmpty())
                : PiterfyStatePlan.Narrowing.NONE;
        albumsState.render(PiterfyStatePlan.decideNarrowed(albumAdapter.getItemCount() > 0 || catalogueLoading || refreshGeneration != deliveredGeneration, false, why, online,
                PiterfyStatePlan.Screen.LIBRARY_ALBUMS, narrowing, 0));
    }

    private void onStateAction(PiterfyStatePlan.Action action) {
        if (bind == null) return;
        switch (action) {
            case CLEAR_FILTERS:
                libraryBar.clearFilters(true);
                break;
            case CLEAR_SEARCH:
                if (searchView != null) searchView.setQuery("", false);
                break;
            case RETRY:
            case REFRESH:
                albumCatalogueViewModel.loadAlbums();
                break;
            default:
                break;
        }
    }

    // Piterfy: szkielet siatki, dopóki trwa ładowanie, a lista jest jeszcze pusta (nie miga przy szybkim ładowaniu)
    private boolean catalogueLoading = true;

    private void initSkeleton() {
        bind.albumCatalogueSkeleton.setShape(com.eddyizm.tempus.ui.components.PiterfySkeletonView.Shape.GRID);
        bind.albumCatalogueSkeleton.setRows(3);
        bind.albumCatalogueSkeleton.watch(() -> bind == null || !catalogueLoading
                || (albumAdapter != null && albumAdapter.getItemCount() > 0));
    }

    private void initProgressLoader() {
        initSkeleton();
        albumCatalogueViewModel.getFailedStatus().observe(getViewLifecycleOwner(), failed -> {
            catalogueFailed = Boolean.TRUE.equals(failed);
            updateState();
        });
        albumCatalogueViewModel.getLoadingStatus().observe(getViewLifecycleOwner(), isLoading -> {
            catalogueLoading = isLoading;
            updateState();
            if (isLoading) {
                bind.albumListSortImageView.setEnabled(false);
                bind.albumListProgressLoader.setVisibility(View.VISIBLE);
            } else {
                bind.albumListSortImageView.setEnabled(true);
                bind.albumListProgressLoader.setVisibility(View.GONE);
            }
        });
    }

    private void updateSortIndicator() {
        if (bind == null) return;

        String sortText = getSortDisplayText(currentSortOrder);
        bind.albumListSortTextView.setText(sortText);
        bind.albumListSortTextView.setVisibility(View.VISIBLE);
    }

    private String getSortDisplayText(String sortOrder) {
        if (sortOrder == null) return "";
        
        switch (sortOrder) {
            case Constants.ALBUM_ORDER_BY_NAME:
                return getString(R.string.menu_sort_name);
            case Constants.ALBUM_ORDER_BY_ARTIST:
                return getString(R.string.menu_group_by_artist);
            case Constants.ALBUM_ORDER_BY_YEAR:
                return getString(R.string.menu_sort_year);
            case Constants.ALBUM_ORDER_BY_RANDOM:
                return getString(R.string.menu_sort_random);
            case Constants.ALBUM_ORDER_BY_RECENTLY_ADDED:
                return getString(R.string.menu_sort_recently_added);
            case Constants.ALBUM_ORDER_BY_RECENTLY_PLAYED:
                return getString(R.string.menu_sort_recently_played);
            case Constants.ALBUM_ORDER_BY_MOST_PLAYED:
                return getString(R.string.menu_sort_most_played);
            default:
                return "";
        }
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
                albumAdapter.getFilter().filter(newText);
                return false;
            }
        });

        searchView.setPadding(-32, 0, 0, 0);
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) requireActivity().getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void showPopupMenu(View view, int menuResource) {
        PopupMenu popup = new PopupMenu(requireContext(), view);
        popup.getMenuInflater().inflate(menuResource, popup.getMenu());

        popup.setOnMenuItemClickListener(menuItem -> {
            String newSortOrder = null;
            
            if (menuItem.getItemId() == R.id.menu_album_sort_name) {
                newSortOrder = Constants.ALBUM_ORDER_BY_NAME;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_artist) {
                newSortOrder = Constants.ALBUM_ORDER_BY_ARTIST;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_year) {
                newSortOrder = Constants.ALBUM_ORDER_BY_YEAR;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_random) {
                newSortOrder = Constants.ALBUM_ORDER_BY_RANDOM;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_recently_added) {
                newSortOrder = Constants.ALBUM_ORDER_BY_RECENTLY_ADDED;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_recently_played) {
                newSortOrder = Constants.ALBUM_ORDER_BY_RECENTLY_PLAYED;
            } else if (menuItem.getItemId() == R.id.menu_album_sort_most_played) {
                newSortOrder = Constants.ALBUM_ORDER_BY_MOST_PLAYED;
            }

            if (newSortOrder != null) {
                currentSortOrder = newSortOrder;
                Preferences.setAlbumSortOrder(newSortOrder);
                sort = PiterfyLibraryPrefs.albumSortFromConstant(newSortOrder);
                if (sort == PiterfyLibraryPlan.Sort.RANDOM) randomSeed = System.nanoTime();    // ponowny wybór losowego tasuje od nowa
                refresh();
                updateSortIndicator();
                return true;
            }

            return false;
        });

        popup.show();
    }

    @Override
    public void onAlbumClick(Bundle bundle) {
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.albumPageFragment, bundle);
        hideKeyboard(requireView());
    }

    @Override
    public void onAlbumLongClick(Bundle bundle) {
        Navigation.findNavController(requireView()).navigate(R.id.albumBottomSheetDialog, bundle);
    }
}