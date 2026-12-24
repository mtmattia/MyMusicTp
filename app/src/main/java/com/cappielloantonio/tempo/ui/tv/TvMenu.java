package com.cappielloantonio.tempo.ui.tv;

import android.content.Context;
import android.util.AttributeSet;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.cappielloantonio.tempo.R;
import com.cappielloantonio.tempo.ui.view.CoverSlideshowView;

import java.util.ArrayList;
import java.util.List;

/**
 * Menu a scomparsa su TV: si apre con il tasto sinistra dal bordo della pagina, con le tre sezioni
 * e le impostazioni principali. Si chiude con destra o Indietro.
 */
public class TvMenu extends FrameLayout {
    public interface Listener {
        void onSectionChosen(int menuId);

        void onMenuOpened(boolean open);
    }

    private static final int[] TILES = {R.id.tv_menu_home, R.id.tv_menu_library, R.id.tv_menu_download};
    private static final int[] COVERS = {R.id.tv_menu_home_cover, R.id.tv_menu_library_cover, R.id.tv_menu_download_cover};
    private static final int[] SECTIONS = {R.id.homeFragment, R.id.libraryFragment, R.id.downloadFragment};
    private static final long SLIDE_MS = 180;

    private final List<String> covers = new ArrayList<>();
    private Listener listener;
    private View origin;
    private boolean available;
    private int section = R.id.homeFragment;

    public TvMenu(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        setOnClickListener(v -> close());
        for (int i = 0; i < TILES.length; i++) {
            int id = SECTIONS[i];
            findViewById(TILES[i]).setOnClickListener(v -> {
                if (listener != null) listener.onSectionChosen(id);
            });
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Non disponibile dove non c'è nulla da navigare: accesso e impostazioni. */
    public void setAvailable(boolean available) {
        this.available = available;
        if (!available) close();
    }

    public boolean isOpen() {
        return getVisibility() == VISIBLE;
    }

    public void setSection(int menuId) {
        section = menuId;
        for (int i = 0; i < TILES.length; i++) findViewById(TILES[i]).setActivated(SECTIONS[i] == menuId);
    }

    /** Immagini dell'artista in ascolto, che scorrono dietro alle caselle. */
    public void setCovers(List<String> coverIds) {
        if (covers.equals(coverIds)) return;
        covers.clear();
        covers.addAll(coverIds);
        if (isOpen()) showCovers();
    }

    private void showCovers() {
        for (int i = 0; i < COVERS.length; i++) {
            // Ogni casella parte da un'immagine diversa
            List<String> shifted = new ArrayList<>();
            for (int j = 0; j < covers.size(); j++) shifted.add(covers.get((i + j) % covers.size()));
            ((CoverSlideshowView) findViewById(COVERS[i])).setCovers(shifted);
        }
    }

    /** Apre il menu e restituisce la casella da selezionare, null se qui il menu non c'è. */
    @Nullable
    View open() {
        if (!available) return null;
        if (!isOpen()) {
            origin = getRootView().findFocus();
            setVisibility(VISIBLE);
            showCovers();
            View panel = findViewById(R.id.tv_menu_panel);
            panel.setTranslationX(-panel.getLayoutParams().width);
            panel.animate().translationX(0).setDuration(SLIDE_MS).setInterpolator(new DecelerateInterpolator());
            if (listener != null) listener.onMenuOpened(true);
        }
        for (int i = 0; i < TILES.length; i++) {
            if (SECTIONS[i] == section) return findViewById(TILES[i]);
        }
        return findViewById(TILES[0]);
    }

    public void openAndFocus() {
        View tile = open();
        if (tile != null) tile.requestFocus();
    }

    /** Chiude e torna sull'elemento da cui si era partiti. */
    public void close() {
        if (!isOpen()) return;
        TvContent content = getRootView().findViewById(R.id.tv_content);
        boolean back = origin != null && origin.isAttachedToWindow() && origin.isShown() && origin.requestFocus();
        if (!back) content.focusPage();
        hide();
    }

    /** Chiude dopo aver scelto una sezione: la selezione passa alla pagina appena aperta. */
    public void closeToPage() {
        if (!isOpen()) return;
        ((TvContent) getRootView().findViewById(R.id.tv_content)).focusPage();
        hide();
    }

    private void hide() {
        origin = null;
        findViewById(R.id.tv_menu_panel).animate().cancel();
        setVisibility(GONE);
        // Le animazioni girano solo a menu aperto
        for (int id : COVERS) ((CoverSlideshowView) findViewById(id)).clear();
        if (listener != null) listener.onMenuOpened(false);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return super.dispatchKeyEvent(event);
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT && event.getAction() == KeyEvent.ACTION_DOWN) close();
        return true;
    }

    /** Su e giù restano dentro il menu. */
    @Override
    public View focusSearch(View focused, int direction) {
        View next = FocusFinder.getInstance().findNextFocus((ViewGroup) findViewById(R.id.tv_menu_panel), focused, direction);
        return next != null ? next : focused;
    }
}
