package com.cappielloantonio.tempo.ui.activity;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.core.splashscreen.SplashScreen;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.NavigationUI;

import com.cappielloantonio.tempo.App;
import com.cappielloantonio.tempo.BuildConfig;
import com.cappielloantonio.tempo.R;
import com.cappielloantonio.tempo.databinding.ActivityMainBinding;
import com.cappielloantonio.tempo.github.utils.AppUpdater;
import com.cappielloantonio.tempo.github.utils.UpdateUtil;
import com.cappielloantonio.tempo.service.MediaManager;
import com.cappielloantonio.tempo.ui.activity.base.BaseActivity;
import com.cappielloantonio.tempo.ui.dialog.ConnectionAlertDialog;
import com.cappielloantonio.tempo.ui.dialog.GithubTempoUpdateDialog;
import com.cappielloantonio.tempo.subsonic.RetrofitClient;
import com.cappielloantonio.tempo.subsonic.offline.ServerStatus;
import com.cappielloantonio.tempo.ui.dialog.ServerUnreachableDialog;
import com.cappielloantonio.tempo.ui.fragment.PlayerBottomSheetFragment;
import com.cappielloantonio.tempo.ui.tv.TvContent;
import com.cappielloantonio.tempo.ui.tv.TvFocus;
import com.cappielloantonio.tempo.ui.tv.TvMenu;
import com.cappielloantonio.tempo.ui.tv.TvMenuSettingsFragment;
import com.cappielloantonio.tempo.ui.tv.TvUtil;
import com.cappielloantonio.tempo.util.ConnectivityStatusMonitor;
import com.cappielloantonio.tempo.util.Constants;
import com.cappielloantonio.tempo.util.Preferences;
import com.cappielloantonio.tempo.viewmodel.MainViewModel;
import com.cappielloantonio.tempo.subsonic.models.AlbumID3;
import com.cappielloantonio.tempo.subsonic.models.ArtistWithAlbumsID3;
import com.cappielloantonio.tempo.subsonic.models.Child;
import com.cappielloantonio.tempo.repository.AlbumRepository;
import com.cappielloantonio.tempo.repository.ArtistRepository;
import com.cappielloantonio.tempo.viewmodel.PlayerBottomSheetViewModel;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.color.DynamicColors;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.Objects;
import java.util.concurrent.ExecutionException;

@UnstableApi
public class MainActivity extends BaseActivity {
    private static final String TAG = "MainActivityLogs";

    public ActivityMainBinding bind;
    private MainViewModel mainViewModel;

    private FragmentManager fragmentManager;
    private NavHostFragment navHostFragment;
    private NavigationBarView bottomNavigationView;
    public NavController navController;
    private BottomSheetBehavior bottomSheetBehavior;

    private ConnectivityStatusMonitor connectivityStatusMonitor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        DynamicColors.applyToActivityIfAvailable(this);

        super.onCreate(savedInstanceState);

        bind = ActivityMainBinding.inflate(getLayoutInflater());
        View view = bind.getRoot();
        setContentView(view);
        TvFocus.install(this);
        com.cappielloantonio.tempo.util.CrashReporter.showIfPending(this);

        mainViewModel = new ViewModelProvider(this).get(MainViewModel.class);

        connectivityStatusMonitor = new ConnectivityStatusMonitor(this, this::onConnectivityChanged);
        connectivityStatusReceiverManager(true);

        observeServerStatus();

        init();
        getOnBackPressedDispatcher().addCallback(this, backPressedCallback);
        checkConnectionType();
        getOpenSubsonicExtensions();
        checkTempoUpdate();
    }

    @Override
    protected void onStart() {
        super.onStart();
        initService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        pingServer();
        scheduleServerRetry();
        AppUpdater.resumePendingInstall(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        pingRetryHandler.removeCallbacks(serverRetry);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        connectivityStatusReceiverManager(false);
        pingRetryHandler.removeCallbacksAndMessages(null);
        bind = null;
    }

    private final OnBackPressedCallback backPressedCallback = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            if (bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                PlayerBottomSheetFragment player = (PlayerBottomSheetFragment) getSupportFragmentManager().findFragmentByTag("PlayerBottomSheet");
                if (TvUtil.isTv(MainActivity.this) && player != null && player.isQueuePageVisible()) {
                    player.goToPlayerPage();
                } else {
                    collapseBottomSheetDelayed();
                }
            } else {
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        }
    };

    public void init() {
        fragmentManager = getSupportFragmentManager();

        initBottomSheet();
        initNavigation();

        if (Preferences.getPassword() != null || (Preferences.getToken() != null && Preferences.getSalt() != null)) {
            goFromLogin();
        } else {
            goToLogin();
        }
    }

    // BOTTOM SHEET/NAVIGATION
    private void initBottomSheet() {
        bottomSheetBehavior = BottomSheetBehavior.from(findViewById(R.id.player_bottom_sheet));
        bottomSheetBehavior.addBottomSheetCallback(bottomSheetCallback);
        fragmentManager.beginTransaction().replace(R.id.player_bottom_sheet, new PlayerBottomSheetFragment(), "PlayerBottomSheet").commit();

        checkBottomSheetAfterStateChanged();
    }

    /**
     * Col telecomando il focus deve restare su ciò che si vede: nel player quando è aperto,
     * altrimenti nella pagina e nella barra del brano in corso.
     */
    private void updateTvFocus(int sheetState) {
        if (bind == null || !TvUtil.isTv(this)) return;

        PlayerBottomSheetFragment player = (PlayerBottomSheetFragment) getSupportFragmentManager().findFragmentByTag("PlayerBottomSheet");
        View body = player != null ? player.getPlayerBody() : null;

        if (sheetState == BottomSheetBehavior.STATE_EXPANDED && body != null) {
            // Registrato per ultimo ha la precedenza: Indietro deve chiudere il player, non cambiare la pagina sotto
            backPressedCallback.remove();
            getOnBackPressedDispatcher().addCallback(this, backPressedCallback);
            bind.playerBottomSheet.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            ((ViewGroup) body).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            View playPause = body.findViewById(R.id.exo_play_pause);
            if (playPause != null) playPause.requestFocus();
            bind.navHostFragment.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            bottomNavigationView.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        } else if (sheetState == BottomSheetBehavior.STATE_COLLAPSED || sheetState == BottomSheetBehavior.STATE_HIDDEN) {
            boolean collapsed = sheetState == BottomSheetBehavior.STATE_COLLAPSED;
            // La pagina finisce sopra la barra del brano, che altrimenti copre l'elemento selezionato
            ViewGroup.MarginLayoutParams page = (ViewGroup.MarginLayoutParams) bind.navHostFragment.getLayoutParams();
            int barHeight = collapsed ? getResources().getDimensionPixelSize(R.dimen.bottom_sheet_behavior_peek_height) : 0;
            if (page.bottomMargin != barHeight) {
                page.bottomMargin = barHeight;
                bind.navHostFragment.setLayoutParams(page);
            }
            boolean hadFocus = bind.playerBottomSheet.hasFocus();
            bind.navHostFragment.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            bottomNavigationView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            if (hadFocus && collapsed && player != null) player.getPlayerHeader().requestFocus();
            else if (hadFocus) bind.navHostFragment.requestFocus();
            if (body != null) ((ViewGroup) body).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            bind.playerBottomSheet.setDescendantFocusability(collapsed ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
    }

    public void setBottomSheetInPeek(Boolean isVisible) {
        updateTvFocus(isVisible ? BottomSheetBehavior.STATE_COLLAPSED : BottomSheetBehavior.STATE_HIDDEN);
        if (isVisible) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
        }
    }

    public void setBottomSheetVisibility(boolean visibility) {
        if (visibility) {
            findViewById(R.id.player_bottom_sheet).setVisibility(View.VISIBLE);
        } else {
            findViewById(R.id.player_bottom_sheet).setVisibility(View.GONE);
        }
    }

    private void checkBottomSheetAfterStateChanged() {
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable runnable = () -> setBottomSheetInPeek(mainViewModel.isQueueLoaded());
        handler.postDelayed(runnable, 100);
    }

    public void collapseBottomSheetDelayed() {
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable runnable = () -> bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        handler.postDelayed(runnable, 100);
    }

    public boolean isBottomSheetExpanded() {
        return bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED;
    }

    public void expandBottomSheet() {
        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    public void setBottomSheetDraggableState(Boolean isDraggable) {
        bottomSheetBehavior.setDraggable(isDraggable);
    }

    private final BottomSheetBehavior.BottomSheetCallback bottomSheetCallback =
            new BottomSheetBehavior.BottomSheetCallback() {
                int navigationHeight;

                @Override
                public void onStateChanged(@NonNull View view, int state) {
                    PlayerBottomSheetFragment playerBottomSheetFragment = (PlayerBottomSheetFragment) getSupportFragmentManager().findFragmentByTag("PlayerBottomSheet");

                    switch (state) {
                        case BottomSheetBehavior.STATE_HIDDEN:
                            resetMusicSession();
                            break;
                        case BottomSheetBehavior.STATE_COLLAPSED:
                            if (playerBottomSheetFragment != null) {
                                playerBottomSheetFragment.goBackToFirstPage();
                                setPlayerBodyAlpha(playerBottomSheetFragment, 0f);
                            }
                            break;
                        case BottomSheetBehavior.STATE_EXPANDED:
                            setPlayerBodyAlpha(playerBottomSheetFragment, 1f);
                            break;
                        case BottomSheetBehavior.STATE_SETTLING:
                        case BottomSheetBehavior.STATE_DRAGGING:
                        case BottomSheetBehavior.STATE_HALF_EXPANDED:
                            break;
                    }
                    updateTvFocus(state);
                }

                @Override
                public void onSlide(@NonNull View view, float slideOffset) {
                    animateBottomSheet(slideOffset);
                    animateBottomNavigation(slideOffset, navigationHeight);
                }
            };

    private void animateBottomSheet(float slideOffset) {
        PlayerBottomSheetFragment playerBottomSheetFragment = (PlayerBottomSheetFragment) getSupportFragmentManager().findFragmentByTag("PlayerBottomSheet");
        if (playerBottomSheetFragment != null) {
            float condensedSlideOffset = Math.max(0.0f, Math.min(0.2f, slideOffset - 0.2f)) / 0.2f;
            playerBottomSheetFragment.getPlayerHeader().setAlpha(1 - condensedSlideOffset);
            playerBottomSheetFragment.getPlayerHeader().setVisibility(condensedSlideOffset > 0.99 ? View.GONE : View.VISIBLE);
            setPlayerBodyAlpha(playerBottomSheetFragment, Math.max(0f, Math.min(1f, slideOffset * 3f)));
        }
    }

    private void setPlayerBodyAlpha(PlayerBottomSheetFragment fragment, float alpha) {
        if (fragment == null) return;
        View body = fragment.getPlayerBody();
        if (body != null) body.setAlpha(alpha);
    }

    private void animateBottomNavigation(float slideOffset, int navigationHeight) {
        // Su TV la barra non si vede
        if (slideOffset < 0 || TvUtil.isTv(this)) return;

        if (navigationHeight == 0) {
            // Floating nav: slide it out by its height plus the bottom margin
            navigationHeight = bind.bottomNavigation.getHeight();
            ViewGroup.LayoutParams lp = bind.bottomNavigation.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams)
                navigationHeight += ((ViewGroup.MarginLayoutParams) lp).bottomMargin;
        }

        float slideY = navigationHeight - navigationHeight * (1 - slideOffset);

        bind.bottomNavigation.setTranslationY(slideY);
    }

    private void initNavigation() {
        bottomNavigationView = findViewById(R.id.bottom_navigation);
        bottomNavigationView.setBackground(com.cappielloantonio.tempo.util.CoverPaletteUtil.glassDrawable(
                this, com.google.android.material.elevation.SurfaceColors.getColorForElevation(this, 8), 32));
        navHostFragment = (NavHostFragment) fragmentManager.findFragmentById(R.id.nav_host_fragment);
        navController = Objects.requireNonNull(navHostFragment).getNavController();

        /*
         * In questo modo intercetto il cambio schermata tramite navbar e se il bottom sheet è aperto,
         * lo chiudo
         */
        // Presente solo nel layout per TV
        tvContent = findViewById(R.id.tv_content);
        initTvMenu();

        navController.addOnDestinationChangedListener((controller, destination, arguments) -> {
            if (tvContent != null) {
                int page = destination.getId();
                boolean hasMenu = page != R.id.landingFragment && page != R.id.loginFragment && page != R.id.settingsFragment;
                tvMenu.setAvailable(hasMenu);
                findViewById(R.id.tv_menu_handle).setVisibility(hasMenu ? View.VISIBLE : View.GONE);
                tvContent.onDestinationChanged(controller, destination);
            }
            if (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED && (
                    destination.getId() == R.id.homeFragment ||
                            destination.getId() == R.id.libraryFragment ||
                            destination.getId() == R.id.downloadFragment)
            ) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        });

        // Home, Libreria e Download sono pagine affiancate (MainPagerFragment): la barra in basso
        // le fa scorrere invece di cambiare destinazione
        bottomNavigationView.setOnItemSelectedListener(item -> {
            if (selectingFromPager) return true;
            int id = item.getItemId();
            if (Objects.requireNonNull(navController.getCurrentDestination()).getId() != R.id.homeFragment) {
                com.cappielloantonio.tempo.ui.fragment.MainPagerFragment.setLastPageFor(id);
                if (!navController.popBackStack(R.id.homeFragment, false)) navController.navigate(R.id.homeFragment);
            } else if (mainPager != null) {
                mainPager.showPage(id);
            }
            return true;
        });
        bottomNavigationView.setOnItemReselectedListener(item -> {
            if (Objects.requireNonNull(navController.getCurrentDestination()).getId() != R.id.homeFragment) {
                com.cappielloantonio.tempo.ui.fragment.MainPagerFragment.setLastPageFor(item.getItemId());
                navController.popBackStack(R.id.homeFragment, false);
            }
        });
    }

    private TvContent tvContent;
    private TvMenu tvMenu;
    private String tvMenuArtist;

    private final OnBackPressedCallback closeTvMenu = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            tvMenu.close();
        }
    };

    private void initTvMenu() {
        tvMenu = findViewById(R.id.tv_menu);
        if (tvMenu == null) return;
        tvMenu.setListener(new TvMenu.Listener() {
            @Override
            public void onSectionChosen(int menuId) {
                boolean alreadyThere = Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.homeFragment
                        && bottomNavigationView.getSelectedItemId() == menuId;
                if (alreadyThere) {
                    tvMenu.close();
                    return;
                }
                bottomNavigationView.setSelectedItemId(menuId);
                tvMenu.setSection(menuId);
                tvMenu.closeToPage();
            }

            @Override
            public void onMenuOpened(boolean open) {
                closeTvMenu.remove();
                if (!open) return;
                // Registrato per ultimo ha la precedenza: Indietro chiude il menu
                getOnBackPressedDispatcher().addCallback(MainActivity.this, closeTvMenu);
                TvMenuSettingsFragment settings = (TvMenuSettingsFragment) fragmentManager.findFragmentById(R.id.tv_menu_settings);
                if (settings != null) settings.refresh();
                if (tvMenuArtist == null) setTvMenuArtist("", null);
            }
        });
        tvMenu.setSection(bottomNavigationView.getSelectedItemId());
    }

    /** Dietro alle caselle del menu: foto e copertine dell'artista in ascolto, o album a caso se non suona nulla. */
    public void setTvMenuArtist(@NonNull String artistId, String songCoverId) {
        if (tvMenu == null || artistId.equals(tvMenuArtist)) return;
        tvMenuArtist = artistId;
        if (songCoverId != null) tvMenu.setCovers(java.util.Collections.singletonList(songCoverId));

        if (artistId.isEmpty()) {
            new AlbumRepository().getAlbums("random", 9, null, null).observe(this, albums -> showTvMenuCovers(artistId, null, null, albums));
        } else {
            new ArtistRepository().getArtist(artistId).observe(this, artist -> {
                if (artist instanceof ArtistWithAlbumsID3) {
                    showTvMenuCovers(artistId, artist.getCoverArtId(), songCoverId, ((ArtistWithAlbumsID3) artist).getAlbums());
                }
            });
        }
    }

    private void showTvMenuCovers(String artistId, String artistCoverId, String songCoverId, java.util.List<AlbumID3> albums) {
        // Nel frattempo può essere partito un altro artista
        if (!artistId.equals(tvMenuArtist)) return;
        java.util.LinkedHashSet<String> covers = new java.util.LinkedHashSet<>();
        covers.add(artistCoverId);
        if (albums != null) for (AlbumID3 album : albums) covers.add(album.getCoverArtId());
        // La copertina del brano è di solito quella di un album, ma con un altro id: si vedrebbe doppia
        if (albums == null || albums.isEmpty()) covers.add(songCoverId);
        covers.remove(null);
        tvMenu.setCovers(new java.util.ArrayList<>(covers));
    }

    public void openTvSettings() {
        tvMenu.close();
        navController.navigate(R.id.settingsFragment);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (tvContent != null) {
            tvContent.onKey(event);
            // Dalla barra del brano in corso sinistra apre il menu, come dalle pagine
            PlayerBottomSheetFragment player = (PlayerBottomSheetFragment) fragmentManager.findFragmentByTag("PlayerBottomSheet");
            if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0 && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED
                    && player != null && player.getView() != null && player.getPlayerHeader().isFocused()) {
                tvMenu.openAndFocus();
                return true;
            }
            View bar = findViewById(R.id.player_header_layout);
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_UP
                    && bar != null && bar.hasFocus() && !isBottomSheetExpanded() && tvContent.enterFromPlayerBar(bar.findFocus())) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // Trascinamento orizzontale sulla barra in basso: muove Home / Libreria / Download
    private float navDownX;
    private float navLastX;
    private boolean navTracking = false;
    private boolean navDragging = false;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (bottomNavigationView == null || mainPager == null || bottomNavigationView.getVisibility() != View.VISIBLE
                || navController == null || navController.getCurrentDestination() == null
                || navController.getCurrentDestination().getId() != R.id.homeFragment) {
            return super.dispatchTouchEvent(ev);
        }

        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN: {
                int[] loc = new int[2];
                bottomNavigationView.getLocationOnScreen(loc);
                navTracking = ev.getRawY() >= loc[1] && ev.getRawY() <= loc[1] + bottomNavigationView.getHeight();
                navDragging = false;
                navDownX = navLastX = ev.getRawX();
                break;
            }
            case android.view.MotionEvent.ACTION_MOVE: {
                if (!navTracking) break;
                float x = ev.getRawX();
                if (!navDragging) {
                    int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
                    if (Math.abs(x - navDownX) > slop && mainPager.beginDrag()) {
                        navDragging = true;
                        navLastX = x;
                        // Il tocco diventa un trascinamento: annulla il tocco sui pulsanti
                        android.view.MotionEvent cancel = android.view.MotionEvent.obtain(ev);
                        cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                }
                if (navDragging) {
                    float itemWidth = bottomNavigationView.getWidth() / 3f;
                    mainPager.dragBy(x - navLastX, itemWidth);
                    navLastX = x;
                    return true;
                }
                break;
            }
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = navDragging;
                navTracking = false;
                navDragging = false;
                if (wasDragging) {
                    mainPager.endDrag();
                    return true;
                }
                break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private com.cappielloantonio.tempo.ui.fragment.MainPagerFragment mainPager;
    private boolean selectingFromPager = false;

    public void setMainPager(com.cappielloantonio.tempo.ui.fragment.MainPagerFragment pager) {
        mainPager = pager;
    }

    /** La pagina è cambiata col dito: aggiorna la voce evidenziata in basso. */
    public void setBottomNavigationSelected(int menuId) {
        if (tvMenu != null) tvMenu.setSection(menuId);
        if (bottomNavigationView.getSelectedItemId() == menuId) return;
        selectingFromPager = true;
        bottomNavigationView.setSelectedItemId(menuId);
        selectingFromPager = false;
    }

    public void setBottomNavigationBarVisibility(boolean visibility) {
        // Su TV al suo posto c'è il menu a scomparsa
        if (tvMenu != null) return;
        if (visibility) {
            bottomNavigationView.setVisibility(View.VISIBLE);
        } else {
            bottomNavigationView.setVisibility(View.GONE);
        }
    }

    private void initService() {
        MediaManager.check(getMediaBrowserListenableFuture());

        getMediaBrowserListenableFuture().addListener(() -> {
            try {
                getMediaBrowserListenableFuture().get().addListener(new Player.Listener() {
                    @Override
                    public void onIsPlayingChanged(boolean isPlaying) {
                        if (isPlaying && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
                            setBottomSheetInPeek(true);
                        }
                    }
                });
            } catch (ExecutionException | InterruptedException e) {
                e.printStackTrace();
            }
        }, MoreExecutors.directExecutor());
    }

    private void goToLogin() {
        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
        setBottomNavigationBarVisibility(false);
        setBottomSheetVisibility(false);

        if (Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.landingFragment) {
            navController.navigate(R.id.action_landingFragment_to_loginFragment);
        } else if (Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.settingsFragment) {
            navController.navigate(R.id.action_settingsFragment_to_loginFragment);
        } else if (Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.homeFragment) {
            navController.navigate(R.id.action_homeFragment_to_loginFragment);
        }
    }

    private void goToHome() {
        setBottomNavigationBarVisibility(true);

        if (Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.landingFragment) {
            navController.navigate(R.id.action_landingFragment_to_homeFragment);
        } else if (Objects.requireNonNull(navController.getCurrentDestination()).getId() == R.id.loginFragment) {
            navController.navigate(R.id.action_loginFragment_to_homeFragment);
        }
    }

    public void goFromLogin() {
        setBottomSheetInPeek(mainViewModel.isQueueLoaded());
        goToHome();
        // After a (re)login the OpenSubsonic flag was reset and only refreshed on the next
        // app restart, so synced lyrics disappeared until then.
        pingServer();
    }

    public void quit() {
        resetUserSession();
        resetMusicSession();
        resetViewModel();
        goToLogin();
    }

    private void resetUserSession() {
        Preferences.setServerId(null);
        Preferences.setSalt(null);
        Preferences.setToken(null);
        Preferences.setPassword(null);
        Preferences.setServer(null);
        Preferences.setLocalAddress(null);
        Preferences.resetInUseServerAddress();
        Preferences.setUser(null);

        // TODO Enter all settings to be reset
        Preferences.setOpenSubsonic(false);
        Preferences.setPlaybackSpeed(Constants.MEDIA_PLAYBACK_SPEED_100);
        Preferences.setSkipSilenceMode(false);
        Preferences.setDataSavingMode(false);
        Preferences.setStarredSyncEnabled(false);
    }

    private void resetMusicSession() {
        MediaManager.reset(getMediaBrowserListenableFuture());
    }

    private void hideMusicSession() {
        MediaManager.hide(getMediaBrowserListenableFuture());
    }

    private void resetViewModel() {
        this.getViewModelStore().clear();
    }

    // CONNECTION
    private void connectivityStatusReceiverManager(boolean isActive) {
        if (isActive) {
            connectivityStatusMonitor.register();
        } else {
            connectivityStatusMonitor.unregister();
        }
    }

    private long lastConnectivityPing = 0;
    private boolean connected = true;
    private boolean hasDownloads = false;

    // Finche' il server non risponde lo si richiama ogni tanto: quando torna, le schermate si aggiornano
    private final Runnable serverRetry = () -> {
        pingServer(false);
        scheduleServerRetry();
    };

    private void scheduleServerRetry() {
        pingRetryHandler.removeCallbacks(serverRetry);
        if (ServerStatus.isUnreachable()) pingRetryHandler.postDelayed(serverRetry, ServerStatus.RETRY_AFTER_MS);
    }

    private void observeServerStatus() {
        mainViewModel.hasDownloads().observe(this, value -> {
            hasDownloads = Boolean.TRUE.equals(value);
            updateOfflineBanner();
        });
        ServerStatus.getUnreachable().observe(this, unreachable -> {
            updateOfflineBanner();
            scheduleServerRetry();
            RetrofitClient.onServerStatus(unreachable);
            if (wasUnreachable && !unreachable) reloadOpenPage();
            wasUnreachable = unreachable;
        });
    }

    private boolean wasUnreachable = false;

    /**
     * Album, artisti, playlist ed elenchi si caricano alla creazione della vista: la si ricrea per
     * sostituire i soli brani scaricati con il contenuto completo. Home e Libreria fanno da sole.
     */
    private void reloadOpenPage() {
        if (navController == null || navController.getCurrentDestination() == null) return;

        int id = navController.getCurrentDestination().getId();
        if (id != R.id.albumPageFragment && id != R.id.artistPageFragment && id != R.id.playlistPageFragment
                && id != R.id.songListPageFragment && id != R.id.albumListPageFragment && id != R.id.artistListPageFragment
                && id != R.id.albumCatalogueFragment && id != R.id.artistCatalogueFragment
                && id != R.id.genreCatalogueFragment && id != R.id.playlistCatalogueFragment) return;

        FragmentManager pages = navHostFragment.getChildFragmentManager();
        Fragment page = pages.getPrimaryNavigationFragment();
        if (page == null || pages.isStateSaved()) return;

        pages.beginTransaction().detach(page).commitNow();
        pages.beginTransaction().attach(page).commitNow();
    }

    private void updateOfflineBanner() {
        if (bind == null) return;

        boolean unreachable = ServerStatus.isUnreachable() && Preferences.getToken() != null;
        bind.offlineModeTextView.setVisibility(!connected || unreachable ? View.VISIBLE : View.GONE);
        if (!connected) {
            bind.offlineModeTextView.setText(R.string.activity_info_offline_mode);
        } else {
            bind.offlineModeTextView.setText(hasDownloads ? R.string.activity_info_server_unreachable_downloads : R.string.server_unreachable_dialog_title);
        }
    }

    public void onConnectivityChanged(boolean connected) {
        if (bind == null) return;

        this.connected = connected;
        if (!connected) ServerStatus.markUnreachable();
        updateOfflineBanner();

        // Old sockets belong to the previous network: drop them, otherwise requests hang
        // until timeout and the app looks frozen until it is restarted.
        RetrofitClient.evictConnections();

        if (connected && (ServerStatus.isUnreachable() || System.currentTimeMillis() - lastConnectivityPing > 3000)) {
            lastConnectivityPing = System.currentTimeMillis();
            // Re-check which address (local/remote) is reachable on the new network.
            pingServer();
        }
    }

    private boolean pingInProgress = false;
    private final Handler pingRetryHandler = new Handler(Looper.getMainLooper());
    // Delay before each round. The first ping after reopening the app often fails because
    // Android is still restoring network access to an app that was idle in background.
    private static final long[] PING_RETRY_DELAYS_MS = {0, 2000, 5000};

    private void pingServer() {
        pingServer(true);
    }

    private void pingServer(boolean warnUser) {
        if (Preferences.getToken() == null) return;

        // Overlapping pings (onResume + connectivity change) used to switch the
        // local/remote address twice, ending up back on the unreachable one.
        if (pingInProgress) return;
        pingInProgress = true;

        // Prefer the local address when one is configured (at home it is the fast path).
        if (!Preferences.isInUseServerAddressLocal() && Preferences.isServerSwitchable()) {
            switchServerAddress();
        }

        attemptPing(0, false, warnUser);
    }

    /**
     * Pings the address in use; on failure tries the other address (local/remote) right away,
     * then retries the whole round with a delay. Only when every round fails the
     * "server unreachable" dialog is shown. Before, a failed remote ping never fell back to
     * the local address (15s switch timer), so the app stayed stuck on an unreachable
     * address until the server was edited or re-added.
     */
    private void attemptPing(int round, boolean alternativeTried, boolean warnUser) {
        if (isFinishing() || isDestroyed()) {
            pingInProgress = false;
            return;
        }

        mainViewModel.ping().observe(this, subsonicResponse -> {
            if (subsonicResponse != null) {
                pingInProgress = false;
                Preferences.setOpenSubsonic(subsonicResponse.getOpenSubsonic() != null && subsonicResponse.getOpenSubsonic());
                // Extensions (e.g. songLyrics = synced lyrics) must come from the server that
                // actually answered: at startup the first request could hit an unreachable
                // address and leave them stale or missing.
                getOpenSubsonicExtensions();
                return;
            }

            if (!alternativeTried && hasAlternativeServerAddress()) {
                switchServerAddress();
                attemptPing(round, true, warnUser);
                return;
            }

            // Nessun indirizzo risponde: si mostrano subito i download, intanto si riprova
            ServerStatus.markUnreachable();

            if (round + 1 < PING_RETRY_DELAYS_MS.length) {
                RetrofitClient.evictConnections();
                pingRetryHandler.postDelayed(() -> attemptPing(round + 1, false, warnUser), PING_RETRY_DELAYS_MS[round + 1]);
                return;
            }

            pingInProgress = false;
            // Con dei download l'app resta usabile: basta l'avviso in basso
            if (warnUser && connected && !hasDownloads && Preferences.showServerUnreachableDialog() && !getSupportFragmentManager().isStateSaved()) {
                ServerUnreachableDialog dialog = new ServerUnreachableDialog();
                dialog.show(getSupportFragmentManager(), null);
            }
        });
    }

    private boolean hasAlternativeServerAddress() {
        String server = Preferences.getServer();
        String local = Preferences.getLocalAddress();
        return server != null && !server.isEmpty() && local != null && !local.isEmpty() && !server.equals(local);
    }

    private void switchServerAddress() {
        Preferences.setServerSwitchableTimer();
        Preferences.switchInUseServerAddress();
        App.refreshSubsonicClient();
    }

    private void getOpenSubsonicExtensions() {
        if (Preferences.getToken() != null) {
            mainViewModel.getOpenSubsonicExtensions().observe(this, openSubsonicExtensions -> {
                if (openSubsonicExtensions != null) {
                    Preferences.setOpenSubsonicExtensions(openSubsonicExtensions);

                    // Lyrics of the current track may have been loaded as plain text before
                    // the extensions were known: reload them (no-op if already synced).
                    PlayerBottomSheetViewModel playerViewModel = new ViewModelProvider(this).get(PlayerBottomSheetViewModel.class);
                    Child media = playerViewModel.getLiveMedia().getValue();
                    if (media != null) playerViewModel.refreshMediaInfo(this, media);
                }
            });
        }
    }

    private void checkTempoUpdate() {
        if (!AppUpdater.isSupported()) return;

        if (Preferences.isAutoUpdateEnabled()) {
            // Scarica da solo; Android chiede comunque conferma prima di installare.
            AppUpdater.checkAndInstall(this, false);
            return;
        }

        if (Preferences.showTempoUpdateDialog()) {
            mainViewModel.checkTempoUpdate().observe(this, latestRelease -> {
                if (latestRelease != null && UpdateUtil.showUpdateDialog(latestRelease)) {
                    GithubTempoUpdateDialog dialog = new GithubTempoUpdateDialog(latestRelease);
                    dialog.show(getSupportFragmentManager(), null);
                }
            });
        }
    }

    private void checkConnectionType() {
        if (Preferences.isWifiOnly()) {
            ConnectivityManager connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = connectivityManager.getActiveNetwork();
            NetworkCapabilities capabilities = network != null ? connectivityManager.getNetworkCapabilities(network) : null;

            if (capabilities != null && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                ConnectionAlertDialog dialog = new ConnectionAlertDialog();
                dialog.show(getSupportFragmentManager(), null);
            }
        }
    }
}