package com.cappielloantonio.tempo.ui.dialog;

import android.app.Dialog;
import android.os.Bundle;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.media3.common.util.UnstableApi;

import com.cappielloantonio.tempo.R;
import com.cappielloantonio.tempo.databinding.DialogSleepTimerCustomBinding;
import com.cappielloantonio.tempo.service.SleepTimer;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

@OptIn(markerClass = UnstableApi.class)
public class SleepTimerCustomDialog extends DialogFragment {
    private static final int MAX_MINUTES = 24 * 60;

    private DialogSleepTimerCustomBinding bind;

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        bind = DialogSleepTimerCustomBinding.inflate(getLayoutInflater());

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.sleep_timer_title)
                .setView(bind.getRoot())
                .setPositiveButton(R.string.sleep_timer_start, null)
                .setNegativeButton(R.string.sleep_timer_cancel, null)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }

        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        bind.sleepTimerMinutesTextView.requestFocus();
        // Listener impostato qui per non chiudere il dialogo quando il valore non è valido
        ((AlertDialog) requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> start());
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bind = null;
    }

    private void start() {
        int minutes;
        try {
            minutes = Integer.parseInt(String.valueOf(bind.sleepTimerMinutesTextView.getText()));
        } catch (NumberFormatException e) {
            minutes = 0;
        }

        if (minutes < 1 || minutes > MAX_MINUTES) {
            bind.sleepTimerMinutesLayout.setError(getString(R.string.sleep_timer_error, MAX_MINUTES));
            return;
        }

        SleepTimer.startDuration(minutes * 60_000L);
        dismiss();
    }
}
