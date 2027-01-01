package com.eddyizm.tempus.ui.fragment;

import android.content.ComponentName;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaBrowser;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.viewpager2.widget.ViewPager2;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.FragmentPlayerBottomSheetBinding;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.service.MediaManager;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.subsonic.models.PlayQueue;
import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.ui.fragment.pager.PlayerControllerVerticalPager;
import com.bumptech.glide.Glide;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.RadioCoverArtDownloader;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.viewmodel.PlayerBottomSheetViewModel;
import com.google.android.material.elevation.SurfaceColors;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.Objects;
import java.util.stream.IntStream;

@OptIn(markerClass = UnstableApi.class)
public class PlayerBottomSheetFragment extends Fragment {
    private boolean remoteVisible = false;
    private String remoteCover = null;
    private String remoteMediaSignature = null;
    private FragmentPlayerBottomSheetBinding bind;

    private PlayerBottomSheetViewModel playerBottomSheetViewModel;
    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;

    private Handler progressBarHandler;
    private Runnable progressBarRunnable;

    // Piterfy: układ dwupanelowy (tablet, składane urządzenie, duże okno): po lewej okładka i sterowanie, po prawej zakładki Kolejka / Tekst
    private com.eddyizm.tempus.util.PiterfyWindowPlan.Layout windowLayout;
    private android.widget.LinearLayout sidePanel;
    private com.google.android.material.tabs.TabLayout sideTabs;
    private com.eddyizm.tempus.util.PiterfyWindowPlan.Tab sideTab;
    private boolean sideTabsReady;           // zakładki zbudowane; zmiany zaznaczenia od tej chwili pochodzą od użytkownika

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        bind = FragmentPlayerBottomSheetBinding.inflate(inflater, container, false);
        View view = bind.getRoot();

        playerBottomSheetViewModel = new ViewModelProvider(requireActivity()).get(PlayerBottomSheetViewModel.class);

        windowLayout = com.eddyizm.tempus.ui.components.PiterfyWindow.layout(requireContext());
        customizeBottomSheetAction();
        initViewPager();
        initSidePanel(inflater);
        // Piterfy: kolor z okladki jak w Spotify - karta mini-odtwarzacza i gradient pelnego odtwarzacza
        com.eddyizm.tempus.util.PiterfyAmbient.observe(getViewLifecycleOwner(), color -> {
            ambient = color;
            updateCanvas();
        });
        setHeaderBookmarksButton();
        com.eddyizm.tempus.lan.LanRemoteSession.state().observe(getViewLifecycleOwner(), this::renderRemote);
        // Piterfy: stały napis „Odtwarzane na: …” na dole mini odtwarzacza
        outputMonitor = new com.eddyizm.tempus.util.PiterfyOutputMonitor(requireContext(), ignored -> renderOutput());
        com.eddyizm.tempus.connect.ConnectSession.INSTANCE.getChanges().observe(getViewLifecycleOwner(), ignored -> {
            renderOutput();
            offerMoveUndo();
        });
        renderOutput();

        canvasTv = requireContext().getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        // Piterfy: okładka z mini odtwarzacza „leci” na miejsce dużej okładki w miarę rozwijania panelu (MainActivity wola onSheetSlide)
        coverMorph = new com.eddyizm.tempus.ui.components.PiterfyCoverMorph(
                bind.getRoot(), bind.playerHeaderLayout.playerHeaderMediaCoverImage,
                () -> bind.getRoot().findViewById(canvasFilm != null && canvasFilm.getVisible()
                        ? R.id.now_playing_film_cover : R.id.now_playing_artwork_pager), canvasTv);
        initCanvasFilm();
        if (getActivity() instanceof MainActivity) {
            MainActivity activity = (MainActivity) getActivity();
            canvasSheetOpen = canvasSheetExpanded = activity.isBottomSheetExpanded();
            if (activity.isBottomSheetExpanded()) {
                bind.playerHeaderLayout.getRoot().setAlpha(0f);
                bind.playerHeaderLayout.getRoot().setVisibility(View.GONE);
            }
        }

        return view;
    }

    @Override
    public void onStart() {
        super.onStart();

        canvasStarted = true;
        initializeMediaBrowser();
        bindMediaController();
        requireContext().getSharedPreferences(com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.FILE, 0).registerOnSharedPreferenceChangeListener(canvasPrefsListener);
        requireContext().getSharedPreferences("lyrics-offset", 0).registerOnSharedPreferenceChangeListener(lyricsOffsetListener);
        updateCanvas();
        if (outputMonitor != null) outputMonitor.start();
    }

    @Override
    public void onStop() {
        requireContext().getSharedPreferences(com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.FILE, 0).unregisterOnSharedPreferenceChangeListener(canvasPrefsListener);
        requireContext().getSharedPreferences("lyrics-offset", 0).unregisterOnSharedPreferenceChangeListener(lyricsOffsetListener);
        canvasStarted = false;
        if (canvasFilm != null) canvasFilm.setState(false, false);
        if (bind != null) bind.playerCanvasView.setRunning(false);
        if (outputMonitor != null) outputMonitor.stop();
        releaseMediaBrowser();
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        // #777: cancel the self-reposting progress updater. Otherwise its pending
        // Handler message keeps this destroyed fragment alive — and, via the
        // MediaBrowser the runnable captures, the whole MainActivity and its
        // cover-art bitmaps — leaking ~3MB per Activity recreation until OOM.
        if (progressBarHandler != null) {
            progressBarHandler.removeCallbacks(progressBarRunnable);
        }
        if (coverMorph != null) { coverMorph.end(); coverMorph = null; }
        if (canvasFilm != null) { canvasFilm.release(); canvasFilm = null; }
        playerBottomSheetViewModel.setCanvasFilm(false);
        playerBottomSheetViewModel.setCanvasCaption("");
        sidePanel = null;
        sideTabs = null;
        sideTabsReady = false;
        sideQueue = null;
        sideText = null;
        sideTab = null;
        remoteVisible = false;
        remoteCover = null;
        remoteMediaSignature = null;
        bind = null;
    }

    private int ambient = com.eddyizm.tempus.util.PiterfyAmbient.DEFAULT;

    // ── Piterfy: Canvas — animowane tlo pelnego odtwarzacza ──
    private boolean canvasActive;      // warstwa Canvas jest widoczna (zamiast gradientu)
    private boolean canvasTv;          // telewizor ma wlasne tlo
    private boolean canvasSheetOpen;   // panel rozwiniety lub w trakcie przeciagania
    private boolean canvasSheetExpanded;   // panel w pełni rozwinięty: dopiero wtedy film się rusza
    private boolean canvasPlaying;
    private com.eddyizm.tempus.ui.components.PiterfyCanvasFilm canvasFilm;   // filmowy Canvas (ustawienie „Filmy”)
    private boolean glassBackdrop;     // Liquid Glass: rozmyta okładka jako tło (gdy nie ma Canvasa)
    private boolean canvasStarted;     // ekran widoczny (między onStart a onStop)
    private long canvasDurationMs;
    private String canvasSongId;       // null dla radia i podcastow
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener canvasPrefsListener =
            (prefs, key) -> { if (com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.CANVAS_KEY.equals(key)
                    || com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.CANVAS_FILM_KEY.equals(key)
                    || com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.CANVAS_LYRICS_KEY.equals(key)) updateCanvas(); };
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener lyricsOffsetListener = (prefs, key) -> feedCanvasLyrics();

    private void initCanvasFilm() {
        if (canvasTv) return;
        canvasFilm = new com.eddyizm.tempus.ui.components.PiterfyCanvasFilm(bind.playerCanvasVideo, visible -> {
            playerBottomSheetViewModel.setCanvasFilm(visible);
            updateCanvasRunning();   // animacja pod filmem stoi
            return kotlin.Unit.INSTANCE;
        }, line -> {
            playerBottomSheetViewModel.setCanvasCaption(line);
            return kotlin.Unit.INSTANCE;
        });
        playerBottomSheetViewModel.getLyricsStatus().observe(getViewLifecycleOwner(), status -> feedCanvasLyrics());
    }

    /** Film dobiera ujęcia do tekstu, który odtwarzacz i tak pobiera; pusty status i „szukam” znaczą, że wyniku jeszcze nie ma. */
    private void feedCanvasLyrics() {
        if (canvasFilm == null || canvasSongId == null || !canvasSongId.equals(playerBottomSheetViewModel.getLyricsSongId())) return;
        String status = playerBottomSheetViewModel.getLyricsStatus().getValue();
        if (TextUtils.isEmpty(status) || status.equals(com.eddyizm.tempus.util.PiterfyStrings.get(R.string.lyr_searching))) return;
        String key = Preferences.getServer() + "|" + Preferences.getUser() + "|" + canvasSongId;   // jak w PlayerLyricsFragment
        canvasFilm.setLyrics(canvasSongId, playerBottomSheetViewModel.getLiveLyricsList().getValue(), playerBottomSheetViewModel.getLiveLyrics().getValue(),
                requireContext().getSharedPreferences("lyrics-offset", 0).getInt(key, 0));
    }

    /** „Zmień ujęcie” z menu odtwarzacza; zwraca nazwę nowego ujęcia albo null. */
    @Nullable
    public String nextCanvasClip() { return canvasFilm == null ? null : canvasFilm.nextClip(); }

    /** Wywoływane z MainActivity przy zmianie stanu panelu: animacja idzie tylko przy rozwiniętym odtwarzaczu. */
    private com.eddyizm.tempus.ui.components.PiterfyCoverMorph coverMorph;

    /** Piterfy: przesunięcie panelu (0 = zwinięty, 1 = rozwinięty) -> lot okładki z mini odtwarzacza na jej duże miejsce. */
    public void onSheetSlide(float slideOffset) {
        hideBodyUnderMini(slideOffset <= 0f);
        if (coverMorph != null) coverMorph.onSlide(slideOffset);
    }

    private static final android.graphics.Rect NOTHING = new android.graphics.Rect(0, 0, 0, 0);

    /**
     * Zwinięty panel pokazuje tylko mini odtwarzacz. Pełny odtwarzacz zaczyna się w tym samym miejscu, więc przez szkło mini odtwarzacza
     * i przy jego zaokrąglonych rogach przebijały napisy (jakość, BPM) i film. Przycięcie nie rusza widoczności ani alfy, bo nimi rządzą
     * Canvas i lot okładki.
     */
    private void hideBodyUnderMini(boolean collapsed) {
        if (bind == null) return;
        for (View layer : new View[]{bind.playerCanvasView, bind.playerCanvasVideo, bind.playerGlassBackdrop, bind.playerCanvasScrim,
                bind.getRoot().findViewById(R.id.player_body_layout), sidePanel}) {
            if (layer != null && (layer.getClipBounds() != null) != collapsed) layer.setClipBounds(collapsed ? NOTHING : null);
        }
    }

    public void onSheetStateChanged(int state) {
        canvasSheetOpen = state != com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
                && state != com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN;
        canvasSheetExpanded = state == com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED;
        updateCanvasRunning();
        com.eddyizm.tempus.ui.components.PiterfyGlassPlayer.onSheetState(state);  // Liquid Glass: wejście karty, oddychanie okładki
    }

    private void updateCanvasRunning() {
        if (bind == null) return;
        if (canvasActive) syncCanvasPosition();
        bind.playerCanvasView.setRunning(canvasActive && canvasSheetOpen && canvasPlaying && (canvasFilm == null || !canvasFilm.getVisible()));
        if (canvasFilm != null) canvasFilm.setState(canvasActive && canvasStarted   // pierwszy klip dopiero po rozwinięciu: samo pojawienie się mini odtwarzacza niczego nie pobiera
                && (canvasSheetExpanded || canvasSheetOpen && canvasFilm.getVisible()), canvasSheetExpanded && canvasPlaying);
    }

    /** Ujecia Canvasa maja zgadzac sie z miejscem w utworze: przy starcie i zmianie utworu ustawiamy pozycje, potem (setProgress) korygujemy tylko po przewinieciu. */
    private void syncCanvasPosition() {
        if (bind == null || mediaBrowserListenableFuture == null || !mediaBrowserListenableFuture.isDone()) return;
        try {
            long position = mediaBrowserListenableFuture.get().getCurrentPosition();
            bind.playerCanvasView.setTimeOffset(position / 1000.0);
            if (canvasFilm != null) canvasFilm.tick(position);
        } catch (Exception ignored) {
            // bez pozycji ujecia licza sie od poczatku
        }
    }

    /** Wlacza lub wylacza warstwe Canvas (ustawienie, TV, radio/podcast i odtwarzanie na innym urzadzeniu ja chowaja). */
    private void updateCanvas() {
        if (bind == null) return;
        canvasActive = !canvasTv && canvasSongId != null && !com.eddyizm.tempus.lan.LanRemoteSession.isActive()
                && com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.isCanvasEnabled(requireContext());
        int visibility = canvasActive ? View.VISIBLE : View.GONE;
        boolean wasGlassBackdrop = glassBackdrop;
        glassBackdrop = !canvasActive && !canvasTv && com.eddyizm.tempus.ui.components.PiterfyGlass.plan(requireContext()).getEnabled();
        bind.playerCanvasView.setVisibility(visibility);
        bind.playerGlassBackdrop.setVisibility(glassBackdrop ? View.VISIBLE : View.GONE);
        bind.playerCanvasScrim.setVisibility(canvasActive || glassBackdrop ? View.VISIBLE : View.GONE);
        if (glassBackdrop && !wasGlassBackdrop) com.eddyizm.tempus.ui.components.PiterfyGlassPlayer.styleBackdrop(bind.playerGlassBackdrop);
        if (canvasActive) {
            bind.playerCanvasView.setScene(canvasSongId,
                    com.eddyizm.tempus.util.PiterfyCanvasScene.INSTANCE.hexOf(ambient, com.eddyizm.tempus.util.PiterfyAmbient.DEFAULT));
        }
        if (canvasFilm != null) {
            canvasFilm.setCaptions(com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.isCanvasLyrics(requireContext()));
            canvasFilm.setSong(canvasActive ? canvasSongId : null, canvasDurationMs);
            canvasFilm.setEnabled(canvasActive && com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences.isCanvasFilm(requireContext()));
            feedCanvasLyrics();
        }
        updateCanvasRunning();
        paintAmbient();
    }

    private void customizeBottomSheetBackground() {
        paintAmbient();
    }

    /** Piterfy: zaokraglona karta mini-odtwarzacza i gradient tla pelnego odtwarzacza w kolorze okladki. */
    private void paintAmbient() {
        if (bind == null) return;
        float density = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
        // kolory z PiterfyPlayerPalette: kontrast bialego tekstu >= 4,5, a przy "prawdziwej czerni OLED" ciemniej i czarny dol
        boolean oled = Preferences.isDarkThemeBlack();
        int cardColor = com.eddyizm.tempus.util.PiterfyPlayerPalette.background(ambient, oled);
        int surfaceColor = com.eddyizm.tempus.util.PiterfyPlayerPalette.surface(oled);
        card.setColor(cardColor);
        card.setCornerRadius(8 * density);
        android.graphics.drawable.ColorDrawable base = new android.graphics.drawable.ColorDrawable(surfaceColor);
        bind.playerHeaderLayout.getRoot().setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                base,
                new android.graphics.drawable.InsetDrawable(card, Math.round(8 * density), Math.round(4 * density), Math.round(8 * density), Math.round(4 * density))}));

        View body = bind.getRoot().findViewById(R.id.player_body_layout);  // id z <include> nadpisuje id korzenia
        if (body != null && (canvasActive || glassBackdrop)) {
            body.setBackgroundColor(android.graphics.Color.TRANSPARENT);  // tlo rysuje PiterfyCanvasView albo rozmyta okladka (Liquid Glass) pod spodem
        } else if (body != null) {
            body.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{cardColor, surfaceColor, surfaceColor}));
        }
        if (sidePanel != null) {   // panel boczny ma to samo tło co lewy panel, więc obie połowy tworzą jedną powierzchnię
            if (canvasActive || glassBackdrop) {
                sidePanel.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            } else {
                sidePanel.setBackground(new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{cardColor, surfaceColor, surfaceColor}));
            }
        }
    }

    private void customizeBottomSheetAction() {
        bind.playerHeaderLayout.playerHeaderRemoteButton.setOnClickListener(v -> com.eddyizm.tempus.connect.ConnectDevicePicker.show(requireActivity()));
        bind.playerHeaderLayout.playerHeaderOutputLabel.setOnClickListener(v -> com.eddyizm.tempus.connect.ConnectDevicePicker.show(requireActivity()));
        bind.playerHeaderLayout.getRoot().setOnClickListener(view -> ((MainActivity) requireActivity()).expandBottomSheet());
    }

    private void initViewPager() {
        ViewPager2 pager = bind.playerBodyLayout.playerBodyBottomSheetViewPager;
        boolean split = isSplit();
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        // w układzie dwupanelowym kolejka jest w panelu bocznym, a pionowy pager ma tylko stronę sterowania (bez przesuwania palcem)
        pager.setAdapter(new PlayerControllerVerticalPager(this, !split));
        if (split) {
            pager.setUserInputEnabled(false);
            ViewGroup.LayoutParams params = pager.getLayoutParams();
            params.width = leftPaneWidthPx();
            if (params instanceof android.widget.FrameLayout.LayoutParams) {
                ((android.widget.FrameLayout.LayoutParams) params).gravity = android.view.Gravity.START;
            }
            pager.setLayoutParams(params);
        }
    }

    // ── Piterfy: układ dwupanelowy ──

    private static final String TAG_SIDE_QUEUE = "pf_side_queue";
    private static final String TAG_SIDE_TEXT = "pf_side_text";
    private Fragment sideQueue;
    private Fragment sideText;

    public boolean isSplit() {
        return windowLayout != null && windowLayout.getSplit();
    }

    /** Zaznaczona zakładka panelu bocznego (null poza układem dwupanelowym). */
    @Nullable
    public com.eddyizm.tempus.util.PiterfyWindowPlan.Tab getSideTab() {
        return isSplit() ? sideTab : null;
    }

    private int leftPaneWidthPx() {
        int windowPx = Math.round(getResources().getConfiguration().screenWidthDp * getResources().getDisplayMetrics().density);
        return com.eddyizm.tempus.util.PiterfyWindowPlan.leftWidthPx(windowPx, windowLayout);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Buduje prawy panel: zakładki (chipsy jak na stronie głównej) i kontener na kolejkę albo tekst. Zawartość wybiera się po utworzeniu widoku. */
    private void initSidePanel(LayoutInflater inflater) {
        if (!isSplit()) {
            removeStaleSideFragments();
            return;
        }
        android.content.Context context = requireContext();
        sidePanel = new android.widget.LinearLayout(context);
        sidePanel.setId(R.id.player_side_panel);
        sidePanel.setOrientation(android.widget.LinearLayout.VERTICAL);
        sidePanel.setContentDescription(getString(R.string.piterfy_side_panel_cd));
        sidePanel.setPadding(dp(8), dp(8), dp(8), 0);

        sideTabs = (com.google.android.material.tabs.TabLayout) inflater.inflate(R.layout.piterfy_chips_tabs, sidePanel, false);
        sideTabs.setId(R.id.player_side_tabs);
        sideTabs.setPadding(dp(8), 0, dp(8), dp(8));
        for (com.eddyizm.tempus.util.PiterfyWindowPlan.Tab tab : com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.values()) {
            com.google.android.material.tabs.TabLayout.Tab view = sideTabs.newTab();
            view.setCustomView(R.layout.piterfy_chip_tab);   // tekst chipsa na środku, jak w zakładkach strony głównej
            view.setText(sideTabLabel(tab, false));
            sideTabs.addTab(view, false);
        }
        sideTabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                if (sideTabsReady) com.eddyizm.tempus.util.PiterfyHaptics.tick(sideTabs);
                showSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.values()[tab.getPosition()]);
            }

            @Override
            public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) {
            }
        });
        sidePanel.addView(sideTabs, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        androidx.fragment.app.FragmentContainerView content = new androidx.fragment.app.FragmentContainerView(context);
        content.setId(R.id.player_side_container);
        sidePanel.addView(content, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.END);
        params.setMarginStart(leftPaneWidthPx());
        // pod nagłówkiem mini odtwarzacza, który zasłania panel, dopóki ten jest zwinięty
        int headerIndex = bind.getRoot().indexOfChild(bind.playerHeaderLayout.getRoot());
        bind.getRoot().addView(sidePanel, headerIndex < 0 ? bind.getRoot().getChildCount() : headerIndex, params);
        paintAmbient();

        // zawartość dopiero po utworzeniu widoku: dzieci odtworzone po obrocie ekranu muszą już być podpięte do kontenera
        bind.getRoot().post(() -> {
            if (bind == null || sideTabs == null) return;
            com.eddyizm.tempus.util.PiterfyWindowPlan.Tab initial = com.eddyizm.tempus.util.PiterfyWindowPlan.initialTab(
                    com.eddyizm.tempus.util.PiterfyWindowPlan.decode(playerBottomSheetViewModel.getSideTab()), false, false);
            sideTabsReady = false;
            sideQueue = getChildFragmentManager().findFragmentByTag(TAG_SIDE_QUEUE);
            sideText = getChildFragmentManager().findFragmentByTag(TAG_SIDE_TEXT);
            sideTab = null;   // wymusza zbudowanie zawartości także dla zapamiętanej zakładki
            com.google.android.material.tabs.TabLayout.Tab target = sideTabs.getTabAt(initial.ordinal());
            if (target != null) target.select();
            showSideTab(initial);
            sideTabsReady = true;
        });
    }

    /**
     * Po złożeniu składanego urządzenia (albo zmianie rozmiaru okna poniżej progu) aktywność jest odtwarzana w układzie
     * jednopanelowym, a menedżer fragmentów odtwarza jeszcze fragmenty panelu bocznego, dla których nie ma już kontenera: usuwamy je.
     */
    private void removeStaleSideFragments() {
        androidx.fragment.app.FragmentManager manager = getChildFragmentManager();
        Fragment queue = manager.findFragmentByTag(TAG_SIDE_QUEUE);
        Fragment text = manager.findFragmentByTag(TAG_SIDE_TEXT);
        if (queue == null && text == null) return;
        androidx.fragment.app.FragmentTransaction transaction = manager.beginTransaction().setReorderingAllowed(true);
        if (queue != null) transaction.remove(queue);
        if (text != null) transaction.remove(text);
        transaction.commitAllowingStateLoss();
    }

    private String sideTabLabel(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab tab, boolean podcast) {
        if (tab == com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.QUEUE) return getString(R.string.piterfy_side_tab_queue);
        return getString(podcast ? R.string.piterfy_side_tab_transcript : R.string.piterfy_side_tab_text);
    }

    /** Dla podcastów druga zakładka nazywa się „Transkrypcja”, dla muzyki „Tekst” (to ten sam ekran). */
    private void updateSideTabLabels(boolean podcast) {
        if (sideTabs == null || !isAdded()) return;
        com.google.android.material.tabs.TabLayout.Tab tab = sideTabs.getTabAt(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.TEXT.ordinal());
        if (tab != null) tab.setText(sideTabLabel(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.TEXT, podcast));
    }

    /** Przełącza zakładkę panelu bocznego (z przycisków „kolejka” i „tekst” w sterowaniu, z rozdziałów podcastu). */
    public void selectSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab tab) {
        if (sideTabs == null) return;
        com.google.android.material.tabs.TabLayout.Tab target = sideTabs.getTabAt(tab.ordinal());
        if (target != null) target.select();
    }

    /**
     * Pokazuje zawartość zakładki. Obie zakładki zostają w pamięci (ukryta ma ograniczony cykl życia do STARTED), więc przełączanie
     * nie gubi pozycji przewijania kolejki ani transkrypcji; po obrocie ekranu odtwarza je menedżer fragmentów (znajdowane po tagu).
     */
    private void showSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab tab) {
        if (bind == null || !isAdded() || getView() == null) return;
        com.eddyizm.tempus.util.PiterfyWindowPlan.Tab previous = sideTab;
        if (!com.eddyizm.tempus.util.PiterfyWindowPlan.needsSwitch(previous, tab)) return;
        sideTab = tab;
        playerBottomSheetViewModel.setSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.encode(tab));
        androidx.fragment.app.FragmentManager manager = getChildFragmentManager();
        androidx.fragment.app.FragmentTransaction transaction = manager.beginTransaction().setReorderingAllowed(true);
        boolean queue = tab == com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.QUEUE;
        Fragment shown = queue ? sideQueue : sideText;
        Fragment hidden = queue ? sideText : sideQueue;
        if (shown == null) {
            shown = queue ? new PlayerQueueFragment() : new PlayerLyricsFragment();
            if (queue) sideQueue = shown; else sideText = shown;
            transaction.add(R.id.player_side_container, shown, queue ? TAG_SIDE_QUEUE : TAG_SIDE_TEXT);
        } else {
            transaction.show(shown);
        }
        transaction.setMaxLifecycle(shown, androidx.lifecycle.Lifecycle.State.RESUMED);
        if (hidden != null) {
            transaction.hide(hidden);
            transaction.setMaxLifecycle(hidden, androidx.lifecycle.Lifecycle.State.STARTED);
        }
        transaction.commitAllowingStateLoss();
        setSideTextActive(!queue);
        if (previous != null && com.eddyizm.tempus.util.PiterfyMotion.enabled()) {
            final Fragment fading = shown;
            bind.getRoot().post(() -> {
                View content = fading.getView();
                if (content == null) return;
                content.setAlpha(0f);
                content.animate().alpha(1f).setDuration(com.eddyizm.tempus.util.PiterfyMotion.FAST).start();
            });
        }
    }

    /** Przycisk „tekst” w sterowaniu świeci, gdy zakładka tekstu jest otwarta (jak strona tekstu w układzie jednopanelowym). */
    private void setSideTextActive(boolean active) {
        PlayerControllerFragment controller = registeredController();
        if (controller != null) controller.setSideTextActive(active);
    }

    @Nullable
    private PlayerControllerFragment registeredController() {
        if (bind == null) return null;
        androidx.recyclerview.widget.RecyclerView.Adapter<?> adapter = bind.playerBodyLayout.playerBodyBottomSheetViewPager.getAdapter();
        if (adapter instanceof PlayerControllerVerticalPager) {
            Fragment fragment = ((PlayerControllerVerticalPager) adapter).getRegisteredFragment(0);
            if (fragment instanceof PlayerControllerFragment) return (PlayerControllerFragment) fragment;
        }
        return null;
    }

    public boolean isSideTextActive() {
        return isSplit() && sideTab == com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.TEXT;
    }

    /** Ekran tekstu (piosenki albo transkrypcja podcastu): w panelu bocznym albo, w układzie jednopanelowym, na stronie okładki. */
    @Nullable
    public PlayerLyricsFragment findLyricsFragment() {
        if (sideText instanceof PlayerLyricsFragment) return (PlayerLyricsFragment) sideText;
        PlayerControllerFragment controller = registeredController();
        if (controller == null || !controller.isAdded()) return null;
        for (Fragment child : controller.getChildFragmentManager().getFragments()) {
            if (child instanceof PlayerLyricsFragment) return (PlayerLyricsFragment) child;
        }
        return null;
    }

    private void initializeMediaBrowser() {
        mediaBrowserListenableFuture = new MediaBrowser.Builder(requireContext(), new SessionToken(requireContext(), new ComponentName(requireContext(), MediaService.class))).buildAsync();
    }

    private void releaseMediaBrowser() {
        MediaController.releaseFuture(mediaBrowserListenableFuture);
    }

    private void bindMediaController() {
        mediaBrowserListenableFuture.addListener(() -> {
            try {
                MediaBrowser mediaBrowser = mediaBrowserListenableFuture.get();

                mediaBrowser.setShuffleModeEnabled(Preferences.isShuffleModeEnabled());
                mediaBrowser.setRepeatMode(Preferences.getRepeatMode());

                setMediaControllerListener(mediaBrowser);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, MoreExecutors.directExecutor());
    }

    private void setMediaControllerListener(MediaBrowser mediaBrowser) {
        defineProgressBarHandler(mediaBrowser);
        setMediaControllerUI(mediaBrowser);
        setMetadata(mediaBrowser.getMediaMetadata());
        setContentDuration(mediaBrowser.getContentDuration());
        setPlayingState(mediaBrowser.isPlaying());
        setHeaderMediaController();
        setHeaderNextButtonState(mediaBrowser.hasNextMediaItem());

        mediaBrowser.addListener(new Player.Listener() {
            @Override
            public void onMediaMetadataChanged(@NonNull MediaMetadata mediaMetadata) {
                setMediaControllerUI(mediaBrowser);
                setMetadata(mediaMetadata);
                setContentDuration(mediaBrowser.getContentDuration());
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                setPlayingState(isPlaying);
            }

            @Override
            public void onSkipSilenceEnabledChanged(boolean skipSilenceEnabled) {
                Player.Listener.super.onSkipSilenceEnabledChanged(skipSilenceEnabled);
            }

            @Override
            public void onEvents(Player player, Player.Events events) {
                setHeaderNextButtonState(mediaBrowser.hasNextMediaItem());
            }

            @Override
            public void onShuffleModeEnabledChanged(boolean shuffleModeEnabled) {
                Preferences.setShuffleModeEnabled(shuffleModeEnabled);
            }

            @Override
            public void onRepeatModeChanged(int repeatMode) {
                Preferences.setRepeatMode(repeatMode);
            }
        });
    }

    private void setMetadata(MediaMetadata mediaMetadata) {
        String mode = mediaMetadata.extras != null ? mediaMetadata.extras.getString("piterfySource", "") : "";
        if (mode.isEmpty()) mode = com.eddyizm.tempus.service.PiterfyDJSession.sourceLabel(mediaMetadata.extras != null ? mediaMetadata.extras.getString("id") : null);
        String label = com.eddyizm.tempus.service.PiterfyDJSession.displayLabel(requireContext(), mode);
        bind.playerHeaderLayout.playerHeaderModeLabel.setText(label.toUpperCase(java.util.Locale.getDefault()));
        bind.playerHeaderLayout.playerHeaderModeLabel.setContentDescription(getString(R.string.player_mode_cd, label));
        bind.playerHeaderLayout.playerHeaderModeLabel.setVisibility(mode.isEmpty() ? View.GONE : View.VISIBLE);
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive() || bind == null) return;
        if (mediaMetadata.extras != null) {
            // Library podcasts still use getSong/getAlbum, rather than Subsonic podcast endpoints.
            String lookupType = com.eddyizm.tempus.util.PiterfyMedia.isPodcast(mediaMetadata.extras.getString("genre"))
                && mediaMetadata.extras.getString("albumId") != null ? Constants.MEDIA_TYPE_MUSIC : mediaMetadata.extras.getString("type");
            playerBottomSheetViewModel.setLiveMedia(getViewLifecycleOwner(), lookupType, mediaMetadata.extras.getString("id"));
            playerBottomSheetViewModel.setLiveAlbum(getViewLifecycleOwner(), lookupType, mediaMetadata.extras.getString("albumId"));
            playerBottomSheetViewModel.setLiveArtist(getViewLifecycleOwner(), lookupType, mediaMetadata.extras.getString("artistId"));
            playerBottomSheetViewModel.setLiveDescription(mediaMetadata.extras.getString("description", null));

            String type = mediaMetadata.extras.getString("type");
            String ambientCover = Objects.equals(type, Constants.MEDIA_TYPE_RADIO) ? null : mediaMetadata.extras.getString("coverArtId");
            // Piterfy: bez okładki tło odtwarzacza bierze barwę zastępczej okładki (ten sam odcień co kafel)
            boolean ambientPodcast = Objects.equals(type, Constants.MEDIA_TYPE_PODCAST)
                    || com.eddyizm.tempus.util.PiterfyMedia.isPodcast(mediaMetadata.extras.getString("genre"));
            updateSideTabLabels(ambientPodcast);   // układ dwupanelowy: zakładka „Tekst” albo „Transkrypcja”
            Integer ambientFallback = (ambientCover == null && !Objects.equals(type, Constants.MEDIA_TYPE_RADIO))
                    ? com.eddyizm.tempus.util.PiterfyCoverArt.ambientColor(
                            ambientPodcast ? com.eddyizm.tempus.util.PiterfyCoverArt.Kind.PODCAST : com.eddyizm.tempus.util.PiterfyCoverArt.Kind.SONG,
                            null, mediaMetadata.extras.getString("title"), mediaMetadata.extras.getString("artist"),
                            com.eddyizm.tempus.util.PiterfyCoverArt.Mode.DARK)
                    : null;
            com.eddyizm.tempus.util.PiterfyAmbient.update(requireContext(), ambientCover, ambientFallback);
            boolean noCanvas = Objects.equals(type, Constants.MEDIA_TYPE_RADIO) || Objects.equals(type, Constants.MEDIA_TYPE_PODCAST)
                    || com.eddyizm.tempus.util.PiterfyMedia.isPodcast(mediaMetadata.extras.getString("genre"));
            canvasSongId = noCanvas ? null : mediaMetadata.extras.getString("id");
            canvasDurationMs = mediaMetadata.extras.getInt("duration") * 1000L;
            updateCanvas();

            if (Objects.equals(type, Constants.MEDIA_TYPE_RADIO)) {
                // For radio: keep header consistent with full player
                String stationName = mediaMetadata.extras.getString(
                        "stationName",
                        mediaMetadata.artist != null ? String.valueOf(mediaMetadata.artist) : ""
                );

                String artist = mediaMetadata.extras.getString("radioArtist", "");
                String title = mediaMetadata.extras.getString("radioTitle", "");

                String mainTitle;
                if (!TextUtils.isEmpty(artist) && !TextUtils.isEmpty(title)) {
                    mainTitle = artist + " - " + title;
                } else if (!TextUtils.isEmpty(title)) {
                    mainTitle = title;
                } else if (!TextUtils.isEmpty(artist)) {
                    mainTitle = artist;
                } else {
                    mainTitle = stationName;
                }

                bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setText(mainTitle);
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setText(stationName);

                bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setVisibility(!TextUtils.isEmpty(mainTitle) ? View.VISIBLE : View.GONE);
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setVisibility(!TextUtils.isEmpty(stationName) ? View.VISIBLE : View.GONE);
            } else {
                // Default (music, podcast, etc.)
                bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setText(mediaMetadata.extras.getString("title"));
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setText(
                        (mediaMetadata.artist != null
                                ? mediaMetadata.artist
                                : "")
                );

                bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setVisibility(mediaMetadata.extras.getString("title") != null && !Objects.equals(mediaMetadata.extras.getString("title"), "") ? View.VISIBLE : View.GONE);
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setVisibility(
                        mediaMetadata.extras.getString("artist") != null && !Objects.equals(mediaMetadata.extras.getString("artist"), "")
                                ? View.VISIBLE
                                : View.GONE);
            }

            if (Constants.MEDIA_TYPE_RADIO.equals(mediaMetadata.extras.getString("type"))) {
                com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> request = Glide.with(requireContext())
                        .load(mediaMetadata.artworkUri)
                        .apply(CustomGlideRequest.createRequestOptions(requireContext(),
                                mediaMetadata.extras.getString("coverArtId"), CustomGlideRequest.ResourceType.Radio));
                request = RadioCoverArtDownloader.applyLocalFileSignature(request, mediaMetadata.artworkUri);
                request.into(bind.playerHeaderLayout.playerHeaderMediaCoverImage);
                if (glassBackdrop) com.eddyizm.tempus.ui.components.PiterfyGlassPlayer.loadBackdrop(bind.playerGlassBackdrop, mediaMetadata.artworkUri);
            } else {
                // Piterfy: podcasty i muzyka mają osobne zastępcze okładki (gdy brak okładki: gradient, wzór, monogram)
                boolean coverPodcast = Objects.equals(mediaMetadata.extras.getString("type"), Constants.MEDIA_TYPE_PODCAST)
                        || com.eddyizm.tempus.util.PiterfyMedia.isPodcast(mediaMetadata.extras.getString("genre"));
                CustomGlideRequest.Builder
                        .from(requireContext(), mediaMetadata.extras.getString("coverArtId"),
                                coverPodcast ? CustomGlideRequest.ResourceType.Podcast : CustomGlideRequest.ResourceType.Song)
                        .label(mediaMetadata.extras.getString("title"), mediaMetadata.extras.getString("artist"))
                        .build()
                        .into(bind.playerHeaderLayout.playerHeaderMediaCoverImage);
                if (glassBackdrop) {
                    String glassCover = mediaMetadata.extras.getString("coverArtId");
                    if (glassCover != null) com.eddyizm.tempus.ui.components.PiterfyGlassPlayer.loadBackdrop(bind.playerGlassBackdrop, CustomGlideRequest.createUrl(glassCover, 360));
                }
            }
        }
    }


    private void setMediaControllerUI(MediaBrowser mediaBrowser) {
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive() || bind == null) return;
        if (mediaBrowser.getMediaMetadata().extras != null) {
            switch (mediaBrowser.getMediaMetadata().extras.getString("type", Constants.MEDIA_TYPE_MUSIC)) {
                case Constants.MEDIA_TYPE_PODCAST:
                    bind.playerHeaderLayout.playerHeaderFastForwardMediaButton.setVisibility(View.VISIBLE);
                    bind.playerHeaderLayout.playerHeaderRewindMediaButton.setVisibility(View.VISIBLE);
                    bind.playerHeaderLayout.playerHeaderNextMediaButton.setVisibility(View.GONE);
                    break;
                case Constants.MEDIA_TYPE_MUSIC:
                default:
                    bind.playerHeaderLayout.playerHeaderFastForwardMediaButton.setVisibility(View.GONE);
                    bind.playerHeaderLayout.playerHeaderRewindMediaButton.setVisibility(View.GONE);
                    bind.playerHeaderLayout.playerHeaderNextMediaButton.setVisibility(View.VISIBLE);
                    break;
            }
        }
    }

    private void setContentDuration(long duration) {
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive() || bind == null) return;
        bind.playerHeaderLayout.playerHeaderSeekBar.setMax((int) (duration / 1000));
    }

    private void setProgress(MediaBrowser mediaBrowser) {
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) {
            if (bind != null) bind.playerHeaderLayout.playerHeaderSeekBar.setProgress((int)
                    (com.eddyizm.tempus.lan.LanRemoteSession.current().positionAt(android.os.SystemClock.elapsedRealtime()) / 1000), true);
            return;
        }
        if (bind != null) {
            bind.playerHeaderLayout.playerHeaderSeekBar.setProgress((int) (mediaBrowser.getCurrentPosition() / 1000), true);
            if (canvasActive) bind.playerCanvasView.syncPosition(mediaBrowser.getCurrentPosition() / 1000.0);
            if (canvasActive && canvasFilm != null) canvasFilm.tick(mediaBrowser.getCurrentPosition());
        }
    }

    private void setPlayingState(boolean isPlaying) {
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive() || bind == null) return;
        bind.playerHeaderLayout.playerHeaderButton.setChecked(isPlaying);
        canvasPlaying = isPlaying;
        updateCanvasRunning();
        runProgressBarHandler(isPlaying);
    }

    private void setHeaderMediaController() {
        bind.playerHeaderLayout.playerHeaderButton.setOnClickListener(view -> {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive())
                com.eddyizm.tempus.lan.LanRemoteSession.command(com.eddyizm.tempus.lan.LanRemoteSession.current().getPlayWhenReady() ? "pause" : "play");
            else bind.getRoot().findViewById(R.id.exo_play_pause).performClick();
        });
        bind.playerHeaderLayout.playerHeaderNextMediaButton.setOnClickListener(view -> {
            if (com.eddyizm.tempus.lan.LanRemoteSession.isActive()) com.eddyizm.tempus.lan.LanRemoteSession.command("next");
            else bind.getRoot().findViewById(R.id.exo_next).performClick();
        });
        bind.playerHeaderLayout.playerHeaderRewindMediaButton.setOnClickListener(view -> bind.getRoot().findViewById(R.id.exo_rew).performClick());
        bind.playerHeaderLayout.playerHeaderFastForwardMediaButton.setOnClickListener(view -> bind.getRoot().findViewById(R.id.exo_ffwd).performClick());
    }

    private void setHeaderNextButtonState(boolean isEnabled) {
        if (com.eddyizm.tempus.lan.LanRemoteSession.isActive() || bind == null) return;
        bind.playerHeaderLayout.playerHeaderNextMediaButton.setEnabled(isEnabled);
        bind.playerHeaderLayout.playerHeaderNextMediaButton.setAlpha(isEnabled ? (float) 1.0 : (float) 0.3);
    }

    public View getPlayerHeader() {
        return bind != null ? bind.playerHeaderLayout.getRoot() : null;
    }

    private com.eddyizm.tempus.util.PiterfyOutputMonitor outputMonitor;

    /** Stały napis „Odtwarzane na: …” i przycisk urządzeń z ikoną tego, na czym gra. */
    private void renderOutput() {
        if (bind == null || getContext() == null) return;
        com.eddyizm.tempus.util.PiterfyOutputLine.Line line = com.eddyizm.tempus.ui.components.PiterfyOutputUi.current(
                requireContext(), outputMonitor != null ? outputMonitor.destination() : "");
        com.eddyizm.tempus.ui.components.PiterfyOutputUi.bind(bind.playerHeaderLayout.playerHeaderOutputLabel, line);
        android.widget.ImageButton button = bind.playerHeaderLayout.playerHeaderRemoteButton;
        String description = getString(R.string.piterfy_output_change, bind.playerHeaderLayout.playerHeaderOutputLabel.getText());
        button.setSelected(line.getElsewhere());
        if (!description.contentEquals(button.getContentDescription() == null ? "" : button.getContentDescription())) {
            button.setContentDescription(description);
            androidx.appcompat.widget.TooltipCompat.setTooltipText(button, description);
        }
    }

    /** Po przeniesieniu odtwarzania na inne urządzenie: „Odtwarzane na: …” z „Cofnij”, które wraca na poprzednie. */
    private void offerMoveUndo() {
        com.eddyizm.tempus.connect.ConnectSession.Move move = com.eddyizm.tempus.connect.ConnectSession.takeFinishedMove();
        if (move == null || bind == null) return;
        String message = getString(R.string.piterfy_connect_playing_on, move.getName());
        if (move.getFrom() == null) {
            com.eddyizm.tempus.ui.components.PiterfyUndo.info(bind.getRoot(), message);
            return;
        }
        com.eddyizm.tempus.ui.components.PiterfyUndo.show(bind.getRoot(), message,
                () -> com.eddyizm.tempus.connect.ConnectSession.INSTANCE.transfer(move.getFrom()));
    }

    private void renderRemote(com.eddyizm.tempus.lan.LanRemoteState state) {
        if (bind == null) return;
        updateCanvas();
        renderOutput();
        boolean wasRemote = remoteVisible;
        remoteVisible = state.getActive();
        if (remoteVisible) {
            if (!wasRemote) ((MainActivity) requireActivity()).setBottomSheetInPeek(true);
            com.eddyizm.tempus.subsonic.models.Child song = com.eddyizm.tempus.lan.LanRemoteSession.currentSong();
            String signature = song.getId() + ":" + song.getAlbumId() + ":" + song.getArtistId();
            if (!Objects.equals(remoteMediaSignature, signature)) {
                remoteMediaSignature = signature;
                String type = song.getId().isEmpty() ? null : Constants.MEDIA_TYPE_MUSIC;
                playerBottomSheetViewModel.setLiveMedia(getViewLifecycleOwner(), type, song.getId());
                playerBottomSheetViewModel.setLiveAlbum(getViewLifecycleOwner(), TextUtils.isEmpty(song.getAlbumId()) ? null : type, song.getAlbumId());
                playerBottomSheetViewModel.setLiveArtist(getViewLifecycleOwner(), TextUtils.isEmpty(song.getArtistId()) ? null : type, song.getArtistId());
                playerBottomSheetViewModel.setLiveDescription(null);
            }
            bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setText(state.getTitle().isEmpty() ? getString(R.string.lan_no_track) : state.getTitle());
            bind.playerHeaderLayout.playerHeaderMediaTitleLabel.setVisibility(View.VISIBLE);
            if (state.getError() == 0 && state.getConnected()) {
                // gdzie gra, mówi stały napis pod spodem; tu zostaje wykonawca, jak przy odtwarzaniu na telefonie
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setText(state.getArtist());
            } else {
                bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setText(getString(R.string.lan_device_status, state.getName(),
                        getString(state.getError() != 0 ? state.getError() : state.getConnected() ? R.string.lan_remote_active : R.string.lan_connecting)));
            }
            bind.playerHeaderLayout.playerHeaderMediaArtistLabel.setVisibility(View.VISIBLE);
            bind.playerHeaderLayout.playerHeaderButton.setChecked(state.getPlayWhenReady());
            bind.playerHeaderLayout.playerHeaderButton.setEnabled(state.getConnected() && state.getCount() > 0);
            bind.playerHeaderLayout.playerHeaderNextMediaButton.setVisibility(View.VISIBLE);
            bind.playerHeaderLayout.playerHeaderNextMediaButton.setEnabled(state.getConnected() && state.getHasNext());
            bind.playerHeaderLayout.playerHeaderNextMediaButton.setAlpha(state.getConnected() ? 1f : .3f);
            bind.playerHeaderLayout.playerHeaderRewindMediaButton.setVisibility(View.GONE);
            bind.playerHeaderLayout.playerHeaderFastForwardMediaButton.setVisibility(View.GONE);
            bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.GONE);
            bind.playerHeaderLayout.playerHeaderSeekBar.setMax((int) (state.getDuration() / 1000));
            bind.playerHeaderLayout.playerHeaderSeekBar.setProgress((int) (state.getPosition() / 1000));
            if (!Objects.equals(remoteCover, state.getCoverId())) {
                remoteCover = state.getCoverId();
                CustomGlideRequest.Builder.from(requireContext(), remoteCover.isEmpty() ? null : remoteCover,
                        CustomGlideRequest.ResourceType.Song).label(state.getTitle().isEmpty() ? null : state.getTitle(), null).build().into(bind.playerHeaderLayout.playerHeaderMediaCoverImage);
            }
        } else if (wasRemote) {
            remoteCover = null;
            remoteMediaSignature = null;
            bind.playerHeaderLayout.playerHeaderButton.setEnabled(true);
            if (mediaBrowserListenableFuture != null && mediaBrowserListenableFuture.isDone()) {
                try {
                    MediaBrowser player = mediaBrowserListenableFuture.get();
                    setMediaControllerUI(player); setMetadata(player.getMediaMetadata());
                    setPlayingState(player.isPlaying()); setContentDuration(player.getContentDuration());
                    setHeaderNextButtonState(player.hasNextMediaItem()); setProgress(player);
                    if (player.getMediaItemCount() == 0) ((MainActivity) requireActivity()).setBottomSheetInPeek(false);
                } catch (Exception ignored) { }
            }
        }
    }

    public void goBackToFirstPage() {
        if (getContext() == null || !isAdded() || getView() == null) return;
        bind.playerBodyLayout.playerBodyBottomSheetViewPager.setCurrentItem(0, false);
        goToControllerPage();
    }

    public void goToControllerPage() {
        if (getContext() == null || !isAdded() || getView() == null) return;
        PlayerControllerVerticalPager playerControllerVerticalPager = (PlayerControllerVerticalPager) bind.playerBodyLayout.playerBodyBottomSheetViewPager.getAdapter();
        if (playerControllerVerticalPager != null) {
            PlayerControllerFragment playerControllerFragment = (PlayerControllerFragment) playerControllerVerticalPager.getRegisteredFragment(0);
            if (playerControllerFragment != null) {
                playerControllerFragment.goToControllerPage();
            }
        }
    }

    public void goToLyricsPage() {
        if (getContext() == null || !isAdded() || getView() == null) return;
        if (isSplit()) {   // układ dwupanelowy: tekst to zakładka panelu bocznego
            selectSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.TEXT);
            return;
        }
        PlayerControllerVerticalPager playerControllerVerticalPager = (PlayerControllerVerticalPager) bind.playerBodyLayout.playerBodyBottomSheetViewPager.getAdapter();
        if (playerControllerVerticalPager != null) {
            PlayerControllerFragment playerControllerFragment = (PlayerControllerFragment) playerControllerVerticalPager.getRegisteredFragment(0);
            if (playerControllerFragment != null) {
                playerControllerFragment.goToLyricsPage();
            }
        }
    }

    public void goToQueuePage() {
        if (getContext() == null || !isAdded() || getView() == null) return;
        if (isSplit()) {   // układ dwupanelowy: kolejka to zakładka panelu bocznego
            selectSideTab(com.eddyizm.tempus.util.PiterfyWindowPlan.Tab.QUEUE);
            return;
        }
        // przy ograniczonym ruchu strona zmienia się od razu, bez przewijania
        bind.playerBodyLayout.playerBodyBottomSheetViewPager.setCurrentItem(1, com.eddyizm.tempus.util.PiterfyMotion.enabled());
    }

    public boolean closeTvPlayerPanel() {
        if (bind == null) return false;
        ViewPager2 pager = bind.playerBodyLayout.playerBodyBottomSheetViewPager;
        if (pager.getCurrentItem() != 0) {
            pager.setCurrentItem(0, false);
            pager.post(() -> {
                View queue = pager.findViewById(R.id.player_open_queue_button);
                if (queue != null) queue.requestFocus();
            });
            return true;
        }
        if (pager.getAdapter() instanceof PlayerControllerVerticalPager adapter
                && adapter.getRegisteredFragment(0) instanceof PlayerControllerFragment controller) {
            return controller.closeTvLyrics();
        }
        return false;
    }

    public void setPlayerControllerVerticalPagerDraggableState(Boolean isDraggable) {
        if (isSplit()) return;   // jedna strona w pionowym pagerze: nie ma czego przesuwać
        ViewPager2 playerControllerVerticalPager = (ViewPager2) bind.playerBodyLayout.playerBodyBottomSheetViewPager;
        playerControllerVerticalPager.setUserInputEnabled(isDraggable);
    }

    private void defineProgressBarHandler(MediaBrowser mediaBrowser) {
        progressBarHandler = new Handler();
        progressBarRunnable = () -> {
            setProgress(mediaBrowser);
            progressBarHandler.postDelayed(progressBarRunnable, 1000);
        };
    }

    private void runProgressBarHandler(boolean isPlaying) {
        if (isPlaying) {
            progressBarHandler.postDelayed(progressBarRunnable, 1000);
        } else {
            progressBarHandler.removeCallbacks(progressBarRunnable);
        }
    }

    private void setHeaderBookmarksButton() {
        if (Preferences.isSyncronizationEnabled()) {
            playerBottomSheetViewModel.getPlayQueue().observeForever(new Observer<PlayQueue>() {
                @Override
                public void onChanged(PlayQueue playQueue) {
                    playerBottomSheetViewModel.getPlayQueue().removeObserver(this);

                    if (bind == null || com.eddyizm.tempus.lan.LanRemoteSession.isActive()) return;

                    if (playQueue != null && playQueue.getEntries() != null && !playQueue.getEntries().isEmpty()) {
                        int index = IntStream.range(0, playQueue.getEntries().size()).filter(ix -> playQueue.getEntries().get(ix).getId().equals(playQueue.getCurrent())).findFirst().orElse(-1);

                        if (index != -1) {
                            bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.VISIBLE);
                            bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setOnClickListener(v -> {
                                MediaManager.startQueue(mediaBrowserListenableFuture, playQueue.getEntries(), index);
                                bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.GONE);
                            });
                        }
                    } else {
                        bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.GONE);
                        bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setOnClickListener(null);
                    }
                }
            });

            bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setOnLongClickListener(v -> {
                bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.GONE);
                return true;
            });

            new Handler().postDelayed(() -> {
                if (bind != null)
                    bind.playerHeaderLayout.playerHeaderBookmarkMediaButton.setVisibility(View.GONE);
            }, Preferences.getSyncCountdownTimer() * 1000L);
        }
    }
}
