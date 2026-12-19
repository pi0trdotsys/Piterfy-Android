package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.navigation.PiterfyNav;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.GridLayoutManager;

import com.eddyizm.tempus.App;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentHomeTabPiterfyPodcastBinding;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.subsonic.base.ApiResponse;
import com.eddyizm.tempus.subsonic.models.AlbumID3;

import java.util.ArrayList;
import java.util.List;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Piterfy: zakladka "Podcasty". Navidrome nie obsluguje podcastow z API Subsonic, wiec serwer Piterfy
 * (podcasts.py) zapisuje odcinki jako pliki audio z gatunkiem "Podcast" - kazda audycja to album.
 * Zakladka pokazuje te albumy; wejscie w audycje otwiera zwykla strone albumu, a pobieranie offline
 * dziala tak jak dla muzyki.
 */
@UnstableApi
public class HomeTabPiterfyPodcastFragment extends Fragment implements ClickCallback {
    private static final String TAG = "HomeTabPiterfyPodcast";
    private static final String GENRE = "Podcast";
    private static final int SPAN_COUNT = 2;

    private FragmentHomeTabPiterfyPodcastBinding bind;
    private com.eddyizm.tempus.ui.adapter.ContinueListeningAdapter continueAdapter;
    private com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaBrowser> browser;
    private com.eddyizm.tempus.ui.adapter.PiterfyShowGridAdapter adapter;
    private com.eddyizm.tempus.viewmodel.PiterfyPodcastViewModel model;
    // Piterfy: pusto, ładowanie i błąd bez treści w jednym wspólnym wyglądzie (PiterfyStateView) zamiast dawnego tekstu w siatce
    private com.eddyizm.tempus.ui.components.PiterfyStateView showsState;
    private com.google.android.material.button.MaterialButton briefButton;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        bind = FragmentHomeTabPiterfyPodcastBinding.inflate(inflater, container, false);
        return bind.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        bind.piterfyPodcastRecyclerView.setLayoutManager(new GridLayoutManager(requireContext(), Math.max(1, Math.min(4, (int)(getResources().getConfiguration().screenWidthDp / (160 * getResources().getConfiguration().fontScale))))));
        adapter = new com.eddyizm.tempus.ui.adapter.PiterfyShowGridAdapter(this);
        bind.piterfyPodcastRecyclerView.setAdapter(adapter);
        showsState = com.eddyizm.tempus.ui.components.PiterfyStateView.twin(bind.piterfyPodcastRecyclerView);
        showsState.setActionListener(action -> {
            if (bind == null || model == null) return;
            if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.CLEAR_FILTERS) bind.piterfyPodcastFilter.setChecked(false);
            else if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.RETRY || action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.REFRESH) model.refresh(true);
        });
        continueAdapter = new com.eddyizm.tempus.ui.adapter.ContinueListeningAdapter(null, true);
        bind.piterfyPodcastContinue.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(requireContext(), androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false));
        bind.piterfyPodcastContinue.setAdapter(continueAdapter);
        model = new androidx.lifecycle.ViewModelProvider(this).get(com.eddyizm.tempus.viewmodel.PiterfyPodcastViewModel.class);
        model.albums.observe(getViewLifecycleOwner(), ignored -> render());
        model.downloaded.observe(getViewLifecycleOwner(), ignored -> render());
        // kółko odświeżania tylko nad listą, która już jest; bez audycji ładowanie pokazuje szkielet stanu
        model.loading.observe(getViewLifecycleOwner(), loading -> { if (bind != null) { bind.piterfyPodcastRefresh.setRefreshing(Boolean.TRUE.equals(loading) && !visibleShows().isEmpty()); render(); } });
        model.failed.observe(getViewLifecycleOwner(), failed -> render());
        bind.piterfyPodcastRefresh.setOnRefreshListener(() -> {
            if (!com.eddyizm.tempus.util.PiterfyOfflineGate.check(requireContext(), com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.PODCAST_REFRESH)) { bind.piterfyPodcastRefresh.setRefreshing(false); return; }
            model.refresh(true);
        });
        bind.piterfyPodcastRetry.setOnClickListener(v -> model.refresh(true));
        bind.piterfyPodcastSubscriptions.setOnClickListener(v -> com.eddyizm.tempus.ui.dialog.PiterfyPodcastSubscriptions.show(requireContext(),
            model.albums.getValue() == null ? new ArrayList<>() : model.albums.getValue()));
        // Piterfy: wejście do kolejki „Do posłuchania” obok „Subskrypcje”
        com.eddyizm.tempus.ui.components.PiterfyPodcastControls.addListenLaterButton(bind.piterfyPodcastSubscriptions, this);
        // Piterfy: szukanie frazy we wszystkich transkrypcjach podcastów
        com.eddyizm.tempus.ui.dialog.PiterfyTranscriptSearchSheet.addButton(bind.piterfyPodcastSubscriptions, this);
        bind.piterfyPodcastFilter.setChecked(model.downloadedOnly);
        bind.piterfyPodcastFilter.setOnCheckedChangeListener((button, checked) -> { model.downloadedOnly = checked; render(); });
        // Piterfy: „Poranny przegląd” nad rzędem filtrów (zakładka nie ma menu „⋮”, a przycisk ma być na wierzchu); ukryty, dopóki plan jest pusty
        android.view.View filterRow = bind.piterfyPodcastFilterScroll;  // ChipGroup w nagłówku, który przewija się razem z siatką (AppBarLayout)
        android.view.ViewGroup root = (android.view.ViewGroup) filterRow.getParent();
        briefButton = com.eddyizm.tempus.ui.components.PiterfyMorningBrief.inflateButton(root);
        android.widget.LinearLayout.LayoutParams briefParams = (android.widget.LinearLayout.LayoutParams) briefButton.getLayoutParams();
        briefParams.setMarginStart(getResources().getDimensionPixelSize(R.dimen.piterfy_space_l));
        briefParams.bottomMargin = getResources().getDimensionPixelSize(R.dimen.piterfy_space_s);
        root.addView(briefButton, root.indexOfChild(filterRow), briefParams);
    }

    @Override
    public void onResume() {
        super.onResume();
        model.refresh(false);
        refreshResumeCards();
        // Poranny przegląd: plan zależy od postępu odcinków i ulubionych, więc przeliczamy go przy każdym powrocie na zakładkę
        if (briefButton != null) com.eddyizm.tempus.ui.components.PiterfyMorningBrief.bind(briefButton, getViewLifecycleOwner(), () -> browser);
        // Piterfy: postęp odcinków z biblioteki (wspólnej z serwerem) odświeża znaczki „nieodsłuchane” na siatce
        com.eddyizm.tempus.util.PiterfyLibrary.refresh(result -> { if (bind != null) bind.getRoot().post(() -> { if (adapter != null) adapter.refreshBadges(); }); });
        if (adapter != null) adapter.refreshBadges();
        if (!com.eddyizm.tempus.util.NetworkUtil.isOffline())
            new com.eddyizm.tempus.repository.QueueRepository().syncBookmarksFromServer(() -> { if (bind != null) refreshResumeCards(); });
    }

    private void refreshResumeCards() {
        // jedna zasada „Kontynuuj” (docs/ui-actions.md): tylko zaczęte, nieskończone i nieodsłuchane w bibliotece odcinki
        List<com.eddyizm.tempus.util.Preferences.ResumePoint> points =
                com.eddyizm.tempus.util.PiterfyContinueSource.points(true, com.eddyizm.tempus.util.PiterfyContinue.DEFAULT_LIMIT);
        continueAdapter.setItems(points);
        bind.piterfyPodcastContinue.setVisibility(points.isEmpty() ? View.GONE : View.VISIBLE);
        bind.piterfyPodcastContinueTitle.setVisibility(points.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override public void onStart() {
        super.onStart();
        browser = new androidx.media3.session.MediaBrowser.Builder(requireContext(),
            new androidx.media3.session.SessionToken(requireContext(), new android.content.ComponentName(requireContext(), com.eddyizm.tempus.service.MediaService.class))).buildAsync();
        continueAdapter.setMediaBrowserFuture(browser);
    }
    @Override public void onStop() {
        continueAdapter.setMediaBrowserFuture(null);
        androidx.media3.session.MediaBrowser.releaseFuture(browser);
        browser = null;
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        briefButton = null;
        showsState = null;
        bind = null;
    }

    private List<AlbumID3> visibleShows() {
        List<AlbumID3> albums = (model.downloadedOnly ? model.downloaded : model.albums).getValue();
        return albums == null ? new ArrayList<>() : albums;
    }

    private void render() {
        if (bind == null || model == null) return;
        List<AlbumID3> albums = visibleShows();
        adapter.setItems(albums);
        // Piterfy: indeks odcinków audycji (liczniki na siatce) uzupełnia się w tle, po jednej audycji naraz
        List<String> showIds = new ArrayList<>();
        for (AlbumID3 album : albums) if (album.getId() != null) showIds.add(album.getId());
        com.eddyizm.tempus.util.PiterfyPodcastData.ensureIndex(showIds, () -> { if (adapter != null) adapter.refreshBadges(); return kotlin.Unit.INSTANCE; });
        boolean failed = Boolean.TRUE.equals(model.failed.getValue());
        boolean loading = Boolean.TRUE.equals(model.loading.getValue());
        // Piterfy: jeden wybór stanu (PiterfyStatePlan): pusto z akcją „Odśwież”, filtr „Pobrane” bez wyników z „Wyczyść filtry”, szkielet i błąd
        // z opisem z PiterfyErrorExplainer, offline; stan nigdy nie zasłania audycji, a nieudane odświeżenie nad nimi zostaje belką
        boolean online = !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable();
        boolean hasShows = !albums.isEmpty();
        com.eddyizm.tempus.util.PiterfyErrorExplainer.Explanation why = failed && !model.downloadedOnly
                ? com.eddyizm.tempus.util.PiterfyErrorExplainer.explain(com.eddyizm.tempus.util.PiterfyErrorExplainer.failureOf(
                        com.eddyizm.tempus.util.PiterfyErrorExplainer.Source.LIST, null, online))
                : null;
        showsState.render(com.eddyizm.tempus.util.PiterfyStatePlan.decideNarrowed(hasShows, loading && !model.downloadedOnly, why, online,
                com.eddyizm.tempus.util.PiterfyStatePlan.Screen.PODCAST_SHOWS,
                com.eddyizm.tempus.util.PiterfyStatePlan.Narrowing.of(model.downloadedOnly, false),
                R.string.piterfy_no_downloaded_podcasts));
        bind.piterfyPodcastError.setVisibility(failed && !model.downloadedOnly && hasShows ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onAlbumClick(Bundle bundle) {
        bundle.putBoolean("piterfy_downloaded_only", model.downloadedOnly);
        com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.piterfyPodcastShowFragment, bundle);
    }

    @Override
    public void onAlbumLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.albumBottomSheetDialog, bundle);
    }
}
