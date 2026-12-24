package com.cappielloantonio.tempo.ui.tv;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.cappielloantonio.tempo.R;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;

/** Bordo attorno all'elemento selezionato col telecomando, in tutte le schermate e nei dialoghi. */
public final class TvFocus {
    private static final int STROKE_DP = 3;
    private static final int CORNER_DP = 12;
    private static final int ROUND_BUTTON_MAX_DP = 88;
    private static final long FOCUS_STOLEN_MS = 100;

    private View current;
    private GradientDrawable ring;
    private AbsListView currentList;
    private View lastFocused;
    private long leftAt;
    private final View.OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> placeRing(v);

    private TvFocus() {
    }

    public static void install(FragmentActivity activity) {
        if (!TvUtil.isTv(activity)) return;
        watch(activity.getWindow());
        activity.getSupportFragmentManager().registerFragmentLifecycleCallbacks(new FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentViewCreated(@NonNull FragmentManager manager, @NonNull Fragment fragment, @NonNull View view, @Nullable Bundle state) {
                unblockFocus(view);
            }

            @Override
            public void onFragmentStarted(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
                if (!(fragment instanceof DialogFragment)) return;
                Dialog dialog = ((DialogFragment) fragment).getDialog();
                if (dialog != null && dialog.getWindow() != null) watch(dialog.getWindow());
                if (dialog instanceof BottomSheetDialog) {
                    // Aperto a metà, il focus scenderebbe su voci fuori schermo
                    BottomSheetBehavior<?> behavior = ((BottomSheetDialog) dialog).getBehavior();
                    behavior.setSkipCollapsed(true);
                    behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                }
            }
        }, true);
    }

    /** Toolbar e AppBarLayout rifiutano il focus se il dispositivo dichiara un touchscreen, come fanno alcuni box TV. */
    private static void unblockFocus(View view) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        group.setTouchscreenBlocksFocus(false);
        // Un elenco ancora vuoto prenderebbe la selezione senza mostrarla: la prendono solo le sue righe
        if (group instanceof RecyclerView) group.setFocusable(false);
        for (int i = 0; i < group.getChildCount(); i++) unblockFocus(group.getChildAt(i));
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
            lastFocused = current;
            leftAt = SystemClock.uptimeMillis();
        }
        if (current != null) {
            current.getOverlay().remove(ring);
            current.removeOnLayoutChangeListener(resize);
            current = null;
        }
        if (currentList != null) {
            currentList.setSelector(new ColorDrawable(Color.TRANSPARENT));
            currentList = null;
        }
        if (view == null) return;

        // Nei dialoghi il primo focus va al contenitore dei pulsanti: si passa subito al suo primo elemento
        if (view instanceof ScrollView) {
            for (View inner : view.getFocusables(View.FOCUS_DOWN)) {
                if (inner != view && inner.requestFocus()) return;
            }
        }

        fitHeaderTo(view);
        showPageOf(view);
        // Al cambio pagina ViewPager2 toglie il focus, che salterebbe in cima alla schermata
        if (!view.isFocused()) view.requestFocus();
        // Nel frattempo il bordo può essere già stato messo da una chiamata annidata
        if (current != null || !view.isFocused()) return;
        if (view instanceof EditText || view instanceof RecyclerView || view instanceof NestedScrollView || view instanceof ViewPager2 || view instanceof TvContent) return;

        int color = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface, Color.WHITE);
        ring = new GradientDrawable();
        ring.setStroke(dp(view, STROKE_DP), color);
        ring.setColor(ColorUtils.setAlphaComponent(color, 0x1F));
        if (view instanceof AbsListView) {
            // Negli elenchi dei dialoghi il focus resta alla lista: il bordo va sulla voce, non attorno a tutto
            ring.setCornerRadius(dp(view, CORNER_DP));
            currentList = (AbsListView) view;
            currentList.setSelector(ring);
            return;
        }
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

    /** Entrando nell'elenco l'intestazione si richiude, altrimenti le ultime righe restano sotto il bordo dello schermo. */
    private static void fitHeaderTo(View view) {
        View child = view;
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent instanceof CoordinatorLayout) {
                CoordinatorLayout layout = (CoordinatorLayout) parent;
                for (int i = 0; i < layout.getChildCount(); i++) {
                    if (layout.getChildAt(i) instanceof AppBarLayout) ((AppBarLayout) layout.getChildAt(i)).setExpanded(child == layout.getChildAt(i), true);
                }
                return;
            }
            child = (View) parent;
        }
    }

    /** ViewPager2 non segue il focus da solo: porta in vista la pagina dell'elemento scelto. */
    private void showPageOf(View view) {
        View child = view;
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent instanceof RecyclerView && parent.getParent() instanceof ViewPager2) {
                ViewPager2 pager = (ViewPager2) parent.getParent();
                keepFocusOnPageChange(pager);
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

    /**
     * Quando cambia pagina ViewPager2 chiama clearFocus() e il focus salta in cima alla schermata:
     * se è appena uscito dal pager per questo motivo, torna sull'elemento scelto.
     */
    private void keepFocusOnPageChange(ViewPager2 pager) {
        if (pager.getTag(R.id.tv_focus_watcher) != null) return;
        pager.setTag(R.id.tv_focus_watcher, this);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                View view = lastFocused;
                if (view == null || pager.hasFocus() || SystemClock.uptimeMillis() - leftAt > FOCUS_STOLEN_MS) return;
                RecyclerView pages = (RecyclerView) pager.getChildAt(0);
                View page = pages.findContainingItemView(view);
                if (page != null && pages.getChildAdapterPosition(page) == position) view.requestFocus();
            }
        });
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
