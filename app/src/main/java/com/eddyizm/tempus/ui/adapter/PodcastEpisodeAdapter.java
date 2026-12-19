package com.eddyizm.tempus.ui.adapter;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.ItemHomePodcastEpisodeBinding;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.subsonic.models.PodcastEpisode;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.PiterfyDiff;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public class PodcastEpisodeAdapter extends RecyclerView.Adapter<PodcastEpisodeAdapter.ViewHolder> {
    private final ClickCallback click;

    private List<PodcastEpisode> podcastEpisodes;
    private List<PodcastEpisode> podcastEpisodesFull;

    public PodcastEpisodeAdapter(ClickCallback click) {
        this.click = click;
        this.podcastEpisodes = Collections.emptyList();
        this.podcastEpisodesFull = Collections.emptyList();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemHomePodcastEpisodeBinding view = ItemHomePodcastEpisodeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        PodcastEpisode podcastEpisode = podcastEpisodes.get(position);
        SimpleDateFormat simpleDateFormat = new SimpleDateFormat("MMM d");

        Context context = holder.itemView.getContext();

        Date publishedDate = podcastEpisode.getPublishDate();
        String dateStr = (publishedDate != null)
                ? simpleDateFormat.format(publishedDate)
                : context.getString(R.string.podcast_release_no_date);

        Integer duration = podcastEpisode.getDuration();
        String durationStr = (duration != null)
                ? MusicUtil.getReadablePodcastDurationString(duration)
                : context.getString(R.string.podcast_release_unknown_duration);

        String releasesAndDurationLabel = context.getString(
                R.string.podcast_release_date_duration_formatter,
                dateStr,
                durationStr
        );

        holder.item.podcastTitleLabel.setText(podcastEpisode.getTitle());
        holder.item.podcastSubtitleLabel.setText(podcastEpisode.getArtist());
        holder.item.podcastReleasesAndDurationLabel.setText(releasesAndDurationLabel);
        holder.item.podcastDescriptionText.setText(MusicUtil.getReadableString(podcastEpisode.getDescription()));

        CustomGlideRequest.Builder
                .from(holder.itemView.getContext(), podcastEpisode.getCoverArtId(), CustomGlideRequest.ResourceType.Podcast)
                .label(podcastEpisode.getTitle(), null)
                .size(96)
                .build()
                .into(holder.item.podcastCoverImageView);

        holder.item.podcastPlayButton.setEnabled(podcastEpisode.getStatus().equals("completed"));
        holder.item.podcastMoreButton.setVisibility(podcastEpisode.getStatus().equals("completed") ? View.VISIBLE : View.GONE);
        holder.item.podcastDownloadRequestButton.setVisibility(podcastEpisode.getStatus().equals("completed") ? View.GONE : View.VISIBLE);
    }

    @Override
    public int getItemCount() {
        return podcastEpisodes != null ? podcastEpisodes.size() : 0;
    }

    /** Odświeża tylko zmienione wiersze (nowe odcinki, zmiana statusu pobierania, filtr) zamiast przebudowy całej listy. */
    private void refresh(List<PodcastEpisode> previous) {
        PiterfyDiff.update(this, previous != null ? previous : Collections.emptyList(),
                podcastEpisodes != null ? podcastEpisodes : Collections.emptyList(),
                episode -> episode.getId() != null ? episode.getId() : episode.getTitle(),
                episode -> PiterfyDiff.key(episode.getTitle(), episode.getArtist(), episode.getPublishDate(), episode.getDuration(),
                        episode.getDescription(), episode.getCoverArtId(), episode.getStatus()));
    }

    public void setItems(List<PodcastEpisode> podcastEpisodes) {
        List<PodcastEpisode> previous = this.podcastEpisodes;
        if (podcastEpisodes == null) {
            this.podcastEpisodesFull = Collections.emptyList();
            this.podcastEpisodes = Collections.emptyList();
        } else {
            this.podcastEpisodesFull = podcastEpisodes.stream()
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            this.podcastEpisodes = podcastEpisodesFull.stream()
                    .filter(podcastEpisode -> Objects.equals(podcastEpisode.getStatus(), "completed"))
                    .collect(Collectors.toList());
        }
        refresh(previous);
    }

    @Override
    public int getItemViewType(int position) {
        return 0;
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        ItemHomePodcastEpisodeBinding item;

        ViewHolder(ItemHomePodcastEpisodeBinding item) {
            super(item.getRoot());

            this.item = item;

            itemView.setOnClickListener(v -> onClick());
            itemView.setOnLongClickListener(v -> openMore());

            item.podcastPlayButton.setOnClickListener(v -> onClick());
            item.podcastMoreButton.setOnClickListener(v -> openMore());
            item.podcastDownloadRequestButton.setOnClickListener(v -> {
                if (com.eddyizm.tempus.util.PiterfyOfflineGate.check(v.getContext(), com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.DOWNLOAD)) requestDownload();
            });
            com.eddyizm.tempus.util.PiterfyOfflineGate.mark(item.podcastDownloadRequestButton, com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.DOWNLOAD);
        }

        public void onClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;  // wiersz już zniknął z listy
            PodcastEpisode podcastEpisode = podcastEpisodes.get(getBindingAdapterPosition());

            if (podcastEpisode.getStatus().equals("completed")) {
                Bundle bundle = new Bundle();
                bundle.putParcelable(Constants.PODCAST_OBJECT, podcastEpisodes.get(getBindingAdapterPosition()));

                click.onPodcastEpisodeClick(bundle);
            }
        }

        private boolean openMore() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return false;  // wiersz już zniknął z listy
            PodcastEpisode podcastEpisode = podcastEpisodes.get(getBindingAdapterPosition());

            if (podcastEpisode.getStatus().equals("completed")) {
                Bundle bundle = new Bundle();
                bundle.putParcelable(Constants.PODCAST_OBJECT, podcastEpisodes.get(getBindingAdapterPosition()));

                click.onPodcastEpisodeLongClick(bundle);

                return true;
            }

            return false;
        }

        public void requestDownload() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;  // wiersz już zniknął z listy
            PodcastEpisode podcastEpisode = podcastEpisodes.get(getBindingAdapterPosition());

            if (!podcastEpisode.getStatus().equals("completed")) {
                Bundle bundle = new Bundle();
                bundle.putParcelable(Constants.PODCAST_OBJECT, podcastEpisodes.get(getBindingAdapterPosition()));

                click.onPodcastEpisodeAltClick(bundle);
            }
        }
    }

    public void sort(String order) {
        if (podcastEpisodesFull == null) {
            podcastEpisodesFull = Collections.emptyList();
        }

        List<PodcastEpisode> previous = podcastEpisodes;

        switch (order) {
            case Constants.PODCAST_FILTER_BY_DOWNLOAD:
                podcastEpisodes = podcastEpisodesFull.stream()
                        .filter(podcastEpisode -> podcastEpisode != null && Objects.equals(podcastEpisode.getStatus(), "completed"))
                        .collect(Collectors.toList());
                break;
            case Constants.PODCAST_FILTER_BY_ALL:
                podcastEpisodes = podcastEpisodesFull;
                break;
        }

        if (podcastEpisodes == null) {
            podcastEpisodes = Collections.emptyList();
        }

        refresh(previous);
    }
}