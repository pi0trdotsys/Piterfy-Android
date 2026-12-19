package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.navigation.PiterfyNav;
import android.content.ComponentName;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaBrowser;
import androidx.media3.session.SessionToken;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentSearchBinding;
import com.eddyizm.tempus.helper.recyclerview.CustomLinearSnapHelper;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.service.MediaManager;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.subsonic.models.AlbumID3;
import com.eddyizm.tempus.subsonic.models.ArtistID3;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.ui.components.PiterfySearchRows;
import com.eddyizm.tempus.subsonic.models.Playlist;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.AlbumAdapter;
import com.eddyizm.tempus.ui.adapter.ArtistAdapter;
import com.eddyizm.tempus.ui.adapter.SongHorizontalAdapter;
import com.eddyizm.tempus.ui.adapter.PlaylistHorizontalAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.PiterfyEpisodeOpener;
import com.eddyizm.tempus.util.PiterfyTranscriptModel;
import com.eddyizm.tempus.util.PiterfyUnifiedSearch;
import com.eddyizm.tempus.util.PiterfyUnifiedSearchHub;
import com.eddyizm.tempus.viewmodel.PlaybackViewModel;
import com.eddyizm.tempus.viewmodel.SearchViewModel;
import com.eddyizm.tempus.subsonic.models.PlaylistWithSongs;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@UnstableApi
public class SearchFragment extends Fragment implements ClickCallback {
    private static final String TAG = "SearchFragment";

    private final android.os.Handler suggestionHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingSuggestion;
    private FragmentSearchBinding bind;
    private com.eddyizm.tempus.ui.components.PiterfyStateView searchState;
    private MainActivity activity;
    private SearchViewModel searchViewModel;
    private PlaybackViewModel playbackViewModel;

    private ArtistAdapter artistAdapter;
    private AlbumAdapter albumAdapter;
    private SongHorizontalAdapter songHorizontalAdapter;
    private PlaylistHorizontalAdapter playlistHorizontalAdapter;

    // Piterfy: wyszukiwanie zunifikowane. Biblioteka i podcasty idą z search3 (albo, offline, z pobranych), transkrypcje i słówka z
    // PiterfyUnifiedSearchHub; ekran składa z nich jeden stan (PiterfyUnifiedSearch.overall) i nigdy nie zasłania wyniku z innego źródła.
    private final PiterfyUnifiedSearchHub unifiedHub = new PiterfyUnifiedSearchHub();
    private AlbumAdapter showAdapter;
    private SongHorizontalAdapter episodeAdapter;
    private final Set<String> showIds = new HashSet<>();
    private PiterfyUnifiedSearch.Source librarySource = PiterfyUnifiedSearch.Source.SKIPPED;
    private PiterfyUnifiedSearch.Source transcriptSource = PiterfyUnifiedSearch.Source.SKIPPED;
    private PiterfyUnifiedSearch.Source wordsSource = PiterfyUnifiedSearch.Source.SKIPPED;
    private boolean unifiedOffline;
    private int artistRows, albumRows, songRows, showRows, episodeRows, transcriptRows, wordRows;

    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();

        bind = FragmentSearchBinding.inflate(inflater, container, false);
        View view = bind.getRoot();
        searchViewModel = new ViewModelProvider(requireActivity()).get(SearchViewModel.class);
        playbackViewModel = new ViewModelProvider(requireActivity()).get(PlaybackViewModel.class);

        inputFocus();

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        super.onViewCreated(view, state);
        initSearchResultView();
        initSearchView();
        // Piterfy: pusty wynik, błąd i offline w jednym wspólnym wyglądzie (PiterfyStateView) zamiast dawnego, ręcznego kontenera
        searchState = com.eddyizm.tempus.ui.components.PiterfyStateView.replaceIn(bind.emptyResponseContainer);
        searchState.setActionListener(action -> {
            if (bind == null) return;
            if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.RETRY) search(searchViewModel.getQuery());
            else if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.CLEAR_SEARCH) {
                bind.searchBar.setText("");
                bind.emptyResponseContainer.setVisibility(View.GONE);
                bind.searchView.show();
            }
        });
        searchViewModel.getRecentSearchSuggestion().observe(getViewLifecycleOwner(), recent -> {
            if (bind != null && bind.searchView.getText().length() < 2) renderRecentSuggestions(recent);
        });
        searchViewModel.getError().observe(getViewLifecycleOwner(), failed -> {
            // błąd „wszystkich utworów” (loadAll) nie oznacza, że szukanie w bibliotece zawiodło: liczy się tylko ten, na który czekamy
            if (Boolean.TRUE.equals(failed) && bind != null && librarySource == PiterfyUnifiedSearch.Source.LOADING) {
                librarySource = PiterfyUnifiedSearch.Source.FAILED;
                renderUnified();
            }
        });
        searchViewModel.getLoadingAll().observe(getViewLifecycleOwner(), loading -> {
            if (bind == null) return;
            bind.allSongs.setEnabled(!Boolean.TRUE.equals(loading));
            bind.allSongs.setText(Boolean.TRUE.equals(loading) ? R.string.search_all_songs_loading : R.string.piterfy_play_all_results);
        });
        bind.allSongs.setOnClickListener(v -> searchViewModel.loadAll().observe(getViewLifecycleOwner(), all -> {
            // „Odtwórz wszystkie wyniki” dotyczy muzyki; odcinki mają własną sekcję Podcasty
            List<Child> songs = all == null ? null : PiterfyUnifiedSearch.splitSongs(all).getMusic();
            if (songs != null && !songs.isEmpty()) {
                MediaManager.startQueue(mediaBrowserListenableFuture, songs, 0);
                activity.setBottomSheetInPeek(true);
            }
        }));
    }

    @Override
    public void onStart() {
        super.onStart();
        initializeMediaBrowser();

        MediaManager.registerPlaybackObserver(mediaBrowserListenableFuture, playbackViewModel);
        observePlayback();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (songHorizontalAdapter != null) setMediaBrowserListenableFuture();
    }

    @Override
    public void onStop() {
        releaseMediaBrowser();
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        suggestionHandler.removeCallbacksAndMessages(null);
        unifiedHub.cancel();
        searchViewModel.cancel();
        super.onDestroyView();
        bind = null;
    }

    private void initSearchResultView() {
        // Artists
        bind.searchResultArtistRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.searchResultArtistRecyclerView.setHasFixedSize(true);

        artistAdapter = new ArtistAdapter(this, false, false);
        bind.searchResultArtistRecyclerView.setAdapter(artistAdapter);

        CustomLinearSnapHelper artistSnapHelper = new CustomLinearSnapHelper();
        artistSnapHelper.attachToRecyclerView(bind.searchResultArtistRecyclerView);

        // Albums
        bind.searchResultAlbumRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.searchResultAlbumRecyclerView.setHasFixedSize(true);

        albumAdapter = new AlbumAdapter(this);
        bind.searchResultAlbumRecyclerView.setAdapter(albumAdapter);

        CustomLinearSnapHelper albumSnapHelper = new CustomLinearSnapHelper();
        albumSnapHelper.attachToRecyclerView(bind.searchResultAlbumRecyclerView);

        // Songs
        bind.searchResultTracksRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.searchResultTracksRecyclerView.setHasFixedSize(true);

        songHorizontalAdapter = new SongHorizontalAdapter(getViewLifecycleOwner(), this, true, false, null);
        setMediaBrowserListenableFuture();
        reapplyPlayback();

        bind.searchResultTracksRecyclerView.setAdapter(songHorizontalAdapter);

        // Podcasty: audycje (poziomo) i odcinki (lista)
        bind.searchResultShowRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.searchResultShowRecyclerView.setHasFixedSize(true);
        showAdapter = new AlbumAdapter(this);
        bind.searchResultShowRecyclerView.setAdapter(showAdapter);
        new CustomLinearSnapHelper().attachToRecyclerView(bind.searchResultShowRecyclerView);

        bind.searchResultEpisodeRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        episodeAdapter = new SongHorizontalAdapter(getViewLifecycleOwner(), this, true, true, null);
        episodeAdapter.setMediaBrowserListenableFuture(mediaBrowserListenableFuture);
        bind.searchResultEpisodeRecyclerView.setAdapter(episodeAdapter);

        bind.allsongsview.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.allsongsview.setHasFixedSize(true);

        playlistHorizontalAdapter = new PlaylistHorizontalAdapter(this);
        bind.allsongsview.setAdapter(playlistHorizontalAdapter);
    }

    private void initSearchView() {
        setRecentSuggestions();

        bind.searchView
                .getEditText()
                .setOnEditorActionListener((textView, actionId, keyEvent) -> {
                    String query = bind.searchView.getText().toString();

                    if (isQueryValid(query)) {
                        search(query);
                        return true;
                    }

                    return false;
                });

        bind.searchView
                .getEditText()
                .addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence charSequence, int start, int count, int after) {

                    }

                    @Override
                    public void onTextChanged(CharSequence charSequence, int start, int before, int count) {
                        suggestionHandler.removeCallbacksAndMessages(null);
                        searchViewModel.cancelSuggestions();
                        String typed = charSequence.toString().trim();
                        if (typed.length() > 1) {
                            pendingSuggestion = () -> { if (bind != null) setSearchSuggestions(typed); };
                            suggestionHandler.postDelayed(pendingSuggestion, 300);
                        } else setRecentSuggestions();
                    }

                    @Override
                    public void afterTextChanged(Editable editable) {

                    }
                });
    }

    public void setRecentSuggestions() {
        List<String> recent = searchViewModel.getRecentSearchSuggestion().getValue();
        renderRecentSuggestions(recent == null ? Collections.emptyList() : recent);
    }

    private void renderRecentSuggestions(List<String> recent) {
        if (bind == null || recent == null) return;
        bind.searchViewSuggestionContainer.removeAllViews();
        for (String suggestion : recent) {
            View view = LayoutInflater.from(bind.searchViewSuggestionContainer.getContext()).inflate(R.layout.item_search_suggestion, bind.searchViewSuggestionContainer, false);

            ImageView leadingImageView = view.findViewById(R.id.search_suggestion_icon);
            TextView titleView = view.findViewById(R.id.search_suggestion_title);
            ImageView tailingImageView = view.findViewById(R.id.search_suggestion_delete_icon);

            leadingImageView.setImageDrawable(getResources().getDrawable(R.drawable.ic_history, null));
            titleView.setText(suggestion);

            view.setOnClickListener(v -> search(suggestion));

            tailingImageView.setOnClickListener(v -> {
                searchViewModel.deleteRecentSearch(suggestion);
                setRecentSuggestions();
            });

            bind.searchViewSuggestionContainer.addView(view);
        }
    }

    public void setSearchSuggestions(String query) {
        searchViewModel.getSearchSuggestion(query).observe(getViewLifecycleOwner(), suggestions -> {
            if (bind == null || !bind.searchView.getText().toString().trim().equals(query)) return;
            bind.searchViewSuggestionContainer.removeAllViews();

            for (String suggestion : suggestions) {
                View view = LayoutInflater.from(bind.searchViewSuggestionContainer.getContext()).inflate(R.layout.item_search_suggestion, bind.searchViewSuggestionContainer, false);

                ImageView leadingImageView = view.findViewById(R.id.search_suggestion_icon);
                TextView titleView = view.findViewById(R.id.search_suggestion_title);
                ImageView tailingImageView = view.findViewById(R.id.search_suggestion_delete_icon);

                leadingImageView.setImageDrawable(getResources().getDrawable(R.drawable.ic_search, null));
                titleView.setText(suggestion);
                tailingImageView.setVisibility(View.GONE);

                view.setOnClickListener(v -> search(suggestion));

                bind.searchViewSuggestionContainer.addView(view);
            }
        });
    }

    public void search(String query) {
        searchViewModel.setQuery(query);
        bind.allSongs.setText(R.string.piterfy_play_all_results);
        playlistHorizontalAdapter.setItems(Collections.emptyList());
        bind.searchBar.setText(query);
        bind.searchView.hide();
        performSearch(query);
    }

    public void updateUI(List<Playlist> allSongs) {
        if (allSongs != null && !allSongs.isEmpty()) {
            playlistHorizontalAdapter.setItems(allSongs);
            if (getView() != null && bind != null) {
                bind.allSongs.setText(this.getView().getContext().getString(R.string.search_all_songs_play, String.valueOf(allSongs.get(0).getName())));
            }
        } else {
            playlistHorizontalAdapter.setItems(Collections.emptyList());
        }
    }
    private void performSearch(String query) {
        unifiedHub.cancel();
        unifiedOffline = com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable();
        clearUnifiedResults();
        librarySource = PiterfyUnifiedSearch.Source.LOADING;
        transcriptSource = unifiedHub.usesTranscripts(unifiedOffline) ? PiterfyUnifiedSearch.Source.LOADING : PiterfyUnifiedSearch.Source.SKIPPED;
        wordsSource = unifiedHub.usesWords() ? PiterfyUnifiedSearch.Source.LOADING : PiterfyUnifiedSearch.Source.SKIPPED;
        bind.allSongs.setVisibility(unifiedOffline ? View.GONE : View.VISIBLE);
        bind.searchResultLayout.setVisibility(View.VISIBLE);
        renderUnified();

        if (unifiedOffline) {
            searchViewModel.cancel();    // bez sieci szukamy tylko lokalnie: żadna wcześniejsza prośba do serwera nie ma już wpływu na ekran
        } else {
            searchViewModel.search3(query).observe(getViewLifecycleOwner(), result -> {
                if (result == null || bind == null || !query.equals(searchViewModel.getQuery())) return;
                applyLibrary(result.getArtists(), result.getAlbums(), result.getSongs());
                librarySource = PiterfyUnifiedSearch.Source.READY;
                renderUnified();
            });
        }

        unifiedHub.start(query, unifiedOffline, new PiterfyUnifiedSearchHub.Listener() {
            @Override
            public void onTranscripts(@NonNull String q, @Nullable List<PiterfyTranscriptModel.Hit> hits) {
                if (bind == null || !query.equals(q)) return;
                List<PiterfyTranscriptModel.Hit> rows = PiterfyUnifiedSearch.transcriptRows(hits, PiterfyUnifiedSearch.PER_EPISODE_HITS, PiterfyUnifiedSearch.MAX_TRANSCRIPT_ROWS);
                transcriptRows = rows.size();
                PiterfySearchRows.fillTranscripts(bind.searchTranscriptContainer, rows, q, (hit, anchor) -> openTranscriptHit(hit, anchor));
                transcriptSource = hits == null ? PiterfyUnifiedSearch.Source.FAILED : PiterfyUnifiedSearch.Source.READY;
                renderUnified();
            }

            @Override
            public void onWords(@NonNull String q, @NonNull List<PiterfyUnifiedSearch.WordHit> hits) {
                if (bind == null || !query.equals(q)) return;
                wordRows = hits.size();
                PiterfySearchRows.fillWords(bind.searchWordsContainer, hits, q);
                wordsSource = PiterfyUnifiedSearch.Source.READY;
                renderUnified();
            }

            @Override
            public void onLocal(@NonNull String q, @NonNull List<Child> songs) {
                if (bind == null || !query.equals(q)) return;
                applyLibrary(null, null, songs);
                librarySource = PiterfyUnifiedSearch.Source.READY;
                renderUnified();
            }
        });
    }

    private void clearUnifiedResults() {
        showIds.clear();
        artistAdapter.setItems(Collections.emptyList());
        albumAdapter.setItems(Collections.emptyList());
        songHorizontalAdapter.setItems(Collections.emptyList());
        showAdapter.setItems(Collections.emptyList());
        episodeAdapter.setItems(Collections.emptyList());
        bind.searchTranscriptContainer.removeAllViews();
        bind.searchWordsContainer.removeAllViews();
        artistRows = albumRows = songRows = showRows = episodeRows = transcriptRows = wordRows = 0;
    }

    /** Wyniki biblioteki (search3 albo pobrane): podział na muzykę i podcasty, audycje wydzielone z albumów i wykonawców. */
    private void applyLibrary(@Nullable List<ArtistID3> artists, @Nullable List<AlbumID3> albums, @Nullable List<Child> songs) {
        PiterfyUnifiedSearch.MediaSplit media = PiterfyUnifiedSearch.splitSongs(songs);
        PiterfyUnifiedSearch.AlbumSplit split = PiterfyUnifiedSearch.splitAlbums(albums, media.getEpisodes());
        List<ArtistID3> people = PiterfyUnifiedSearch.withoutShowArtists(artists, split.getShows());
        List<Child> episodes = media.getEpisodes().size() > PiterfyUnifiedSearch.MAX_EPISODES
                ? new ArrayList<>(media.getEpisodes().subList(0, PiterfyUnifiedSearch.MAX_EPISODES)) : media.getEpisodes();
        showIds.clear();
        for (AlbumID3 show : split.getShows()) if (show.getId() != null) showIds.add(show.getId());
        artistAdapter.setItems(people);
        albumAdapter.setItems(split.getMusic());
        songHorizontalAdapter.setItems(media.getMusic());
        showAdapter.setItems(split.getShows());
        episodeAdapter.setItems(episodes);
        artistRows = people.size();
        albumRows = split.getMusic().size();
        songRows = media.getMusic().size();
        showRows = split.getShows().size();
        episodeRows = episodes.size();
    }

    /** Jedno miejsce, które z liczników i stanów źródeł układa ekran: sekcje z wynikami, uwaga o źródłach i stan pusty/błąd/offline/ładowanie. */
    private void renderUnified() {
        if (bind == null) return;
        bind.searchArtistSector.setVisibility(artistRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchAlbumSector.setVisibility(albumRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchSongSector.setVisibility(songRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchPodcastSector.setVisibility(showRows + episodeRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchResultShowRecyclerView.setVisibility(showRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchResultEpisodeRecyclerView.setVisibility(episodeRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchTranscriptSector.setVisibility(transcriptRows > 0 ? View.VISIBLE : View.GONE);
        bind.searchWordsSector.setVisibility(wordRows > 0 ? View.VISIBLE : View.GONE);

        boolean hasContent = artistRows + albumRows + songRows + showRows + episodeRows + transcriptRows + wordRows > 0;
        PiterfyUnifiedSearch.Overall overall = PiterfyUnifiedSearch.overall(librarySource, transcriptSource, wordsSource, hasContent, unifiedOffline);

        if (overall.getPartial()) {
            bind.searchUnifiedNote.setText(R.string.piterfy_search_note_partial);
        } else if (unifiedOffline && hasContent) {
            bind.searchUnifiedNote.setText(R.string.piterfy_search_note_offline);
        }
        bind.searchUnifiedNote.setVisibility(overall.getPartial() || (unifiedOffline && hasContent) ? View.VISIBLE : View.GONE);

        boolean online = !unifiedOffline;
        switch (overall.getKind()) {
            case CONTENT:
                bind.emptyResponseContainer.setVisibility(View.GONE);
                return;
            case LOADING:
                searchState.bind(false, true, null, online, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.SEARCH);
                break;
            case ERROR:
                // bez żadnego wyniku na ekranie błąd jest stanem ekranu (opis błędu z jedną akcją), a nie tylko paskiem
                com.eddyizm.tempus.util.PiterfyErrorExplainer.Explanation why = com.eddyizm.tempus.util.PiterfyErrorExplainer.explain(
                        com.eddyizm.tempus.util.PiterfyErrorExplainer.failureOf(com.eddyizm.tempus.util.PiterfyErrorExplainer.Source.LIST, null, online));
                searchState.bind(false, false, why, online, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.SEARCH);
                break;
            case OFFLINE:
                searchState.bind(false, false, null, false, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.SEARCH);
                break;
            default:
                searchState.bind(false, false, null, online, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.SEARCH);
                break;
        }
        bind.emptyResponseContainer.setVisibility(View.VISIBLE);
    }

    private void openTranscriptHit(PiterfyTranscriptModel.Hit hit, View anchor) {
        if (activity == null) return;
        PiterfyEpisodeOpener.open(activity, hit, anchor, () -> bind != null && isAdded(), ok -> kotlin.Unit.INSTANCE);
    }

    private boolean isQueryValid(String query) {
        return !query.equals("") && query.trim().length() > 1;
    }

    private void inputFocus() {
        bind.searchView.show();
    }

    private void initializeMediaBrowser() {
        mediaBrowserListenableFuture = new MediaBrowser.Builder(requireContext(), new SessionToken(requireContext(), new ComponentName(requireContext(), MediaService.class))).buildAsync();
    }

    private void releaseMediaBrowser() {
        MediaBrowser.releaseFuture(mediaBrowserListenableFuture);
    }

    @Override
    public void onMediaClick(Bundle bundle) {
        MediaManager.startQueue(mediaBrowserListenableFuture, bundle.getParcelableArrayList(Constants.TRACKS_OBJECT), bundle.getInt(Constants.ITEM_POSITION));
        songHorizontalAdapter.notifyDataSetChanged();
        episodeAdapter.notifyDataSetChanged();
        activity.setBottomSheetInPeek(true);
    }

    @Override
    public void onMediaLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.songBottomSheetDialog, bundle);
    }

    @Override
    public void onPlaylistClick(Bundle bundle) {
        PlaylistWithSongs playlistWithSongs = bundle.getParcelable(Constants.PLAYLIST_OBJECT);
        if (playlistWithSongs != null) {
            MediaManager.startQueue(mediaBrowserListenableFuture, playlistWithSongs.getEntries(), 0);
        }
    }

    @Override
    public void onPlaylistLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.playlistBottomSheetDialog, bundle);
    }

    @Override
    public void onAlbumClick(Bundle bundle) {
        AlbumID3 clicked = bundle.getParcelable(Constants.ALBUM_OBJECT);
        if (clicked != null && clicked.getId() != null && showIds.contains(clicked.getId())) {
            // audycja podcastowa z wyników: strona audycji (odcinki, filtry, postęp), jak na ekranie Podcasty
            bundle.putBoolean("piterfy_downloaded_only", unifiedOffline);
            com.eddyizm.tempus.ui.components.PiterfyTransitions.navigate(requireView(), R.id.piterfyPodcastShowFragment, bundle);
            return;
        }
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

    private void observePlayback() {
        playbackViewModel.getCurrentSongId().observe(getViewLifecycleOwner(), id -> {
            if (songHorizontalAdapter != null) {
                Boolean playing = playbackViewModel.getIsPlaying().getValue();
                songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
                if (episodeAdapter != null) episodeAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
        playbackViewModel.getIsPlaying().observe(getViewLifecycleOwner(), playing -> {
            if (songHorizontalAdapter != null) {
                String id = playbackViewModel.getCurrentSongId().getValue();
                songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
                if (episodeAdapter != null) episodeAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
    }

    private void reapplyPlayback() {
        if (songHorizontalAdapter != null) {
            String id = playbackViewModel.getCurrentSongId().getValue();
            Boolean playing = playbackViewModel.getIsPlaying().getValue();
            songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
            if (episodeAdapter != null) episodeAdapter.setPlaybackState(id, playing != null && playing);
        }
    }

    private void setMediaBrowserListenableFuture() {
        songHorizontalAdapter.setMediaBrowserListenableFuture(mediaBrowserListenableFuture);
        if (episodeAdapter != null) episodeAdapter.setMediaBrowserListenableFuture(mediaBrowserListenableFuture);
    }
}
