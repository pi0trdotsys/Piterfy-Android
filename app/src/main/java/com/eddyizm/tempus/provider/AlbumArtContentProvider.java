package com.eddyizm.tempus.provider;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.eddyizm.tempus.App;
import com.eddyizm.tempus.BuildConfig;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.util.PiterfyArtSize;
import com.eddyizm.tempus.util.Preferences;
import com.eddyizm.tempus.util.RadioCoverArtDownloader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class AlbumArtContentProvider extends ContentProvider {
    public static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".albumart.provider";
    public static final String ALBUM_ART = "albumArt";
    private ExecutorService executor;

    private static final UriMatcher uriMatcher = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        uriMatcher.addURI(AUTHORITY, "albumArt/*", 1);
    }

    public static Uri contentUri(String artworkId) {
        return new Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(AUTHORITY)
                .appendPath(ALBUM_ART)
                .appendPath(artworkId)
                .build();
    }

    /** Piterfy: okładka o ograniczonym rozmiarze (piksele, {@link PiterfyArtSize}); 0 = oryginał. Pozostałe parametry adresu zostają. */
    public static Uri sized(@NonNull Uri uri, int px) {
        if (!AUTHORITY.equals(uri.getAuthority())) return uri;
        int size = PiterfyArtSize.normalize(px);
        if (PiterfyArtSize.parse(uri.getQueryParameter(PiterfyArtSize.PARAM)) == size) return uri;
        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (String name : uri.getQueryParameterNames())
            if (!PiterfyArtSize.PARAM.equals(name)) builder.appendQueryParameter(name, uri.getQueryParameter(name));
        if (size > 0) builder.appendQueryParameter(PiterfyArtSize.PARAM, String.valueOf(size));
        return builder.build();
    }

    /** Piterfy: okładka zmniejszona do {@code size}, także gdy serwer (albo adres radia) odda większą. */
    private static void writeScaled(Context context, Object model, int size, boolean cacheOnly, OutputStream out) throws Exception {
        android.graphics.Bitmap bitmap = Glide.with(context)
                .asBitmap()
                .load(model)
                .diskCacheStrategy(DiskCacheStrategy.DATA)
                .onlyRetrieveFromCache(cacheOnly)
                .centerInside()
                .submit(size, size)
                .get();
        bitmap.compress(bitmap.hasAlpha() ? android.graphics.Bitmap.CompressFormat.PNG : android.graphics.Bitmap.CompressFormat.JPEG, 85, out);
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
        Context context = getContext();
        // Piterfy: prośba o okładkę może przyjść, zanim aplikacja skończy start — wtedy ustawienia
        // nie są jeszcze wczytane i całość się wysypywała. Czekamy na start najwyżej 3 sekundy.
        for (int i = 0; i < 30 && !App.isReady(); i++) {
            android.os.SystemClock.sleep(100);
        }
        String albumId = uri.getLastPathSegment();
        Uri artworkUri = null;
        File localFile = null;
        final int size = PiterfyArtSize.parse(uri.getQueryParameter(PiterfyArtSize.PARAM));
        Uri original = null;

        if (albumId != null && albumId.startsWith("rl_")) {
            // Local radio cover: stored in our app-private files dir, which other processes
            // (SystemUI media controls, Android Auto) cannot open directly. Reading it here in the
            // provider's own process and piping the bytes makes it accessible cross-process.
            localFile = RadioCoverArtDownloader.getLocalCoverFile(albumId.substring("rl_".length()));
        } else if (albumId != null && albumId.startsWith("ir_")) {
            String encodedUrl = albumId.substring("ir_".length());
            String decodedUrl = new String(Base64.decode(encodedUrl, Base64.URL_SAFE | Base64.NO_WRAP));
            artworkUri = Uri.parse(decodedUrl);
        } else {
            original = Uri.parse(CustomGlideRequest.createUrl(albumId, Preferences.getImageSize()));
            // Piterfy: mniejszą okładkę robi serwer, więc przez sieć idzie kilkadziesiąt KB zamiast oryginału
            artworkUri = size > 0 ? Uri.parse(CustomGlideRequest.createUrl(albumId, size)) : original;
        }

        final File localFileFinal = localFile;
        final Uri artworkUriFinal = artworkUri;
        final Uri originalFinal = original;

        try {
            // use pipe to communicate between background thread and caller of openFile()
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            ParcelFileDescriptor readSide = pipe[0];
            ParcelFileDescriptor writeSide = pipe[1];

            // perform loading in background thread to avoid blocking UI
            executor.execute(() -> {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(writeSide)) {

                    if (size > 0) {
                        boolean cacheOnly = Preferences.isDataSavingMode();
                        try {
                            writeScaled(context, localFileFinal != null ? localFileFinal : artworkUriFinal, size, cacheOnly, out);
                        } catch (java.util.concurrent.ExecutionException e) {
                            // bez sieci (albo przy oszczędzaniu danych) wystarczy okładka, którą aplikacja już ma w oryginale
                            if (originalFinal == null) throw e;
                            writeScaled(context, originalFinal, size, true, out);
                        }
                        return;
                    }

                    // local radio cover: read directly from disk; otherwise fetch via Glide
                    File file;
                    if (localFileFinal != null) {
                        file = localFileFinal;
                    } else {
                        var fileRequest = Glide.with(context)
                                .asFile()
                                .load(artworkUriFinal)
                                .diskCacheStrategy(DiskCacheStrategy.DATA);
                        if (Preferences.isDataSavingMode()) {
                            fileRequest = fileRequest.onlyRetrieveFromCache(true);
                        }
                        file = fileRequest.submit().get();
                    }

                    // copy artwork down pipe returned by ContentProvider
                    try (InputStream in = new FileInputStream(file)) {
                        byte[] buffer = new byte[8192];
                        int bytesRead;
                        while ((bytesRead = in.read(buffer)) != -1) {
                            out.write(buffer, 0, bytesRead);
                        }
                    } catch (Exception e) {
                        writeSide.closeWithError("Failed to load image: " + e.getMessage());
                    }

                } catch (Exception e) {
                    try {
                        writeSide.closeWithError("Failed to load image: " + e.getMessage());
                    } catch (IOException ignored) {}
                }
            });

            return readSide;

        } catch (IOException e) {
            throw new FileNotFoundException("Could not create pipe: " + e.getMessage());
        }
    }

    @Override
    public boolean onCreate() {
        executor = Executors.newFixedThreadPool(
                Math.max(2, Runtime.getRuntime().availableProcessors() / 2)
        );
        return true;
    }

    @Override
    public void shutdown() {
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
            }
        }
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] strings, @Nullable String s, @Nullable String[] strings1, @Nullable String s1) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return "";
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues contentValues) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String s, @Nullable String[] strings) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues contentValues, @Nullable String s, @Nullable String[] strings) {
        return 0;
    }
}
