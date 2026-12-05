package com.mari.sleepflow;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Stores lightweight user settings (such as the last chosen duration) in SharedPreferences.
 */
public class TimerPreferences {

    public static final int MIN_DURATION_MINUTES = 1;
    public static final int MAX_DURATION_MINUTES = 180;
    public static final int DEFAULT_DURATION_MINUTES = 30;

    private static final String PREFS_NAME = "sleepflow_prefs";
    private static final String KEY_LAST_DURATION_MINUTES = "last_duration_minutes";

    private final SharedPreferences prefs;

    public TimerPreferences(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public int getLastDurationMinutes() {
        int saved = prefs.getInt(KEY_LAST_DURATION_MINUTES, DEFAULT_DURATION_MINUTES);
        return clampMinutes(saved);
    }

    public void setLastDurationMinutes(int minutes) {
        prefs.edit().putInt(KEY_LAST_DURATION_MINUTES, clampMinutes(minutes)).apply();
    }

    private int clampMinutes(int minutes) {
        return Math.max(MIN_DURATION_MINUTES, Math.min(MAX_DURATION_MINUTES, minutes));
    }
}
