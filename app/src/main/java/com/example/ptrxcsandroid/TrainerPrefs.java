package com.example.ptrxcsandroid;

import android.content.Context;
import android.content.SharedPreferences;

public class TrainerPrefs {
    private static final String PREFS_NAME = "TrainerSettingsPrefs";

    public static final String KEY_SESSION_DURATION    = "trnVar_SessionDuration";
    public static final String KEY_LUNG_COLLAPS_PRESS  = "trnVar_LungCollapsPress";
    public static final String KEY_LUNG_RECOV_PRESS    = "trnVar_LungRecovPress";

    // Значения по умолчанию
    public static final int   DEFAULT_SESSION_DURATION   = 600;
    public static final float DEFAULT_LUNG_COLLAPS_PRESS = 0.2f;
    public static final float DEFAULT_LUNG_RECOV_PRESS   = -0.1f;

    private final SharedPreferences prefs;

    public TrainerPrefs(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public int getSessionDuration() {
        return prefs.getInt(KEY_SESSION_DURATION, DEFAULT_SESSION_DURATION);
    }

    public float getLungCollapsPress() {
        return prefs.getFloat(KEY_LUNG_COLLAPS_PRESS, DEFAULT_LUNG_COLLAPS_PRESS);
    }

    public float getLungRecovPress() {
        return prefs.getFloat(KEY_LUNG_RECOV_PRESS, DEFAULT_LUNG_RECOV_PRESS);
    }

    public void saveSettings(int durationSec, float collapsPress, float recovPress) {
        prefs.edit()
                .putInt(KEY_SESSION_DURATION, durationSec)
                .putFloat(KEY_LUNG_COLLAPS_PRESS, collapsPress)
                .putFloat(KEY_LUNG_RECOV_PRESS, recovPress)
                .apply();
    }
}
