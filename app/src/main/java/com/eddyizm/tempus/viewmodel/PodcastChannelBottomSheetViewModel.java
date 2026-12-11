package com.eddyizm.tempus.viewmodel;

import android.app.Application;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;

import com.eddyizm.tempus.repository.PodcastRepository;
import com.eddyizm.tempus.subsonic.base.ApiResponse;
import com.eddyizm.tempus.subsonic.models.PodcastChannel;

import java.io.IOException;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class PodcastChannelBottomSheetViewModel extends AndroidViewModel {
    private static final String TAG = "PodcastChannelBottomSheetViewModel";
    private final PodcastRepository podcastRepository;

    private PodcastChannel podcastChannel;

    public PodcastChannelBottomSheetViewModel(@NonNull Application application) {
        super(application);

        podcastRepository = new PodcastRepository();
    }

    public PodcastChannel getPodcastChannel() {
        return podcastChannel;
    }

    public void setPodcastChannel(PodcastChannel podcastChannel) {
        this.podcastChannel = podcastChannel;
    }

    public void deletePodcastChannel() {
        if (podcastChannel != null && podcastChannel.getId() != null) {
            podcastRepository.deletePodcastChannel(podcastChannel.getId())
                    .enqueue(new Callback<ApiResponse>() {
                        @Override
                        public void onResponse(@NonNull Call<ApiResponse> call, @NonNull Response<ApiResponse> response) {
                            if (response.code() == 501) {
                                PiterfyFeedback.infoLong(getApplication(), "Podcasts are not supported by this server");
                                return;
                            }

                            if (response.isSuccessful() && response.body() != null) {
                                ApiResponse apiResponse = response.body();

                                String status = apiResponse.getSubsonicResponse().getStatus();

                                if ("ok".equals(status)) {
                                    PiterfyFeedback.success(getApplication(), "Podcast channel deleted");
                                    //TODO refresh the UI after deleting
                                    //podcastRepository.refreshPodcasts();
                                }
                            } else {
                                handleHttpError(response);
                            }
                        }

                        @Override
                        public void onFailure(@NonNull Call<ApiResponse> call, @NonNull Throwable t) {
                            PiterfyFeedback.error(getApplication(), "Network error: " + t.getMessage());
                        }
                    });
        }
    }

    private void handleHttpError(Response<ApiResponse> response) {
        String errorMsg = "HTTP error: " + response.code();
        if (response.errorBody() != null) {
            try {
                String serverMsg = response.errorBody().string();
                if (!serverMsg.isEmpty()) {
                    errorMsg += " - " + serverMsg;
                }
            } catch (IOException e) {
                Log.e(TAG, "Error reading error body", e);
            }
        }
        
        PiterfyFeedback.error(getApplication(), errorMsg);
    }

}
