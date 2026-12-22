package com.cappielloantonio.tempo.ui.dialog;

import android.app.Dialog;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.fragment.app.DialogFragment;
import androidx.media3.common.util.UnstableApi;

import com.cappielloantonio.tempo.R;
import com.cappielloantonio.tempo.service.SleepTimer;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

@OptIn(markerClass = UnstableApi.class)
public class SleepTimerDialog extends DialogFragment {
    private static final String ARG_END_OF_TRACK = "end_of_track";
    private static final int[] MINUTES = {15, 30, 45, 60, 90};

    /** @param endOfTrack false per le radio, che non hanno una fine */
    public static SleepTimerDialog newInstance(boolean endOfTrack) {
        Bundle args = new Bundle();
        args.putBoolean(ARG_END_OF_TRACK, endOfTrack);

        SleepTimerDialog dialog = new SleepTimerDialog();
        dialog.setArguments(args);
        return dialog;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (requireArguments().getBoolean(ARG_END_OF_TRACK)) {
            labels.add(getString(R.string.sleep_timer_end_of_track));
            actions.add(SleepTimer::startEndOfTrack);
        }

        for (int minutes : MINUTES) {
            labels.add(getString(R.string.sleep_timer_minutes, minutes));
            actions.add(() -> SleepTimer.startDuration(minutes * 60_000L));
        }

        labels.add(getString(R.string.sleep_timer_custom));
        actions.add(() -> new SleepTimerCustomDialog().show(getParentFragmentManager(), null));

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.sleep_timer_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton(R.string.sleep_timer_cancel, null);

        SleepTimer.State state = SleepTimer.getState().getValue();
        if (state != null && state.getMode() != SleepTimer.Mode.OFF) {
            builder.setNeutralButton(R.string.sleep_timer_turn_off, (dialog, which) -> SleepTimer.cancel());
        }

        return builder.create();
    }
}
