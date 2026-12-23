package com.cappielloantonio.tempo.ui.tv;

import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.navigation.FloatingWindow;
import androidx.navigation.NavBackStackEntry;
import androidx.navigation.NavController;
import androidx.navigation.NavDestination;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.cappielloantonio.tempo.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Area delle pagine su TV. Aprendo una pagina la selezione parte dal contenuto, tornando indietro
 * riparte dall'elemento lasciato, e la freccia sinistra dal bordo apre il menu.
 */
public class TvContent extends FrameLayout {
    private static final long RESTORE_MS = 2500;
    private static final long GIVE_UP_MS = 8000;
    private static final long RETRY_MS = 100;
    private static final long KEY_MS = 400;

    private final Map<String, List<Integer>> savedPaths = new HashMap<>();
    private List<Integer> currentPath;
    private String currentEntry;
    private long lastKeyAt;
    private boolean keyRepeated;

    private boolean pending;
    private List<Integer> pendingPath;
    private long pendingSince;
    private final Runnable retry = this::tryFocus;

    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = (oldFocus, newFocus) -> {
        if (newFocus == this) return;
        if (newFocus != null && isInside(newFocus)) {
            if (!pending) currentPath = pathOf(newFocus);
            return;
        }
        // La lista si è ricaricata e l'elemento selezionato è sparito, senza che si sia premuto nulla
        if (oldFocus == null || pending || SystemClock.uptimeMillis() - lastKeyAt < KEY_MS) return;
        List<Integer> path = currentPath;
        post(() -> {
            if (!pending && path != null && !hasFocus() && !oldFocus.isAttachedToWindow()) expectFocus(path);
        });
    };

    public TvContent(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        stopWaiting();
        super.onDetachedFromWindow();
    }

    /** Da chiamare per ogni tasto: se la persona si sta già muovendo, la selezione non va toccata. */
    public void onKey(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return;
        lastKeyAt = SystemClock.uptimeMillis();
        keyRepeated = event.getRepeatCount() > 0;
        stopWaiting();
    }

    public void onDestinationChanged(NavController controller, NavDestination destination) {
        if (destination instanceof FloatingWindow) return;
        NavBackStackEntry entry = controller.getCurrentBackStackEntry();
        if (entry == null || entry.getId().equals(currentEntry)) return;

        // Le viste della pagina lasciata ci sono ancora: il cambio avviene subito dopo
        if (currentEntry != null && currentPath != null) savedPaths.put(currentEntry, currentPath);
        currentEntry = entry.getId();
        currentPath = null;

        expectFocus(savedPaths.remove(currentEntry));
    }

    /**
     * Porta la selezione all'inizio della pagina visibile appena è pronta. Nel frattempo la tiene
     * questo contenitore: su un elemento della pagina lasciata il ViewPager2 tornerebbe indietro.
     */
    public void focusPage() {
        setFocusable(true);
        setFocusableInTouchMode(true);
        requestFocus();
        expectFocus(null);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, @Nullable Rect previous) {
        super.onFocusChanged(gainFocus, direction, previous);
        if (!gainFocus) post(() -> {
            if (!isFocused()) setFocusable(false);
        });
    }

    private void expectFocus(@Nullable List<Integer> path) {
        stopWaiting();
        pending = true;
        pendingPath = path;
        pendingSince = SystemClock.uptimeMillis();
        // Un attimo di attesa: prima il Navigation Component sostituisce la pagina
        postDelayed(retry, RETRY_MS);
    }

    private void stopWaiting() {
        pending = false;
        pendingPath = null;
        removeCallbacks(retry);
    }

    private void tryFocus() {
        if (!pending) return;
        long waited = SystemClock.uptimeMillis() - pendingSince;
        boolean restoring = pendingPath != null && waited < RESTORE_MS;
        View target = restoring ? resolve(pendingPath) : firstOfPage(waited >= GIVE_UP_MS);

        // Player o finestra aperti sopra: il focus è loro
        boolean blocked = getChildCount() > 0
                && ((ViewGroup) getChildAt(0)).getDescendantFocusability() == FOCUS_BLOCK_DESCENDANTS;
        if (blocked || waited > GIVE_UP_MS + RESTORE_MS) {
            stopWaiting();
        } else if (target != null && target.requestFocus()) {
            stopWaiting();
            currentPath = pathOf(target);
        } else {
            postDelayed(retry, RETRY_MS);
        }
    }

    /** Il pulsante principale (Riproduci) se c'è, altrimenti il primo elemento sotto la barra in alto. */
    private View firstOfPage(boolean acceptToolbar) {
        ArrayList<View> views = new ArrayList<>();
        addFocusables(views, FOCUS_DOWN, FOCUSABLES_ALL);
        View first = null;
        for (View view : views) {
            if (view == this || view.getWidth() == 0 || view instanceof RecyclerView || isInToolbar(view)) continue;
            if (view instanceof Button && !(view instanceof CompoundButton)) return view;
            if (first == null) first = view;
        }
        return first != null || !acceptToolbar || views.isEmpty() || views.get(0) == this ? first : views.get(0);
    }

    private static boolean isInToolbar(View view) {
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent instanceof Toolbar) return true;
        }
        return false;
    }

    private boolean isInside(View view) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == this) return true;
        }
        return false;
    }

    /** Strada fino all'elemento: posizione nelle liste, indice negli altri contenitori. */
    private List<Integer> pathOf(View view) {
        List<Integer> path = new ArrayList<>();
        View child = view;
        while (child != this) {
            ViewParent parent = child.getParent();
            if (!(parent instanceof ViewGroup)) return null;
            int step = parent instanceof RecyclerView
                    ? ((RecyclerView) parent).getChildAdapterPosition(child)
                    : ((ViewGroup) parent).indexOfChild(child);
            if (step < 0) return null;
            path.add(step);
            child = (View) parent;
        }
        Collections.reverse(path);
        return path;
    }

    private View resolve(List<Integer> path) {
        View view = this;
        for (int step : path) {
            if (!(view instanceof ViewGroup)) return null;
            if (view instanceof RecyclerView) {
                RecyclerView list = (RecyclerView) view;
                if (list.getParent() instanceof ViewPager2 && ((ViewPager2) list.getParent()).getCurrentItem() != step) return null;
                RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(step);
                if (holder == null) {
                    if (list.getAdapter() != null && step < list.getAdapter().getItemCount()) list.scrollToPosition(step);
                    return null;
                }
                view = holder.itemView;
            } else {
                view = ((ViewGroup) view).getChildAt(step);
            }
            if (view == null) return null;
        }
        return view.isFocusable() && view.isShown() ? view : null;
    }

    @Override
    public View focusSearch(View focused, int direction) {
        if (focused == this) {
            View first = firstOfPage(true);
            return first != null ? first : direction == FOCUS_LEFT ? openMenu(focused) : focused;
        }
        if (!isInside(focused)) return super.focusSearch(focused, direction);
        View next = find(this, focused, direction);
        if (next != null) return next;
        if (direction == FOCUS_LEFT) {
            return openMenu(focused);
        }
        if (direction == FOCUS_DOWN) {
            // Sotto le pagine c'è solo la barra del brano in corso
            View bar = getRootView().findViewById(R.id.player_header_layout);
            ViewGroup sheet = getRootView().findViewById(R.id.player_bottom_sheet);
            boolean reachable = bar != null && bar.isShown() && sheet.getDescendantFocusability() != FOCUS_BLOCK_DESCENDANTS;
            return reachable ? bar : focused;
        }
        return direction == FOCUS_UP || direction == FOCUS_RIGHT ? focused : super.focusSearch(focused, direction);
    }

    /** Tenendo premuto sinistra si arriva a inizio riga: per il menu serve una pressione in più. */
    private View openMenu(View focused) {
        View item = keyRepeated ? null : ((TvMenu) getRootView().findViewById(R.id.tv_menu)).open();
        return item != null ? item : focused;
    }

    /** Come FocusFinder, ma a destra e a sinistra non salta a elementi di un'altra riga. */
    static View find(ViewGroup root, View focused, int direction) {
        View next = FocusFinder.getInstance().findNextFocus(root, focused, direction);
        if (next == null || next == focused) return null;
        if (direction != FOCUS_LEFT && direction != FOCUS_RIGHT) return next;
        int chosen = direction == FOCUS_LEFT ? focused.getNextFocusLeftId() : focused.getNextFocusRightId();
        if (chosen == next.getId() && chosen != NO_ID) return next;

        Rect from = new Rect();
        Rect to = new Rect();
        focused.getDrawingRect(from);
        next.getDrawingRect(to);
        ViewGroup window = (ViewGroup) focused.getRootView();
        window.offsetDescendantRectToMyCoords(focused, from);
        window.offsetDescendantRectToMyCoords(next, to);
        return from.top < to.bottom && to.top < from.bottom ? next : null;
    }
}
