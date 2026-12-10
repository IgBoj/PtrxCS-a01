package com.example.ptrxcsandroid;

import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.util.Locale;

public class SettingsActivity extends AppCompatActivity {

    private EditText etSessionDuration, etLungCollapsPress, etLungRecovPress;
    private TrainerPrefs trainerPrefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_settings);
        hideSystemBars();

        trainerPrefs = new TrainerPrefs(this);

        etSessionDuration   = findViewById(R.id.etSessionDuration);
        etLungCollapsPress  = findViewById(R.id.etLungCollapsPress);
        etLungRecovPress    = findViewById(R.id.etLungRecovPress);

        Button btnSave      = findViewById(R.id.btnSaveSettings);
        Button btnCancel    = findViewById(R.id.btnCancelSettings);
        Button btnDefaults  = findViewById(R.id.btnResetDefaults);

        loadValuesToFields();

        btnDefaults.setOnClickListener(v -> {
            etSessionDuration.setText(String.valueOf(TrainerPrefs.DEFAULT_SESSION_DURATION));
            etLungCollapsPress.setText(String.format(Locale.US, "%.2f", TrainerPrefs.DEFAULT_LUNG_COLLAPS_PRESS));
            etLungRecovPress.setText(String.format(Locale.US, "%.2f", TrainerPrefs.DEFAULT_LUNG_RECOV_PRESS));
        });

        btnCancel.setOnClickListener(v -> finish());

        btnSave.setOnClickListener(v -> saveAndClose());
    }

    private void loadValuesToFields() {
        etSessionDuration.setText(String.valueOf(trainerPrefs.getSessionDuration()));
        etLungCollapsPress.setText(String.format(Locale.US, "%.2f", trainerPrefs.getLungCollapsPress()));
        etLungRecovPress.setText(String.format(Locale.US, "%.2f", trainerPrefs.getLungRecovPress()));
    }

    private void saveAndClose() {
        try {
            int duration = Integer.parseInt(etSessionDuration.getText().toString().trim());
            float collaps = Float.parseFloat(etLungCollapsPress.getText().toString().trim().replace(',', '.'));
            float recov   = Float.parseFloat(etLungRecovPress.getText().toString().trim().replace(',', '.'));

            if (duration <= 0 || duration > 65535) {
                Toast.makeText(this, "Время должно быть от 1 до 65535 сек", Toast.LENGTH_SHORT).show();
                return;
            }

            trainerPrefs.saveSettings(duration, collaps, recov);
            Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show();
            finish();
        } catch (NumberFormatException e) {
            Toast.makeText(this, "Проверьте корректность введённых чисел", Toast.LENGTH_SHORT).show();
        }
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }
}
