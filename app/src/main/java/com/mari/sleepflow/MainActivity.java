package com.mari.sleepflow;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final long MILLIS_PER_MINUTE = 60_000L;
    private static final long FIVE_MINUTES_MILLIS = 5 * MILLIS_PER_MINUTE;

    private TimerPreferences timerPreferences;

    private TextView tvStatus;
    private TextView tvRemainingTime;
    private MaterialButtonToggleGroup togglePresets;
    private TextInputLayout tilCustomMinutes;
    private TextInputEditText etCustomMinutes;
    private MaterialButton btnStart;
    private MaterialButton btnAddFive;
    private MaterialButton btnCancel;

    private int selectedMinutes;
    private long previewRemainingMillis;
    private boolean isPreviewRunning = false;
    private boolean isUpdatingProgrammatically = false;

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
        bindViews();
        setupListeners();
        loadSavedDuration();
    }

    private void bindViews() {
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

    private void loadSavedDuration() {
        int lastMinutes = timerPreferences.getLastDurationMinutes();
        applyDurationSelection(lastMinutes, true);
        updateUiForTimerState(false, lastMinutes * MILLIS_PER_MINUTE);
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

        if (!isPreviewRunning) {
            previewRemainingMillis = minutes * MILLIS_PER_MINUTE;
            tvRemainingTime.setText(formatDuration(previewRemainingMillis));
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
        // Step 2 will start SleepTimerService here; for Step 1 we preview the active UI state.
        updateUiForTimerState(true, validMinutes * MILLIS_PER_MINUTE);
    }

    private void onAddFiveClicked() {
        if (!isPreviewRunning) {
            return;
        }
        long maxMillis = TimerPreferences.MAX_DURATION_MINUTES * MILLIS_PER_MINUTE;
        long updatedMillis = Math.min(maxMillis, previewRemainingMillis + FIVE_MINUTES_MILLIS);
        updateUiForTimerState(true, updatedMillis);
    }

    private void onCancelClicked() {
        updateUiForTimerState(false, selectedMinutes * MILLIS_PER_MINUTE);
    }

    private void updateUiForTimerState(boolean isRunning, long remainingMillis) {
        isPreviewRunning = isRunning;
        previewRemainingMillis = remainingMillis;
        tvRemainingTime.setText(formatDuration(remainingMillis));
        tvStatus.setText(isRunning ? R.string.status_running_preview : R.string.status_idle);

        btnStart.setEnabled(true);
        btnAddFive.setEnabled(isRunning);
        btnCancel.setEnabled(isRunning);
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
