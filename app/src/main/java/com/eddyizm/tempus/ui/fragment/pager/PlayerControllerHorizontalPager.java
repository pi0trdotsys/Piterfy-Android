package com.eddyizm.tempus.ui.fragment.pager;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.fragment.app.Fragment;
import androidx.media3.common.util.UnstableApi;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.eddyizm.tempus.ui.fragment.PlayerCoverFragment;
import com.eddyizm.tempus.ui.fragment.PlayerLyricsFragment;

@OptIn(markerClass = UnstableApi.class)
public class PlayerControllerHorizontalPager extends FragmentStateAdapter {
    private static final String TAG = "PlayerControllerHorizontalPager";

    // Piterfy: w układzie dwupanelowym tekst jest w panelu bocznym, więc pager okładki ma tylko stronę okładki
    private final boolean lyricsPage;

    public PlayerControllerHorizontalPager(@NonNull Fragment fragment) {
        this(fragment, true);
    }

    public PlayerControllerHorizontalPager(@NonNull Fragment fragment, boolean lyricsPage) {
        super(fragment);
        this.lyricsPage = lyricsPage;
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        switch (position) {
            case 0:
                return new PlayerCoverFragment();
            case 1:
                return new PlayerLyricsFragment();
        }

        return new PlayerCoverFragment();
    }

    @Override
    public int getItemCount() {
        return lyricsPage ? 2 : 1;
    }
}