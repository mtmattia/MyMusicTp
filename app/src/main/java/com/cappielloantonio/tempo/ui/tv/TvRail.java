package com.cappielloantonio.tempo.ui.tv;

import android.content.Context;
import android.util.AttributeSet;
import android.view.FocusFinder;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.navigationrail.NavigationRailView;

/** Barra laterale su TV: su e giù restano fra le sue voci, si esce solo verso destra. */
public class TvRail extends NavigationRailView {
    public TvRail(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public View focusSearch(View focused, int direction) {
        if (direction != FOCUS_UP && direction != FOCUS_DOWN) return super.focusSearch(focused, direction);
        View next = FocusFinder.getInstance().findNextFocus(this, focused, direction);
        return next != null ? next : focused;
    }

    @Nullable
    View selectedItem() {
        return findViewById(getSelectedItemId());
    }
}
