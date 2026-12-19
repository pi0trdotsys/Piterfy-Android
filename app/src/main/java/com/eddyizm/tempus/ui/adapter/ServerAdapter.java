package com.eddyizm.tempus.ui.adapter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.eddyizm.tempus.databinding.ItemLoginServerBinding;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.model.Server;

import java.util.ArrayList;
import java.util.List;

public class ServerAdapter extends RecyclerView.Adapter<ServerAdapter.ViewHolder> {
    private final ClickCallback click;

    private List<Server> servers;

    public ServerAdapter(ClickCallback click) {
        this.click = click;
        this.servers = new ArrayList<>();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemLoginServerBinding view = ItemLoginServerBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        Server server = servers.get(position);

        holder.item.serverNameTextView.setText(server.getServerName());
        holder.item.serverAddressTextView.setText(server.getAddress());
    }

    @Override
    public int getItemCount() {
        return servers.size();
    }

    public void setItems(List<Server> servers) {
        this.servers = servers;
        notifyDataSetChanged();
    }

    public Server getItem(int id) {
        return servers.get(id);
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        ItemLoginServerBinding item;

        ViewHolder(ItemLoginServerBinding item) {
            super(item.getRoot());

            this.item = item;


            itemView.setOnClickListener(v -> onClick());
            // czytnik ekranu: dodatkowa czynność „Więcej opcji” zamiast długiego przytrzymania
            com.eddyizm.tempus.util.PiterfyActionMenuUi.exposeLongPress(itemView);
            itemView.setOnLongClickListener(v -> onLongClick());
        }

        public void onClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable("server_object", servers.get(getBindingAdapterPosition()));

            click.onServerClick(bundle);
        }

        public boolean onLongClick() {
            if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return false;  // wiersz już zniknął z listy
            Bundle bundle = new Bundle();
            bundle.putParcelable("server_object", servers.get(getBindingAdapterPosition()));

            click.onServerLongClick(bundle);

            return true;
        }
    }
}
