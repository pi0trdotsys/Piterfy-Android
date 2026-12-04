package com.eddyizm.tempus.util;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceViewHolder;

import com.eddyizm.tempus.R;

public class ClickablePreferenceCategory extends PreferenceCategory {
    public interface OnClickListener {
        void onClick(ClickablePreferenceCategory category);
    }

    private OnClickListener clickListener;

    // Piterfy: nagłówek grupy ustawień (ikona grupy, opis i strzałka rozwijania w jednym wierszu).
    private boolean groupHeader = false;
    private boolean expanded = false;

    public ClickablePreferenceCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSelectable(true);
    }

    public void setOnClickListener(OnClickListener listener) {
        this.clickListener = listener;
    }

    /** Nagłówek grupy porządkującej Ustawienia: własny układ ze strzałką, ikona grupy zostaje (nie podmienia jej akordeon). */
    public void setGroupHeader(boolean groupHeader) {
        this.groupHeader = groupHeader;
        if (groupHeader) {
            setLayoutResource(R.layout.piterfy_settings_group_header);
        }
    }

    public boolean isGroupHeader() {
        return groupHeader;
    }

    /** Stan rozwinięcia wyświetlany strzałką i opisem dla czytnika ekranu. */
    public void setExpanded(boolean expanded) {
        if (this.expanded == expanded) return;
        this.expanded = expanded;
        notifyChanged();
    }

    public boolean isExpanded() {
        return expanded;
    }

    @Override
    public void onBindViewHolder(@NonNull PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        holder.itemView.setClickable(true);
        holder.itemView.setOnClickListener(v -> {
            if (clickListener != null) {
                clickListener.onClick(this);
            }
        });
        if (groupHeader) {
            ImageView chevron = (ImageView) holder.findViewById(R.id.piterfy_group_chevron);
            if (chevron != null) {
                float target = expanded ? 180f : 0f;
                if (PiterfyMotion.enabled()) {
                    chevron.animate().rotation(target).setDuration(PiterfyMotion.FAST).start();
                } else {
                    chevron.animate().cancel();
                    chevron.setRotation(target);
                }
            }
            CharSequence title = getTitle();
            holder.itemView.setContentDescription(getContext().getString(
                    expanded ? R.string.ps_group_collapse : R.string.ps_group_expand, title == null ? "" : title));
        }
    }
}
