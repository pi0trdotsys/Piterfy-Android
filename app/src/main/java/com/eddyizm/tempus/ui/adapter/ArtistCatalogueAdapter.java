package com.eddyizm.tempus.ui.adapter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Filter;
import android.widget.Filterable;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.glide.CustomGlideRequest;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.subsonic.models.ArtistID3;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.PiterfyDiff;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class ArtistCatalogueAdapter extends RecyclerView.Adapter<ArtistCatalogueAdapter.ViewHolder> implements Filterable, StandardViewTypeAdapter {
    private final ClickCallback click;

    private final Filter filtering = new Filter() {
        @Override
        protected FilterResults performFiltering(CharSequence constraint) {
            List<ArtistID3> filteredList = new ArrayList<>();

            if (constraint == null || constraint.length() == 0) {
                filteredList.addAll(artistFull);
            } else {
                String filterPattern = com.eddyizm.tempus.util.PiterfyText.lower(constraint).trim();

                for (ArtistID3 item : artistFull) {
                    if (com.eddyizm.tempus.util.PiterfyText.lower(item.getName()).contains(filterPattern)) {
                        filteredList.add(item);
                    }
                }
            }

            FilterResults results = new FilterResults();
            results.values = filteredList;

            return results;
        }

        @Override
        protected void publishResults(CharSequence constraint, FilterResults results) {
            List<ArtistID3> previous = new ArrayList<>(artists);   // lista jest zmieniana w miejscu: różnicę liczymy względem kopii
            artists.clear();
            if (results.count > 0) artists.addAll((List) results.values);
            refresh(previous);
            notifyListChanged();
        }
    };

    private List<ArtistID3> artists;
    private List<ArtistID3> artistFull;

    // Piterfy: tryb listy (wiersz zamiast kafla) i nasłuch zmiany wyświetlanej listy (pasek liter, licznik wyników)
    private boolean listMode = false;
    private Runnable onListChanged;

    public void setListMode(boolean listMode) {
        if (this.listMode == listMode) return;
        this.listMode = listMode;
        notifyDataSetChanged();
    }

    public void setOnListChanged(Runnable onListChanged) {
        this.onListChanged = onListChanged;
    }

    private void notifyListChanged() {
        if (onListChanged != null) onListChanged.run();
    }

    /** Odświeża tylko zmienione wiersze (szukanie, sortowanie, nowe dane) zamiast przebudowy całej listy. */
    private void refresh(List<ArtistID3> previous) {
        PiterfyDiff.update(this, previous, artists,
                artist -> artist.getId() != null ? artist.getId() : artist.getName(),
                artist -> PiterfyDiff.key(artist.getName(), artist.getCoverArtId()));
    }

    /** Aktualnie wyświetlana lista w kolejności ekranu. */
    public List<ArtistID3> getItems() {
        return artists;
    }

    @Override
    public int getItemViewType(int position) {
        return listMode ? 1 : 0;
    }

    public ArtistCatalogueAdapter(ClickCallback click) {
        this.click = click;
        this.artists = Collections.emptyList();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(
                viewType == 1 ? R.layout.item_library_catalogue_artist_row : R.layout.item_library_catalogue_artist, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        ArtistID3 artist = artists.get(position);

        holder.name.setText(artist.getName());

        CustomGlideRequest.Builder
                .from(holder.itemView.getContext(), artist.getCoverArtId(), CustomGlideRequest.ResourceType.Artist)
                .label(artist.getName(), null)
                .round()
                .build()
                .circleCrop()
                .into(holder.cover);
    }

    @Override
    public int getItemCount() {
        return artists.size();
    }

    public ArtistID3 getItem(int position) {
        return artists.get(position);
    }

    public void setItems(List<ArtistID3> artists) {
        // kopia: sortowanie i szukanie nie mogą zmieniać listy należącej do ViewModelu
        List<ArtistID3> previous = this.artists;
        this.artists = new ArrayList<>(artists);
        this.artistFull = new ArrayList<>(artists);
        refresh(previous);
        notifyListChanged();
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public Filter getFilter() {
        return filtering;
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView name;

        ViewHolder(View root) {
            super(root);

            cover = root.findViewById(R.id.artist_catalogue_cover_image_view);
            name = root.findViewById(R.id.artist_name_label);


            itemView.setOnClickListener(v -> onClick());
            // czytnik ekranu: dodatkowa czynność „Więcej opcji” zamiast długiego przytrzymania
            com.eddyizm.tempus.util.PiterfyActionMenuUi.exposeLongPress(itemView);
            itemView.setOnLongClickListener(v -> onLongClick());
        }

        public void onClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable(Constants.ARTIST_OBJECT, artists.get(getBindingAdapterPosition()));

            click.onArtistClick(bundle);
        }

        public boolean onLongClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return false;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable(Constants.ARTIST_OBJECT, artists.get(getBindingAdapterPosition()));

            click.onArtistLongClick(bundle);

            return true;
        }
    }

    public void sort(String order) {
        List<ArtistID3> previous = new ArrayList<>(artists);   // sortowanie zmienia listę w miejscu: różnicę liczymy względem kopii
        switch (order) {
            case Constants.ARTIST_ORDER_BY_NAME:
                artists.sort(Comparator.comparing(ArtistID3::getName,String.CASE_INSENSITIVE_ORDER));
                break;
            case Constants.ARTIST_ORDER_BY_RANDOM:
                Collections.shuffle(artists);
                break;
            case Constants.ARTIST_ORDER_BY_ALBUM_COUNT:
                artists.sort(Comparator.comparing(ArtistID3::getAlbumCount).reversed());
                break;
        }

        refresh(previous);
    }
}
