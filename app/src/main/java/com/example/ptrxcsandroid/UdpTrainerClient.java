package com.example.ptrxcsandroid;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UdpTrainerClient {
    private static final String TAG = "UdpTrainerClient";
    public static final int UDP_PORT = 3333;
    public static final byte MAGIC = 0x55;
    private static final int HEADER_SIZE = 10;

    // Типы пакетов
    public static final byte PKT_TYPE_CMD         = 0x01;
    public static final byte PKT_TYPE_TELEMETRY   = 0x02;
    public static final byte PKT_TYPE_MJPEG_CHUNK = 0x03;
    public static final byte PKT_TYPE_ACK         = 0x04;

    // Команды пульта
    public static final byte CMD_PING			  = (byte)0x01;  // пинг, просто пинг
    public static final byte CMD_DEVICE_STARTED   = (byte)0x0F;
    public static final byte CMD_START_STREAM     = (byte) 0xA1;
    public static final byte CMD_STOP_STREAM      = (byte) 0xA2;
    public static final byte CMD_PREPARE_SCENARIO = (byte) 0xB0;
    public static final byte CMD_START_SCENARIO   = (byte) 0xB1;
    public static final byte CMD_STOP_SCENARIO    = (byte) 0xB2;
    public static final byte CMD_EMERGENCY_STOP   = (byte) 0xB5;
    public static final byte CMD_SET_LIGHT        = (byte) 0xC1;
    public static final byte CMD_SET_PUMP_IN      = (byte) 0xC2;
    public static final byte CMD_SET_PUMP_OUT     = (byte) 0xC3;
    public static final byte CMD_SET_DUMP_VALVE   = (byte) 0xC4;
    public static final byte CMD_RESET_ERROR      = (byte) 0xC5;
    public static final byte CMD_DEVICE_ACTIVE    = (byte) 0xD0;
    public static final byte CMD_DEVICE_READY   = (byte) 0xD1;
    public static final byte CMD_ERROR_NOTIFY     = (byte) 0xFF;

    public interface Listener {
        void onFrameReceived(Bitmap frame);
        void onTelemetryReceived(byte[] payload);
        void onCommandReceived(byte cmdCode, byte[] args);
        void onConnectionStateChanged(boolean connected, String deviceIp);
        void onStatusMessage(String msg);
    }

    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService rxExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService txExecutor = Executors.newSingleThreadExecutor();

    private DatagramSocket socket;
    private volatile boolean isRunning = false;
    private volatile boolean keepStreamAlive = false;
    private volatile InetAddress deviceAddress = null;
    private volatile long lastPacketTimeMs = 0;
    private volatile boolean isConnected = false;
    private int txSeqNum = 0;

    // Динамическая сборка MJPEG-кадра
    private final byte[][] frameChunks = new byte[128][];
    private int currentFrameSeq = -1;
    private int receivedPartsCount = 0;

    // Пункт 2: Пульс каждые 1000 мс, чтобы Wi-Fi чип планшета не засыпал
    private final Runnable keepAliveRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) return;
            if (keepStreamAlive && deviceAddress != null) {
                sendCommand(CMD_PING);
            }
            mainHandler.postDelayed(this, 1000);
        }
    };

    // Проверка потери связи (таймаут 4 секунды)
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) return;
            long now = System.currentTimeMillis();
            if (isConnected && (now - lastPacketTimeMs > 4000)) {
                isConnected = false;
                Log.w(TAG, "Watchdog: таймаут связи с тренажёром");
                listener.onConnectionStateChanged(false, null);
            }
            mainHandler.postDelayed(this, 1000);
        }
    };

    public UdpTrainerClient(Listener listener) {
        this.listener = listener;
    }

    public void setKeepStreamAlive(boolean active) {
        this.keepStreamAlive = active;
    }

    public void start() {
        if (isRunning) return;
        isRunning = true;
        rxExecutor.execute(this::receiveLoop);
        mainHandler.postDelayed(keepAliveRunnable, 300);
        mainHandler.postDelayed(watchdogRunnable, 1000);
    }

    public void stop() {
        isRunning = false;
        keepStreamAlive = false;
        mainHandler.removeCallbacks(keepAliveRunnable);
        mainHandler.removeCallbacks(watchdogRunnable);
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }

    public void sendCommand(byte cmdCode) {
        sendCommand(cmdCode, new byte[0]);
    }

    public void sendCommand(byte cmdCode, byte[] extraArgs) {
        int extraLen = (extraArgs != null) ? extraArgs.length : 0;
        byte[] payload = new byte[1 + extraLen];
        payload[0] = cmdCode;
        if (extraLen > 0) {
            System.arraycopy(extraArgs, 0, payload, 1, extraLen);
        }
        sendPacketInternal(PKT_TYPE_CMD, payload);
    }

    private void sendPacketInternal(byte pktType, byte[] payload) {
        txExecutor.execute(() -> {
            if (socket == null || socket.isClosed()) return;
            try {
                InetAddress targetAddr = (deviceAddress != null)
                        ? deviceAddress
                        : InetAddress.getByName("255.255.255.255");

                int payloadLen = (payload != null) ? payload.length : 0;
                ByteBuffer buf = ByteBuffer.allocate(HEADER_SIZE + payloadLen);
                buf.order(ByteOrder.LITTLE_ENDIAN);

                buf.put(MAGIC);
                buf.put(pktType);
                buf.putShort((short) (txSeqNum++ & 0xFFFF));
                buf.putShort((short) 1);
                buf.putShort((short) 0);
                buf.putShort((short) payloadLen);

                if (payloadLen > 0) {
                    buf.put(payload);
                }

                byte[] data = buf.array();
                DatagramPacket packet = new DatagramPacket(data, data.length, targetAddr, UDP_PORT);
                socket.send(packet);
            } catch (Exception e) {
                Log.e(TAG, "Ошибка отправки TX: " + e.getMessage());
            }
        });
    }

    private void receiveLoop() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(UDP_PORT));
            socket.setBroadcast(true);
            socket.setReceiveBufferSize(512 * 1024);

            byte[] rxBuf = new byte[2048];
            DatagramPacket packet = new DatagramPacket(rxBuf, rxBuf.length);

            Log.d(TAG, ">>> UDP сокет открыт на порту " + UDP_PORT);

            while (isRunning) {
                socket.receive(packet);
                int len = packet.getLength();
                if (len < HEADER_SIZE) continue;

                ByteBuffer header = ByteBuffer.wrap(rxBuf, 0, len);
                header.order(ByteOrder.LITTLE_ENDIAN);

                byte magic = header.get();
                if (magic != MAGIC) continue;

                String senderIp = packet.getAddress().getHostAddress();
                lastPacketTimeMs = System.currentTimeMillis();

                if (!isConnected || deviceAddress == null || !deviceAddress.equals(packet.getAddress())) {
                    deviceAddress = packet.getAddress();
                    isConnected = true;
                    Log.i(TAG, ">>> Тренажёр обнаружен: " + senderIp);
                    mainHandler.post(() -> listener.onConnectionStateChanged(true, senderIp));
                }

                byte type = header.get();
                int seqNum = header.getShort() & 0xFFFF;
                int totalParts = header.getShort() & 0xFFFF;
                int partIdx = header.getShort() & 0xFFFF;
                int payloadLen = header.getShort() & 0xFFFF;

                if (HEADER_SIZE + payloadLen > len) continue;

                if (type == PKT_TYPE_MJPEG_CHUNK) {
                    handleMjpegChunk(rxBuf, HEADER_SIZE, payloadLen, seqNum, totalParts, partIdx);
                } else if (type == PKT_TYPE_TELEMETRY) {
                    byte[] telData = new byte[payloadLen];
                    System.arraycopy(rxBuf, HEADER_SIZE, telData, 0, payloadLen);
                    mainHandler.post(() -> listener.onTelemetryReceived(telData));
                } else if (type == PKT_TYPE_CMD && payloadLen >= 1) {
                    byte cmdCode = rxBuf[HEADER_SIZE];
                    int argsLen = payloadLen - 1;
                    byte[] args = new byte[argsLen];
                    if (argsLen > 0) {
                        System.arraycopy(rxBuf, HEADER_SIZE + 1, args, 0, argsLen);
                    }
                    mainHandler.post(() -> listener.onCommandReceived(cmdCode, args));
                } else if (type == PKT_TYPE_CMD ){
                    Log.e(TAG, ">>> Command with no payload: " + rxBuf[HEADER_SIZE] );
                }

            }
        } catch (Exception e) {
            if (isRunning) {
                Log.e(TAG, "Ошибка receiveLoop: " + e.getMessage());
                mainHandler.post(() -> listener.onStatusMessage("Ошибка сокета: " + e.getMessage()));
            }
        }
    }

    private void handleMjpegChunk(byte[] src, int offset, int payloadLen,
                                  int seqNum, int totalParts, int partIdx) {
        if (totalParts == 0 || totalParts > frameChunks.length || partIdx >= totalParts) return;

        if (seqNum != currentFrameSeq) {
            currentFrameSeq = seqNum;
            receivedPartsCount = 0;
            Arrays.fill(frameChunks, null);
        }

        if (frameChunks[partIdx] != null) return;

        byte[] chunkData = new byte[payloadLen];
        System.arraycopy(src, offset, chunkData, 0, payloadLen);
        frameChunks[partIdx] = chunkData;
        receivedPartsCount++;

        if (receivedPartsCount == totalParts) {
            int totalBytes = 0;
            for (int i = 0; i < totalParts; i++) {
                totalBytes += frameChunks[i].length;
            }

            byte[] fullJpeg = new byte[totalBytes];
            int pos = 0;
            for (int i = 0; i < totalParts; i++) {
                System.arraycopy(frameChunks[i], 0, fullJpeg, pos, frameChunks[i].length);
                pos += frameChunks[i].length;
            }

            Bitmap bmp = BitmapFactory.decodeByteArray(fullJpeg, 0, totalBytes);
            if (bmp != null) {
                mainHandler.post(() -> listener.onFrameReceived(bmp));
            }
            currentFrameSeq = -1;
        }
    }
}
