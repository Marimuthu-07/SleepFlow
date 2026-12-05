package com.mari.sleepflow;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

/**
 * Foreground service that runs the sleep countdown accurately even when the screen is off,
 * fades media volume over the final 30 seconds, and stops playback at zero.
 */
public class SleepTimerService extends Service {

    public static final String ACTION_START = "com.mari.sleepflow.action.START";
    public static final String ACTION_ADD_FIVE = "com.mari.sleepflow.action.ADD_FIVE";
    public static final String ACTION_CANCEL = "com.mari.sleepflow.action.CANCEL";
    public static final String ACTION_ALARM_CHECK = "com.mari.sleepflow.action.ALARM_CHECK";

    public static final String EXTRA_DURATION_MILLIS = "extra_duration_millis";

    public enum StopReason {
        CANCELLED,
        FINISHED,
        AUDIO_FOCUS_DENIED,
        MEDIA_STILL_ACTIVE
    }

    private static final String TAG = "SleepTimerService";
    private static final String NOTIFICATION_CHANNEL_ID = "sleep_timer_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final int REQUEST_CODE_OPEN_APP = 0;
    private static final int REQUEST_CODE_ALARM_CHECK = 1;
    private static final int REQUEST_CODE_ADD_FIVE = 2;
    private static final int REQUEST_CODE_CANCEL = 3;

    private static final long DEFAULT_DURATION_MILLIS =
            TimerPreferences.DEFAULT_DURATION_MINUTES * 60_000L;
    private static final long FIVE_MINUTES_MILLIS = 5 * 60_000L;
    private static final long MAX_DURATION_MILLIS =
            TimerPreferences.MAX_DURATION_MINUTES * 60_000L;
    private static final long WAKE_LOCK_BUFFER_MILLIS = 15_000L;
    private static final long STOP_VERIFY_DELAY_MILLIS = 1_000L;

    public interface TimerListener {
        void onTimerTick(long remainingMillis, boolean isFading);

        void onTimerStopped(StopReason reason);
    }

    public class LocalBinder extends Binder {
        public SleepTimerService getService() {
            return SleepTimerService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = this::onTick;

    private AlarmManager alarmManager;
    private NotificationManager notificationManager;
    private PowerManager.WakeLock wakeLock;
    private MediaControllerHelper mediaControllerHelper;
    private TimerListener listener;

    private boolean isRunning = false;
    private boolean isStoppingMedia = false;
    private boolean isForegroundStarted = false;
    private long endTimeElapsedMs = 0L;
    private Runnable finalizeStopRunnable;

    @Override
    public void onCreate() {
        super.onCreate();
        alarmManager = getSystemService(AlarmManager.class);
        notificationManager = getSystemService(NotificationManager.class);
        mediaControllerHelper = new MediaControllerHelper(this);
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SleepFlow:TimerWakeLock"
            );
            wakeLock.setReferenceCounted(false);
        }
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_START.equals(action)) {
            long durationMillis = intent.getLongExtra(EXTRA_DURATION_MILLIS, DEFAULT_DURATION_MILLIS);
            startTimer(durationMillis);
        } else if (ACTION_ADD_FIVE.equals(action)) {
            ensureForegroundStarted(getRemainingMillis());
            if (isRunning && !isStoppingMedia) {
                addFiveMinutes();
            } else if (!isRunning) {
                stopTimer(StopReason.CANCELLED);
            }
        } else if (ACTION_CANCEL.equals(action)) {
            ensureForegroundStarted(0L);
            cancelTimer();
        } else if (ACTION_ALARM_CHECK.equals(action)) {
            ensureForegroundStarted(getRemainingMillis());
            if (!isRunning) {
                stopTimer(StopReason.CANCELLED);
            } else if (!isStoppingMedia) {
                onTick();
            }
        } else if (!isRunning) {
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(tickRunnable);
        cancelPendingStopSequence();
        cancelEndAlarm();
        releaseWakeLock();
        mediaControllerHelper.abandonAudioFocus();
        if (isRunning) {
            mediaControllerHelper.restoreVolumeIfSaved();
        }
        super.onDestroy();
    }

    public void setListener(@Nullable TimerListener listener) {
        this.listener = listener;
        if (listener != null && isRunning) {
            listener.onTimerTick(getRemainingMillis(), isFading());
        }
    }

    public boolean isRunning() {
        return isRunning;
    }

    public boolean isFading() {
        return isRunning && mediaControllerHelper.isFading();
    }

    public long getRemainingMillis() {
        if (!isRunning) {
            return 0L;
        }
        return Math.max(0L, endTimeElapsedMs - SystemClock.elapsedRealtime());
    }

    public void addFiveMinutes() {
        if (!isRunning || isStoppingMedia) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long maxEnd = now + MAX_DURATION_MILLIS;
        endTimeElapsedMs = Math.min(maxEnd, endTimeElapsedMs + FIVE_MINUTES_MILLIS);

        long remaining = getRemainingMillis();
        if (remaining > MediaControllerHelper.FADE_DURATION_MILLIS) {
            mediaControllerHelper.restoreVolumeIfSaved();
        } else {
            mediaControllerHelper.applyFadeStep(remaining);
        }

        acquireWakeLock(remaining + WAKE_LOCK_BUFFER_MILLIS);
        scheduleEndAlarm(endTimeElapsedMs);
        updateNotification();
        notifyTick();
        scheduleNextTick();
    }

    public void cancelTimer() {
        cancelPendingStopSequence();
        mediaControllerHelper.abandonAudioFocus();
        mediaControllerHelper.restoreVolumeIfSaved();
        stopTimer(StopReason.CANCELLED);
    }

    private void startTimer(long durationMillis) {
        cancelPendingStopSequence();
        mediaControllerHelper.abandonAudioFocus();
        mediaControllerHelper.restoreVolumeIfSaved();

        long clampedDuration = Math.max(1_000L, Math.min(MAX_DURATION_MILLIS, durationMillis));
        endTimeElapsedMs = SystemClock.elapsedRealtime() + clampedDuration;
        isRunning = true;
        isStoppingMedia = false;

        if (clampedDuration <= MediaControllerHelper.FADE_DURATION_MILLIS) {
            mediaControllerHelper.applyFadeStep(clampedDuration);
        }

        ensureForegroundStarted(clampedDuration);
        acquireWakeLock(clampedDuration + WAKE_LOCK_BUFFER_MILLIS);
        scheduleEndAlarm(endTimeElapsedMs);
        updateNotification();
        notifyTick();
        scheduleNextTick();
    }

    private void onTick() {
        if (!isRunning || isStoppingMedia) {
            return;
        }
        long remaining = getRemainingMillis();
        if (remaining <= 0L) {
            beginMediaStopSequence();
            return;
        }
        if (remaining <= MediaControllerHelper.FADE_DURATION_MILLIS) {
            mediaControllerHelper.applyFadeStep(remaining);
        }
        updateNotification();
        notifyTick();
        scheduleNextTick();
    }

    private void beginMediaStopSequence() {
        if (isStoppingMedia) {
            return;
        }
        isStoppingMedia = true;
        mainHandler.removeCallbacks(tickRunnable);
        cancelEndAlarm();
        acquireWakeLock(5_000L);

        mediaControllerHelper.muteForStop();
        boolean focusGranted = mediaControllerHelper.stopExternalPlayback();
        if (!focusGranted) {
            Log.e(TAG, "Audio focus request denied; media pause key was still dispatched");
        }

        updateNotification();
        notifyTick();

        finalizeStopRunnable = () -> {
            finalizeStopRunnable = null;
            isStoppingMedia = false;

            boolean stillActive = mediaControllerHelper.logMusicActiveAfterWait();
            mediaControllerHelper.abandonAudioFocus();

            if (stillActive) {
                // Keep volume low; MainActivity restores it on next app open.
                stopTimer(StopReason.MEDIA_STILL_ACTIVE);
            } else {
                mediaControllerHelper.restoreVolumeIfSaved();
                stopTimer(focusGranted ? StopReason.FINISHED : StopReason.AUDIO_FOCUS_DENIED);
            }
        };
        mainHandler.postDelayed(finalizeStopRunnable, STOP_VERIFY_DELAY_MILLIS);
    }

    private void cancelPendingStopSequence() {
        if (finalizeStopRunnable != null) {
            mainHandler.removeCallbacks(finalizeStopRunnable);
            finalizeStopRunnable = null;
        }
        isStoppingMedia = false;
    }

    private void scheduleNextTick() {
        long remaining = getRemainingMillis();
        if (remaining <= 0L) {
            return;
        }
        long remainder = remaining % 1000L;
        long delay = remainder == 0L ? 1000L : remainder;
        mainHandler.removeCallbacks(tickRunnable);
        mainHandler.postDelayed(tickRunnable, Math.max(50L, delay));
    }

    private void notifyTick() {
        if (listener != null) {
            listener.onTimerTick(getRemainingMillis(), isFading());
        }
    }

    private void stopTimer(StopReason reason) {
        boolean wasRunning = isRunning;
        isRunning = false;
        isStoppingMedia = false;
        mainHandler.removeCallbacks(tickRunnable);
        cancelEndAlarm();
        releaseWakeLock();

        if (listener != null && (wasRunning || reason == StopReason.CANCELLED)) {
            listener.onTimerStopped(reason);
        }
        if (isForegroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            isForegroundStarted = false;
        }
        stopSelf();
    }

    private void ensureForegroundStarted(long initialRemainingMillis) {
        if (isForegroundStarted) {
            return;
        }
        Notification notification = buildNotification(initialRemainingMillis);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        isForegroundStarted = true;
    }

    private void updateNotification() {
        if (!isRunning || !isForegroundStarted || notificationManager == null) {
            return;
        }
        notificationManager.notify(NOTIFICATION_ID, buildNotification(getRemainingMillis()));
    }

    private void createNotificationChannel() {
        if (notificationManager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription(getString(R.string.notification_channel_description));
        channel.setShowBadge(false);
        notificationManager.createNotificationChannel(channel);
    }

    private Notification buildNotification(long remainingMillis) {
        Intent openAppIntent = new Intent(this, MainActivity.class);
        openAppIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN_APP,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        PendingIntent addFiveIntent = buildServiceActionIntent(ACTION_ADD_FIVE, REQUEST_CODE_ADD_FIVE);
        PendingIntent cancelIntent = buildServiceActionIntent(ACTION_CANCEL, REQUEST_CODE_CANCEL);

        String formattedTime = MainActivity.formatDuration(remainingMillis);
        int textResId = isFading()
                ? R.string.notification_text_fading
                : R.string.notification_text_countdown;
        String contentText = getString(textResId, formattedTime);

        return new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_timer)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(contentText)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, getString(R.string.btn_add_five), addFiveIntent)
                .addAction(0, getString(R.string.btn_cancel), cancelIntent)
                .build();
    }

    private PendingIntent buildServiceActionIntent(String action, int requestCode) {
        Intent intent = new Intent(this, SleepTimerService.class);
        intent.setAction(action);
        return PendingIntent.getForegroundService(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private void acquireWakeLock(long timeoutMillis) {
        if (wakeLock == null) {
            return;
        }
        if (wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock.acquire(timeoutMillis);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void scheduleEndAlarm(long triggerAtElapsedMs) {
        if (alarmManager == null) {
            return;
        }
        PendingIntent alarmIntent = buildAlarmPendingIntent();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMs,
                    alarmIntent
            );
        } else {
            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMs,
                    alarmIntent
            );
        }
    }

    private void cancelEndAlarm() {
        if (alarmManager == null) {
            return;
        }
        alarmManager.cancel(buildAlarmPendingIntent());
    }

    private PendingIntent buildAlarmPendingIntent() {
        return buildServiceActionIntent(ACTION_ALARM_CHECK, REQUEST_CODE_ALARM_CHECK);
    }
}
