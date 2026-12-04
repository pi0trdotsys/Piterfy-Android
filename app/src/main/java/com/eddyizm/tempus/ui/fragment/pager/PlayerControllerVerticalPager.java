package com.eddyizm.tempus.ui.fragment.pager;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.fragment.app.Fragment;
import androidx.media3.common.util.UnstableApi;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.eddyizm.tempus.ui.fragment.PlayerControllerFragment;
import com.eddyizm.tempus.ui.fragment.PlayerQueueFragment;

import java.util.HashMap;

@OptIn(markerClass = UnstableApi.class)
public class PlayerControllerVerticalPager extends FragmentStateAdapter {
    private final HashMap<Integer, Fragment> maps;
    // Piterfy: w układzie dwupanelowym kolejka jest w panelu bocznym, więc pionowy pager ma tylko stronę sterowania
    private final boolean queuePage;

    public PlayerControllerVerticalPager(@NonNull Fragment fragment) {
        this(fragment, true);
    }

    public PlayerControllerVerticalPager(@NonNull Fragment fragment, boolean queuePage) {
        super(fragment);

        this.maps = new HashMap<>();
        this.queuePage = queuePage;
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        switch (position) {
            case 0:
                Fragment playerControllerFragment = new PlayerControllerFragment();
                maps.put(position, playerControllerFragment);
                return playerControllerFragment;
            case 1:
                Fragment playerQueueFragment = new PlayerQueueFragment();
                maps.put(position, playerQueueFragment);
                return playerQueueFragment;
        }

        Fragment playerControllerFragment = new PlayerControllerFragment();
        maps.put(position, playerControllerFragment);
        return playerControllerFragment;
    }

    @Override
    public int getItemCount() {
        return queuePage ? 2 : 1;
    }

    public Fragment getRegisteredFragment(int position) {
        return maps.get(position);
    }
}