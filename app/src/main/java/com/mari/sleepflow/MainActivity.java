package com.mari.sleepflow;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Locale;

public class MainActivity extends AppCompatActivity implements SleepTimerService.TimerListener {

    private static final long MILLIS_PER_MINUTE = 60_000L;

    private TimerPreferences timerPreferences;
    private MediaControllerHelper mediaControllerHelper;

    private MaterialCardView cardPermissionWarning;
    private MaterialButton btnEnableNotifications;
    private MaterialButton btnLockedSetupHelp;
    private MaterialCardView cardLockedSetup;
    private MaterialButton btnDismissLockedSetup;
    private MaterialButton btnOpenNotificationSettings;
    private MaterialButton btnOpenAppSettings;
    private TextView tvStatus;
    private TextView tvRemainingTime;
    private MaterialButtonToggleGroup togglePresets;
    private TextInputLayout tilCustomMinutes;
    private TextInputEditText etCustomMinutes;
    private MaterialButton btnStart;
    private MaterialButton btnAddFive;
    private MaterialButton btnCancel;

    private int selectedMinutes;
    private boolean isServiceRunning = false;
    private boolean isUpdatingProgrammatically = false;

    private SleepTimerService timerService;
    private boolean isBound = false;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                timerPreferences.setAskedNotificationPermission(true);
                updateNotificationPermissionBanner();
            });

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            SleepTimerService.LocalBinder binder = (SleepTimerService.LocalBinder) service;
            timerService = binder.getService();
            isBound = true;
            timerService.setListener(MainActivity.this);
            syncUiFromService();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            timerService = null;
            isBound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);

        // Keep status/navigation bar icons light over the dark background.
        WindowInsetsControllerCompat insetsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        insetsController.setAppearanceLightStatusBars(false);
        insetsController.setAppearanceLightNavigationBars(false);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        timerPreferences = new TimerPreferences(this);
        mediaControllerHelper = new MediaControllerHelper(this);
        bindViews();
        setupListeners();
        loadSavedDuration();
        requestNotificationPermissionIfNeeded();
        updateNotificationPermissionBanner();
        updateLockedSetupCard();
    }

    @Override
    protected void onStart() {
        super.onStart();
        Intent serviceIntent = new Intent(this, SleepTimerService.class);
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateNotificationPermissionBanner();
    }

    @Override
    protected void onStop() {
        if (isBound) {
            if (timerService != null) {
                timerService.setListener(null);
            }
            unbindService(serviceConnection);
            isBound = false;
            timerService = null;
        }
        super.onStop();
    }

    @Override
    public void onTimerTick(long remainingMillis, boolean isFading) {
        updateUiForRunning(remainingMillis, isFading);
    }

    @Override
    public void onTimerStopped(SleepTimerService.StopReason reason) {
        if (reason == SleepTimerService.StopReason.FINISHED) {
            isServiceRunning = false;
            tvRemainingTime.setText(formatDuration(0L));
            tvStatus.setText(R.string.status_finished);
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_primary));
            btnAddFive.setEnabled(false);
            btnCancel.setEnabled(false);
        } else if (reason == SleepTimerService.StopReason.AUDIO_FOCUS_DENIED) {
            isServiceRunning = false;
            tvRemainingTime.setText(formatDuration(0L));
            tvStatus.setText(R.string.status_audio_focus_denied);
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_error));
            btnAddFive.setEnabled(false);
            btnCancel.setEnabled(false);
        } else if (reason == SleepTimerService.StopReason.MEDIA_STILL_ACTIVE) {
            isServiceRunning = false;
            tvRemainingTime.setText(formatDuration(0L));
            tvStatus.setText(R.string.status_media_still_active);
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_error));
            btnAddFive.setEnabled(false);
            btnCancel.setEnabled(false);
        } else {
            updateUiForIdle();
        }
    }

    private void bindViews() {
        cardPermissionWarning = findViewById(R.id.cardPermissionWarning);
        btnEnableNotifications = findViewById(R.id.btnEnableNotifications);
        btnLockedSetupHelp = findViewById(R.id.btnLockedSetupHelp);
        cardLockedSetup = findViewById(R.id.cardLockedSetup);
        btnDismissLockedSetup = findViewById(R.id.btnDismissLockedSetup);
        btnOpenNotificationSettings = findViewById(R.id.btnOpenNotificationSettings);
        btnOpenAppSettings = findViewById(R.id.btnOpenAppSettings);
        tvStatus = findViewById(R.id.tvStatus);
        tvRemainingTime = findViewById(R.id.tvRemainingTime);
        togglePresets = findViewById(R.id.togglePresets);
        tilCustomMinutes = findViewById(R.id.tilCustomMinutes);
        etCustomMinutes = findViewById(R.id.etCustomMinutes);
        btnStart = findViewById(R.id.btnStart);
        btnAddFive = findViewById(R.id.btnAddFive);
        btnCancel = findViewById(R.id.btnCancel);
    }

    private void setupListeners() {
        btnEnableNotifications.setOnClickListener(v -> onEnableNotificationsClicked());
        btnLockedSetupHelp.setOnClickListener(v -> onLockedSetupHelpClicked());
        btnDismissLockedSetup.setOnClickListener(v -> onDismissLockedSetupClicked());
        btnOpenNotificationSettings.setOnClickListener(v -> openNotificationSettings());
        btnOpenAppSettings.setOnClickListener(v -> openAppDetailsSettings());

        togglePresets.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isUpdatingProgrammatically || !isChecked) {
                return;
            }
            int presetMinutes = presetMinutesForButtonId(checkedId);
            if (presetMinutes > 0) {
                applyDurationSelection(presetMinutes, true);
            }
        });

        etCustomMinutes.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (isUpdatingProgrammatically) {
                    return;
                }
                handleCustomInputChanged(s != null ? s.toString().trim() : "");
            }
        });

        etCustomMinutes.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard();
                etCustomMinutes.clearFocus();
                return true;
            }
            return false;
        });

        btnStart.setOnClickListener(v -> onStartClicked());
        btnAddFive.setOnClickListener(v -> onAddFiveClicked());
        btnCancel.setOnClickListener(v -> onCancelClicked());
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        if (hasNotificationPermission() || timerPreferences.hasAskedNotificationPermission()) {
            return;
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
    }

    private void onEnableNotificationsClicked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotificationPermission()) {
            updateNotificationPermissionBanner();
            return;
        }
        if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                || !timerPreferences.hasAskedNotificationPermission()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            openNotificationSettings();
        }
    }

    private void updateNotificationPermissionBanner() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotificationPermission()) {
            cardPermissionWarning.setVisibility(View.GONE);
            return;
        }
        cardPermissionWarning.setVisibility(View.VISIBLE);
        boolean canAskAgain =
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                        || !timerPreferences.hasAskedNotificationPermission();
        btnEnableNotifications.setText(
                canAskAgain ? R.string.btn_allow_notifications : R.string.btn_open_settings
        );
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void openNotificationSettings() {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        if (intent.resolveActivity(getPackageManager()) != null) {
            startActivity(intent);
        } else {
            openAppDetailsSettings();
        }
    }

    private void openAppDetailsSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private void onLockedSetupHelpClicked() {
        boolean shouldShow = cardLockedSetup.getVisibility() != View.VISIBLE;
        timerPreferences.setLockedSetupDismissed(!shouldShow);
        updateLockedSetupCard();
    }

    private void onDismissLockedSetupClicked() {
        timerPreferences.setLockedSetupDismissed(true);
        updateLockedSetupCard();
    }

    private void updateLockedSetupCard() {
        boolean visible = !timerPreferences.isLockedSetupDismissed();
        cardLockedSetup.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void loadSavedDuration() {
        int lastMinutes = timerPreferences.getLastDurationMinutes();
        applyDurationSelection(lastMinutes, true);
        updateUiForIdle();
    }

    private void syncUiFromService() {
        if (timerService != null && timerService.isRunning()) {
            updateUiForRunning(timerService.getRemainingMillis(), timerService.isFading());
        } else {
            // If the app was killed mid-fade before restoring volume, restore it now.
            mediaControllerHelper.restoreVolumeIfSaved();
            updateUiForIdle();
        }
    }

    private void applyDurationSelection(int minutes, boolean updateTextField) {
        selectedMinutes = minutes;
        timerPreferences.setLastDurationMinutes(minutes);
        tilCustomMinutes.setError(null);

        isUpdatingProgrammatically = true;
        int matchingButtonId = buttonIdForPresetMinutes(minutes);
        if (matchingButtonId != -1) {
            togglePresets.check(matchingButtonId);
        } else {
            togglePresets.clearChecked();
        }
        if (updateTextField) {
            String value = String.valueOf(minutes);
            etCustomMinutes.setText(value);
            etCustomMinutes.setSelection(value.length());
        }
        isUpdatingProgrammatically = false;

        if (!isServiceRunning) {
            tvRemainingTime.setText(formatDuration(minutes * MILLIS_PER_MINUTE));
            tvStatus.setText(R.string.status_idle);
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_primary));
        }
    }

    private void handleCustomInputChanged(String rawText) {
        if (rawText.isEmpty()) {
            isUpdatingProgrammatically = true;
            togglePresets.clearChecked();
            isUpdatingProgrammatically = false;
            tilCustomMinutes.setError(getString(R.string.error_invalid_minutes));
            return;
        }

        Integer parsed = parseValidMinutes(rawText);
        if (parsed == null) {
            isUpdatingProgrammatically = true;
            togglePresets.clearChecked();
            isUpdatingProgrammatically = false;
            tilCustomMinutes.setError(getString(R.string.error_invalid_minutes));
            return;
        }

        applyDurationSelection(parsed, false);
    }

    private void onStartClicked() {
        String rawText = etCustomMinutes.getText() != null
                ? etCustomMinutes.getText().toString().trim()
                : "";
        Integer validMinutes = parseValidMinutes(rawText);
        if (validMinutes == null) {
            tilCustomMinutes.setError(getString(R.string.error_invalid_minutes));
            return;
        }

        hideKeyboard();
        applyDurationSelection(validMinutes, false);

        long durationMillis = validMinutes * MILLIS_PER_MINUTE;
        Intent startIntent = new Intent(this, SleepTimerService.class);
        startIntent.setAction(SleepTimerService.ACTION_START);
        startIntent.putExtra(SleepTimerService.EXTRA_DURATION_MILLIS, durationMillis);
        ContextCompat.startForegroundService(this, startIntent);

        updateUiForRunning(
                durationMillis,
                durationMillis <= MediaControllerHelper.FADE_DURATION_MILLIS
        );
    }

    private void onAddFiveClicked() {
        if (isBound && timerService != null) {
            timerService.addFiveMinutes();
        } else {
            Intent addIntent = new Intent(this, SleepTimerService.class);
            addIntent.setAction(SleepTimerService.ACTION_ADD_FIVE);
            startService(addIntent);
        }
    }

    private void onCancelClicked() {
        if (isBound && timerService != null) {
            timerService.cancelTimer();
        } else {
            Intent cancelIntent = new Intent(this, SleepTimerService.class);
            cancelIntent.setAction(SleepTimerService.ACTION_CANCEL);
            startService(cancelIntent);
            updateUiForIdle();
        }
    }

    private void updateUiForRunning(long remainingMillis, boolean isFading) {
        isServiceRunning = true;
        tvRemainingTime.setText(formatDuration(remainingMillis));
        tvStatus.setText(isFading ? R.string.status_fading : R.string.status_running);
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_primary));
        btnStart.setEnabled(true);
        btnAddFive.setEnabled(true);
        btnCancel.setEnabled(true);
    }

    private void updateUiForIdle() {
        isServiceRunning = false;
        tvRemainingTime.setText(formatDuration(selectedMinutes * MILLIS_PER_MINUTE));
        tvStatus.setText(R.string.status_idle);
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.sleep_primary));
        btnStart.setEnabled(true);
        btnAddFive.setEnabled(false);
        btnCancel.setEnabled(false);
    }

    private Integer parseValidMinutes(String rawText) {
        if (rawText.isEmpty()) {
            return null;
        }
        try {
            int value = Integer.parseInt(rawText);
            if (value >= TimerPreferences.MIN_DURATION_MINUTES
                    && value <= TimerPreferences.MAX_DURATION_MINUTES) {
                return value;
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    private int presetMinutesForButtonId(int buttonId) {
        if (buttonId == R.id.btnPreset15) return 15;
        if (buttonId == R.id.btnPreset30) return 30;
        if (buttonId == R.id.btnPreset45) return 45;
        if (buttonId == R.id.btnPreset60) return 60;
        return -1;
    }

    private int buttonIdForPresetMinutes(int minutes) {
        if (minutes == 15) return R.id.btnPreset15;
        if (minutes == 30) return R.id.btnPreset30;
        if (minutes == 45) return R.id.btnPreset45;
        if (minutes == 60) return R.id.btnPreset60;
        return -1;
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null && getCurrentFocus() != null) {
            imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        }
    }

    public static String formatDuration(long millis) {
        long safeMillis = Math.max(0L, millis);
        long totalSeconds = (safeMillis + 999L) / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
    }
}
