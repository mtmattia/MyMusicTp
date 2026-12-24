package com.cappielloantonio.tempo.ui.tv;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

public final class TvUtil {
    private static Boolean isTv;

    private TvUtil() {
    }

    /** true su Android TV / Google TV: nessun touch, si naviga col telecomando. */
    public static boolean isTv(Context context) {
        if (isTv == null) {
            UiModeManager manager = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
            isTv = (manager != null && manager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                    || context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        }
        return isTv;
    }
}
