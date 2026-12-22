package com.cappielloantonio.tempo.ui.tv;

import android.content.Context;
import android.graphics.Rect;
import android.view.FocusFinder;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;

/**
 * Pagina di un ViewPager2 usata col telecomando. ViewPager2 tiene pronte anche le pagine vicine:
 * senza questo contenitore il focus finirebbe su pulsanti fuori schermo e le frecce
 * trascinerebbero le pagine a metà.
 */
public class TvPage extends FrameLayout {
    private static final long PAGE_SCROLL_MS = 350;

    private ViewPager2 pager;

    private final ViewPager2.OnPageChangeCallback pageCallback = new ViewPager2.OnPageChangeCallback() {
        @Override
        public void onPageSelected(int position) {
            // Il focus era su questa pagina, che ora è nascosta: va portato su quella visibile
            if (isCurrentPage() || !hasFocus()) return;
            postDelayed(() -> {
                if (pager != null && hasFocus() && !isCurrentPage()) pager.requestFocus();
            }, PAGE_SCROLL_MS);
        }
    };

    private TvPage(Context context) {
        super(context);
    }

    /** Da usare come valore di ritorno di onCreateView; su telefono non cambia nulla. */
    public static View wrap(View content) {
        if (!TvUtil.isTv(content.getContext())) return content;
        TvPage page = new TvPage(content.getContext());
        page.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        return page;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ViewParent parent = getParent();
        while (parent != null && !(parent instanceof ViewPager2)) parent = parent.getParent();
        pager = (ViewPager2) parent;
        if (pager == null) return;
        pager.getChildAt(0).setFocusable(false);
        pager.registerOnPageChangeCallback(pageCallback);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pager != null) pager.unregisterOnPageChangeCallback(pageCallback);
        pager = null;
        super.onDetachedFromWindow();
    }

    private boolean isCurrentPage() {
        if (pager == null) return true;
        RecyclerView list = (RecyclerView) pager.getChildAt(0);
        View item = list.findContainingItemView(this);
        return item == null || list.getChildAdapterPosition(item) == pager.getCurrentItem();
    }

    @Override
    public void addFocusables(ArrayList<View> views, int direction, int focusableMode) {
        if (isCurrentPage()) super.addFocusables(views, direction, focusableMode);
    }

    @Override
    protected boolean onRequestFocusInDescendants(int direction, Rect previouslyFocusedRect) {
        return isCurrentPage() && super.onRequestFocusInDescendants(direction, previouslyFocusedRect);
    }

    @Override
    public View focusSearch(@NonNull View focused, int direction) {
        if (pager == null || !isCurrentPage()) return super.focusSearch(focused, direction);
        View next = FocusFinder.getInstance().findNextFocus(this, focused, direction);
        // Fuori dalla pagina si cerca oltre il pager, che altrimenti scorrerebbe
        return next != null && next != focused ? next : pager.getParent().focusSearch(focused, direction);
    }
}
