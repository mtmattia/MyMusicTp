package com.cappielloantonio.tempo.ui.tv;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewParent;
import android.view.Window;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.cappielloantonio.tempo.R;
import com.google.android.material.color.MaterialColors;

/** Bordo attorno all'elemento selezionato col telecomando, in tutte le schermate e nei dialoghi. */
public final class TvFocus {
    private static final int STROKE_DP = 3;
    private static final int CORNER_DP = 12;
    private static final int ROUND_BUTTON_MAX_DP = 88;

    private View current;
    private GradientDrawable ring;
    private final View.OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> placeRing(v);

    private TvFocus() {
    }

    public static void install(FragmentActivity activity) {
        if (!TvUtil.isTv(activity)) return;
        watch(activity.getWindow());
        activity.getSupportFragmentManager().registerFragmentLifecycleCallbacks(new FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentStarted(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
                if (!(fragment instanceof DialogFragment)) return;
                Dialog dialog = ((DialogFragment) fragment).getDialog();
                if (dialog != null && dialog.getWindow() != null) watch(dialog.getWindow());
            }
        }, true);
    }

    private static void watch(Window window) {
        View decor = window.getDecorView();
        if (decor.getTag(R.id.tv_focus_watcher) != null) return;
        TvFocus focus = new TvFocus();
        decor.setTag(R.id.tv_focus_watcher, focus);
        decor.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> focus.moveTo(newFocus));
    }

    private void moveTo(View view) {
        if (current != null) {
            current.getOverlay().remove(ring);
            current.removeOnLayoutChangeListener(resize);
            current = null;
        }
        if (view == null) return;

        showPageOf(view);
        if (view instanceof EditText || view instanceof RecyclerView || view instanceof NestedScrollView || view instanceof ViewPager2) return;

        int color = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface, Color.WHITE);
        ring = new GradientDrawable();
        ring.setStroke(dp(view, STROKE_DP), color);
        ring.setColor(ColorUtils.setAlphaComponent(color, 0x1F));
        current = view;
        placeRing(view);
        view.getOverlay().add(ring);
        view.addOnLayoutChangeListener(resize);
    }

    private void placeRing(View view) {
        int width = view.getWidth();
        int height = view.getHeight();
        boolean roundButton = width == height && width <= dp(view, ROUND_BUTTON_MAX_DP);
        ring.setCornerRadius(roundButton ? width / 2f : dp(view, CORNER_DP));
        // L'overlay segue le coordinate interne: con lo scroll orizzontale dei testi va compensato
        ring.setBounds(view.getScrollX(), view.getScrollY(), view.getScrollX() + width, view.getScrollY() + height);
        view.invalidate();
    }

    /** ViewPager2 non segue il focus da solo: porta in vista la pagina dell'elemento scelto. */
    private static void showPageOf(View view) {
        View child = view;
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent instanceof RecyclerView && parent.getParent() instanceof ViewPager2) {
                ViewPager2 pager = (ViewPager2) parent.getParent();
                int position = ((RecyclerView) parent).getChildAdapterPosition(child);
                if (position != RecyclerView.NO_POSITION && position != pager.getCurrentItem()) pager.setCurrentItem(position, true);
            }
            child = (View) parent;
        }
        // Il contenitore interno del pager non deve prendersi il focus al posto delle pagine
        if (view instanceof RecyclerView && view.getParent() instanceof ViewPager2) {
            view.setFocusable(false);
            ((ViewPager2) view.getParent()).requestFocus();
        }
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
