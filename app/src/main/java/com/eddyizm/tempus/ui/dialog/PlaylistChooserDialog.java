package com.eddyizm.tempus.ui.dialog;

import android.app.Dialog;
import com.eddyizm.tempus.util.PiterfyFeedback;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.eddyizm.tempus.R;
import com.eddyizm.tempus.databinding.DialogPlaylistChooserBinding;
import com.eddyizm.tempus.interfaces.ClickCallback;
import com.eddyizm.tempus.subsonic.models.Playlist;
import com.eddyizm.tempus.ui.adapter.PlaylistDialogHorizontalAdapter;
import com.eddyizm.tempus.util.Constants;
import com.eddyizm.tempus.viewmodel.PlaylistChooserViewModel;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class PlaylistChooserDialog extends DialogFragment implements ClickCallback {
    private DialogPlaylistChooserBinding bind;
    private PlaylistChooserViewModel playlistChooserViewModel;
    private PlaylistDialogHorizontalAdapter playlistDialogHorizontalAdapter;

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        DialogPlaylistChooserBinding.inflate(getLayoutInflater());
        bind = DialogPlaylistChooserBinding.inflate(getLayoutInflater());

        playlistChooserViewModel = new ViewModelProvider(requireActivity()).get(PlaylistChooserViewModel.class);

        playlistChooserViewModel.forgetVisibility();

        bind.playlistDialogChooserVisibilitySwitch.setOnCheckedChangeListener(
                (buttonView,
                 isChecked) -> playlistChooserViewModel.setIsPlaylistPublic(isChecked)
        );
        bind.playlistChooserDialogCreateButton.setOnClickListener(v -> launchPlaylistEditor());
        bind.playlistChooserDialogCancelButton.setOnClickListener(v -> dismiss());

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setView(bind.getRoot())
                .setTitle(R.string.playlist_chooser_dialog_title);
        return builder.create();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bind = null;
    }

    @Override
    public void onStart() {
        super.onStart();

        initPlaylistView();
        setSongInfo();
    }

    private void setSongInfo() {
        playlistChooserViewModel.setSongsToAdd(requireArguments().getParcelableArrayList(Constants.TRACKS_OBJECT));
    }

    private void launchPlaylistEditor() {
        Bundle bundle = new Bundle();
        bundle.putParcelableArrayList(
                Constants.TRACKS_OBJECT,
                playlistChooserViewModel.getSongsToAdd()
        );

        String defaultName = requireArguments().getString(Constants.PLAYLIST_DEFAULT_NAME);
        if (defaultName != null) bundle.putString(Constants.PLAYLIST_DEFAULT_NAME, defaultName);

        PlaylistEditorDialog editorDialog = new PlaylistEditorDialog(null);
        editorDialog.setArguments(bundle);
        editorDialog.show(
                requireActivity().getSupportFragmentManager(),
                null);

        dismiss();
    }

    private void initPlaylistView() {
        bind.playlistDialogRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        bind.playlistDialogRecyclerView.setHasFixedSize(true);

        playlistDialogHorizontalAdapter = new PlaylistDialogHorizontalAdapter(this);
        bind.playlistDialogRecyclerView.setAdapter(playlistDialogHorizontalAdapter);

        // Piterfy: brak playlist w jednym wyglądzie stanów (zwarty, bo to okno); tworzenie playlisty zostaje przyciskiem poniżej
        com.eddyizm.tempus.ui.components.PiterfyStateView emptyState = com.eddyizm.tempus.ui.components.PiterfyStateView.replaceIn(bind.noPlaylistsCreatedContainer);
        emptyState.setCompact(true);
        emptyState.setActionListener(action -> { if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.RETRY) com.eddyizm.tempus.util.PiterfyConnectionMonitor.retryNow(); });
        playlistChooserViewModel.getPlaylistList().observe(this, playlists -> {
            if (playlists != null) {
                if (!playlists.isEmpty()) {
                    if (bind != null) bind.noPlaylistsCreatedContainer.setVisibility(View.GONE);
                    if (bind != null) bind.playlistDialogRecyclerView.setVisibility(View.VISIBLE);
                    playlistDialogHorizontalAdapter.setItems(playlists);
                } else {
                    if (bind != null) {
                        bind.noPlaylistsCreatedContainer.setVisibility(View.VISIBLE);
                        emptyState.bind(false, false, null, !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(), com.eddyizm.tempus.util.PiterfyStatePlan.Screen.PLAYLIST_CHOOSER);
                    }
                    if (bind != null) bind.playlistDialogRecyclerView.setVisibility(View.GONE);
                }
            }
        });
    }

    @Override
    public void onPlaylistClick(Bundle bundle) {
        if (playlistChooserViewModel.getSongsToAdd() != null && !playlistChooserViewModel.getSongsToAdd().isEmpty()) {
            Playlist playlist = bundle.getParcelable(Constants.PLAYLIST_OBJECT);
            playlistChooserViewModel.addSongsToPlaylist(this, getDialog(), playlist.getId());
        } else {
            PiterfyFeedback.error(requireContext(), R.string.playlist_chooser_dialog_toast_add_failure);
        }
    }
}
