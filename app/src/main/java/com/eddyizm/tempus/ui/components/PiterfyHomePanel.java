package com.eddyizm.tempus.ui.components;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.res.ResourcesCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.navigation.Navigation;

import com.bumptech.glide.Glide;
import com.eddyizm.tempus.App;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.repository.AlbumRepository;
import com.eddyizm.tempus.repository.PodcastRepository;
import com.eddyizm.tempus.subsonic.base.ApiResponse;
import com.eddyizm.tempus.subsonic.models.AlbumID3;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.subsonic.models.Playlist;
import com.eddyizm.tempus.subsonic.models.PodcastEpisode;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.DownloadUtil;
import com.eddyizm.tempus.util.PiterfyHomePlan;
import com.eddyizm.tempus.util.PiterfyMotion;
import com.eddyizm.tempus.util.PiterfyRadarClient;
import com.eddyizm.tempus.util.PiterfyRadarModel;
import com.eddyizm.tempus.util.Preferences;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.function.Consumer;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Piterfy: strona glowna w stylu Spotify - kafelki szybkiego dostepu (playlisty "Odkrywaj", ulubione,
 * ostatnio sluchane albumy) i polka "Odkryte dla Ciebie" z kwadratowymi okladkami.
 * Zapytania sieciowe koncza sie razem z widokiem.
 */
@androidx.media3.common.util.UnstableApi
public final class PiterfyHomePanel extends LinearLayout implements DefaultLifecycleObserver {
    private static final int TILE_COLOR = 0xFF202922;
    private static final int GREEN = 0xFFA4EDC2;

    private final Fragment host;
    private final Consumer<List<Child>> play;
    private final List<Call<ApiResponse>> calls = new ArrayList<>();
    private final LinearLayout tiles;
    private final LinearLayout shelf;
    private final LinearLayout mixShelf;
    private final View mixSection;
    private final LinearLayout chartShelf;
    private final View chartSection;
    private final LinearLayout gameShelf;
    private final View gameSection;
    private final LinearLayout radarShelf;
    private final View radarSection;
    // centrum „Teraz dla Ciebie”: sekcje w stałej kolejności (PiterfyHomePlan.Hub), układ z ustawień (PiterfyHomeHubPrefs)
    private final LinearLayout hubContainer;
    private final LinearLayout continueSection;
    private final LinearLayout continueBody;
    private final LinearLayout episodesSection;
    private final LinearLayout episodesBody;
    private final LinearLayout discoverSection;
    private final LinearLayout moreSection;
    private final LinearLayout moreBody;
    private final LinearLayout mixFeatured;
    private TextView moreToggle;
    private Consumer<com.eddyizm.tempus.util.Preferences.ResumePoint> resumeAction = point -> { };
    private Consumer<PodcastEpisode> episodeAction = episode -> { };
    private Runnable moreListener = () -> { };
    private PiterfyHomePlan.ResumePick resumePick = new PiterfyHomePlan.ResumePick(null, null);
    private int episodeCount;
    private int mixCount;
    private boolean hasDiscover;
    private int columns = 1;
    private final Typeface regular;
    private final Typeface bold;
    private boolean destroyed;
    private final String server = String.valueOf(Preferences.getServerId());

    private List<Playlist> discover = new ArrayList<>();
    private List<AlbumID3> recent = new ArrayList<>();
    private List<PiterfyRadarModel.Album> radarAlbums = new ArrayList<>();
    private boolean radarFill = true;
    private boolean radarShown;
    private final Runnable radarPoll = this::loadRadar;

    public PiterfyHomePanel(Fragment host, Consumer<List<Child>> play) {
        super(host.requireContext());
        this.host = host;
        this.play = play;
        regular = ResourcesCompat.getFont(getContext(), R.font.figtree_family);
        bold = android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(regular, 700, false) : Typeface.create(regular, Typeface.BOLD);
        setOrientation(VERTICAL);
        setPadding(dp(12), dp(4), dp(12), dp(16));
        host.getViewLifecycleOwner().getLifecycle().addObserver(this);

        // Piterfy: powitanie zależne od pory dnia (PiterfyHomePlan) nad skrótami
        TextView greeting = text(getResources().getString(greetingRes(PiterfyHomePlan.part(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)))), 26, Color.WHITE, true);
        greeting.setPadding(dp(4), dp(8), 0, dp(14));
        if (!com.eddyizm.tempus.appearance.PiterfyAppearance.homeSmartEnabled()) greeting.setVisibility(GONE);
        addView(greeting);
        MaterialButton dj = new MaterialButton(getContext());
        dj.setText("Piterfy DJ · Twoja audycja"); dj.setAllCaps(false);
        dj.setTypeface(bold); dj.setTextSize(15); dj.setMinHeight(dp(52));
        dj.setCornerRadius(dp(24)); dj.setTextColor(Color.BLACK);
        glassTile(dj, GREEN, true);
        dj.setOnClickListener(v -> com.eddyizm.tempus.ui.dialog.PiterfyDJDialog.show(getContext(), play, "dj"));
        addView(dj, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LinearLayout shortcuts = new LinearLayout(getContext());
        shortcuts.setOrientation(HORIZONTAL);
        addView(shortcuts);
        MaterialButton discovery = new MaterialButton(getContext());
        discovery.setText("Odkrywaj"); discovery.setAllCaps(false); discovery.setTypeface(bold);
        discovery.setMinHeight(dp(48)); discovery.setCornerRadius(dp(24));
        discovery.setTextColor(Color.WHITE);
        glassTile(discovery, TILE_COLOR, false);
        discovery.setOnClickListener(v -> com.eddyizm.tempus.ui.dialog.PiterfyDiscoveryDialog.show(getContext(), play));
        LayoutParams discoveryParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        discoveryParams.rightMargin = dp(8);
        shortcuts.addView(discovery, discoveryParams);
        MaterialButton taste = new MaterialButton(getContext());
        taste.setText(R.string.piterfy_taste); taste.setAllCaps(false); taste.setTypeface(bold);
        taste.setMinHeight(dp(48)); taste.setCornerRadius(dp(24)); taste.setTextColor(Color.WHITE);
        glassTile(taste, TILE_COLOR, false);
        // Piterfy: "Moj gust" to ekran w aplikacji (dane z publicznych plikow serwera), nie strona w przegladarce
        taste.setOnClickListener(v -> new com.eddyizm.tempus.ui.dialog.PiterfyTasteDialog()
                .show(host.getParentFragmentManager(), com.eddyizm.tempus.ui.dialog.PiterfyTasteDialog.TAG));
        shortcuts.addView(taste, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

        // Piterfy: statystyki i Wrapped to dwa osobne ekrany, obok siebie w jednym rzedzie (rowna szerokosc)
        LinearLayout insights = new LinearLayout(getContext());
        insights.setOrientation(HORIZONTAL);
        MaterialButton nerdStats = new MaterialButton(getContext());
        nerdStats.setText(R.string.stats_title); nerdStats.setAllCaps(false); nerdStats.setTypeface(bold);
        nerdStats.setMinHeight(dp(48)); nerdStats.setCornerRadius(dp(24)); nerdStats.setTextColor(Color.WHITE);
        glassTile(nerdStats, TILE_COLOR, false);
        nerdStats.setOnClickListener(v -> new com.eddyizm.tempus.ui.dialog.PiterfyStatsDialog()
                .show(host.getParentFragmentManager(), com.eddyizm.tempus.ui.dialog.PiterfyStatsDialog.TAG));
        LayoutParams nerdParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        nerdParams.rightMargin = dp(8);
        insights.addView(nerdStats, nerdParams);
        MaterialButton wrapped = new MaterialButton(getContext());
        wrapped.setText(R.string.stats_tab_wrapped); wrapped.setAllCaps(false); wrapped.setTypeface(bold);
        wrapped.setMinHeight(dp(48)); wrapped.setCornerRadius(dp(24)); wrapped.setTextColor(Color.WHITE);
        glassTile(wrapped, TILE_COLOR, false);
        wrapped.setOnClickListener(v -> new com.eddyizm.tempus.ui.dialog.PiterfyWrappedDialog()
                .show(host.getParentFragmentManager(), com.eddyizm.tempus.ui.dialog.PiterfyWrappedDialog.TAG));
        insights.addView(wrapped, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        LayoutParams insightsParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        insightsParams.topMargin = dp(8);
        addView(insights, insightsParams);

        tiles = new LinearLayout(getContext());
        tiles.setOrientation(VERTICAL);
        addView(tiles);

        columns = PiterfyHomePlan.columns(getResources().getConfiguration().screenWidthDp,
                getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE);
        hubContainer = new LinearLayout(getContext());
        hubContainer.setOrientation(VERTICAL);

        continueSection = new LinearLayout(getContext());
        continueSection.setOrientation(VERTICAL);
        continueSection.addView(header(R.string.home_hub_section_continue, 0, null));
        continueBody = new LinearLayout(getContext());
        continueBody.setOrientation(VERTICAL);
        continueSection.addView(continueBody);

        episodesSection = new LinearLayout(getContext());
        episodesSection.setOrientation(VERTICAL);
        episodesSection.addView(header(R.string.home_hub_section_episodes, R.string.home_hub_see_all, v ->
                Navigation.findNavController(host.requireView()).navigate(R.id.action_homeFragment_to_podcastChannelCatalogueFragment)));
        episodesBody = new LinearLayout(getContext());
        episodesBody.setOrientation(VERTICAL);
        episodesSection.addView(episodesBody);

        discoverSection = new LinearLayout(getContext());
        discoverSection.setOrientation(VERTICAL);
        discoverSection.addView(header(R.string.home_hub_section_discover, R.string.home_hub_see_all,
                v -> com.eddyizm.tempus.ui.dialog.PiterfyDiscoveryDialog.show(getContext(), play)));
        shelf = new LinearLayout(getContext());
        shelf.setOrientation(HORIZONTAL);
        HorizontalScrollView shelfScroll = new HorizontalScrollView(getContext());
        shelfScroll.setHorizontalScrollBarEnabled(false);
        shelfScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        shelfScroll.addView(shelf);
        discoverSection.addView(shelfScroll);

        // Piterfy: tematyczne miksy (Happy Mix, Dark Mix, Bass Boost...) - serwer odswieza je sam
        LinearLayout mixSectionBox = new LinearLayout(getContext());
        mixSectionBox.setOrientation(VERTICAL);
        mixSectionBox.addView(header(R.string.home_hub_section_mix, R.string.home_hub_see_all, v ->
                Navigation.findNavController(host.requireView()).navigate(R.id.action_homeFragment_to_playlistCatalogueFragment)));
        mixFeatured = new LinearLayout(getContext());
        mixFeatured.setOrientation(VERTICAL);
        mixSectionBox.addView(mixFeatured);
        mixShelf = new LinearLayout(getContext());
        mixShelf.setOrientation(HORIZONTAL);
        HorizontalScrollView mixScroll = new HorizontalScrollView(getContext());
        mixScroll.setHorizontalScrollBarEnabled(false);
        mixScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        mixScroll.addView(mixShelf);
        mixSectionBox.addView(mixScroll);
        mixSectionBox.setVisibility(GONE);
        mixSection = mixSectionBox;

        // „Więcej”: listy przebojów, soundtracki, radar nowości (panel) oraz półki biblioteki pod spodem (fragment) — zwijane
        moreSection = new LinearLayout(getContext());
        moreSection.setOrientation(VERTICAL);
        moreSection.addView(moreHeader());
        moreBody = new LinearLayout(getContext());
        moreBody.setOrientation(VERTICAL);
        moreSection.addView(moreBody);

        // Piterfy: listy przebojow (Top 100 Polska...) - serwer odswieza je sam, w kolejnosci rankingu
        LinearLayout chartSectionBox = new LinearLayout(getContext());
        chartSectionBox.setOrientation(VERTICAL);
        TextView chartHeading = text(getResources().getString(R.string.piterfy_charts), 22, Color.WHITE, true);
        chartHeading.setPadding(dp(4), dp(28), 0, dp(12));
        chartSectionBox.addView(chartHeading);
        chartShelf = new LinearLayout(getContext());
        chartShelf.setOrientation(HORIZONTAL);
        HorizontalScrollView chartScroll = new HorizontalScrollView(getContext());
        chartScroll.setHorizontalScrollBarEnabled(false);
        chartScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        chartScroll.addView(chartShelf);
        chartSectionBox.addView(chartScroll);
        chartSectionBox.setVisibility(GONE);
        chartSection = chartSectionBox;
        moreBody.addView(chartSectionBox);

        // Piterfy: soundtracki z gier ("Soundtrack: Minecraft"...) - serwer odswieza je sam
        LinearLayout gameSectionBox = new LinearLayout(getContext());
        gameSectionBox.setOrientation(VERTICAL);
        TextView gameHeading = text(getResources().getString(R.string.piterfy_games), 22, Color.WHITE, true);
        gameHeading.setPadding(dp(4), dp(28), 0, dp(12));
        gameSectionBox.addView(gameHeading);
        gameShelf = new LinearLayout(getContext());
        gameShelf.setOrientation(HORIZONTAL);
        HorizontalScrollView gameScroll = new HorizontalScrollView(getContext());
        gameScroll.setHorizontalScrollBarEnabled(false);
        gameScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        gameScroll.addView(gameShelf);
        gameSectionBox.addView(gameScroll);
        gameSectionBox.setVisibility(GONE);
        gameSection = gameSectionBox;
        moreBody.addView(gameSectionBox);

        // Piterfy: nowosci od artystow z biblioteki (Deezer, przez serwer) z przyciskiem "Dociągnij" - radar.py po stronie serwera
        LinearLayout radarSectionBox = new LinearLayout(getContext());
        radarSectionBox.setOrientation(VERTICAL);
        TextView radarHeading = text(getResources().getString(R.string.piterfy_radar), 22, Color.WHITE, true);
        radarHeading.setPadding(dp(4), dp(28), 0, dp(12));
        radarSectionBox.addView(radarHeading);
        radarShelf = new LinearLayout(getContext());
        radarShelf.setOrientation(HORIZONTAL);
        HorizontalScrollView radarScroll = new HorizontalScrollView(getContext());
        radarScroll.setHorizontalScrollBarEnabled(false);
        radarScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        radarScroll.addView(radarShelf);
        radarSectionBox.addView(radarScroll);
        radarSectionBox.setVisibility(GONE);
        radarSection = radarSectionBox;
        moreBody.addView(radarSectionBox);

        // tytuł centrum z przyciskiem układu, potem sekcje w kolejności z ustawień
        addView(hubTitleRow());
        addView(hubContainer);
        refreshHub();
        loadEpisodes();

        load();
        loadRecentAlbums();
        PiterfyRadarModel.Listing cachedRadar = PiterfyRadarClient.cached();
        if (cachedRadar != null) {  // ostatnia lista z pamieci, zanim odpowie serwer
            radarAlbums = cachedRadar.getAlbums();
            radarFill = cachedRadar.getFill();
            showRadar();
        }
        loadRadar();
    }

    // ── centrum „Teraz dla Ciebie” ──

    /** Akcje wznowienia i odtworzenia odcinka dostarcza fragment (ma MediaBrowser); [moreToggled] woła po zwinięciu/rozwinięciu „Więcej”. */
    public void setHubActions(Consumer<com.eddyizm.tempus.util.Preferences.ResumePoint> resume, Consumer<PodcastEpisode> episode, Runnable moreToggled) {
        if (resume != null) resumeAction = resume;
        if (episode != null) episodeAction = episode;
        if (moreToggled != null) moreListener = moreToggled;
    }

    /** Czy sekcja centrum jest teraz widoczna (fragment chowa wtedy dublujące się półki, np. „Kontynuuj”). */
    public boolean isHubSectionShown(PiterfyHomePlan.Hub hub) {
        return PiterfyHomePlan.visibleHub(com.eddyizm.tempus.util.PiterfyHomeHubPrefs.layout(), this::hasContent).contains(hub);
    }

    /** Odświeża „Kontynuuj” (punkty wznowienia zmieniają się podczas słuchania) i kolejność sekcji. */
    public void refreshHub() {
        renderContinue();
        applyHub();
    }

    private View header(int titleRes, int actionRes, View.OnClickListener action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(24), dp(4), dp(6));
        TextView title = text(getResources().getString(titleRes), 20, Color.WHITE, true);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        row.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        if (actionRes != 0 && action != null) {
            TextView more = text(getResources().getString(actionRes), 13, GREEN, true);
            more.setMinHeight(dp(48));
            more.setGravity(Gravity.CENTER_VERTICAL);
            more.setPadding(dp(8), 0, dp(4), 0);
            more.setOnClickListener(action);
            more.setContentDescription(getResources().getString(actionRes) + ": " + getResources().getString(titleRes));
            row.addView(more);
        }
        return row;
    }

    private View hubTitleRow() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(28), dp(4), 0);
        TextView title = text(getResources().getString(R.string.home_hub_title), 26, Color.WHITE, true);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        row.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        TextView layoutButton = text(getResources().getString(R.string.home_hub_layout), 13, GREEN, true);
        layoutButton.setMinHeight(dp(48));
        layoutButton.setGravity(Gravity.CENTER_VERTICAL);
        layoutButton.setPadding(dp(8), 0, dp(4), 0);
        layoutButton.setOnClickListener(v -> com.eddyizm.tempus.ui.dialog.PiterfyHomeHubDialog.show(getContext(), () -> {
            applyHub();
            moreListener.run();
        }));
        row.addView(layoutButton);
        return row;
    }

    private View moreHeader() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(24), dp(4), dp(6));
        TextView title = text(getResources().getString(R.string.home_hub_section_more), 20, Color.WHITE, true);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        row.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        moreToggle = text("", 13, GREEN, true);
        moreToggle.setMinHeight(dp(48));
        moreToggle.setGravity(Gravity.CENTER_VERTICAL);
        moreToggle.setPadding(dp(8), 0, dp(4), 0);
        moreToggle.setOnClickListener(v -> {
            com.eddyizm.tempus.util.PiterfyHomeHubPrefs.setMoreExpanded(!com.eddyizm.tempus.util.PiterfyHomeHubPrefs.moreExpanded());
            showMoreState();
            moreListener.run();
        });
        row.addView(moreToggle);
        return row;
    }

    private void showMoreState() {
        boolean expanded = com.eddyizm.tempus.util.PiterfyHomeHubPrefs.moreExpanded();
        if (moreToggle != null) moreToggle.setText(expanded ? R.string.home_hub_more_collapse : R.string.home_hub_more_expand);
        moreBody.setVisibility(expanded ? VISIBLE : GONE);
    }

    private boolean hasContent(PiterfyHomePlan.Hub hub) {
        switch (hub) {
            case CONTINUE: return resumePick.getPrimary() != null;
            case NEW_EPISODES: return episodeCount > 0;
            case MIX_OF_DAY: return mixCount > 0;
            case DISCOVERIES: return hasDiscover;
            default: return true;
        }
    }

    private View hubSection(PiterfyHomePlan.Hub hub) {
        switch (hub) {
            case CONTINUE: return continueSection;
            case NEW_EPISODES: return episodesSection;
            case MIX_OF_DAY: return mixSection;
            case DISCOVERIES: return discoverSection;
            default: return moreSection;
        }
    }

    /** Układa widoczne sekcje w kolejności z ustawień; puste i ukryte znikają (bez pustych nagłówków). */
    private void applyHub() {
        List<PiterfyHomePlan.Hub> shown = PiterfyHomePlan.visibleHub(com.eddyizm.tempus.util.PiterfyHomeHubPrefs.layout(), this::hasContent);
        boolean unchanged = hubContainer.getChildCount() == shown.size();
        for (int i = 0; unchanged && i < shown.size(); i++) unchanged = hubContainer.getChildAt(i) == hubSection(shown.get(i));
        if (!unchanged) {
            hubContainer.removeAllViews();
            for (PiterfyHomePlan.Hub hub : shown) {
                View section = hubSection(hub);
                if (section.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) section.getParent()).removeView(section);
                hubContainer.addView(section);
            }
        }
        for (PiterfyHomePlan.Hub hub : PiterfyHomePlan.Hub.values()) hubSection(hub).setVisibility(shown.contains(hub) ? VISIBLE : GONE);
        showMoreState();
    }

    // „Kontynuuj”: wyróżniona karta (ostatni odsłuch) i mniejsza karta drugiego rodzaju (podcast vs muzyka)

    private void renderContinue() {
        continueBody.removeAllViews();
        java.util.Map<String, com.eddyizm.tempus.util.Preferences.ResumePoint> points = new java.util.HashMap<>();
        List<PiterfyHomePlan.Resume> all = new ArrayList<>();
        for (com.eddyizm.tempus.util.Preferences.ResumePoint rp : com.eddyizm.tempus.util.Preferences.getContinueListening()) {
            points.put(rp.getId(), rp);
            all.add(new PiterfyHomePlan.Resume(rp.getId(), rp.getPosition(), rp.getDurationMs(),
                    Constants.MEDIA_TYPE_PODCAST.equals(rp.getType()), rp.getTimestamp()));
        }
        resumePick = PiterfyHomePlan.pickResume(all);
        if (resumePick.getPrimary() == null) return;
        List<View> cards = new ArrayList<>();
        cards.add(resumeCard(points.get(resumePick.getPrimary().getId()), true));
        if (resumePick.getSecondary() != null) cards.add(resumeCard(points.get(resumePick.getSecondary().getId()), false));
        continueBody.addView(grid(cards, Math.min(columns, 2)));
    }

    private View resumeCard(com.eddyizm.tempus.util.Preferences.ResumePoint point, boolean big) {
        boolean podcast = Constants.MEDIA_TYPE_PODCAST.equals(point.getType());
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(surface(TILE_COLOR, 16));
        int pad = dp(big ? 12 : 8);
        card.setPadding(pad, pad, pad, pad);

        FrameLayout frame = new FrameLayout(getContext());
        frame.setBackground(surface(0xFF2A332C, 10));
        clipRounded(frame);
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art(image, point.getCoverArtId(), big ? 280 : 160, point.getTitle(),
                podcast ? com.eddyizm.tempus.util.PiterfyCoverArt.Kind.PODCAST : com.eddyizm.tempus.util.PiterfyCoverArt.Kind.ALBUM);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        card.addView(frame, new LayoutParams(dp(big ? 88 : 56), dp(big ? 88 : 56)));

        LinearLayout info = new LinearLayout(getContext());
        info.setOrientation(VERTICAL);
        LayoutParams infoParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = dp(12);
        infoParams.rightMargin = dp(8);
        TextView title = text(point.getTitle() == null ? "" : point.getTitle(), big ? 16 : 14, Color.WHITE, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String subtitle = podcast || point.getAlbum() == null || point.getAlbum().isEmpty() ? point.getArtist() : point.getAlbum();
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(subtitle, 12, 0xFFB3B3B3, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(sub);
        }
        float fraction = PiterfyHomePlan.progress(point.getPosition(), point.getDurationMs());
        if (fraction > 0f) {
            ProgressBar bar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress(Math.round(fraction * 1000));
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
            LayoutParams barParams = new LayoutParams(LayoutParams.MATCH_PARENT, dp(4));
            barParams.topMargin = dp(8);
            info.addView(bar, barParams);
        }
        String position = com.eddyizm.tempus.util.PiterfyChapters.formatTime(point.getPosition());
        TextView where = text(point.getDurationMs() > 0
                ? getResources().getString(R.string.home_hub_continue_progress, position, com.eddyizm.tempus.util.PiterfyChapters.formatTime(point.getDurationMs()))
                : getResources().getString(R.string.home_hub_continue_from, position), 12, GREEN, false);
        where.setPadding(0, dp(4), 0, 0);
        info.addView(where);
        card.addView(info, infoParams);

        card.addView(playButton(big ? 48 : 36, v -> resumeAction.accept(point)));
        card.setOnClickListener(v -> resumeAction.accept(point));
        PiterfyMotion.pressable(card, 0.98f);
        card.setContentDescription((point.getTitle() == null ? "" : point.getTitle()) + ", " + where.getText());
        return card;
    }

    // „Nowe odcinki”: gotowe odcinki, ulubione audycje (z historii odsłuchu) najpierw

    private List<PodcastEpisode> lastEpisodes = new ArrayList<>();

    private void loadEpisodes() {
        new PodcastRepository().getNewestPodcastEpisodes(20).observe(host.getViewLifecycleOwner(), list -> {
            if (!alive()) return;
            lastEpisodes = list == null ? new ArrayList<>() : list;
            showEpisodes(lastEpisodes);
        });
    }

    private void showEpisodes(List<PodcastEpisode> list) {
        episodesBody.removeAllViews();
        java.util.Set<String> favorites = new java.util.HashSet<>();
        for (com.eddyizm.tempus.util.Preferences.ResumePoint rp : com.eddyizm.tempus.util.Preferences.getContinueListening()) {
            if (!Constants.MEDIA_TYPE_PODCAST.equals(rp.getType())) continue;
            String key = com.eddyizm.tempus.util.PiterfyPodcastPlan.showKey(rp.getAlbumId(), rp.getAlbum(), rp.getArtist());
            if (key != null) favorites.add(key);
        }
        java.util.Map<String, PodcastEpisode> byId = new java.util.HashMap<>();
        List<PiterfyHomePlan.Episode> all = new ArrayList<>();
        for (PodcastEpisode e : list) {
            if (e.getId() == null) continue;
            byId.put(e.getId(), e);
            all.add(new PiterfyHomePlan.Episode(e.getId(),
                    com.eddyizm.tempus.util.PiterfyPodcastPlan.showKey(null, e.getAlbum(), e.getArtist()),
                    publishedMs(e), "completed".equals(e.getStatus()), false));
        }
        List<View> rows = new ArrayList<>();
        for (PiterfyHomePlan.Episode e : PiterfyHomePlan.pickEpisodes(all, favorites, PiterfyHomePlan.episodeLimit(columns))) {
            PodcastEpisode episode = byId.get(e.getId());
            if (episode != null) rows.add(episodeRow(episode));
        }
        episodeCount = rows.size();
        if (!rows.isEmpty()) episodesBody.addView(grid(rows, columns));
        applyHub();
    }

    private static long publishedMs(PodcastEpisode e) {
        return e.getPublishDate() != null ? e.getPublishDate().getTime() : e.getCreated() != null ? e.getCreated().getTime() : 0L;
    }

    private View episodeRow(PodcastEpisode episode) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(surface(TILE_COLOR, 12));
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        FrameLayout frame = new FrameLayout(getContext());
        frame.setBackground(surface(0xFF2A332C, 8));
        clipRounded(frame);
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art(image, episode.getCoverArtId(), 160, episode.getTitle(), com.eddyizm.tempus.util.PiterfyCoverArt.Kind.PODCAST);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        row.addView(frame, new LayoutParams(dp(56), dp(56)));

        LinearLayout info = new LinearLayout(getContext());
        info.setOrientation(VERTICAL);
        LayoutParams infoParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        infoParams.leftMargin = dp(12);
        infoParams.rightMargin = dp(8);
        TextView title = text(episode.getTitle() == null ? "" : episode.getTitle(), 14, Color.WHITE, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String show = episode.getAlbum() != null && !episode.getAlbum().isEmpty() ? episode.getAlbum() : episode.getArtist();
        long published = publishedMs(episode);
        String when = published > 0 ? android.text.format.DateUtils.getRelativeTimeSpanString(published, System.currentTimeMillis(),
                android.text.format.DateUtils.DAY_IN_MILLIS).toString() : "";
        String meta = show == null || show.isEmpty() ? when
                : when.isEmpty() ? show : getResources().getString(R.string.home_hub_episode_meta, show, when);
        if (!meta.isEmpty()) {
            TextView metaView = text(meta, 12, 0xFFB3B3B3, false);
            metaView.setSingleLine(true);
            metaView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(metaView);
        }
        row.addView(info, infoParams);
        row.addView(playButton(36, v -> episodeAction.accept(episode)));
        row.setOnClickListener(v -> episodeAction.accept(episode));
        PiterfyMotion.pressable(row, 0.98f);
        row.setContentDescription((episode.getTitle() == null ? "" : episode.getTitle()) + (meta.isEmpty() ? "" : ", " + meta));
        return row;
    }

    /** Karty w [cols] równych kolumnach (1 = lista pionowa); brakujące miejsca w ostatnim wierszu zostają puste, żeby kolumny miały równą szerokość. */
    private View grid(List<View> items, int cols) {
        int n = Math.max(1, cols);
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        for (int start = 0; start < items.size(); start += n) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            for (int i = 0; i < n; i++) {
                View cell = start + i < items.size() ? items.get(start + i) : new View(getContext());
                LayoutParams params = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
                if (i < n - 1) params.rightMargin = dp(8);
                row.addView(cell, params);
            }
            LayoutParams rowParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = dp(8);
            column.addView(row, rowParams);
        }
        return column;
    }

    // „Miks dnia”: wyróżniona karta i reszta miksów jako chipy

    private View featuredMixCard(Playlist p) {
        FrameLayout frame = new FrameLayout(getContext());
        frame.setBackground(surface(TILE_COLOR, 16));
        clipRounded(frame);
        frame.addView(new PiterfyGeneratedArtView(getContext(), PiterfyGeneratedArt.spec(p.getName(), PiterfyGeneratedArt.Kind.MIX)),
                new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(getContext());
        GradientDrawable fade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xB3000000});
        shade.setBackground(fade);
        frame.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout labels = new LinearLayout(getContext());
        labels.setOrientation(VERTICAL);
        TextView now = text(getResources().getString(R.string.home_hub_mix_now).toUpperCase(java.util.Locale.getDefault()), 11, GREEN, true);
        now.setLetterSpacing(0.08f);
        labels.addView(now);
        TextView name = text(p.getName() == null ? "" : p.getName(), 20, Color.WHITE, true);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        FrameLayout.LayoutParams labelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.START | Gravity.BOTTOM);
        labelParams.setMargins(dp(16), 0, dp(72), dp(14));
        frame.addView(labels, labelParams);
        View play = playButton(48, v -> tracks(p, v, false));
        FrameLayout.LayoutParams playParams = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END | Gravity.BOTTOM);
        playParams.setMargins(0, 0, dp(14), dp(14));
        frame.addView(play, playParams);
        frame.setOnClickListener(v -> openPlaylist(p));
        PiterfyMotion.pressable(frame, 0.98f);
        frame.setContentDescription(p.getName());
        LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, dp(132));
        params.bottomMargin = dp(10);
        frame.setLayoutParams(params);
        return frame;
    }

    private View mixChip(Playlist p) {
        TextView chip = text(p.getName() == null ? "" : p.getName(), 13, Color.WHITE, true);
        chip.setBackground(surface(TILE_COLOR, 20));
        chip.setPadding(dp(16), dp(10), dp(16), dp(10));
        chip.setMinHeight(dp(44));
        chip.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams params = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(8);
        chip.setLayoutParams(params);
        chip.setOnClickListener(v -> openPlaylist(p));
        PiterfyMotion.pressable(chip, 0.96f);
        return chip;
    }

    @Override
    protected void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        columns = PiterfyHomePlan.columns(config.screenWidthDp, config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE);
        renderContinue();
        showEpisodes(lastEpisodes);
        applyHub();
    }

    // ── pomocnicze ──

    private boolean alive() {
        return !destroyed && server.equals(String.valueOf(Preferences.getServerId()));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(CharSequence value, int sizeSp, int color, boolean strong) {
        TextView t = new TextView(getContext());
        t.setText(value);
        t.setTypeface(strong ? bold : regular);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        return t;
    }

    /**
     * Liquid Glass: przycisk skrótu dostaje szkło (z rozmyciem/połyskiem i falą dotyku); bez szkła zostaje zwykły kolor.
     * [accent] — przycisk w kolorze akcentu (np. Piterfy DJ): szkło barwione tym kolorem zamiast kolorem powierzchni.
     */
    private void glassTile(MaterialButton button, int color, boolean accent) {
        android.graphics.drawable.Drawable glass = accent
                ? PiterfyGlass.rippled(getContext(), 24f, color)
                : PiterfyGlass.rippled(getContext(), 24f);
        if (glass != null) {
            button.setBackgroundTintList(null);
            button.setBackground(glass);
        } else {
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
        }
    }

    /** Tło kafelka/karty: szkło przy włączonym Liquid Glass, inaczej zaokrąglony kolor. */
    private android.graphics.drawable.Drawable surface(int color, int radiusDp) {
        android.graphics.drawable.Drawable glass = PiterfyGlass.drawable(getContext(), radiusDp, false);
        return glass != null ? glass : rounded(color, radiusDp);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void clipRounded(View v) {
        v.setClipToOutline(true);
        v.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
    }

    private void art(ImageView target, String coverId, int px) {
        art(target, coverId, px, null, com.eddyizm.tempus.util.PiterfyCoverArt.Kind.ALBUM);
    }

    /**
     * Zastepcza okladka (gradient, wzor, monogram) zamiast szarej ikony. Zaokraglenia zostawia rodzicowi (clipRounded),
     * wiec kafelek wyglada jak reszta strony glownej.
     */
    private void art(ImageView target, String coverId, int px, String title, com.eddyizm.tempus.util.PiterfyCoverArt.Kind kind) {
        android.graphics.drawable.Drawable fallback = com.eddyizm.tempus.ui.components.PiterfyCoverArtDrawable.create(
                getContext(), kind, coverId, title, null, 0, com.eddyizm.tempus.util.Preferences.isDarkThemeBlack());
        if (coverId == null) {  // bez okladki - zastepnik, bez zapytania "id=null" do serwera
            target.setImageDrawable(fallback);
            return;
        }
        Glide.with(host).load(CustomGlideRequest.createUrl(coverId, px))
                .placeholder(fallback).error(fallback).centerCrop().into(target);
    }

    private View playButton(int sizeDp, View.OnClickListener click) {
        FrameLayout button = new FrameLayout(getContext());
        button.setBackground(rounded(GREEN, sizeDp / 2));
        button.setElevation(dp(4));
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(R.drawable.ic_play);
        icon.setColorFilter(Color.BLACK);
        int inner = dp(sizeDp * 6 / 10);
        button.addView(icon, new FrameLayout.LayoutParams(inner, inner, Gravity.CENTER));
        button.setOnClickListener(v -> {
            PiterfyMotion.pop(v);
            click.onClick(v);
        });
        PiterfyMotion.pressable(button, 0.9f);
        button.setContentDescription(getResources().getString(R.string.piterfy_play));
        return button;
    }

    // ── dane ──

    private void load() {
        shelf.removeAllViews();
        ProgressBar progress = new ProgressBar(getContext());
        shelf.addView(progress, new LayoutParams(dp(32), dp(32)));
        Call<ApiResponse> call = App.getSubsonicClientInstance(false).getPlaylistClient().getPlaylists();
        calls.add(call);
        call.enqueue(new Callback<ApiResponse>() {
            public void onResponse(@NonNull Call<ApiResponse> c, @NonNull Response<ApiResponse> r) {
                if (!alive() || c.isCanceled()) return;
                var sr = r.body() == null ? null : r.body().getSubsonicResponse();
                if (!r.isSuccessful() || sr == null || sr.getPlaylists() == null) {
                    error();
                    return;
                }
                List<Playlist> list = new ArrayList<>();
                List<Playlist> mixList = new ArrayList<>();
                List<Playlist> chartList = new ArrayList<>();
                List<Playlist> gameList = new ArrayList<>();
                if (sr.getPlaylists().getPlaylists() != null) for (Playlist p : sr.getPlaylists().getPlaylists()) {
                    if (isMix(p)) mixList.add(p);
                    else if (isChart(p)) chartList.add(p);
                    else if (isGame(p)) gameList.add(p);
                    else if (p.getName() != null && (p.getName().equalsIgnoreCase("Odkrywaj") || p.getName().startsWith("Odkrywaj ")))
                        list.add(p);
                }
                list.sort(Comparator.comparing((Playlist p) -> p.getCreated() == null ? new Date(0) : p.getCreated()).reversed());
                mixList.sort(Comparator.comparing((Playlist p) -> p.getCreated() == null ? new Date(0) : p.getCreated()));
                chartList.sort(Comparator.comparing((Playlist p) -> p.getName() == null ? "" : p.getName()));
                gameList.sort(Comparator.comparing((Playlist p) -> p.getName() == null ? "" : p.getName()));
                showMixes(mixList);
                showCharts(chartList);
                showGames(gameList);
                discover = list;
                hasDiscover = !list.isEmpty();
                applyHub();
                shelf.removeAllViews();
                if (list.isEmpty()) {
                    shelf.addView(text(getResources().getString(R.string.piterfy_discover_empty), 14, 0xFFB3B3B3, false));
                }
                int cardIndex = 0;
                for (Playlist p : list.subList(0, Math.min(7, list.size()))) {
                    View cardView = card(p);
                    PiterfyMotion.enter(cardView, cardIndex++);
                    shelf.addView(cardView);
                }
                buildTiles();
            }

            public void onFailure(@NonNull Call<ApiResponse> c, @NonNull Throwable t) {
                if (alive() && !c.isCanceled()) error();
            }
        });
    }

    /** Serwer oznacza playlisty-miksy poczatkiem komentarza (connect/stack/discover/mixes.py, COMMENT_PREFIX). */
    static boolean isMix(Playlist p) {
        return p != null && p.getComment() != null && p.getComment().startsWith("Piterfy Mix");
    }

    /** Listy przebojow ("Top 100 Polska") serwer oznacza poczatkiem komentarza (connect/stack/discover/charts.py, COMMENT_PREFIX). */
    static boolean isChart(Playlist p) {
        return p != null && p.getComment() != null && p.getComment().startsWith("Piterfy Chart");
    }

    /** Soundtracki gier ("Soundtrack: Minecraft") serwer oznacza poczatkiem komentarza (connect/stack/discover/games.py, COMMENT_PREFIX). */
    static boolean isGame(Playlist p) {
        return p != null && p.getComment() != null && p.getComment().startsWith("Piterfy Game");
    }

    private static final String GAME_NAME_PREFIX = "Soundtrack: ";

    /** Tytul karty gry bez prefiksu nazwy playlisty: "Soundtrack: Minecraft" -> "Minecraft". */
    static String gameTitle(String name) {
        if (name == null) return "";
        return name.startsWith(GAME_NAME_PREFIX) ? name.substring(GAME_NAME_PREFIX.length()) : name;
    }

    private static final java.util.regex.Pattern CHART_COUNTS = java.util.regex.Pattern.compile("w bibliotece (\\d+)/(\\d+)");

    /** "w bibliotece 31/100" z komentarza listy przebojow -> {31, 100}; null, gdy komentarz nie ma takiego zapisu. */
    static int[] chartCounts(String comment) {
        if (comment == null) return null;
        java.util.regex.Matcher m = CHART_COUNTS.matcher(comment);
        if (!m.find()) return null;
        try {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void showCharts(List<Playlist> list) {
        chartShelf.removeAllViews();
        int index = 0;
        for (Playlist p : list) {
            int[] counts = chartCounts(p.getComment());
            String subtitle = counts == null ? null : getResources().getString(R.string.piterfy_chart_in_library, counts[0], counts[1]);
            View c = card(p, p.getName(), subtitle, PiterfyGeneratedArt.Kind.CHART);
            PiterfyMotion.enter(c, index++);
            chartShelf.addView(c);
        }
        chartSection.setVisibility(list.isEmpty() ? GONE : VISIBLE);
    }

    private void showGames(List<Playlist> list) {
        gameShelf.removeAllViews();
        int index = 0;
        for (Playlist p : list) {
            int[] counts = chartCounts(p.getComment());
            String subtitle = counts == null ? null : getResources().getString(R.string.piterfy_chart_in_library, counts[0], counts[1]);
            View c = card(p, gameTitle(p.getName()), subtitle, PiterfyGeneratedArt.Kind.GAME);
            PiterfyMotion.enter(c, index++);
            gameShelf.addView(c);
        }
        gameSection.setVisibility(list.isEmpty() ? GONE : VISIBLE);
    }

    /** Tekst powitania dla pory dnia. */
    static int greetingRes(PiterfyHomePlan.Part part) {
        switch (part) {
            case MORNING: return R.string.piterfy_greeting_morning;
            case DAY: return R.string.piterfy_greeting_day;
            case EVENING: return R.string.piterfy_greeting_evening;
            default: return R.string.piterfy_greeting_night;
        }
    }

    private void showMixes(List<Playlist> list) {
        mixShelf.removeAllViews();
        mixFeatured.removeAllViews();
        // Piterfy: miksy pasujące do pory dnia na początku (rano spokojniejsze, wieczorem i nocą mroczniejsze i taneczne)
        List<String> mixNames = new ArrayList<>();
        for (Playlist p : list) mixNames.add(p.getName() == null ? "" : p.getName());
        List<Playlist> ordered = new ArrayList<>();
        // oraz miks kontekstowy (Poranek, Skupienie, Wieczór, W drodze) pierwszy: pora dnia, słuchawki, samochód (PiterfyContextPlan)
        for (int i : com.eddyizm.tempus.util.PiterfyContextPlan.orderMixes(mixNames,
                PiterfyHomePlan.part(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)),
                com.eddyizm.tempus.appearance.PiterfyAppearance.homeSmartEnabled(),
                com.eddyizm.tempus.util.PiterfyContext.current(getContext()))) ordered.add(list.get(i));
        // „Miks dnia”: pierwszy (najlepiej pasujący do pory dnia i kontekstu) jako wyróżniona karta, reszta jako chipy
        List<String> orderedNames = new ArrayList<>();
        for (Playlist p : ordered) orderedNames.add(p.getName() == null ? "" : p.getName());
        kotlin.Pair<Integer, List<Integer>> split = PiterfyHomePlan.featuredMix(orderedNames);
        if (split.getFirst() != null) {
            mixFeatured.addView(featuredMixCard(ordered.get(split.getFirst())));
            int index = 0;
            for (int i : split.getSecond()) {
                View chip = mixChip(ordered.get(i));
                PiterfyMotion.enter(chip, index++);
                mixShelf.addView(chip);
            }
        }
        mixCount = list.size();
        applyHub();
    }

    // ── radar nowosci ──

    private void loadRadar() {
        PiterfyRadarClient.load(listing -> {
            if (!alive()) return;
            radarAlbums = listing.getAlbums();
            radarFill = listing.getFill();
            showRadar();
        }, code -> { /* bez radaru strona dziala jak dotad; przy kolejce odpytujemy dalej */
            if (alive() && PiterfyRadarModel.shouldPoll(radarAlbums)) postDelayed(radarPoll, PiterfyRadarModel.POLL_MS);
        });
    }

    private void showRadar() {
        removeCallbacks(radarPoll);
        radarShelf.removeAllViews();
        int index = 0;
        for (PiterfyRadarModel.Album album : radarAlbums) {
            View c = radarCard(album);
            if (!radarShown) PiterfyMotion.enter(c, index++);
            radarShelf.addView(c);
        }
        radarShown = !radarAlbums.isEmpty();
        radarSection.setVisibility(radarAlbums.isEmpty() ? GONE : VISIBLE);
        if (PiterfyRadarModel.shouldPoll(radarAlbums)) postDelayed(radarPoll, PiterfyRadarModel.POLL_MS);
    }

    /** Podpis pod tytulem: rodzaj wydania, kiedy wyszlo i ile ma utworow ("Album · 3 dni temu · 12 utw."). */
    private String radarMeta(PiterfyRadarModel.Album album) {
        List<String> parts = new ArrayList<>();
        switch (PiterfyRadarModel.kindOf(album.getType())) {
            case ALBUM: parts.add(getResources().getString(R.string.piterfy_radar_type_album)); break;
            case EP: parts.add(getResources().getString(R.string.piterfy_radar_type_ep)); break;
            case SINGLE: parts.add(getResources().getString(R.string.piterfy_radar_type_single)); break;
            default: parts.add(getResources().getString(R.string.piterfy_radar_type_other)); break;
        }
        long now = System.currentTimeMillis();
        PiterfyRadarModel.Age age = PiterfyRadarModel.age(album.getReleased(), now, TimeZone.getDefault().getOffset(now));
        if (age.getDays() >= 0) {
            if (age.getDays() == 0) parts.add(getResources().getString(R.string.piterfy_radar_today));
            else if (age.getDays() == 1) parts.add(getResources().getString(R.string.piterfy_radar_yesterday));
            else if (age.getDays() <= PiterfyRadarModel.RECENT_DAYS)
                parts.add(getResources().getString(R.string.piterfy_radar_days_ago, age.getDays()));
            else parts.add(age.getShortDate());
        }
        if (album.getTracks() > 1) parts.add(getResources().getString(R.string.piterfy_radar_tracks, album.getTracks()));
        return android.text.TextUtils.join(" \u00b7 ", parts);
    }

    private View radarCard(PiterfyRadarModel.Album album) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        LayoutParams params = new LayoutParams(dp(148), -2);
        params.rightMargin = dp(12);
        card.setLayoutParams(params);

        FrameLayout frame = new FrameLayout(getContext());
        frame.setBackground(surface(TILE_COLOR, 8));
        clipRounded(frame);
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        android.graphics.drawable.Drawable radarArt = com.eddyizm.tempus.ui.components.PiterfyCoverArtDrawable.create(
                getContext(), com.eddyizm.tempus.util.PiterfyCoverArt.Kind.ALBUM, album.getCover(), album.getTitle(), album.getArtist(),
                0, com.eddyizm.tempus.util.Preferences.isDarkThemeBlack());
        if (album.getCover() == null) image.setImageDrawable(radarArt);
        else Glide.with(host).load(album.getCover()).placeholder(radarArt).error(radarArt).centerCrop().into(image);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        card.addView(frame, new LayoutParams(dp(148), dp(148)));

        TextView name = text(album.getTitle(), 14, Color.WHITE, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, dp(8), 0, 0);
        card.addView(name);
        TextView artist = text(album.getArtist(), 12, 0xFFB3B3B3, false);
        artist.setSingleLine(true);
        artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(artist);
        TextView meta = text(radarMeta(album), 12, 0xFFB3B3B3, false);
        meta.setMaxLines(1);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(meta);
        if (!album.getNote().isEmpty() && !"queued".equals(album.getStatus())) {
            TextView note = text(album.getNote(), 11, 0xFFB3B3B3, false);
            note.setMaxLines(3);
            card.addView(note);
        }

        PiterfyRadarModel.Action action = PiterfyRadarModel.actionOf(album, radarFill);
        MaterialButton button = new MaterialButton(getContext());
        button.setAllCaps(false);
        button.setTypeface(bold);
        button.setTextSize(12);
        button.setSingleLine(true);
        button.setMinHeight(0);
        button.setMinimumHeight(dp(36));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setCornerRadius(dp(18));
        int fill = TILE_COLOR, ink = Color.WHITE;
        String label;
        switch (action) {
            case BUSY:
                label = album.getTotal() > 0
                        ? getResources().getString(R.string.piterfy_radar_progress, album.getHave(), album.getTotal())
                        : getResources().getString(R.string.piterfy_radar_queued);
                ink = 0xFFB3B3B3;
                break;
            case DONE:
                label = album.getTotal() > 0
                        ? getResources().getString(R.string.piterfy_radar_done_counts, album.getHave(), album.getTotal())
                        : getResources().getString(R.string.piterfy_radar_done);
                ink = GREEN;
                break;
            case FAILED:
                label = getResources().getString(R.string.piterfy_radar_retry);
                fill = 0xFF3A3A3A;
                break;
            case OFF:
                label = getResources().getString(R.string.piterfy_radar_off);
                ink = 0xFFB3B3B3;
                break;
            default:
                label = getResources().getString(R.string.piterfy_radar_fetch);
                fill = GREEN;
                ink = Color.BLACK;
                break;
        }
        button.setText(label);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(fill));
        button.setTextColor(android.content.res.ColorStateList.valueOf(ink));
        boolean actionable = action == PiterfyRadarModel.Action.NEW || action == PiterfyRadarModel.Action.FAILED;
        button.setEnabled(actionable);
        button.setOnClickListener(v -> requestRadar(album));
        LayoutParams buttonParams = new LayoutParams(-2, -2);
        buttonParams.topMargin = dp(8);
        card.addView(button, buttonParams);
        card.setContentDescription(album.getArtist() + " - " + album.getTitle());
        return card;
    }

    /** "Dociagnij": od razu pokazujemy "w kolejce", a serwer potwierdza (albo odmawia) i odpowiada zaktualizowana pozycja. */
    private void requestRadar(PiterfyRadarModel.Album album) {
        radarAlbums = PiterfyRadarModel.replace(radarAlbums, PiterfyRadarModel.withStatus(album, "queued", ""));
        showRadar();
        PiterfyRadarClient.fetch(album.getId(), requested -> {
            if (!alive()) return;
            radarAlbums = PiterfyRadarModel.replace(radarAlbums, requested.getAlbum());
            showRadar();
            if ("disabled".equals(requested.getCode()))
                Snackbar.make(this, R.string.piterfy_radar_off_hint, Snackbar.LENGTH_LONG).show();
            else if ("queued".equals(requested.getCode()))
                Snackbar.make(this, getResources().getString(R.string.piterfy_radar_requested, album.getTitle()), Snackbar.LENGTH_LONG).show();
        }, message -> {
            if (!alive()) return;
            String note = message == null || message.isEmpty() || "https".equals(message)
                    ? getResources().getString(R.string.piterfy_radar_request_failed) : message;
            radarAlbums = PiterfyRadarModel.replace(radarAlbums, PiterfyRadarModel.withStatus(album, "failed", note));
            showRadar();
        });
    }

    private void loadRecentAlbums() {
        new AlbumRepository().getAlbums("recent", 8, null, null).observe(host.getViewLifecycleOwner(), albums -> {
            if (albums == null || !alive()) return;
            recent = albums;
            buildTiles();
        });
    }

    private void error() {
        shelf.removeAllViews();
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        box.addView(text(getResources().getString(R.string.piterfy_network_error), 14, 0xFFB3B3B3, false));
        MaterialButton retry = new MaterialButton(getContext());
        retry.setText(R.string.piterfy_retry);
        retry.setAllCaps(false);
        retry.setOnClickListener(v -> load());
        box.addView(retry);
        shelf.addView(box);
    }

    // ── kafelki szybkiego dostepu ──

    private void buildTiles() {
        tiles.removeAllViews();
        List<View> items = new ArrayList<>();
        if (!discover.isEmpty()) {
            Playlist newest = discover.get(0);
            items.add(tile(newest.getName(), newest.getCoverArtId(), null, v -> openPlaylist(newest)));
        }
        Playlist mix = null;
        for (Playlist p : discover) if ("Odkrywaj".equalsIgnoreCase(p.getName())) mix = p;
        if (mix != null && (discover.isEmpty() || mix != discover.get(0))) {
            Playlist all = mix;
            items.add(tile(all.getName(), all.getCoverArtId(), null, v -> openPlaylist(all)));
        }
        items.add(tile(getResources().getString(R.string.piterfy_favorites), null, 0xFF5B2EEA, v -> {
            Bundle b = new Bundle();
            b.putString(Constants.MEDIA_STARRED, Constants.MEDIA_STARRED);
            Navigation.findNavController(host.requireView()).navigate(R.id.action_homeFragment_to_songListPageFragment, b);
        }));
        for (AlbumID3 a : recent) {
            if (items.size() >= 8) break;
            items.add(tile(a.getName(), a.getCoverArtId(), null, v -> {
                Bundle b = new Bundle();
                b.putParcelable(Constants.ALBUM_OBJECT, a.strippedForNav());
                Navigation.findNavController(host.requireView()).navigate(R.id.albumPageFragment, b);
            }));
        }
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(getContext());
            LayoutParams rowParams = new LayoutParams(-1, dp(56));
            rowParams.bottomMargin = dp(8);
            for (int j = 0; j < 2; j++) {
                View cell = i + j < items.size() ? items.get(i + j) : new View(getContext());
                if (i + j < items.size()) PiterfyMotion.enter(cell, i + j, 10);
                LayoutParams p = new LayoutParams(0, -1, 1);
                if (j == 1) p.leftMargin = dp(8);
                row.addView(cell, p);
            }
            tiles.addView(row, rowParams);
        }
    }

    /** Kafelek jak w Spotify: kwadratowa okladka po lewej, pogrubiony tytul, zaokraglone rogi. */
    private View tile(String title, String coverId, Integer plainColor, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(getContext());
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBackground(surface(TILE_COLOR, 6));
        clipRounded(tile);
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (plainColor == null) {
            art(image, coverId, 160, title, com.eddyizm.tempus.util.PiterfyCoverArt.Kind.ALBUM);
        } else {
            image.setBackgroundColor(plainColor);
            image.setImageResource(R.drawable.ic_favorite);
            image.setScaleType(ImageView.ScaleType.CENTER);
            image.setColorFilter(Color.WHITE);
        }
        tile.addView(image, new LayoutParams(dp(56), dp(56)));
        TextView label = text(title == null ? "" : title, 13, Color.WHITE, true);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setPadding(dp(12), 0, dp(8), 0);
        tile.addView(label, new LayoutParams(0, -2, 1));
        tile.setOnClickListener(click);
        PiterfyMotion.pressable(tile, 0.97f);
        tile.setContentDescription(title);
        return tile;
    }

    // ── polka z playlistami ──

    private void openPlaylist(Playlist p) {
        Bundle b = new Bundle();
        b.putParcelable(Constants.PLAYLIST_OBJECT, p);
        Navigation.findNavController(host.requireView()).navigate(R.id.playlistPageFragment, b);
    }

    private View card(Playlist p) {
        return card(p, null);
    }

    private View card(Playlist p, String subtitle) {
        return card(p, p.getName(), subtitle);
    }

    private View card(Playlist p, String title, String subtitle) {
        return card(p, title, subtitle, null);
    }

    /**
     * Karta playlisty. {@code art} != null (miks, lista przebojow, soundtrack gry): zamiast okladki z Navidrome rysujemy
     * wygenerowana okladke jak na stronie (gradient, emoji, podpis) — PiterfyGeneratedArt.
     */
    private View card(Playlist p, String title, String subtitle, PiterfyGeneratedArt.Kind art) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        LayoutParams params = new LayoutParams(dp(148), -2);
        params.rightMargin = dp(12);
        card.setLayoutParams(params);

        FrameLayout frame = new FrameLayout(getContext());
        frame.setBackground(surface(TILE_COLOR, 8));
        clipRounded(frame);
        if (art != null) {
            frame.addView(new PiterfyGeneratedArtView(getContext(), PiterfyGeneratedArt.spec(p.getName(), art)),
                    new FrameLayout.LayoutParams(-1, -1));
        } else {
            ImageView image = new ImageView(getContext());
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art(image, p.getCoverArtId(), 320, p.getName(), com.eddyizm.tempus.util.PiterfyCoverArt.Kind.PLAYLIST);
            frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        }
        card.addView(frame, new LayoutParams(dp(148), dp(148)));

        // zielony przycisk play w prawym dolnym rogu okladki
        View play = playButton(40, v -> tracks(p, v, false));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.END | Gravity.BOTTOM);
        pp.rightMargin = dp(8);
        pp.bottomMargin = dp(8);
        frame.addView(play, pp);

        TextView name = text(title, 14, Color.WHITE, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, dp(8), 0, 0);
        card.addView(name);
        TextView count = text(subtitle != null ? subtitle : getResources().getString(R.string.piterfy_discover_count, p.getSongCount()), 12, 0xFFB3B3B3, false);
        count.setMaxLines(2);
        card.addView(count);

        card.setOnClickListener(v -> openPlaylist(p));
        PiterfyMotion.pressable(card, 0.96f);
        card.setOnLongClickListener(v -> {
            tracks(p, card, true);  // dlugie przytrzymanie pobiera playliste offline
            return true;
        });
        card.setContentDescription(title);
        return card;
    }

    private void tracks(Playlist p, View button, boolean download) {
        button.setEnabled(false);
        Call<ApiResponse> call = App.getSubsonicClientInstance(false).getPlaylistClient().getPlaylist(p.getId());
        calls.add(call);
        call.enqueue(new Callback<ApiResponse>() {
            public void onResponse(@NonNull Call<ApiResponse> c, @NonNull Response<ApiResponse> r) {
                if (!alive() || c.isCanceled()) return;
                button.setEnabled(true);
                var sr = r.body() == null ? null : r.body().getSubsonicResponse();
                if (!r.isSuccessful() || sr == null || sr.getPlaylist() == null || sr.getPlaylist().getEntries() == null) {
                    fail();
                    return;
                }
                List<Child> songs = sr.getPlaylist().getEntries();
                if (download) DownloadUtil.downloadMissing(getContext(), songs, p.getId(), p.getName(), queued -> {
                    if (alive()) Snackbar.make(PiterfyHomePanel.this, queued < 0
                            ? getResources().getString(R.string.piterfy_network_error)
                            : getResources().getString(R.string.piterfy_queued, queued), Snackbar.LENGTH_LONG).show();
                });
                else if (!songs.isEmpty()) play.accept(songs);
            }

            public void onFailure(@NonNull Call<ApiResponse> c, @NonNull Throwable t) {
                if (alive() && !c.isCanceled()) {
                    button.setEnabled(true);
                    fail();
                }
            }

            private void fail() {
                Snackbar.make(PiterfyHomePanel.this, R.string.piterfy_network_error, Snackbar.LENGTH_LONG).show();
            }
        });
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        destroyed = true;
        removeCallbacks(radarPoll);
        for (var c : calls) c.cancel();
        calls.clear();
    }
}
