package com.cappielloantonio.tempo.ui.tv;

import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.util.UnstableApi;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.cappielloantonio.tempo.R;
import com.cappielloantonio.tempo.interfaces.ScanCallback;
import com.cappielloantonio.tempo.ui.activity.MainActivity;
import com.cappielloantonio.tempo.viewmodel.SettingViewModel;

/** Impostazioni principali dentro il menu della TV; le altre sono nella schermata completa. */
@OptIn(markerClass = UnstableApi.class)
public class TvMenuSettingsFragment extends PreferenceFragmentCompat {
    private static final long SCAN_POLL_MS = 1000;

    @Override
    public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
        load();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setDivider(null);
        getListView().setVerticalScrollBarEnabled(false);
    }

    /** I valori possono essere cambiati nella schermata completa: si rileggono a ogni apertura. */
    public void refresh() {
        setPreferenceScreen(null);
        load();
    }

    private void load() {
        addPreferencesFromResource(R.xml.tv_menu_preferences);

        findPreference("always_on_display").setOnPreferenceChangeListener((preference, on) -> {
            if (Boolean.TRUE.equals(on)) requireActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else requireActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            return true;
        });
        findPreference("scan_library").setOnPreferenceClickListener(preference -> {
            new ViewModelProvider(requireActivity()).get(SettingViewModel.class).launchScan(scanCallback);
            return true;
        });
        findPreference("tv_all_settings").setOnPreferenceClickListener(preference -> {
            ((MainActivity) requireActivity()).openTvSettings();
            return true;
        });
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onError(Exception exception) {
            showScan(exception.getMessage());
        }

        @Override
        public void onSuccess(boolean isScanning, long count) {
            showScan(isAdded() ? getString(isScanning ? R.string.tv_menu_scan_running : R.string.tv_menu_scan_done, count) : null);
            View view = getView();
            if (!isScanning || view == null) return;
            view.postDelayed(() -> {
                if (getView() == null) return;
                new ViewModelProvider(requireActivity()).get(SettingViewModel.class).getScanStatus(this);
            }, SCAN_POLL_MS);
        }
    };

    private void showScan(@Nullable String text) {
        Preference scan = findPreference("scan_library");
        if (scan != null) scan.setSummary(text);
    }
}
