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
    private static final String KEY_ASKED_NOTIF_PERMISSION = "asked_notif_permission";
    private static final String KEY_PENDING_ORIGINAL_VOLUME = "pending_original_volume";
    private static final String KEY_LOCKED_SETUP_DISMISSED = "locked_setup_dismissed";
    public static final int NO_SAVED_VOLUME = -1;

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

    public boolean hasAskedNotificationPermission() {
        return prefs.getBoolean(KEY_ASKED_NOTIF_PERMISSION, false);
    }

    public void setAskedNotificationPermission(boolean asked) {
        prefs.edit().putBoolean(KEY_ASKED_NOTIF_PERMISSION, asked).apply();
    }

    public void savePendingOriginalVolume(int volume) {
        prefs.edit().putInt(KEY_PENDING_ORIGINAL_VOLUME, Math.max(0, volume)).apply();
    }

    public int getPendingOriginalVolume() {
        return prefs.getInt(KEY_PENDING_ORIGINAL_VOLUME, NO_SAVED_VOLUME);
    }

    public boolean hasPendingOriginalVolume() {
        return getPendingOriginalVolume() != NO_SAVED_VOLUME;
    }

    public void clearPendingOriginalVolume() {
        prefs.edit().remove(KEY_PENDING_ORIGINAL_VOLUME).apply();
    }

    public boolean isLockedSetupDismissed() {
        return prefs.getBoolean(KEY_LOCKED_SETUP_DISMISSED, false);
    }

    public void setLockedSetupDismissed(boolean dismissed) {
        prefs.edit().putBoolean(KEY_LOCKED_SETUP_DISMISSED, dismissed).apply();
    }

    private int clampMinutes(int minutes) {
        return Math.max(MIN_DURATION_MINUTES, Math.min(MAX_DURATION_MINUTES, minutes));
    }
}
