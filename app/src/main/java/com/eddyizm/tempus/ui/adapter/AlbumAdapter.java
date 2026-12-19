package com.eddyizm.tempus.ui.adapter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.databinding.ItemLibraryAlbumBinding;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.subsonic.models.AlbumID3;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.TileSizeManager;

import java.util.Collections;
import java.util.List;

public class AlbumAdapter extends RecyclerView.Adapter<AlbumAdapter.ViewHolder> {
    private final ClickCallback click;

    private List<AlbumID3> albums;

    private int sizePx = 400;
    private int maxCoverPx = 0;

    /** Górny limit okładki w px (0 = bez limitu); mniejszy kafelek z ustawień nadal wygrywa. */
    public void setMaxCoverSizePx(int maxCoverPx) {
        this.maxCoverPx = maxCoverPx;
    }

    public AlbumAdapter(ClickCallback click) {
        this.click = click;
        this.albums = Collections.emptyList();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemLibraryAlbumBinding view = ItemLibraryAlbumBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);

        TileSizeManager.getInstance().calculateTileSize(parent.getContext());
        sizePx = TileSizeManager.getInstance().getTileSizePx(parent.getContext());
        if (maxCoverPx > 0) sizePx = Math.min(sizePx, maxCoverPx);

        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        ViewGroup.LayoutParams lp = holder.item.albumCoverImageView.getLayoutParams();
        lp.width = sizePx;
        lp.height = sizePx;
        holder.item.albumCoverImageView.setLayoutParams(lp);

        AlbumID3 album = albums.get(position);

        holder.item.albumNameLabel.setText(album.getName());
        holder.item.artistNameLabel.setText(album.getArtist());

        CustomGlideRequest.Builder
                .from(holder.itemView.getContext(), album.getCoverArtId(), CustomGlideRequest.ResourceType.Album)
                .label(album.getName(), album.getArtist())
                .size(172)
                .build()
                .into(holder.item.albumCoverImageView);
    }

    @Override
    public int getItemCount() {
        return albums.size();
    }

    public AlbumID3 getItem(int position) {
        return albums.get(position);
    }

    public void setItems(List<AlbumID3> albums) {
        this.albums = albums;
        notifyDataSetChanged();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        ItemLibraryAlbumBinding item;

        ViewHolder(ItemLibraryAlbumBinding item) {
            super(item.getRoot());

            this.item = item;


            itemView.setOnClickListener(v -> onClick());
            // czytnik ekranu: dodatkowa czynność „Więcej opcji” zamiast długiego przytrzymania
            com.eddyizm.tempus.util.PiterfyActionMenuUi.exposeLongPress(itemView);
            itemView.setOnLongClickListener(v -> onLongClick());
        }

        private void onClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable(Constants.ALBUM_OBJECT, albums.get(getBindingAdapterPosition()).strippedForNav());

            click.onAlbumClick(bundle);
        }

        private boolean onLongClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return false;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable(Constants.ALBUM_OBJECT, albums.get(getBindingAdapterPosition()).strippedForNav());

            click.onAlbumLongClick(bundle);

            return true;
        }
    }
}
