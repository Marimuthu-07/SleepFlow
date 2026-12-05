package com.mari.sleepflow;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * Handles smooth media volume fading, original volume restoration, and pausing external media
 * via permanent audio focus (AUDIOFOCUS_GAIN) plus KEYCODE_MEDIA_PAUSE.
 */
public class MediaControllerHelper {

    public static final long FADE_DURATION_MILLIS = 30_000L;
    private static final String TAG = "SleepFlowAudio";

    private final AudioManager audioManager;
    private final TimerPreferences timerPreferences;

    private AudioFocusRequest activeFocusRequest;
    private int lastAppliedFadeVolume = TimerPreferences.NO_SAVED_VOLUME;

    public MediaControllerHelper(Context context) {
        Context appContext = context.getApplicationContext();
        this.audioManager = appContext.getSystemService(AudioManager.class);
        this.timerPreferences = new TimerPreferences(appContext);
    }

    public boolean isFading() {
        return timerPreferences.hasPendingOriginalVolume();
    }

    public boolean isMusicActive() {
        return audioManager != null && audioManager.isMusicActive();
    }

    /**
     * Captures the user's current media volume on first fade step and lowers STREAM_MUSIC
     * proportionally over the final 30 seconds.
     */
    public void applyFadeStep(long remainingMillis) {
        if (audioManager == null || remainingMillis > FADE_DURATION_MILLIS) {
            return;
        }

        int originalVolume = timerPreferences.getPendingOriginalVolume();
        if (originalVolume == TimerPreferences.NO_SAVED_VOLUME) {
            originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            timerPreferences.savePendingOriginalVolume(originalVolume);
            lastAppliedFadeVolume = originalVolume;
            Log.d(TAG, "Started 30s fade from original STREAM_MUSIC volume=" + originalVolume);
        }

        float fraction = Math.max(0f, Math.min(1f, (float) remainingMillis / FADE_DURATION_MILLIS));
        int targetVolume = Math.round(originalVolume * fraction);
        setMusicVolumeSafely(targetVolume);
    }

    /**
     * Sets media volume to 0 right before pausing playback, capturing original volume first if
     * the timer skipped straight to 0.
     */
    public void muteForStop() {
        if (audioManager == null) {
            return;
        }
        if (!timerPreferences.hasPendingOriginalVolume()) {
            int currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            timerPreferences.savePendingOriginalVolume(currentVolume);
        }
        setMusicVolumeSafely(0);
    }

    /**
     * Restores the saved original media volume if a fade was active or interrupted.
     */
    public void restoreVolumeIfSaved() {
        int savedVolume = timerPreferences.getPendingOriginalVolume();
        if (savedVolume == TimerPreferences.NO_SAVED_VOLUME) {
            lastAppliedFadeVolume = TimerPreferences.NO_SAVED_VOLUME;
            return;
        }
        if (audioManager != null) {
            setMusicVolumeSafely(savedVolume);
            Log.d(TAG, "Restored STREAM_MUSIC volume to " + savedVolume);
        }
        lastAppliedFadeVolume = TimerPreferences.NO_SAVED_VOLUME;
        timerPreferences.clearPendingOriginalVolume();
    }

    /**
     * Logs isMusicActive() before stopping, requests permanent audio focus (AUDIOFOCUS_GAIN),
     * and dispatches KEYCODE_MEDIA_PAUSE (ACTION_DOWN and ACTION_UP) even if focus is denied.
     *
     * @return true only when the system returns AUDIOFOCUS_REQUEST_GRANTED
     */
    public boolean stopExternalPlayback() {
        if (audioManager == null) {
            Log.e(TAG, "AudioManager unavailable; cannot request audio focus or dispatch pause");
            return false;
        }

        boolean activeBefore = isMusicActive();
        Log.d(TAG, "Before stop: isMusicActive=" + activeBefore);

        boolean focusGranted = requestPermanentAudioFocus();
        sendMediaPauseKey();
        return focusGranted;
    }

    public boolean logMusicActiveAfterWait() {
        boolean activeAfter = isMusicActive();
        Log.d(TAG, "After 1s: isMusicActive=" + activeAfter);
        if (activeAfter) {
            Log.w(TAG, "Music is still active after pause attempt; keeping volume low until next app open");
        }
        return activeAfter;
    }

    private boolean requestPermanentAudioFocus() {
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

        activeFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusChange -> {
                    // Focus is held only briefly to trigger AUDIOFOCUS_LOSS in other apps.
                })
                .build();

        int result = audioManager.requestAudioFocus(activeFocusRequest);
        boolean granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        Log.d(TAG, "requestAudioFocus(AUDIOFOCUS_GAIN) result=" + result + " (granted=" + granted + ")");

        if (!granted) {
            Log.w(TAG, "AUDIOFOCUS_GAIN denied (result=" + result + "); still dispatching KEYCODE_MEDIA_PAUSE");
            activeFocusRequest = null;
        }
        return granted;
    }

    private void sendMediaPauseKey() {
        long eventTime = SystemClock.uptimeMillis();
        KeyEvent downEvent = new KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                0
        );
        KeyEvent upEvent = new KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                0
        );
        audioManager.dispatchMediaKeyEvent(downEvent);
        audioManager.dispatchMediaKeyEvent(upEvent);
        Log.d(TAG, "Dispatched KEYCODE_MEDIA_PAUSE (ACTION_DOWN + ACTION_UP)");
    }

    public void abandonAudioFocus() {
        if (audioManager != null && activeFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(activeFocusRequest);
            activeFocusRequest = null;
        }
    }

    private void setMusicVolumeSafely(int targetVolume) {
        if (audioManager == null || audioManager.isVolumeFixed()) {
            return;
        }
        int maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int clamped = Math.max(0, Math.min(maxVolume, targetVolume));
        if (clamped == lastAppliedFadeVolume
                && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == clamped) {
            return;
        }
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0);
            lastAppliedFadeVolume = clamped;
        } catch (SecurityException e) {
            Log.w(TAG, "Could not change STREAM_MUSIC volume", e);
        }
    }
}
