package com.eddyizm.tempus.viewmodel;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.eddyizm.tempus.App;
import com.eddyizm.tempus.subsonic.base.ApiResponse;
import com.eddyizm.tempus.subsonic.models.ArtistID3;
import com.eddyizm.tempus.subsonic.models.IndexID3;

import java.util.ArrayList;
import java.util.List;

import retrofit2.Call;
import retrofit2.Callback;

public class ArtistCatalogueViewModel extends AndroidViewModel {
    private final MutableLiveData<List<ArtistID3>> artistList = new MutableLiveData<>(new ArrayList<>());
    // Piterfy: stan ładowania i porażki dla wspólnego widoku stanów (pusta lista przed odpowiedzią to nie to samo co pusta biblioteka)
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(true);
    private final MutableLiveData<Boolean> failed = new MutableLiveData<>(false);

    public ArtistCatalogueViewModel(@NonNull Application application) {
        super(application);
    }

    public LiveData<List<ArtistID3>> getArtistList() {
        return artistList;
    }

    public LiveData<Boolean> getLoadingStatus() {
        return loading;
    }

    public LiveData<Boolean> getFailedStatus() {
        return failed;
    }

    public void loadArtists() {
        loading.setValue(true);
        failed.setValue(false);
        App.getSubsonicClientInstance(false)
                .getBrowsingClient()
                .getArtists()
                .enqueue(new Callback<ApiResponse>() {
                    @Override
                    public void onResponse(@NonNull Call<ApiResponse> call, @NonNull retrofit2.Response<ApiResponse> response) {
                        if (response.isSuccessful() && response.body() != null && response.body().getSubsonicResponse().getArtists() != null) {
                            List<ArtistID3> artists = new ArrayList<>();

                            for (IndexID3 index : response.body().getSubsonicResponse().getArtists().getIndices()) {
                                artists.addAll(index.getArtists());
                            }

                            artistList.setValue(artists);
                            loading.setValue(false);
                        } else {
                            loading.setValue(false);
                            failed.setValue(true);
                        }
                    }

                    @Override
                    public void onFailure(@NonNull Call<ApiResponse> call, @NonNull Throwable t) {
                        loading.setValue(false);
                        failed.setValue(true);
                    }
                });
    }
}
