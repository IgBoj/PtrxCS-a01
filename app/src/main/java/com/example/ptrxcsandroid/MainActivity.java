package com.example.ptrxcsandroid;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Locale;

import androidx.activity.OnBackPressedCallback;


public class MainActivity extends AppCompatActivity implements UdpTrainerClient.Listener {

    private TextView tvWifiBadge, tvTimer, tvStatus;
    private ImageView ivVideoStream;
    private Button btnPower, btnExam, btnStop;
    private ImageButton btnExpand; /// = findViewById(R.id.btnExpand);

    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;
    private UdpTrainerClient udpClient;

    private boolean isStreamActive = false;
    private boolean isExamRunning = false;
    private boolean isDeviceStarted = false;
    private int elapsedSeconds = 0;
    private int remainingSeconds = 0;
    // Счётчик FPS видеопотока
    private int frameCounter = 0;
    private long lastFpsTimestamp = System.currentTimeMillis();
    private boolean isTrainerConnected = false;
    private boolean isDeviceReady = false;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private final Runnable timerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isExamRunning) return;

            if (remainingSeconds > 0) {
                remainingSeconds--;
                updateTimerDisplay(remainingSeconds);
                timerHandler.postDelayed(this, 1000);
            } else {
                // Время сессии истекло -> завершаем сценарий и блокируем "ЭКЗАМЕН" до нового 0xD1
                isExamRunning = false;
                isDeviceReady = false;
                updateButtonsState();

                udpClient.sendCommand(UdpTrainerClient.CMD_STOP_SCENARIO);
                tvStatus.setText("Время экзамена истекло! ");
                tvStatus.setTextColor(0xFF0044AA);
            }
        }
    };


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // В начале метода onCreate() (до setContentView):

            setShowWhenLocked(true);
            setTurnScreenOn(true);

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON |
                        WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD |
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        );

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // Пустое тело: полностью блокирует закрытие пульта жестом или кнопкой «Назад»
            }
        });

        hideSystemBars();

        tvWifiBadge = findViewById(R.id.tvWifiBadge);
        tvTimer = findViewById(R.id.tvTimer);
        tvStatus = findViewById(R.id.tvStatus);
        ivVideoStream = findViewById(R.id.ivVideoStream);
        btnPower = findViewById(R.id.btnPower);
        btnExam = findViewById(R.id.btnExam);
        btnStop = findViewById(R.id.btnStop);

        acquireLocks();
        updateHotspotStatusBadge();

        udpClient = new UdpTrainerClient(this);
        setupButtons();
        isTrainerConnected = false;
        isDeviceReady = false;
        isDeviceStarted = false;
        updateButtonsState();
        udpClient.start();
    }

    private void acquireLocks() {
        WifiManager wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifiManager != null) {
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Ptrxcs:WifiLock");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ptrxcs:CpuWakeLock");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void updateHotspotStatusBadge() {
        String localIp = getHotspotIpAddress();
        tvWifiBadge.setText("AP Активна | IP: " + localIp);
        tvWifiBadge.setTextColor(0xFF0044AA);
    }
    // Проверка: включена ли системная точка доступа Wi-Fi
    private boolean isHotspotEnabled() {
        try {
            WifiManager wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifiManager != null) {
                java.lang.reflect.Method method = wifiManager.getClass().getDeclaredMethod("isWifiApEnabled");
                method.setAccessible(true);
                Boolean enabled = (Boolean) method.invoke(wifiManager);
                if (enabled != null && enabled) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }

        // Резервная проверка по активному сетевому интерфейсу (ap0 / swlan0)
        String ip = getHotspotIpAddress();
        return ip != null && !ip.equals("не определён");
    }
    @Override
    protected void onResume() {
        super.onResume();
        checkAndPromptHotspot();
    }

    private void checkAndPromptHotspot() {
        if (isHotspotEnabled()) {
            updateHotspotStatusBadge();
            return;
        }

        tvWifiBadge.setText("○ Точка доступа ВЫКЛЮЧЕНА");
        tvWifiBadge.setTextColor(0xFFCC0000);

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Точка доступа Wi-Fi выключена")
                .setMessage("Для связи с тренажёром необходимо включить точку доступа Wi-Fi (ForgeUI-P4-P2P).")
                .setCancelable(false)
                .setPositiveButton("Включить", (dialog, which) -> openHotspotSettings())
                .setNegativeButton("Позже", null)
                .show();
    }

    private void openHotspotSettings() {
        try {
            // Прямой переход в меню "Точка доступа Wi-Fi" на Xiaomi HyperOS
            Intent intent = new Intent();
            intent.setClassName("com.android.settings", "com.android.settings.wifi.tether.WifiTetherSettings");
            startActivity(intent);
        } catch (Exception e) {
            try {
                // Запасной стандартный Intent Android
                Intent intent = new Intent("android.settings.TETHER_SETTINGS");
                startActivity(intent);
            } catch (Exception ex) {
                startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));
            }
        }
    }

    private String getHotspotIpAddress() {
        try {
            for (NetworkInterface intf : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!intf.isUp() || intf.isLoopback()) continue;
                String name = intf.getName().toLowerCase(Locale.US);
                if (name.contains("ap") || name.contains("wlan") || name.contains("swlan")) {
                    for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                        if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                            return addr.getHostAddress();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "не определён";
    }

    private void setupButtons() {
        // Кнопка "Включить" -> старт/стоп видеопотока
        btnPower.setOnClickListener(v -> {
            if (!isTrainerConnected || !isDeviceStarted) return;

            TrainerPrefs prefs = new TrainerPrefs(this);
            int duration = prefs.getSessionDuration();
            float collaps = prefs.getLungCollapsPress();
            float recov   = prefs.getLungRecovPress();

            java.nio.ByteBuffer argsBuf = java.nio.ByteBuffer.allocate(10);
            argsBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            argsBuf.putShort((short) (duration & 0xFFFF));
            argsBuf.putFloat(collaps);
            argsBuf.putFloat(recov);

            // Отправляем команды тренажёру
            udpClient.sendCommand(UdpTrainerClient.CMD_PREPARE_SCENARIO, argsBuf.array());
            udpClient.sendCommand(UdpTrainerClient.CMD_START_STREAM);
            udpClient.setKeepStreamAlive(true);

            // Внутреннее состояние
            isStreamActive = true;
            frameCounter = 0;
            lastFpsTimestamp = System.currentTimeMillis();

            // Блокируем кнопку до завершения сессии
            setButtonActive(btnPower, false);
            tvStatus.setText("Подготовка сценария...");
            tvStatus.setTextColor(0xFF0044AA);
        });

        // Кнопка "ЭКЗАМЕН" -> подготовка + запуск сценария и таймера
        // + обратный отсчёт от trnVar_SessionDuration
         btnExam.setOnClickListener(v -> {
             if (!isDeviceReady) return;
            TrainerPrefs prefs = new TrainerPrefs(this);
            remainingSeconds = prefs.getSessionDuration();
            updateTimerDisplay(remainingSeconds);

            udpClient.sendCommand(UdpTrainerClient.CMD_START_SCENARIO);

            isExamRunning = true;
            timerHandler.removeCallbacks(timerRunnable);
            timerHandler.postDelayed(timerRunnable, 1000);
            tvStatus.setText("ЭКЗАМЕН запущен (" + remainingSeconds + " сек)");
        });

        // Кнопка "СТОП" -> остановка обратного отсчёта и аварийный стоп 0xD1...
        btnStop.setOnClickListener(v -> {
            // Остановить таймер
            isExamRunning = false;
            timerHandler.removeCallbacks(timerRunnable);

            // Команды тренажёру
            udpClient.sendCommand(UdpTrainerClient.CMD_STOP_SCENARIO);
            udpClient.sendCommand(UdpTrainerClient.CMD_STOP_STREAM);
            //udpClient.setKeepStreamAlive(false);

            // Сброс состояния пульта
            isStreamActive = false;
            isDeviceReady = false;

            // Вернуть кнопки к исходному виду
            updateButtonsState();

            tvStatus.setText("СТОП: ожидание подключения тренажёра");
            tvStatus.setTextColor(0xFFCC0000);
        });


        // Кнопка настроек

        ImageButton btnExpand = findViewById(R.id.btnExpand);
        if (btnExpand != null) {
            btnExpand.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, SettingsActivity.class);
                startActivity(intent);
            });
        } else {
            Log.e("MainActivity", "Кнопка btnExpand не найдена в разметке!");
        }

        // ******** Service mode ************************
        TextView tvBrand = findViewById(R.id.tvBrand);
        final Handler serviceHandler = new Handler(Looper.getMainLooper());
        final Runnable openServiceMenu = () -> {
            try {
                // Выходим из режима киоска (Lock Task Mode)
                stopLockTask();
            } catch (Exception ignored) {
            }
            // Открываем системные настройки Android
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        };
        // TODO Lambda ???
        tvBrand.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    serviceHandler.postDelayed(openServiceMenu, 4000); // 4 секунды удержания
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    serviceHandler.removeCallbacks(openServiceMenu);
                    return true;
            }
            return false;
        });

    }

    // --- Коллбэки от UdpTrainerClient ---

    @Override
    public void onFrameReceived(Bitmap frame) {
        ivVideoStream.setImageBitmap(frame);

        frameCounter++;
        long now = System.currentTimeMillis();
        if (now - lastFpsTimestamp >= 1000) {
            int fps = frameCounter;
            frameCounter = 0;
            lastFpsTimestamp = now;
            tvStatus.setText(String.format(Locale.US, "Видеопоток: %d FPS (%dx%d)",
                    fps, frame.getWidth(), frame.getHeight()));
        }
    }

    @Override
    public void onTelemetryReceived(byte[] payload) {
        // Здесь можно разбирать байты телеметрии (давление, состояние клапанов и т.д.)
    }

    @Override
    public void onConnectionStateChanged(boolean connected, String deviceIp) {
        isTrainerConnected = connected;
        String localIp = getHotspotIpAddress();

        if (connected) {
            tvWifiBadge.setText("AP: " + localIp + " ● Тренажёр: " + deviceIp);
            tvWifiBadge.setTextColor(0xFF008800);
            udpClient.sendCommand(UdpTrainerClient.CMD_PING);
            tvStatus.setText("Тренажёр подключён, запрос состояния...");
            tvStatus.setTextColor(0xFF0044AA);
        } else {
            isDeviceStarted = false;
            isDeviceReady = false;
            isStreamActive = false;
            isExamRunning = false;
            timerHandler.removeCallbacks(timerRunnable);
            udpClient.setKeepStreamAlive(false);

            tvWifiBadge.setText("AP: " + localIp + " ○ Нет сигнала");
            tvWifiBadge.setTextColor(0xFFCC0000);
            tvStatus.setText("Связь потеряна...");
        }
        updateButtonsState();
    }

    @Override
    public void onCommandReceived(byte cmdCode, byte[] args) {
        if (cmdCode == UdpTrainerClient.CMD_DEVICE_READY) {
            isDeviceReady = true;
            setButtonActive(btnExam, true);
            tvStatus.setText("Тренажёр ГОТОВ к экзамену");
            tvStatus.setTextColor(0xFF008800);

        } else if (cmdCode == UdpTrainerClient.CMD_DEVICE_STARTED) {
            // Тренажёр вернулся в READY_TO_WORK — полный сброс сессии
            isDeviceStarted = true;
            isTrainerConnected = true;
            isStreamActive = false;
            isExamRunning = false;
            isDeviceReady = false;
            timerHandler.removeCallbacks(timerRunnable);

            updateButtonsState();
            tvStatus.setText("Тренажёр готов к работе");
            tvStatus.setTextColor(0xFF0044AA);
        }
    }


    @Override
    public void onStatusMessage(String msg) {
        tvStatus.setText(msg);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        timerHandler.removeCallbacks(timerRunnable);
        if (udpClient != null) {
            udpClient.stop();
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }
    private void updateTimerDisplay(int totalSec) {
        int mins = Math.max(0, totalSec) / 60;
        int secs = Math.max(0, totalSec) % 60;
        tvTimer.setText(String.format(Locale.US, "%02d : %02d", mins, secs));
    }
    // Вспомогательный метод для включения/отключения кнопки с визуальным затемнением
    private void setButtonActive(Button btn, boolean active) {
        btn.setEnabled(active);
        btn.setAlpha(active ? 1.0f : 0.4f); // Неактивная кнопка становится полупрозрачной
    }

    private void updateButtonsState() {
        // «Включить» — активна только когда тренажёр подключён и прислал DEVICE_STARTED
        setButtonActive(btnPower, isTrainerConnected && isDeviceStarted && !isStreamActive);

        // «ЭКЗАМЕН» — активна только когда получена готовность
        setButtonActive(btnExam, isTrainerConnected && isDeviceReady);

        // «СТОП» — всегда активна
        setButtonActive(btnStop, true);
    }
    private void setStreamActive(boolean active) {
        isStreamActive = active;
        btnPower.setText(active ? "Выключить" : "Включить");
    }
}
