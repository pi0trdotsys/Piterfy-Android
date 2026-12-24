package com.eddyizm.tempus.ui.fragment;

import android.content.ComponentName;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.core.content.FileProvider;
import androidx.core.widget.NestedScrollView;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.*;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.FutureTarget;
import com.eddyizm.tempus.R;
import com.eddyizm.tempus.appearance.PiterfyAppearance;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.databinding.InnerFragmentPlayerLyricsBinding;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.subsonic.models.*;
import com.eddyizm.tempus.ui.components.PiterfyGlass;
import com.eddyizm.tempus.ui.components.PiterfyLyricCard;
import com.eddyizm.tempus.ui.components.PiterfyLyricLineView;
import com.eddyizm.tempus.ui.components.PiterfyTranscriptPanel;
import com.eddyizm.tempus.util.*;
import com.eddyizm.tempus.viewmodel.PlayerBottomSheetViewModel;
import com.eddyizm.tempus.lan.LanRemoteSession;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import java.io.File;
import java.io.FileOutputStream;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@OptIn(markerClass = UnstableApi.class)
public class PlayerLyricsFragment extends Fragment {
    private InnerFragmentPlayerLyricsBinding bind;
    private PlayerBottomSheetViewModel model;
    private ListenableFuture<MediaBrowser> future;
    private MediaBrowser browser;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Line> lines = Collections.emptyList();
    private boolean synced, resumed;
    private int sourceOffset, correction, highlighted = -2;
    private String key = "", plain, description;
    // Piterfy: karaoke — lista z serwera/LRCLIB albo LRC osadzony w zwykłym tekście, tablica czasów do wyszukiwania binarnego,
    // wznawianie śledzenia po ręcznym przewijaniu i skala czcionki (ustawienia + przyciski A−/A+)
    private LyricsList lyricsList;
    private int[] starts = new int[0];
    private boolean touching, karaokeOn = true;
    private long lastActivityAt;
    private int sizeStep = PiterfyLyricsSync.DEFAULT_STEP;
    private float fontScale = 1f;
    // Piterfy: styl Apple Music — po jednej PiterfyLyricLineView na linijkę, karaoke i sprężyste przewijanie
    private final List<PiterfyLyricLineView> lineViews = new ArrayList<>();
    private List<Line> builtLines;
    private SpringAnimation scrollSpring;
    // Piterfy: tłumaczenie obok oryginału (serwer: POST /piterfy-api/translate) i karta z linijką do udostępnienia
    private static final Executor CARD_IO = Executors.newSingleThreadExecutor();
    private List<String> translation;
    private String translationSig = "";
    private boolean translateBusy;
    // Piterfy: transkrypcja odcinka podcastu zamiast tekstu piosenki (nakładka; pokazuje się tylko, gdy serwer ją ma)
    private PiterfyTranscriptPanel transcript;
    private int translateRequest, translateReason;   // 0 = brak problemu, 1 = tekst już w tym języku (trwałe), 2 = błąd (ponowna próba po przełączeniu)
    private final Runnable frame = new Runnable() {
        public void run() {
            if (!resumed || bind == null || !synced) return;
            int active = highlighted;
            if (active >= 0 && active < lineViews.size() && active < lines.size()) {
                Integer start = lines.get(active).getStart();
                Integer next = active + 1 < lines.size() ? lines.get(active + 1).getStart() : null;
                float progress = start == null ? 1f : PiterfyMotion.enabled()
                    ? PiterfyLyricsKaraoke.progress(start, next, position(), sourceOffset + correction) : 1f;
                lineViews.get(active).setProgress(progress);
            }
            main.postDelayed(this, 33);
        }
    };
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!resumed || bind == null) return;
            if (synced && PiterfyLyricsSync.shouldResume(model.getSyncLyricsState(), touching, lastActivityAt,
                    SystemClock.elapsedRealtime(), PiterfyLyricsSync.resumeDelayMs(PiterfyTv.isTelevision()))) resumeFollowing();
            if (synced) paint(false);
            main.postDelayed(this, 200);
        }
    };
    @Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
        bind = InnerFragmentPlayerLyricsBinding.inflate(inflater, container, false);
        model = new ViewModelProvider(requireActivity()).get(PlayerBottomSheetViewModel.class);
        return bind.getRoot();
    }
    @Override public void onViewCreated(@NonNull View view, Bundle state) {
        applyFontScale();
        model.getLiveLyricsList().observe(getViewLifecycleOwner(), list -> { lyricsList = list; rebuildLines(); render(); });
        model.getLiveLyrics().observe(getViewLifecycleOwner(), text -> {
            plain = text;
            if (LyricsTiming.preferred(lyricsList) == null) rebuildLines();   // LRC osadzony w zwykłym tekście starszych serwerów
            render();
        });
        model.getLiveDescription().observe(getViewLifecycleOwner(), text -> { description = text; render(); });
        model.getLyricsStatus().observe(getViewLifecycleOwner(), text -> bind.lyricsStatus.setText(text));
        model.getLiveMedia().observe(getViewLifecycleOwner(), song -> {
            String next = Preferences.getServer() + "|" + Preferences.getUser() + "|" + (song == null ? "" : song.getId());
            if (!next.equals(key)) {
                key = next; correction = requireContext().getSharedPreferences("lyrics-offset", 0).getInt(key, 0);
                model.setSyncLyricsState(true); highlighted = -2; touching = false; lastActivityAt = 0; controls();
                if (scrollSpring != null) scrollSpring.cancel();
                bind.nowPlayingSongLyricsSrollView.scrollTo(0, 0);
            }
        });
        model.getLyricsCachedState().observe(getViewLifecycleOwner(), saved -> {
            bind.downloadLyricsButton.setText(Boolean.TRUE.equals(saved) ? getString(R.string.lyrics_saved) : getString(R.string.lyrics_offline));
            bind.downloadLyricsButton.setEnabled(!Boolean.TRUE.equals(saved));
        });
        bind.downloadLyricsButton.setOnClickListener(v -> { if (model.downloadCurrentLyrics()) PiterfyFeedback.success(requireContext(), getString(R.string.lyrics_saved_offline)); else PiterfyFeedback.info(requireContext(), getString(R.string.lyrics_nothing_to_save)); });
        bind.syncLyricsTapButton.setOnClickListener(v -> { model.setSyncLyricsState(true); lastActivityAt = 0; highlighted = -2; controls(); paint(true); });
        bind.lyricsSizeDownButton.setOnClickListener(v -> changeSize(-1));
        bind.lyricsSizeUpButton.setOnClickListener(v -> changeSize(1));
        bind.lyricsTimingButton.setOnClickListener(v -> {
            final String adjustmentKey = key;
            new MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.lyrics_adjust_title, String.format(Locale.getDefault(), "%+.1f s", correction / 1000.0)))
            .setItems(new String[]{getString(R.string.lyrics_earlier), getString(R.string.lyrics_later), getString(R.string.lyrics_reset)}, (dialog, which) -> {
                if (bind == null || !key.equals(adjustmentKey)) return;
                correction = which == 2 ? 0 : Math.max(-10000, Math.min(10000, correction + (which == 0 ? 500 : -500)));
                requireContext().getSharedPreferences("lyrics-offset", 0).edit().putInt(key, correction).apply();
                highlighted = -2; controls(); paint(true);
            }).show();
        });
        bind.translateLyricsButton.setCheckable(true);
        bind.translateLyricsButton.setOnClickListener(v -> {
            boolean on = !translateOn();
            prefs().edit().putBoolean("translate", on).apply();
            if (on && translateReason == 2) translateReason = 0;
            syncTranslation();
        });
        bind.shareLyricButton.setOnClickListener(v -> pickAndShare());
        bind.lyricsStatus.setOnClickListener(v -> model.refreshMediaInfo(getViewLifecycleOwner(), model.getLiveMedia().getValue()));
        bind.nowPlayingSongLyricsSrollView.setOnTouchListener((v, event) -> {
            final int action = event.getActionMasked();
            if (scrollSpring != null && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE)) scrollSpring.cancel();
            if (action == MotionEvent.ACTION_DOWN) touching = true;
            if (action == MotionEvent.ACTION_MOVE && synced) { touching = true; pauseFollowing(); }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                if (!model.getSyncLyricsState()) lastActivityAt = SystemClock.elapsedRealtime();   // odliczanie do powrotu startuje po puszczeniu palca
            }
            return false;
        });
        // rozpęd po puszczeniu palca (fling) i przewijanie pilotem też odsuwają powrót do śledzenia
        bind.nowPlayingSongLyricsSrollView.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) (v, x, y, ox, oy) -> {
            if (synced && !model.getSyncLyricsState()) lastActivityAt = SystemClock.elapsedRealtime();
        });
        transcript = PiterfyTranscriptPanel.attach(this, bind.transcriptHost, model.getLiveMedia(), this::position, this::seekTo);
        // Piterfy: spis treści (rozdziały) otwiera transkrypcję w zadanym momencie: argument „pf_open_at_ms” (ms od początku odcinka)
        Bundle args = getArguments();
        if (args != null && args.containsKey(PiterfyTranscriptPanel.ARG_OPEN_AT_MS)) {
            long openAt = args.getLong(PiterfyTranscriptPanel.ARG_OPEN_AT_MS, -1L);
            args.remove(PiterfyTranscriptPanel.ARG_OPEN_AT_MS);      // jednorazowo: po odtworzeniu widoku nie skacze ponownie
            if (openAt >= 0) transcript.openAt(openAt);
        }
        consumeTranscriptJump();
    }
    /** Piterfy: prośba „Tekst” przy rozdziale, złożona tuż przed utworzeniem tego ekranu (argument fragmentu mógłby dojść za późno). */
    private void consumeTranscriptJump() {
        if (transcript == null) return;
        Child current = model.getLiveMedia().getValue();
        if (current == null) return;
        Long ms = com.eddyizm.tempus.util.PiterfyTranscriptJump.consume(current.getId());
        if (ms != null) transcript.openAt(ms);
    }
    /** Piterfy: przewija transkrypcję do momentu [ms] odcinka bez ruszania odtwarzania (z rozdziałów, gdy ekran tekstu już istnieje). */
    public void openTranscriptAt(long ms) {
        if (transcript != null) transcript.openAt(ms);
    }
    private void seekTo(long ms) {
        if (LanRemoteSession.isActive()) LanRemoteSession.command("seek", ms);
        else if (browser != null) browser.seekTo(ms);
    }
    @Override public void onStart() {
        super.onStart();
        future = new MediaBrowser.Builder(requireContext(), new SessionToken(requireContext(), new ComponentName(requireContext(), MediaService.class))).buildAsync();
        final var pending = future;
        future.addListener(() -> { if (future == pending && bind != null) try { browser = pending.get(); } catch (Exception ignored) {} }, main::post);
    }
    @Override public void onResume() { super.onResume(); resumed = true; consumeTranscriptJump(); refreshPrefs(); main.removeCallbacks(tick); main.post(tick); main.removeCallbacks(frame); main.post(frame); requireActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }
    @Override public void onPause() { resumed = false; main.removeCallbacks(tick); main.removeCallbacks(frame); if (!Preferences.isDisplayAlwaysOn()) requireActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); super.onPause(); }
    @Override public void onStop() { browser = null; if (future != null) MediaBrowser.releaseFuture(future); future = null; super.onStop(); }
    @Override public void onDestroyView() { if (transcript != null) { transcript.detach(); transcript = null; } main.removeCallbacks(tick); main.removeCallbacks(frame); if (scrollSpring != null) scrollSpring.cancel(); scrollSpring = null; lineViews.clear(); builtLines = null; translateRequest++; translateBusy = false; translationSig = ""; translation = null; bind = null; lines = Collections.emptyList(); plain = null; description = null; super.onDestroyView(); }
    private long position() { return LanRemoteSession.isActive() ? LanRemoteSession.current().positionAt(SystemClock.elapsedRealtime()) : browser == null ? 0 : browser.getCurrentPosition(); }
    /** Ręczne przewijanie wstrzymuje śledzenie; po RESUME_MS bez ruchu (tick) wracamy sami, albo od razu przyciskiem „Wróć do tekstu”. */
    private void pauseFollowing() {
        lastActivityAt = SystemClock.elapsedRealtime();
        if (model.getSyncLyricsState()) { model.setSyncLyricsState(false); controls(); }
    }
    private void resumeFollowing() {
        model.setSyncLyricsState(true); lastActivityAt = 0; highlighted = -2; controls();
        // na TV fokus zostaje przy aktywnej linii, żeby po powrocie pilot nie „uciekał” w stare miejsce
        if (PiterfyTv.isTelevision() && bind != null && bind.nowPlayingSongLyricsSrollView.hasFocus()) {
            int active = PiterfyLyricsSync.activeIndex(starts, position(), sourceOffset + correction);
            if (active >= 0 && active < lineViews.size()) lineViews.get(active).requestFocus();
        }
    }
    /** Buduje listę linii z `lyricsList` albo, gdy jej nie ma, z LRC osadzonego w zwykłym tekście; tryb karaoke można wyłączyć w Ustawieniach. */
    private void rebuildLines() {
        StructuredLyrics selected = LyricsTiming.preferred(lyricsList);
        if (selected == null && PiterfyLyricsSync.looksLikeLrc(plain)) selected = LyricsTiming.preferred(LyricsTiming.parse(plain));
        karaokeOn = PiterfyLyricsPrefs.karaokeEnabled();
        final boolean timed = selected != null && selected.getSynced();
        lines = new ArrayList<>(); synced = timed && karaokeOn;
        sourceOffset = selected == null ? 0 : selected.getOffset();
        if (selected != null) for (Line line : selected.getLine())
            if (line != null && line.getValue() != null && (!timed || line.getStart() != null)) lines.add(line);
        if (timed) lines.sort(Comparator.comparingInt(Line::getStart));
        starts = new int[synced ? lines.size() : 0];
        for (int i = 0; i < starts.length; i++) starts[i] = lines.get(i).getStart();
        highlighted = -2;
    }
    /** Ustawienia mogły się zmienić w Ustawieniach (karaoke włączone/wyłączone, rozmiar), więc po powrocie czytamy je ponownie. */
    private void refreshPrefs() {
        if (bind == null) return;
        if (PiterfyLyricsPrefs.karaokeEnabled() != karaokeOn) { rebuildLines(); render(); }
        if (PiterfyLyricsPrefs.sizeStep() != sizeStep) { applyFontScale(); if (synced) { highlighted = -2; paint(true); } }
    }
    private void changeSize(int delta) {
        PiterfyLyricsPrefs.setSizeStep(PiterfyLyricsSync.stepBy(sizeStep, delta));
        applyFontScale();
        highlighted = -2;
        if (synced) paint(true);
    }
    /** Rozmiar tekstu: poziom z ustawień × telewizor; dotyczy linii karaoke, zwykłego tekstu i tłumaczenia. */
    private void applyFontScale() {
        if (bind == null) return;
        sizeStep = PiterfyLyricsPrefs.sizeStep();
        fontScale = PiterfyLyricsSync.scale(sizeStep, PiterfyTv.isTelevision());
        bind.nowPlayingSongLyricsTextView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 28f * fontScale);
        for (PiterfyLyricLineView view : lineViews) view.setTextScale(fontScale);
        bind.lyricsSizeDownButton.setEnabled(sizeStep > 0);
        bind.lyricsSizeUpButton.setEnabled(sizeStep < PiterfyLyricsSync.maxStep());
    }
    private void controls() {
        if (bind == null) return;
        bind.syncLyricsTapButton.setVisibility(synced ? View.VISIBLE : View.GONE);
        bind.lyricsTimingButton.setVisibility(synced ? View.VISIBLE : View.GONE);
        bind.syncLyricsTapButton.setText(model.getSyncLyricsState() ? getString(R.string.lyrics_following) : getString(R.string.lyrics_back));
        bind.syncLyricsTapButton.setContentDescription(model.getSyncLyricsState() ? getString(R.string.lyrics_following_cd) : getString(R.string.lyrics_back_cd));
        bind.lyricsTimingButton.setText(String.format(Locale.getDefault(), "%+.1f s", correction / 1000.0));
    }
    private void render() {
        if (bind == null) return;
        controls();
        boolean content = !lines.isEmpty() || (plain != null && !plain.isBlank());
        bind.downloadLyricsButton.setVisibility(content ? View.VISIBLE : View.GONE);
        if (synced) {
            bind.nowPlayingSongLyricsTextView.setVisibility(View.GONE);
            bind.lyricsLinesContainer.setVisibility(View.VISIBLE);
            paint(true); syncTranslation(); return;
        }
        bind.lyricsLinesContainer.setVisibility(View.GONE);
        bind.nowPlayingSongLyricsTextView.setVisibility(View.VISIBLE);
        bind.nowPlayingSongLyricsTextView.setMovementMethod(null);
        bind.nowPlayingSongLyricsTextView.setTextColor(Color.WHITE);
        bind.nowPlayingSongLyricsTextView.setText(plainText());
        syncTranslation();
    }
    /** Tekst bez synchronizacji; z włączonym tłumaczeniem każda linijka dostaje pod sobą mniejszy, przygaszony przekład. */
    private CharSequence plainText() {
        List<String> source = sourceLines();
        if (source.isEmpty()) return "♪";
        boolean spaced = !lines.isEmpty();
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (int i = 0; i < source.size(); i++) {
            out.append(source.get(i));
            String tr = translationFor(i);
            if (tr != null && !source.get(i).isEmpty()) {
                int from = out.length() + 1;
                out.append('\n').append(tr);
                out.setSpan(new RelativeSizeSpan(0.6f), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(0xB3FFFFFF), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            out.append(spaced ? "\n\n" : "\n");
        }
        return out;
    }
    private SharedPreferences prefs() { return requireContext().getSharedPreferences("piterfy_lyrics", 0); }
    private boolean translateOn() { return prefs().getBoolean("translate", false); }
    /** Wiersze tekstu w kolejności z ekranu: linijki z serwera/LRCLIB albo, gdy ich nie ma, wiersze zwykłego tekstu. */
    private List<String> sourceLines() {
        List<String> out = new ArrayList<>();
        if (!lines.isEmpty()) { for (Line line : lines) out.add(line.getValue().trim()); return out; }
        String raw = plain != null && !plain.isBlank() ? plain : description;
        if (raw == null || raw.isBlank()) return out;
        for (String line : String.valueOf(MusicUtil.getReadableLyrics(PiterfyLyricsSync.stripTags(raw))).split("\n", -1)) out.add(line.trim());
        return out;
    }
    private String translationFor(int index) {
        if (translation == null || !translateOn() || index < 0 || index >= translation.size()) return null;
        String value = translation.get(index);
        return value == null || value.isBlank() ? null : value;
    }
    private String targetLanguage() {
        String language = Locale.getDefault().getLanguage();
        return language == null || language.length() != 2 ? "pl" : language;
    }
    /** Pokazuje przycisk tłumaczenia, ustawia jego stan i w razie potrzeby pobiera przekład (serwer zapamiętuje go na dysku). */
    private void syncTranslation() {
        if (bind == null) return;
        List<String> source = sourceLines();
        boolean has = false;
        for (String line : source) if (!line.isEmpty()) { has = true; break; }
        bind.lyricsExtrasRow.setVisibility(has ? View.VISIBLE : View.GONE);
        String signature = key + "|" + targetLanguage() + "|" + source.hashCode();
        if (!signature.equals(translationSig)) {
            translationSig = signature; translation = null; translateReason = 0; translateBusy = false; translateRequest++;
        }
        boolean on = translateOn();
        bind.translateLyricsButton.setChecked(on && translateReason == 0);
        bind.translateLyricsButton.setText(translateBusy ? R.string.lyrics_translate_busy : R.string.lyrics_translate);
        if (!has) return;
        if (!on || translateBusy) { applyTranslation(); return; }
        if (translation == null && translateReason == 0) {
            Child song = model.getLiveMedia().getValue();
            if (song == null || song.getId() == null) return;
            List<String> cached = PiterfyLyricTranslate.recalled(song.getId(), source.size(), targetLanguage());
            if (cached != null) translation = cached;
            else {
                translateBusy = true;
                bind.translateLyricsButton.setText(R.string.lyrics_translate_busy);
                final int request = ++translateRequest;
                final String mine = translationSig;
                PiterfyLyricTranslate.fetch(song.getId(), source, targetLanguage(), result -> {
                    if (bind == null || request != translateRequest || !mine.equals(translationSig)) return;
                    translateBusy = false;
                    if (result instanceof PiterfyLyricTranslate.Result.Ok) translation = ((PiterfyLyricTranslate.Result.Ok) result).getLines();
                    else {
                        translateReason = result instanceof PiterfyLyricTranslate.Result.Skipped ? 1 : 2;
                        int message = result instanceof PiterfyLyricTranslate.Result.Skipped ? R.string.lyrics_translate_skipped
                            : result instanceof PiterfyLyricTranslate.Result.Unavailable ? R.string.lyrics_translate_unavailable : R.string.lyrics_translate_failed;
                        PiterfyFeedback.info(requireContext(), message);
                    }
                    syncTranslation();
                });
                return;
            }
        }
        applyTranslation();
    }
    /** Nakłada (albo zdejmuje) przekład na widoki linijek lub na zwykły tekst. */
    private void applyTranslation() {
        if (bind == null) return;
        if (synced) { for (int i = 0; i < lineViews.size(); i++) lineViews.get(i).setTranslation(translationFor(i)); }
        else bind.nowPlayingSongLyricsTextView.setText(plainText());
    }
    /** Karta z linijką: przy tekście synchronizowanym bieżąca linijka, przy zwykłym lista do wyboru. */
    private void pickAndShare() {
        if (bind == null) return;
        if (synced) {
            if (highlighted >= 0 && highlighted < lines.size()) shareLine(highlighted);
            else PiterfyFeedback.info(requireContext(), R.string.lyrics_share_none);
            return;
        }
        List<String> source = sourceLines();
        List<String> labels = new ArrayList<>(); final List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) if (!source.get(i).isEmpty()) { labels.add(source.get(i)); indexes.add(i); }
        if (labels.isEmpty()) return;
        new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.lyrics_share_pick)
            .setItems(labels.toArray(new String[0]), (dialog, which) -> shareLine(indexes.get(which))).show();
    }
    private void shareLine(int index) {
        if (bind == null) return;
        List<String> source = sourceLines();
        if (index < 0 || index >= source.size() || source.get(index).isEmpty()) return;
        final String text = source.get(index), tr = translationFor(index);
        Child song = model.getLiveMedia().getValue();
        final String title = song == null ? null : song.getTitle(), artist = song == null ? null : song.getArtist();
        final String coverId = song == null ? null : song.getCoverArtId();
        final android.content.Context app = requireContext().getApplicationContext();
        final boolean offlineOnly = Preferences.isDataSavingMode();
        CARD_IO.execute(() -> {
            FutureTarget<Bitmap> cover = null;
            try {
                Bitmap art = null;
                if (coverId != null && !offlineOnly) {
                    try { cover = Glide.with(app).asBitmap().load(CustomGlideRequest.createUrl(coverId, 600)).submit(600, 600); art = cover.get(8, TimeUnit.SECONDS); }
                    catch (Exception ignored) { art = null; }
                }
                Bitmap card = PiterfyLyricCard.render(app, text, tr, title, artist, art, 1080);
                File folder = new File(app.getCacheDir(), "wrapped"); folder.mkdirs();   // ten sam katalog FileProvidera co karta Wrapped
                File[] old = folder.listFiles((dir, name) -> name.startsWith("piterfy-lyric-"));
                if (old != null) for (File file : old) file.delete();
                File file = new File(folder, "piterfy-lyric-" + System.currentTimeMillis() + ".png");
                try (FileOutputStream out = new FileOutputStream(file)) { card.compress(Bitmap.CompressFormat.PNG, 100, out); }
                card.recycle();
                Uri uri = FileProvider.getUriForFile(app, app.getPackageName() + ".update.fileprovider", file);
                main.post(() -> {
                    if (!isAdded() || bind == null) return;
                    Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_TEXT, (title == null ? "" : title) + (artist == null ? "" : " · " + artist))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(send, getString(R.string.lyrics_share_chooser)));
                });
            } catch (Exception e) {
                main.post(() -> { if (isAdded()) PiterfyFeedback.error(app, R.string.lyrics_share_failed); });
            } finally {
                if (cover != null) Glide.with(app).clear(cover);
            }
        });
    }
    private void paint(boolean force) {
        if (bind == null || !synced) return;
        ensureLineViews();
        int active = PiterfyLyricsSync.activeIndex(starts, position(), sourceOffset + correction);
        if (!force && active == highlighted) return;
        highlighted = active;
        applyStyles(active, force);
        if (active >= 0 && model.getSyncLyricsState()) scrollToLine(active);
    }
    /** Buduje widoki linijek (po jednym na wiersz tekstu); dotknięcie linii przewija utwór jak dotąd. */
    private void ensureLineViews() {
        if (builtLines == lines && lineViews.size() == lines.size()) return;
        bind.lyricsLinesContainer.removeAllViews(); lineViews.clear(); builtLines = lines;
        final float margin = 10 * getResources().getDisplayMetrics().density;
        for (int i = 0; i < lines.size(); i++) {
            final long seek = PiterfyLyricsSync.seekTarget(lines.get(i).getStart(), sourceOffset + correction);
            String value = lines.get(i).getValue().trim();
            PiterfyLyricLineView view = new PiterfyLyricLineView(requireContext());
            view.setText(value.isEmpty() ? "♪" : value);
            view.setTranslation(translationFor(i));
            view.setTextScale(fontScale);
            final int index = i;
            // pilot (Google TV): strzałki góra/dół przesuwają fokus po liniach, więc to też ręczne przewijanie
            view.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) pauseFollowing();
                return false;
            });
            view.setOnLongClickListener(v -> { shareLine(index); return true; });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = (int) margin;
            view.setOnClickListener(v -> {
                if (LanRemoteSession.isActive()) LanRemoteSession.command("seek", seek);
                else if (browser != null) browser.seekTo(seek);
                model.setSyncLyricsState(true); lastActivityAt = 0; highlighted = -2; controls();
            });
            bind.lyricsLinesContainer.addView(view, params);
            lineViews.add(view);
        }
    }
    /** Aktywna linia duża z wypełnieniem, dalsze mniejsze, przygaszone i (API 31+) rozmyte tym mocniej, im dalej. */
    private void applyStyles(int active, boolean force) {
        final boolean animate = PiterfyMotion.enabled();
        final var glass = PiterfyAppearance.glassEnabled() ? PiterfyGlass.plan(requireContext()) : null;
        final boolean pill = glass != null && glass.getEnabled();
        for (int i = 0; i < lineViews.size(); i++) {
            PiterfyLyricLineView view = lineViews.get(i);
            final int distance = active < 0 ? i + 1 : i - active;
            final int cls = Math.min(Math.abs(distance), 5);
            final boolean isActive = i == active;
            if (!force && view.getStyledFor() == cls && view.isActiveLine() == isActive) continue;
            view.setStyledFor(cls);
            view.setActiveLine(isActive);
            view.setProgress(i < active ? 1f : 0f);
            view.setBlurDp(PiterfyLyricsKaraoke.blurDp(distance));
            view.setGlassPill(pill && isActive,
                pill ? Math.min(110, (int) (46 + glass.getSheenAlpha() * 120)) : 0, pill ? (int) (glass.getEdgeAlpha() * 255 * 0.7f) : 0);
            PiterfyLyricsKaraoke.LineStyle style = PiterfyLyricsKaraoke.style(distance);
            if (animate && !force) {
                view.animate().alpha(style.getAlpha()).scaleX(style.getScale()).scaleY(style.getScale())
                    .setDuration(380).setInterpolator(new DecelerateInterpolator()).start();
            } else {
                view.animate().cancel();
                view.setAlpha(style.getAlpha()); view.setScaleX(style.getScale()); view.setScaleY(style.getScale());
            }
        }
    }
    /** Przewija aktywną linię w okolice 40% wysokości: sprężyście (androidx.dynamicanimation), a bez animacji od razu. */
    private void scrollToLine(int index) {
        if (index < 0 || index >= lineViews.size()) return;
        final NestedScrollView scroll = bind.nowPlayingSongLyricsSrollView;
        scroll.post(() -> {
            if (bind == null || index >= lineViews.size() || !model.getSyncLyricsState()) return;
            View line = lineViews.get(index);
            int top = 0;
            for (View v = line; v != null && v != scroll; v = v.getParent() instanceof View ? (View) v.getParent() : null) top += v.getTop();
            View child = scroll.getChildAt(0);
            int max = child == null ? 0 : Math.max(0, child.getHeight() - scroll.getHeight());
            int target = Math.max(0, Math.min(max, top + line.getHeight() / 2 - (int) (scroll.getHeight() * 0.4f)));
            if (!PiterfyMotion.enabled()) { scroll.scrollTo(0, target); return; }
            if (scrollSpring == null) {
                scrollSpring = new SpringAnimation(scroll, DynamicAnimation.SCROLL_Y);
                scrollSpring.setSpring(new SpringForce().setStiffness(SpringForce.STIFFNESS_LOW).setDampingRatio(0.85f));
            }
            scrollSpring.setMinValue(0f); scrollSpring.setMaxValue(max);
            scrollSpring.animateToFinalPosition(target);
        });
    }
}
