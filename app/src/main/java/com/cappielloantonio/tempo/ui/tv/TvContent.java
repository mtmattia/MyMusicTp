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
import androidx.core.widget.NestedScrollView;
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
    private static final long RESTORE_MS = 4000;
    private static final long GIVE_UP_MS = 8000;
    private static final long RETRY_MS = 100;
    private static final long KEY_MS = 400;

    private final Map<String, List<Integer>> savedPaths = new HashMap<>();
    private List<Integer> currentPath;
    private View currentView;
    private String currentEntry;
    private long lastKeyAt;
    private boolean keyRepeated;

    private boolean pending;
    private List<Integer> pendingPath;
    private long pendingSince;
    private final Runnable retry = this::tryFocus;

    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = (oldFocus, newFocus) -> {
        if (newFocus == this || isMenuOpen()) return;
        // Quando un elenco si svuota oldFocus arriva nullo: l'elemento lasciato va ricordato qui
        View left = currentView;
        List<Integer> path = currentPath;
        if (newFocus != null && isInside(newFocus) && !pending) select(newFocus);
        // Se la lista si è ricaricata l'elemento selezionato è sparito, senza che si sia premuto nulla:
        // la selezione, ovunque sia finita, torna nello stesso posto
        if (left == null || left == newFocus || path == null || pending || SystemClock.uptimeMillis() - lastKeyAt < KEY_MS) return;
        String entry = currentEntry;
        post(() -> {
            // La lista riusa le sue viste: quella di prima può essere ancora lì, ma per un'altra riga
            boolean gone = !left.isAttachedToWindow() || !path.equals(pathOf(left));
            if (!pending && gone && entry != null && entry.equals(currentEntry)) expectFocus(path);
        });
    };

    private final Runnable keepVisible = this::showFocused;
    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::showFocused;

    public TvContent(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
        stopWaiting();
        removeCallbacks(keepVisible);
        super.onDetachedFromWindow();
    }

    /** Le righe caricate sopra spingono in basso l'elemento selezionato: la pagina lo segue. */
    private void showFocused() {
        if (pending || SystemClock.uptimeMillis() - lastKeyAt < KEY_MS) return;
        View focused = findFocus();
        if (focused == null || focused.getHeight() == 0) return;
        Rect visible = new Rect();
        boolean shown = focused.getGlobalVisibleRect(visible);
        if (!shown || visible.height() < Math.min(focused.getHeight(), getHeight() / 2))
            focused.requestRectangleOnScreen(new Rect(0, 0, focused.getWidth(), focused.getHeight()), true);
    }

    /** Da chiamare per ogni tasto: se la persona si sta già muovendo, la selezione non va toccata. */
    public void onKey(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return;
        keyRepeated = event.getRepeatCount() > 0;
        stopWaiting();
        // Contano solo le frecce: dopo Indietro la pagina si ricarica e la selezione va seguita
        int code = event.getKeyCode();
        if (code < KeyEvent.KEYCODE_DPAD_UP || code > KeyEvent.KEYCODE_DPAD_RIGHT) return;
        lastKeyAt = SystemClock.uptimeMillis();
        // Se le righe si sono spostate mentre si premeva, si controlla a tasti fermi
        removeCallbacks(keepVisible);
        postDelayed(keepVisible, KEY_MS + 100);
    }

    public void onDestinationChanged(NavController controller, NavDestination destination) {
        if (destination instanceof FloatingWindow) return;
        NavBackStackEntry entry = controller.getCurrentBackStackEntry();
        if (entry == null || entry.getId().equals(currentEntry)) return;

        // Le viste della pagina lasciata ci sono ancora: il cambio avviene subito dopo
        if (currentEntry != null && currentPath != null) savedPaths.put(currentEntry, currentPath);
        currentEntry = entry.getId();
        currentPath = null;
        currentView = null;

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

    private void select(View view) {
        currentView = view;
        currentPath = pathOf(view);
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
            select(target);
            // Es. "Riproduzione casuale" dell'artista si abilita quando arrivano i brani: se intanto
            // non si preme nulla, la selezione ci passa
            if (!restoring && waited < GIVE_UP_MS && followsDisabledButton(target)) postDelayed(retry, RETRY_MS);
            else stopWaiting();
        } else {
            postDelayed(retry, RETRY_MS);
        }
    }

    /**
     * Dalla barra del brano si entra sempre nella pagina, anche quando i suoi
     * pochi elementi non sono allineati (es. le Impostazioni in Download vuota).
     */
    @Nullable
    View enterFrom(View focused, @Nullable View found) {
        if (found != null && found != focused && isInside(found) && !isEmptyContainer(found)) return found;
        View first = firstOfPage(true);
        return first != null ? first : found;
    }

    /** Su dalla barra del brano in corso: true se la selezione è passata alla pagina. */
    public boolean enterFromPlayerBar(View focused) {
        View target = enterFrom(focused, focused.focusSearch(FOCUS_UP));
        return target != null && isInside(target) && target.requestFocus(FOCUS_UP);
    }

    /** Il pulsante principale (Riproduci) se c'è, altrimenti il primo elemento sotto la barra in alto. */
    private View firstOfPage(boolean acceptToolbar) {
        ArrayList<View> views = new ArrayList<>();
        addFocusables(views, FOCUS_DOWN, FOCUSABLES_ALL);
        View first = null;
        for (View view : views) {
            // "Riorganizza" sta in fondo alla Home, ma finché le righe non sono caricate è il solo elemento
            if (view == this || view.getWidth() == 0 || view instanceof RecyclerView || view instanceof NestedScrollView
                    || view.getId() == R.id.home_sector_rearrangement_button || isInToolbar(view)) continue;
            if (view instanceof Button && !(view instanceof CompoundButton) && view.getGlobalVisibleRect(new Rect())) return view;
            if (first == null) first = view;
        }
        return first != null || !acceptToolbar || views.isEmpty() || views.get(0) == this ? first : views.get(0);
    }

    private static boolean followsDisabledButton(View view) {
        if (!(view instanceof Button)) return false;
        ViewGroup row = (ViewGroup) view.getParent();
        for (int i = 0; i < row.indexOfChild(view); i++) {
            View child = row.getChildAt(i);
            if (child instanceof Button && child.isShown() && !child.isEnabled()) return true;
        }
        return false;
    }

    /** Elenco o pagina ancora senza elementi: selezionandolo non si vedrebbe nulla. */
    private static boolean isEmptyContainer(View view) {
        return view instanceof NestedScrollView || (view instanceof RecyclerView && ((RecyclerView) view).getChildCount() == 0);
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
        while (child != null && child != this) {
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

    private boolean isMenuOpen() {
        TvMenu menu = getRootView().findViewById(R.id.tv_menu);
        return menu != null && menu.isOpen();
    }

    /** Tenendo premuto sinistra si arriva a inizio riga: per il menu serve una pressione in più. */
    private View openMenu(View focused) {
        View item = keyRepeated ? null : ((TvMenu) getRootView().findViewById(R.id.tv_menu)).open();
        return item != null ? item : focused;
    }

    /** Come FocusFinder, ma a destra e a sinistra non salta a elementi di un'altra riga. */
    static View find(ViewGroup root, View focused, int direction) {
        View next = FocusFinder.getInstance().findNextFocus(root, focused, direction);
        while (next != null && isEmptyContainer(next)) {
            // Copre gli elementi veri della pagina (es. "nascondi la sezione" in Podcast): si cerca oltre
            next.setFocusable(false);
            next = FocusFinder.getInstance().findNextFocus(root, focused, direction);
        }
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
