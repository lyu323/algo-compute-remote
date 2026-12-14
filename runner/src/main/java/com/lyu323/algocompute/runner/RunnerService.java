package com.lyu323.algocompute.runner;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.lyu323.algocompute.shared.Bench;
import com.lyu323.algocompute.shared.Discovery;
import com.lyu323.algocompute.shared.Link;
import com.lyu323.algocompute.shared.Protocol;
import com.lyu323.algocompute.shared.SysInfo;

import org.json.JSONObject;

import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** 运行端：监听 TCP / 蓝牙，串行执行客户端下发的算力任务并回传结果。 */
public class RunnerService extends Service {

    private static final String CHANNEL = "algo_runner_channel";
    private static RunnerService instance;

    public interface Listener { void onLog(String text); }

    private static Listener listener;
    private static final List<String> logBuffer = new ArrayList<>();
    private static final AtomicInteger clients = new AtomicInteger(0);
    private static volatile int currentPort = Protocol.DEFAULT_PORT;
    private static volatile boolean bluetoothOn = false;

    private final AtomicBoolean stop = new AtomicBoolean(false);
    private final ExecutorService connPool = Executors.newCachedThreadPool();
    private final ExecutorService taskQueue = Executors.newSingleThreadExecutor();
    private ServerSocket server;
    private BluetoothServerSocket btServer;
    private String device;

    public static boolean isRunning() { return instance != null && !instance.stop.get(); }
    public static int port() { return currentPort; }
    public static int clientCount() { return clients.get(); }
    public static boolean bluetoothEnabled() { return bluetoothOn; }
    public static List<String> logs() { synchronized (logBuffer) { return new ArrayList<>(logBuffer); } }

    public static void setListener(Listener l) { listener = l; }

    public static void start(Context c, int port) {
        Intent i = new Intent(c, RunnerService.class);
        i.putExtra("port", port);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, RunnerService.class));
    }

    public static void toggleBluetooth(boolean on) {
        RunnerService s = instance;
        if (s == null) return;
        if (on) s.startBluetooth(); else s.stopBluetooth();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        device = SysInfo.deviceLine();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        currentPort = intent == null ? Protocol.DEFAULT_PORT
                : intent.getIntExtra("port", Protocol.DEFAULT_PORT);
        if (currentPort <= 0 || currentPort > 65535) currentPort = Protocol.DEFAULT_PORT;
        startForeground(1, notification());
        if (!stop.get() && server == null) {
            Discovery.serve(currentPort, device, stop);
            startTcp();
            log("服务启动 · 监听 0.0.0.0:" + currentPort + " · UDP 发现 " + Protocol.DISCOVERY_PORT);
            log("设备 " + device);
        }
        return START_STICKY;
    }

    private Notification notification() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "算力运行端",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("保持算力任务监听");
                nm.createNotificationChannel(ch);
            }
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("算法算力 · 运行端")
                .setContentText("监听端口 " + currentPort + " · 等待指令")
                .setOngoing(true)
                .build();
    }

    private void startTcp() {
        connPool.execute(() -> {
            try {
                server = new ServerSocket(currentPort, 50,
                        java.net.InetAddress.getByName("0.0.0.0"));
                log("TCP 监听就绪");
                while (!stop.get()) {
                    Socket s = server.accept();
                    s.setKeepAlive(true);
                    final Link l = Link.fromTcp(s);
                    clients.incrementAndGet();
                    log("客户端接入：" + s.getRemoteSocketAddress());
                    connPool.execute(() -> {
                        try { handle(l); }
                        finally { clients.decrementAndGet(); l.close(); }
                    });
                }
            } catch (Exception e) {
                if (!stop.get()) log("TCP 监听异常：" + e.getMessage());
            }
        });
    }

    /** 蓝牙 RFCOMM 通道（可选），与 TCP 共用同一套协议。 */
    private void startBluetooth() {
        if (bluetoothOn) return;
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null || !ad.isEnabled()) { log("蓝牙未开启"); return; }
            btServer = ad.listenUsingRfcommWithServiceRecord(
                    Protocol.BT_SERVICE_NAME, UUID.fromString(Protocol.BT_UUID));
            bluetoothOn = true;
            log("蓝牙监听已开启");
            final BluetoothServerSocket bs = btServer;
            connPool.execute(() -> {
                try {
                    while (!stop.get() && bluetoothOn) {
                        BluetoothSocket s = bs.accept();
                        final Link l = Link.fromBluetooth(s);
                        clients.incrementAndGet();
                        log("蓝牙客户端接入");
                        connPool.execute(() -> {
                            try { handle(l); }
                            finally { clients.decrementAndGet(); l.close(); }
                        });
                    }
                } catch (Exception e) {
                    if (bluetoothOn && !stop.get()) log("蓝牙监听结束：" + e.getMessage());
                }
            });
        } catch (SecurityException e) {
            log("蓝牙权限不足，请授权 BLUETOOTH_CONNECT");
        } catch (Exception e) {
            log("蓝牙监听失败：" + e.getMessage());
        }
    }

    private void stopBluetooth() {
        bluetoothOn = false;
        try { if (btServer != null) btServer.close(); } catch (Exception ignored) { }
        btServer = null;
        log("蓝牙监听已关闭");
    }

    private void handle(final Link l) {
        try {
            while (!stop.get()) {
                JSONObject o = l.recv();
                if (o == null) break;
                String type = o.optString("type", "");
                if (Protocol.TYPE_PING.equals(type)) {
                    JSONObject pong = Protocol.msg(Protocol.TYPE_PONG);
                    pong.put("device", device);
                    pong.put("port", currentPort);
                    pong.put("bluetooth", bluetoothOn);
                    l.send(pong);
                    log("PING → PONG");
                } else if (Protocol.TYPE_TASK.equals(type)) {
                    final String id = o.optString("id", "");
                    final String task = o.optString("task", "");
                    JSONObject pp = o.optJSONObject("params");
                    final JSONObject p = pp == null ? Protocol.defaultParams() : pp;
                    JSONObject ack = Protocol.msg(Protocol.TYPE_ACK);
                    ack.put("id", id);
                    ack.put("task", task);
                    l.send(ack);
                    log("接收任务 " + Protocol.taskName(task) + " [" + id + "]");
                    taskQueue.execute(() -> {
                        Bench.Sink sink = text -> {
                            JSONObject m = Protocol.msg(Protocol.TYPE_LOG);
                            try {
                                m.put("id", id);
                                m.put("text", text);
                                l.send(m);
                            } catch (Exception ignored) { }
                            log(text);
                        };
                        JSONObject res = Bench.execute(task, p, sink);
                        try { res.put("device", device); } catch (Exception ignored) { }
                        try { l.send(res); } catch (Exception e) { log("结果回传失败：" + e.getMessage()); }
                        log("结果已回传 · " + res.optLong("score", 0) + " 分");
                    });
                }
            }
        } catch (Exception e) {
            if (!stop.get()) log("连接处理结束：" + e.getMessage());
        } finally {
            log("客户端断开");
        }
    }

    private void log(String s) {
        String line = "[" + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date()) + "] " + s;
        synchronized (logBuffer) {
            logBuffer.add(line);
            if (logBuffer.size() > 200) logBuffer.remove(0);
        }
        Listener li = listener;
        if (li != null) li.onLog(line);
    }

    @Override
    public void onDestroy() {
        stop.set(true);
        stopBluetooth();
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        connPool.shutdownNow();
        taskQueue.shutdownNow();
        instance = null;
        log("服务已停止");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
