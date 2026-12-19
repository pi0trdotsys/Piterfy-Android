package com.eddyizm.tempus.ui.fragment;

import com.eddyizm.tempus.navigation.PiterfyNav;
import android.content.ComponentName;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaBrowser;
import androidx.media3.session.SessionToken;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentArtistPageBinding;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.helper.recyclerview.CustomLinearSnapHelper;
import com.eddyizm.tempus.helper.recyclerview.GridItemDecoration;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.service.MediaManager;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.subsonic.models.ArtistID3;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.adapter.AlbumCarouselAdapter;
import com.eddyizm.tempus.ui.adapter.AlbumSectionsAdapter;
import com.eddyizm.tempus.ui.adapter.ArtistCarouselAdapter;
import com.eddyizm.tempus.ui.adapter.SongHorizontalAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.util.TileSizeManager;
import com.eddyizm.tempus.viewmodel.ArtistPageViewModel;
import com.eddyizm.tempus.viewmodel.PlaybackViewModel;
import com.eddyizm.tempus.util.FavoriteRegistry;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@UnstableApi
public class ArtistPageFragment extends Fragment implements ClickCallback {
    private FragmentArtistPageBinding bind;
    private MainActivity activity;
    private ArtistPageViewModel artistPageViewModel;
    private PlaybackViewModel playbackViewModel;

    private SongHorizontalAdapter songHorizontalAdapter;
    private AlbumSectionsAdapter allAlbumsAdapter;
    private AlbumCarouselAdapter appearsOnAdapter;
    private ArtistCarouselAdapter similarArtistAdapter;

    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;

    private int spanCount = 2;
    private int tileSpacing = 20;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        activity = (MainActivity) getActivity();

        bind = FragmentArtistPageBinding.inflate(inflater, container, false);
        View view = bind.getRoot();
        artistPageViewModel = new ViewModelProvider(requireActivity()).get(ArtistPageViewModel.class);
        playbackViewModel = new ViewModelProvider(requireActivity()).get(PlaybackViewModel.class);

        Bundle args = getArguments();
        ArtistID3 artistArg = args != null ? args.getParcelable(Constants.ARTIST_OBJECT) : null;
        if (artistArg == null) {
            if (activity != null && activity.navController != null) activity.navController.navigateUp();
            return view;
        }

        TileSizeManager.getInstance().calculateTileSize( requireContext() );
        spanCount = TileSizeManager.getInstance().getTileSpanCount( requireContext() );
        tileSpacing = TileSizeManager.getInstance().getTileSpacing( requireContext() );

        init(view, artistArg);
        initAppBar();
        initArtistInfo();
        initPlayButtons();
        initTopSongsView();
        initCategorizedAlbumsView();
        initTimeline();
        initHero();
        initSimilarArtistsView();

        return view;
    }

    @Override
    public void onStart() {
        super.onStart();

        initializeMediaBrowser();
        MediaManager.registerPlaybackObserver(mediaBrowserListenableFuture, playbackViewModel);
        observePlayback();
    }

    public void onResume() {
        super.onResume();
        if (songHorizontalAdapter != null) setMediaBrowserListenableFuture();
    }

    @Override
    public void onStop() {
        releaseMediaBrowser();
        emptyTopSongsTimerHandler.removeCallbacks(emptyTopSongsTimerRunnable);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        emptyTopSongsTimerHandler.removeCallbacks(emptyTopSongsTimerRunnable);
        bind = null;
    }

    private void init(View view, ArtistID3 artistArg) {
        artistPageViewModel.setArtist(artistArg);
        artistPageViewModel.fetchCategorizedAlbums(getViewLifecycleOwner());

        bind.mostStreamedSongTextViewClickable.setOnClickListener(v -> {
            Bundle bundle = new Bundle();
            bundle.putString(Constants.MEDIA_BY_ARTIST, Constants.MEDIA_BY_ARTIST);
            ArtistID3 artistForNav = artistPageViewModel.getArtist();
            bundle.putParcelable(Constants.ARTIST_OBJECT, artistForNav != null ? artistForNav.strippedForNav() : null); // #688: drop heavy album lists from the nav arg
            PiterfyNav.go(activity.navController, R.id.action_artistPageFragment_to_songListPageFragment, bundle);
        });

        ToggleButton favoriteToggle = view.findViewById(R.id.button_favorite);
        favoriteToggle.setChecked(FavoriteRegistry.resolve(FavoriteRegistry.Kind.ARTIST, artistPageViewModel.getArtist().getId(), artistPageViewModel.getArtist().getStarred() != null));
        favoriteToggle.setOnClickListener(v -> artistPageViewModel.setFavorite(requireContext()));

        Button bioToggle = view.findViewById(R.id.button_toggle_bio);
        bioToggle.setOnClickListener(v ->
                PiterfyFeedback.error(getActivity(), R.string.artist_no_artist_info_toast));

        Button moreOptions = view.findViewById(R.id.button_more_options);
        moreOptions.setOnClickListener(v -> {
            Bundle bundle = new Bundle();
            ArtistID3 artistForNav = artistPageViewModel.getArtist();
            bundle.putParcelable(Constants.ARTIST_OBJECT, artistForNav != null ? artistForNav.strippedForNav() : null);
            PiterfyNav.go(Navigation.findNavController(requireView()), R.id.artistBottomSheetDialog, bundle);
        });

        // Prevent top-left buttons from growing in height: remove text if it doesn't fit
        Button shuffleBtn = view.findViewById(R.id.artist_page_shuffle_button);
        Button radioBtn = view.findViewById(R.id.artist_page_radio_button);
        if (shuffleBtn != null && radioBtn != null) {
            view.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    try {
                        adjustButtonToFit(shuffleBtn, R.string.artist_page_shuffle_button);
                        adjustButtonToFit(radioBtn, R.string.artist_page_radio_button);
                    } finally {
                        view.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    }
                }
            });
        }
    }

    private void initAppBar() {
        activity.setSupportActionBar(bind.animToolbar);
        if (activity.getSupportActionBar() != null)
            activity.getSupportActionBar().setDisplayHomeAsUpEnabled(true);

        bind.collapsingToolbar.setTitle(artistPageViewModel.getArtist().getName());
        bind.animToolbar.setNavigationOnClickListener(v -> activity.navController.navigateUp());
        bind.collapsingToolbar.setExpandedTitleColor(getResources().getColor(R.color.white, null));
    }

    private void initArtistInfo() {
        artistPageViewModel.getArtistInfo(artistPageViewModel.getArtist().getId()).observe(getViewLifecycleOwner(), artistInfo -> {
            if (artistInfo == null) {
                if (bind != null) bind.artistPageBioSector.setVisibility(View.GONE);
            } else {
                if (getContext() != null && bind != null) {
                    ArtistID3 currentArtist = artistPageViewModel.getArtist();
                        String primaryId = currentArtist.getCoverArtId() != null && !currentArtist.getCoverArtId().trim().isEmpty()
                            ? currentArtist.getCoverArtId()
                            : currentArtist.getId();
                    
                    final String fallbackId = (Objects.requireNonNull(primaryId).equals(currentArtist.getCoverArtId()) &&
                                            currentArtist.getId() != null && 
                                            !currentArtist.getId().equals(primaryId))
                            ? currentArtist.getId()
                            : null;
                    
                    // Piterfy: tlo strony i panel zwijanego paska w kolorze okladki wykonawcy (jak na stronie albumu)
                    if (com.eddyizm.tempus.appearance.PiterfyAppearance.coverColorsEnabled()) {
                        com.eddyizm.tempus.util.PiterfyAmbient.forCover(requireContext(), primaryId, color -> {
                            if (bind == null) return;
                            bind.getRoot().setBackground(com.eddyizm.tempus.util.PiterfyAmbient.pageGradient(color));
                            bind.collapsingToolbar.setContentScrimColor(com.eddyizm.tempus.util.PiterfyCoverTheme.readableHeader(color));
                            // portret wykonawcy wtapia się w kolor okładki (gradient od przezroczystości do koloru strony)
                            int tint = com.eddyizm.tempus.util.PiterfyCoverTheme.readableHeader(color);
                            bind.artistHeroGradient.setBackground(new android.graphics.drawable.GradientDrawable(
                                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                                    new int[]{com.eddyizm.tempus.util.PiterfyCoverTheme.withAlpha(Color.BLACK, 0.35f), 0x00000000,
                                            com.eddyizm.tempus.util.PiterfyCoverTheme.withAlpha(tint, 0.92f)}));
                        });
                    }

                    CustomGlideRequest.Builder
                            .from(requireContext(), primaryId, CustomGlideRequest.ResourceType.Artist)
                            .build()
                            .listener(new com.bumptech.glide.request.RequestListener<Drawable>() {
                                @Override
                                public boolean onLoadFailed(@Nullable com.bumptech.glide.load.engine.GlideException e,
                                                            Object model,
                                                            @NonNull com.bumptech.glide.request.target.Target<Drawable> target,
                                                            boolean isFirstResource) {
                                    if (e != null) {
                                        e.getMessage();
                                        if (e.getMessage().contains("400") && fallbackId != null) {

                                            Log.d("ArtistCover", "Primary ID failed (400), trying fallback: " + fallbackId);

                                            CustomGlideRequest.Builder
                                                    .from(requireContext(), fallbackId, CustomGlideRequest.ResourceType.Artist)
                                                    .build()
                                                    .into(bind.artistBackdropImageView);
                                            return true;
                                        }
                                    }
                                    return false;
                                }

                                @Override
                                public boolean onResourceReady(@NonNull Drawable resource,
                                                               @NonNull Object model,
                                                               com.bumptech.glide.request.target.Target<Drawable> target,
                                                               @NonNull com.bumptech.glide.load.DataSource dataSource,
                                                               boolean isFirstResource) {
                                    return false;
                                }
                            })
                            .into(bind.artistBackdropImageView);
                }

                if (bind != null) {
                    String normalizedBio = MusicUtil.forceReadableString(artistInfo.getBiography()).trim();
                    String lastFmUrl = artistInfo.getLastFmUrl();

                    if (normalizedBio.isEmpty()) {
                        bind.bioTextView.setVisibility(View.GONE);
                    } else {
                        bind.bioTextView.setText(normalizedBio);
                    }

                    if (lastFmUrl == null) {
                        bind.bioMoreTextViewClickable.setVisibility(View.GONE);
                    } else {
                        bind.bioMoreTextViewClickable.setOnClickListener(v -> {
                            Intent intent = new Intent(Intent.ACTION_VIEW);
                            intent.setData(Uri.parse(artistInfo.getLastFmUrl()));
                            startActivity(intent);
                        });
                        bind.bioMoreTextViewClickable.setVisibility(View.VISIBLE);
                    }

                    if (!normalizedBio.isEmpty() || lastFmUrl != null) {
                        View view = bind.getRoot();

                        Button bioToggle = view.findViewById(R.id.button_toggle_bio);
                        bioToggle.setOnClickListener(v -> {
                            if (bind != null) {
                                boolean displayBio = Preferences.getArtistDisplayBiography();
                                Preferences.setArtistDisplayBiography(!displayBio);
                                bind.artistPageBioSector.setVisibility(displayBio ? View.GONE : View.VISIBLE);
                            }
                        });

                        boolean displayBio = Preferences.getArtistDisplayBiography();
                        bind.artistPageBioSector.setVisibility(displayBio ? View.VISIBLE : View.GONE);
                    }
                }
            }
        });
    }

    private void initPlayButtons() {
        bind.artistPageShuffleButton.setOnClickListener(v -> artistPageViewModel.getArtistShuffleList().observe(getViewLifecycleOwner(), new Observer<List<Child>>() {
            @Override
            public void onChanged(List<Child> songs) {
                if (songs != null && !songs.isEmpty()) {
                    MediaManager.startQueue(mediaBrowserListenableFuture, songs, 0);
                    activity.setBottomSheetInPeek(true);
                    artistPageViewModel.getArtistShuffleList().removeObserver(this);
                }
            }
        }));

        // Piterfy: przycisk Radio na stronie wykonawcy uruchamia radio wykonawcy - nieskonczona kolejka
        // najpopularniejszych utworow i podobnych wykonawcow (PiterfyRadioManager), a nie skonczony miks.
        bind.artistPageRadioButton.setOnClickListener(v -> {
            ArtistID3 radioArtist = artistPageViewModel.getArtist();
            com.eddyizm.tempus.service.PiterfyRadioManager.startFromArtist(mediaBrowserListenableFuture, radioArtist.getId(), radioArtist.getName());
            activity.setBottomSheetInPeek(true);
        });
    }

    private static final long TOP_SONGS_TIMEOUT = 3000;
    private final Handler emptyTopSongsTimerHandler = new Handler(Looper.getMainLooper());
    private com.eddyizm.tempus.ui.components.PiterfyStateView topSongsState;
    private final Runnable emptyTopSongsTimerRunnable = () -> {
        bind.artistPageTopSongsSector.setVisibility(View.VISIBLE);
        bind.mostStreamedSongRecyclerContainer.setVisibility(View.GONE);
        bind.mostStreamedSongRecyclerView.setVisibility(View.GONE);
        bind.mostStreamedSongRecyclerPlaceholder.setVisibility(View.GONE);
        showTopSongsEmpty(true);
        bind.mostStreamedSongTextViewClickable.setVisibility(View.GONE);
    };

    /** Brak popularnych utworów to zwarty stan sekcji (wspólny PiterfyStateView) zamiast dawnej, gołej etykiety. */
    private void showTopSongsEmpty(boolean empty) {
        bind.mostStreamedSongRecyclerEmpty.setVisibility(View.GONE);
        if (topSongsState == null) return;
        topSongsState.bind(!empty, false, null, !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(),
                com.eddyizm.tempus.util.PiterfyStatePlan.Screen.ARTIST);
    }

    private void initTopSongsView() {
        bind.mostStreamedSongRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));

        songHorizontalAdapter = new SongHorizontalAdapter(getViewLifecycleOwner(), this, true, true, null);
        bind.mostStreamedSongRecyclerView.setAdapter(songHorizontalAdapter);
        topSongsState = com.eddyizm.tempus.ui.components.PiterfyStateView.twin(bind.mostStreamedSongRecyclerEmpty, false);
        topSongsState.setCompact(true);
        setMediaBrowserListenableFuture();
        reapplyPlayback();

        artistPageViewModel.getArtistTopSongList()
                .observe(getViewLifecycleOwner(), songs -> {
                    /* Top Songs Timer unset whenever we enter the observer */
                    emptyTopSongsTimerHandler.removeCallbacks(emptyTopSongsTimerRunnable);

                    if (songs.isEmpty()) {
                        // FETCHING -> Placeholder View
                        bind.artistPageTopSongsSector.setVisibility(View.VISIBLE);
                        bind.mostStreamedSongRecyclerContainer.setVisibility(View.GONE);
                        bind.mostStreamedSongRecyclerView.setVisibility(View.GONE);
                        bind.mostStreamedSongRecyclerPlaceholder.setVisibility(View.VISIBLE);
                        showTopSongsEmpty(false);
                        // Start timeout to get out of placeholder
                        emptyTopSongsTimerHandler.postDelayed(emptyTopSongsTimerRunnable, TOP_SONGS_TIMEOUT);
                        return;
                    }

                    // TOP SONGS -> Reycler View
                    bind.mostStreamedSongTextViewClickable.setVisibility(View.VISIBLE);
                    bind.artistPageTopSongsSector.setVisibility(View.VISIBLE);
                    bind.mostStreamedSongRecyclerContainer.setVisibility(View.VISIBLE);
                    bind.mostStreamedSongRecyclerView.setVisibility(View.VISIBLE);
                    bind.mostStreamedSongRecyclerPlaceholder.setVisibility(View.GONE);
                    showTopSongsEmpty(false);
                    bind.mostStreamedSongTextViewClickable.setVisibility(
                            songs.size() > 3 ? View.VISIBLE : View.GONE);

                    songHorizontalAdapter.setItems(
                            songs.stream().limit(3).collect(Collectors.toList()));
                    reapplyPlayback();

                });

        bind.mostStreamedSongRecyclerEmpty.setOnClickListener( v -> {
            bind.artistPageTopSongsSector.setVisibility(View.GONE);
        }

        );
    }

    private void initCategorizedAlbumsView() {

        bind.allAlbumsRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.VERTICAL, false));
        bind.allAlbumsRecyclerView.setHasFixedSize(true);
        bind.allAlbumsRecyclerView.setNestedScrollingEnabled(false);
        allAlbumsAdapter = new AlbumSectionsAdapter(requireContext(), this);
        bind.allAlbumsRecyclerView.setAdapter(allAlbumsAdapter);
        artistPageViewModel.getMapOfAlbums().observe(getViewLifecycleOwner(), albums -> {
            if (bind != null) {
                bind.allAlbumsRecyclerView.setVisibility(albums != null && !albums.isEmpty() ? View.VISIBLE : View.GONE);
                if (albums != null) {
                    allAlbumsAdapter.setItems(albums);
                }
            }
        });

        // Appears On
        bind.appearsOnRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        bind.appearsOnRecyclerView.setHasFixedSize(true);
        bind.appearsOnRecyclerView.setNestedScrollingEnabled(false);
        appearsOnAdapter = new AlbumCarouselAdapter(this, true); // Show artist name for Appears On
        bind.appearsOnRecyclerView.setAdapter(appearsOnAdapter);
        artistPageViewModel.getAppearsOn().observe(getViewLifecycleOwner(), albums -> {
            if (bind != null) {
                bind.artistPageAppearsOnSector.setVisibility(albums != null && !albums.isEmpty() ? View.VISIBLE : View.GONE);
                if (albums != null) {
                    bind.appearsOnSeeAllTextView.setVisibility(albums.size() > 5 ? View.VISIBLE : View.GONE);
                    appearsOnAdapter.setItems(albums);
                    bind.appearsOnSeeAllTextView.setOnClickListener(v -> navigateToAlbumList(getString(R.string.artist_page_title_appears_on_section), albums));
                }
            }
        });
    }

    // ── Piterfy: hero, „popularne” i oś czasu dyskografii ──

    private com.eddyizm.tempus.ui.components.PiterfyArtistTimelineView timelineView;
    private List<com.eddyizm.tempus.util.PiterfyRadarModel.Album> radarAlbums = new ArrayList<>();

    /** Nagłówek „Popularne z Twojej biblioteki” (sekcja top utworów pochodzi z biblioteki); tłumaczenie mamy po polsku i angielsku. */
    private void initHero() {
        String language = getResources().getConfiguration().getLocales().get(0).getLanguage();
        if ("pl".equals(language) || "en".equals(language)) bind.artistTopSongsTitle.setText(R.string.ux_artist_popular);
        // przewijanie: gradient portretu lekko blednie, gdy nagłówek się zwija (zostaje paralaksa i zwijany pasek)
        bind.appbar.addOnOffsetChangedListener((appBar, offset) -> {
            if (bind == null) return;
            int range = appBar.getTotalScrollRange();
            if (range <= 0) return;
            bind.artistHeroGradient.setAlpha(1f - 0.5f * Math.min(1f, Math.abs(offset) / (float) range));
        });
    }

    private void initTimeline() {
        timelineView = new com.eddyizm.tempus.ui.components.PiterfyArtistTimelineView(requireContext());
        bind.artistPageTimelineHost.addView(timelineView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        com.eddyizm.tempus.util.PiterfyRadarModel.Listing cached = com.eddyizm.tempus.util.PiterfyRadarClient.cached();
        if (cached != null) radarAlbums = cached.getAlbums();
        com.eddyizm.tempus.util.PiterfyRadarClient.load(listing -> {
            if (bind == null) return;
            radarAlbums = listing.getAlbums();
            refreshTimeline();
        }, null);
        artistPageViewModel.getMapOfAlbums().observe(getViewLifecycleOwner(), albums -> refreshTimeline());
    }

    /** Składa oś czasu z albumów biblioteki i nowości z radaru; pokazuje ją, gdy jest co pokazać (min. dwie pozycje albo nowość). */
    private void refreshTimeline() {
        if (bind == null || timelineView == null) return;
        java.util.Map<String, List<com.eddyizm.tempus.subsonic.models.AlbumID3>> map = artistPageViewModel.getMapOfAlbums().getValue();
        java.util.Map<String, com.eddyizm.tempus.subsonic.models.AlbumID3> byId = new java.util.HashMap<>();
        List<com.eddyizm.tempus.util.PiterfyArtistTimeline.Library> library = new ArrayList<>();
        if (map != null) {
            for (List<com.eddyizm.tempus.subsonic.models.AlbumID3> group : map.values()) {
                for (com.eddyizm.tempus.subsonic.models.AlbumID3 album : group) {
                    if (album.getId() == null) continue;
                    byId.put(album.getId(), album);
                    library.add(new com.eddyizm.tempus.util.PiterfyArtistTimeline.Library(album.getId(),
                            album.getName() == null ? "" : album.getName(), album.getYear(), album.getCoverArtId()));
                }
            }
        }
        List<com.eddyizm.tempus.util.PiterfyArtistTimeline.Year> timeline = com.eddyizm.tempus.util.PiterfyArtistTimeline.INSTANCE
                .build(artistPageViewModel.getArtist().getName(), library, radarAlbums);
        int entries = 0;
        for (com.eddyizm.tempus.util.PiterfyArtistTimeline.Year y : timeline) entries += y.getEntries().size();
        boolean show = entries >= 2 || com.eddyizm.tempus.util.PiterfyArtistTimeline.INSTANCE.newCount(timeline) > 0;
        bind.artistPageTimelineSector.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        timelineView.show(timeline, albumId -> {
            com.eddyizm.tempus.subsonic.models.AlbumID3 album = byId.get(albumId);
            if (album == null) return;
            Bundle bundle = new Bundle();
            bundle.putParcelable(Constants.ALBUM_OBJECT, album.strippedForNav());
            onAlbumClick(bundle);
        }, entry -> PiterfyFeedback.info(requireContext(), getString(R.string.ux_artist_new_release_note, entry.getTitle())));
    }

    private void navigateToAlbumList(String title, List<com.eddyizm.tempus.subsonic.models.AlbumID3> albums) {
        Bundle bundle = new Bundle();
        bundle.putString(Constants.ALBUM_LIST_TITLE, title);
        // #688: strip each album's heavy nested lists so this whole list (the single
        // biggest nav argument, ~34KB) stays small in the saved-state Bundle.
        ArrayList<com.eddyizm.tempus.subsonic.models.AlbumID3> albumsForNav = new ArrayList<>(albums.size());
        for (com.eddyizm.tempus.subsonic.models.AlbumID3 albumForNav : albums) {
            albumsForNav.add(albumForNav.strippedForNav());
        }
        bundle.putParcelableArrayList(Constants.ALBUMS_OBJECT, albumsForNav);
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.albumListPageFragment, bundle);
    }

    private void initSimilarArtistsView() {
        bind.similarArtistsRecyclerView.setLayoutManager(new GridLayoutManager(requireContext(), spanCount));
        bind.similarArtistsRecyclerView.addItemDecoration(new GridItemDecoration(spanCount, tileSpacing, false));
        bind.similarArtistsRecyclerView.setHasFixedSize(true);

        similarArtistAdapter = new ArtistCarouselAdapter(this);
        bind.similarArtistsRecyclerView.setAdapter(similarArtistAdapter);

        artistPageViewModel.getArtistInfo(artistPageViewModel.getArtist().getId()).observe(getViewLifecycleOwner(), artist -> {
            if (artist == null) {
                if (bind != null) bind.similarArtistSector.setVisibility(View.GONE);
            } else {
                if (bind != null && artist.getSimilarArtists() != null)
                    bind.similarArtistSector.setVisibility(!artist.getSimilarArtists().isEmpty() ? View.VISIBLE : View.GONE);

                List<ArtistID3> artists = new ArrayList<>();

                if (artist.getSimilarArtists() != null) {
                    artists.addAll(artist.getSimilarArtists());
                }

                similarArtistAdapter.setItems(artists);
            }
        });

        CustomLinearSnapHelper similarArtistSnapHelper = new CustomLinearSnapHelper();
        similarArtistSnapHelper.attachToRecyclerView(bind.similarArtistsRecyclerView);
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
        activity.setBottomSheetInPeek(true);
    }

    @Override
    public void onMediaLongClick(Bundle bundle) {
        PiterfyNav.go(Navigation.findNavController(requireView()), R.id.songBottomSheetDialog, bundle);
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

    private void observePlayback() {
        playbackViewModel.getCurrentSongId().observe(getViewLifecycleOwner(), id -> {
            if (songHorizontalAdapter != null) {
                Boolean playing = playbackViewModel.getIsPlaying().getValue();
                songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
        playbackViewModel.getIsPlaying().observe(getViewLifecycleOwner(), playing -> {
            if (songHorizontalAdapter != null) {
                String id = playbackViewModel.getCurrentSongId().getValue();
                songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
            }
        });
    }

    private void reapplyPlayback() {
        if (songHorizontalAdapter != null) {
            String id = playbackViewModel.getCurrentSongId().getValue();
            Boolean playing = playbackViewModel.getIsPlaying().getValue();
            songHorizontalAdapter.setPlaybackState(id, playing != null && playing);
        }
    }

    private void setMediaBrowserListenableFuture() {
        songHorizontalAdapter.setMediaBrowserListenableFuture(mediaBrowserListenableFuture);
    }

    private void adjustButtonToFit(android.widget.Button btn, int textResId) {
        if (btn == null) return;
        String text = btn.getText() != null ? btn.getText().toString() : null;
        if (text == null || text.isEmpty()) return;

        float textWidth = btn.getPaint().measureText(text);
        int available = btn.getWidth() - btn.getPaddingLeft() - btn.getPaddingRight() - dpToPx(48); // reserve ~48px for icon+padding

        if (available <= 0 || textWidth > available) {
            btn.setText("");
            try {
                btn.setContentDescription(getString(textResId));
            } catch (Exception ignored) {}
        } else {
            if (btn.getContentDescription() == null || btn.getContentDescription().length() == 0) {
                try { btn.setContentDescription(getString(textResId)); } catch (Exception ignored) {}
            }
        }
    }

    private int dpToPx(int dp) {
        return (int) (dp * requireContext().getResources().getDisplayMetrics().density + 0.5f);
    }
}

