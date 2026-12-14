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

import org.json.JSONArray;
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

    /** 界面回调（空实现可只覆盖需要的方法）。 */
    public abstract static class Callback {
        public void onLog(String text) { }
        public void onProgress(String stage, int percent) { }
        public void onResult(JSONObject result) { }
        public void onStatus() { }
    }

    private static Callback callback;
    private static final List<String> logBuffer = new ArrayList<>();
    private static final AtomicInteger clients = new AtomicInteger(0);
    private static volatile int currentPort = Protocol.DEFAULT_PORT;
    private static volatile boolean bluetoothOn = false;
    private static volatile String progressStage = "空闲";
    private static volatile int progressPercent = 0;
    private static volatile JSONObject lastResult;
    private static volatile long taskCount = 0, totalOps = 0, totalMs = 0;
    private static volatile AtomicBoolean cancelFlag = new AtomicBoolean(false);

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
    public static String progressStage() { return progressStage; }
    public static int progressPercent() { return progressPercent; }
    public static JSONObject lastResult() { return lastResult; }
    public static long taskCount() { return taskCount; }
    public static long totalOps() { return totalOps; }
    public static long totalMs() { return totalMs; }
    public static List<String> logs() { synchronized (logBuffer) { return new ArrayList<>(logBuffer); } }

    public static void setCallback(Callback c) { callback = c; }

    public static void start(Context c, int port) {
        try {
            Intent i = new Intent(c, RunnerService.class);
            i.putExtra("port", port);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            appendStatic("启动服务失败：" + e.getMessage());
        }
    }

    public static void stop(Context c) {
        try { c.stopService(new Intent(c, RunnerService.class)); }
        catch (Exception ignored) { }
    }

    public static void toggleBluetooth(boolean on) {
        RunnerService s = instance;
        if (s == null) return;
        if (on) s.startBluetooth(); else s.stopBluetooth();
    }

    /** 请求取消当前任务（在当前内核/轮次边界生效）。 */
    public static void cancelTask() {
        cancelFlag.set(true);
        appendStatic("已收到取消请求，将在当前轮次结束后生效");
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
        try {
            startForeground(1, notification());
        } catch (Exception e) {
            log("前台服务启动失败：" + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!stop.get() && server == null) {
            Discovery.serve(currentPort, device, stop);
            startTcp();
            log("服务启动 · 监听 0.0.0.0:" + currentPort + " · UDP 发现 " + Protocol.DISCOVERY_PORT);
            log("设备 " + device);
            notifyStatus();
        }
        return START_STICKY;
    }

    private Notification notification() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL, "算力运行端",
                            NotificationManager.IMPORTANCE_LOW);
                    ch.setDescription("保持算力任务监听");
                    nm.createNotificationChannel(ch);
                }
            } catch (Exception ignored) { }
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.mipmap.ic_launcher)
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
                    notifyStatus();
                    connPool.execute(() -> {
                        try { handle(l); }
                        finally { clients.decrementAndGet(); l.close(); notifyStatus(); }
                    });
                }
            } catch (Exception e) {
                if (!stop.get()) log("TCP 监听异常：" + e.getMessage());
            }
        });
    }

    private void startBluetooth() {
        if (bluetoothOn) return;
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null || !ad.isEnabled()) { log("蓝牙未开启"); return; }
            btServer = ad.listenUsingRfcommWithServiceRecord(
                    Protocol.BT_SERVICE_NAME, UUID.fromString(Protocol.BT_UUID));
            bluetoothOn = true;
            log("蓝牙监听已开启");
            notifyStatus();
            final BluetoothServerSocket bs = btServer;
            connPool.execute(() -> {
                try {
                    while (!stop.get() && bluetoothOn) {
                        BluetoothSocket s = bs.accept();
                        final Link l = Link.fromBluetooth(s);
                        clients.incrementAndGet();
                        log("蓝牙客户端接入");
                        notifyStatus();
                        connPool.execute(() -> {
                            try { handle(l); }
                            finally { clients.decrementAndGet(); l.close(); notifyStatus(); }
                        });
                    }
                } catch (Exception e) {
                    if (bluetoothOn && !stop.get()) log("蓝牙监听结束：" + e.getMessage());
                }
            });
        } catch (SecurityException e) {
            log("蓝牙权限不足，请授权 BLUETOOTH_CONNECT 后重试");
        } catch (Exception e) {
            log("蓝牙监听失败：" + e.getMessage());
        }
    }

    private void stopBluetooth() {
        bluetoothOn = false;
        try { if (btServer != null) btServer.close(); } catch (Exception ignored) { }
        btServer = null;
        log("蓝牙监听已关闭");
        notifyStatus();
    }

    private JSONObject capsReply() {
        JSONObject o = Protocol.msg(Protocol.TYPE_CAPS_REPLY);
        try {
            o.put("port", currentPort);
            o.put("device", device);
            o.put("cores", Runtime.getRuntime().availableProcessors());
            o.put("bluetooth", bluetoothOn);
            o.put("engineVersion", Protocol.ENGINE_VERSION);
            JSONArray arr = new JSONArray();
            String[] ids = Bench.kernelIds(), names = Bench.kernelNames();
            for (int i = 0; i < ids.length; i++) {
                JSONObject k = new JSONObject();
                k.put("id", ids[i]);
                k.put("name", names[i]);
                arr.put(k);
            }
            o.put("kernels", arr);
        } catch (Exception ignored) { }
        return o;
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
                } else if (Protocol.TYPE_CAPS.equals(type)) {
                    l.send(capsReply());
                    log("能力查询 → 已返回 " + Bench.kernelIds().length + " 项内核");
                } else if (Protocol.TYPE_CANCEL.equals(type)) {
                    cancelTask();
                    JSONObject m = Protocol.msg(Protocol.TYPE_ACK);
                    m.put("task", "cancel");
                    l.send(m);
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
                        cancelFlag.set(false);
                        Bench.Sink sink = new Bench.Sink() {
                            public void log(String text) {
                                JSONObject m = Protocol.msg(Protocol.TYPE_LOG);
                                try { m.put("id", id); m.put("text", text); l.send(m); }
                                catch (Exception ignored) { }
                                RunnerService.this.log(text);
                            }
                            public void progress(String stage, int percent) {
                                progressStage = stage;
                                progressPercent = percent;
                                JSONObject m = Protocol.msg(Protocol.TYPE_PROGRESS);
                                try {
                                    m.put("id", id);
                                    m.put("stage", stage);
                                    m.put("percent", percent);
                                    l.send(m);
                                } catch (Exception ignored) { }
                                Callback cb = callback;
                                if (cb != null) cb.onProgress(stage, percent);
                            }
                        };
                        JSONObject res = Bench.execute(task, p, sink, cancelFlag);
                        try {
                            res.put("device", device);
                            if (Protocol.TYPE_RESULT.equals(res.optString("type", ""))) {
                                res.put("tempNow", SysInfo.temperature());
                                res.put("freqNow", SysInfo.cpuFreqMhz());
                                res.put("battery", SysInfo.battery(RunnerService.this));
                                float[] mm = SysInfo.memory();
                                res.put("memNow", Math.round(mm[2] * 10) / 10.0);
                                res.put("kernelVersion", SysInfo.kernelVersion());
                                res.put("uptimeHours", Math.round(SysInfo.uptimeHours() * 10) / 10.0);
                                res.put("engineVersion", Protocol.ENGINE_VERSION);
                            }
                        } catch (Exception ignored) { }
                        if (Protocol.TYPE_RESULT.equals(res.optString("type", ""))) {
                            lastResult = res;
                            taskCount++;
                            totalOps += res.optLong("ops", 0);
                            totalMs += res.optLong("elapsedMs", 0);
                            progressStage = "完成";
                            progressPercent = 100;
                            Callback cb = callback;
                            if (cb != null) cb.onResult(res);
                        } else {
                            progressStage = "空闲";
                            progressPercent = 0;
                        }
                        try { l.send(res); } catch (Exception e) { log("结果回传失败：" + e.getMessage()); }
                        log("结果已回传 · " + res.optString("type", "") + " · "
                                + res.optLong("score", 0) + " 分");
                        notifyStatus();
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
        appendStatic(line);
        Callback cb = callback;
        if (cb != null) {
            try { cb.onLog(line); } catch (Exception ignored) { }
        }
    }

    private static void appendStatic(String line) {
        synchronized (logBuffer) {
            logBuffer.add(line);
            if (logBuffer.size() > 200) logBuffer.remove(0);
        }
    }

    private static void notifyStatus() {
        Callback cb = callback;
        if (cb != null) {
            try { cb.onStatus(); } catch (Exception ignored) { }
        }
    }

    @Override
    public void onDestroy() {
        stop.set(true);
        cancelFlag.set(true);
        stopBluetooth();
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        connPool.shutdownNow();
        taskQueue.shutdownNow();
        instance = null;
        progressStage = "空闲";
        progressPercent = 0;
        log("服务已停止");
        notifyStatus();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
