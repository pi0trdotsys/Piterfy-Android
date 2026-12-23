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
import com.eddyizm.tempus.subsonic.models.AlbumID3;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.util.MusicUtil;
import com.eddyizm.tempus.util.PiterfyDiff;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.function.Function;

public class AlbumCatalogueAdapter extends RecyclerView.Adapter<AlbumCatalogueAdapter.ViewHolder> implements Filterable, StandardViewTypeAdapter {
    private final ClickCallback click;
    private String currentFilter;
    private boolean showArtist;

    private final Filter filtering = new Filter() {
        @Override
        protected FilterResults performFiltering(CharSequence constraint) {
            List<AlbumID3> filteredList = new ArrayList<>();

            if (constraint == null || constraint.length() == 0) {
                currentFilter = "";   // Piterfy: po wyczyszczeniu szukania stary tekst nie wraca przy kolejnym odświeżeniu listy
                filteredList.addAll(albumsFull);
            } else {
                String filterPattern = com.eddyizm.tempus.util.PiterfyText.lower(constraint).trim();
                currentFilter = filterPattern;

                for (AlbumID3 item : albumsFull) {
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
            List<AlbumID3> previous = albums;
            albums = (List<AlbumID3>) results.values;
            refresh(previous);
            notifyListChanged();
        }
    };

    private List<AlbumID3> albums;
    private List<AlbumID3> albumsFull;

    // Piterfy: tryb listy (wiersz zamiast kafla) i nasłuch zmiany wyświetlanej listy (pasek liter, licznik wyników)
    private boolean listMode = false;
    private Runnable onListChanged;

    public void setListMode(boolean listMode) {
        if (this.listMode == listMode) return;
        this.listMode = listMode;
        notifyDataSetChanged();
    }

    public boolean isListMode() {
        return listMode;
    }

    public void setOnListChanged(Runnable onListChanged) {
        this.onListChanged = onListChanged;
    }

    private void notifyListChanged() {
        if (onListChanged != null) onListChanged.run();
    }

    /** Odświeża tylko zmienione wiersze (szukanie, sortowanie, nowe dane) zamiast przebudowy całej listy. */
    private void refresh(List<AlbumID3> previous) {
        PiterfyDiff.update(this, previous, albums,
                album -> album.getId() != null ? album.getId() : album.getName(),
                album -> PiterfyDiff.key(album.getName(), album.getArtist(), album.getCoverArtId()));
    }

    /** Aktualnie wyświetlana lista (po szukaniu), w kolejności ekranu. */
    public List<AlbumID3> getItems() {
        return albums;
    }

    @Override
    public int getItemViewType(int position) {
        return listMode ? 1 : 0;
    }

    public AlbumCatalogueAdapter(ClickCallback click, boolean showArtist) {
        this.click = click;
        this.albums = Collections.emptyList();
        this.albumsFull = Collections.emptyList();
        this.currentFilter = "";
        this.showArtist = showArtist;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(
                viewType == 1 ? R.layout.item_library_catalogue_album_row : R.layout.item_library_catalogue_album, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        AlbumID3 album = albums.get(position);

        holder.name.setText(album.getName());
        holder.artist.setText(album.getArtist());
        holder.artist.setVisibility(showArtist ? View.VISIBLE : View.GONE);

        CustomGlideRequest.Builder
                .from(holder.itemView.getContext(), album.getCoverArtId(), CustomGlideRequest.ResourceType.Album)
                .label(album.getName(), album.getArtist())
                .build()
                .into(holder.cover);
    }

    @Override
    public int getItemCount() {
        return albums.size();
    }

    public AlbumID3 getItem(int position) {
        return albums.get(position);
    }

    public void setItems(List<AlbumID3> albums) {
        this.albumsFull = new ArrayList<>(albums);
        filtering.filter(currentFilter);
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
        final TextView artist;

        ViewHolder(View root) {
            super(root);

            cover = root.findViewById(R.id.album_catalogue_cover_image_view);
            name = root.findViewById(R.id.album_name_label);
            artist = root.findViewById(R.id.artist_name_label);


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

    public void setItemsWithoutFilter(List<AlbumID3> albums) {
        List<AlbumID3> previous = this.albums;
        this.albumsFull = new ArrayList<>(albums);
        this.albums = new ArrayList<>(albums);
        refresh(previous);
        notifyListChanged();
    }

    public void sort(String order) {
        if (albums == null) return;

        List<AlbumID3> previous = new ArrayList<>(albums);   // sortowanie zmienia listę w miejscu: różnicę liczymy względem kopii

        switch (order) {
            case Constants.ALBUM_ORDER_BY_NAME:
                albums.sort(Comparator.comparing(
                    album -> album.getName() != null ? album.getName() : "",
                    String.CASE_INSENSITIVE_ORDER
                ));
                break;
            case Constants.ALBUM_ORDER_BY_ARTIST:
                // If we call thenComparing() on the Comparator, the Java compiler seems unable
                // to figure out that album is supposed to be an AlbumID3, so we explicitly assign
                // the lambda to a variable so that we can specify the type.
                Function<AlbumID3, String> getArtist = album -> album.getArtist() != null ? album.getArtist() : "";
                albums.sort(Comparator.comparing(
                        getArtist,
                        String.CASE_INSENSITIVE_ORDER
                ).thenComparing(AlbumID3::getYear));
                break;
            case Constants.ALBUM_ORDER_BY_YEAR:
                albums.sort(Comparator.comparing(AlbumID3::getYear));
                break;
            case Constants.ALBUM_ORDER_BY_RANDOM:
                Collections.shuffle(albums);
                break;
            case Constants.ALBUM_ORDER_BY_RECENTLY_ADDED:
                albums.sort(Comparator.comparing(
                    album -> album.getCreated() != null ? album.getCreated() : new Date(0),
                    Comparator.nullsLast(Date::compareTo)
                ));
                Collections.reverse(albums);
                break;
            case Constants.ALBUM_ORDER_BY_RECENTLY_PLAYED:
                albums.sort(Comparator.comparing(
                    album -> album.getPlayed() != null ? album.getPlayed() : new Date(0),
                    Comparator.nullsLast(Date::compareTo)
                ));
                Collections.reverse(albums);
                break;
            case Constants.ALBUM_ORDER_BY_MOST_PLAYED:
                albums.sort(Comparator.comparing(
                    album -> album.getPlayCount() != null ? album.getPlayCount() : 0L
                ));
                Collections.reverse(albums);
                break;
        }

        refresh(previous);
        notifyListChanged();
    }
}