package com.eddyizm.tempus.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.media3.session.MediaBrowser;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.ItemHomeContinueListeningBinding;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.repository.AlbumRepository;
import com.eddyizm.tempus.service.MediaManager;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.util.Preferences;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Collections;
import java.util.List;

public class ContinueListeningAdapter extends RecyclerView.Adapter<ContinueListeningAdapter.ViewHolder> {
    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;
    private List<Preferences.ResumePoint> items = Collections.emptyList();

    private final boolean compact;
    public ContinueListeningAdapter(ListenableFuture<MediaBrowser> mediaBrowserListenableFuture) {
        this(mediaBrowserListenableFuture, false);
    }
    public ContinueListeningAdapter(ListenableFuture<MediaBrowser> future, boolean compact) {
        this.mediaBrowserListenableFuture = future;
        this.compact = compact;
    }

    /** The MediaBrowser future may not exist yet at construction; refresh it once available. */
    public void setMediaBrowserFuture(ListenableFuture<MediaBrowser> future) {
        this.mediaBrowserListenableFuture = future;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemHomeContinueListeningBinding binding =
                compact ? ItemHomeContinueListeningBinding.bind(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_piterfy_continue, parent, false))
                        : ItemHomeContinueListeningBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        if (compact) {
            var params = binding.getRoot().getLayoutParams();
            params.width = Math.round(Math.min(320, parent.getResources().getConfiguration().screenWidthDp - 40) * parent.getResources().getDisplayMetrics().density);
            binding.getRoot().setLayoutParams(params);
        }
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public void setItems(List<Preferences.ResumePoint> resumePoints) {
        this.items = resumePoints;
        notifyDataSetChanged();
    }

    class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemHomeContinueListeningBinding binding;

        ViewHolder(ItemHomeContinueListeningBinding binding) {
            super(binding.getRoot());
            this.binding = binding;

            itemView.setOnClickListener(v -> {
                int pos = getBindingAdapterPosition();
                if (pos < 0 || pos >= items.size()) return;
                resume(items.get(pos));
            });
        }

        void bind(Preferences.ResumePoint resumePoint) {
            binding.continueListeningTitleLabel.setText(resumePoint.getTitle());
            binding.continueListeningAlbumLabel.setText(resumePoint.getAlbum());
            binding.continueListeningResumeLabel.setText(
                    itemView.getContext().getString(R.string.home_continue_listening_resume_at, formatPosition(resumePoint.getPosition()))
            );

            // Piterfy: pierścień postępu na okładce, gdy znamy długość (odcinki, audiobooki, długie utwory)
            float fraction = com.eddyizm.tempus.util.PiterfyHomePlan.progress(resumePoint.getPosition(), resumePoint.getDurationMs());
            if (fraction > 0f) {
                binding.continueListeningProgress.setProgress(fraction);
                binding.continueListeningProgress.setVisibility(View.VISIBLE);
                binding.continueListeningProgress.setContentDescription(itemView.getContext().getString(R.string.ux_continue_progress, Math.round(fraction * 100f)));
            } else {
                binding.continueListeningProgress.setVisibility(View.GONE);
            }

            // Artwork via the same CustomGlideRequest path the album/artist adapters use
            // (resolves coverArtId to a server getCoverArt URL), else the placeholder.
            // Piterfy: bez okładki pokazuje estetyczny zamiennik (gradient i monogram), nie szarą ikonę.
            CustomGlideRequest.ResourceType coverType = com.eddyizm.tempus.util.Constants.MEDIA_TYPE_PODCAST.equals(resumePoint.getType())
                    ? CustomGlideRequest.ResourceType.Podcast : CustomGlideRequest.ResourceType.Album;
            CustomGlideRequest.Builder
                    .from(itemView.getContext(), resumePoint.getCoverArtId(), coverType)
                    .label(resumePoint.getTitle(), resumePoint.getArtist())
                    .build()
                    .into(binding.continueListeningCoverImageView);
        }

        private void resume(Preferences.ResumePoint resumePoint) {
            ContinueListeningAdapter.resume(mediaBrowserListenableFuture, resumePoint);
        }
    }

    /** Wznawia punkt (utwór, odcinek) i kontynuuje resztę albumu; używane też przez centrum „Teraz dla Ciebie” na stronie głównej. */
    public static void resume(ListenableFuture<MediaBrowser> future, Preferences.ResumePoint resumePoint) {
        if (future == null) return;
        String albumId = resumePoint.getAlbumId();
        if (albumId == null || com.eddyizm.tempus.util.NetworkUtil.isOffline()) {
            playSingle(future, resumePoint);
            return;
        }
        // Resume the track, then keep going through the rest of the album/book (DSub-style).
        new AlbumRepository().getAlbumTracks(albumId, tracks -> {
            if (tracks == null || tracks.isEmpty()) {
                playSingle(future, resumePoint);
                return;
            }
            int index = 0;
            long position = 0;
            for (int i = 0; i < tracks.size(); i++) {
                if (resumePoint.getId().equals(tracks.get(i).getId())) {
                    index = i;
                    position = resumePoint.getPosition();
                    tracks.get(i).setType(resumePoint.getType());
                    break;
                }
            }
            MediaManager.startQueue(future, tracks, index, position);
        });
    }

    private static void playSingle(ListenableFuture<MediaBrowser> future, Preferences.ResumePoint resumePoint) {
        // A minimal Child with just the id is enough to stream; pass the saved position
        // explicitly so only an explicit resume seeks, never a normal queue start.
        Child child = new Child(resumePoint.getId());
        child.setTitle(resumePoint.getTitle());
        child.setAlbum(resumePoint.getAlbum());
        child.setArtist(resumePoint.getArtist());
        child.setAlbumId(resumePoint.getAlbumId());
        child.setCoverArtId(resumePoint.getCoverArtId());
        child.setType(resumePoint.getType());
        MediaManager.startQueue(future, Collections.singletonList(child), 0, resumePoint.getPosition());
    }

    private static String formatPosition(long ms) {
        long total = ms / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%d:%02d", m, s);
    }
}
