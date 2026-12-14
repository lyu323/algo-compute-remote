package com.lyu323.algocompute.runner;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lyu323.algocompute.shared.Protocol;
import com.lyu323.algocompute.shared.SysInfo;
import com.lyu323.algocompute.shared.Ui;

import java.util.List;
import java.util.Locale;

/** 运行端界面：配置监听端口、开关服务与蓝牙通道、查看任务日志与状态。 */
public class MainActivity extends Activity {

    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean alive = true;
    private EditText portEdit;
    private TextView statusTv, metaTv, statTv, logTv;
    private TextView startBtn, btBtn;
    private long[] prevCpu;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        prevCpu = SysInfo.cpuSnapshot();
        RunnerService.setListener(text -> h.post(() -> appendLog(text)));
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1001);
                }
            } catch (Exception ignored) { }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{
                            "android.permission.BLUETOOTH_CONNECT"}, 1002);
                }
            } catch (Exception ignored) { }
        }
        renderLogs();
        h.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            refreshStatus();
            h.postDelayed(this, 1000);
        }
    };

    private android.view.View buildUi() {
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 28));
        sc.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = Ui.text(this, "算法算力 · 运行端", 30, Ui.TEXT, true);
        root.addView(title, Ui.matchWidth(2, this));
        TextView sub = Ui.text(this, "负责执行客户端下发的算法算力任务，并回传结果", 12, Ui.MUTED, false);
        root.addView(sub, Ui.matchWidth(12, this));

        LinearLayout status = Ui.card(this);
        status.addView(Ui.label(this, "监听状态"));
        statusTv = Ui.text(this, "未启动", 20, Ui.YELLOW, true);
        statusTv.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        status.addView(statusTv);
        metaTv = Ui.text(this, "", 11, Ui.MUTED, false);
        metaTv.setLineSpacing(Ui.dp(this, 3), 1f);
        status.addView(metaTv);
        statTv = Ui.text(this, "", 11, Ui.MUTED, false);
        statTv.setPadding(0, Ui.dp(this, 8), 0, 0);
        status.addView(statTv);
        root.addView(status);

        LinearLayout ctrl = Ui.card(this);
        ctrl.addView(Ui.text(this, "⚙ 服务控制", 15, Ui.TEXT, true));
        portEdit = new EditText(this);
        portEdit.setText(String.valueOf(Protocol.DEFAULT_PORT));
        portEdit.setSingleLine(true);
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setTextColor(Ui.TEXT);
        portEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        portEdit.setBackground(Ui.round(Ui.BG, 8, this));
        portEdit.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        portEdit.setLayoutParams(Ui.matchWidth(8, this));
        ctrl.addView(portEdit);

        LinearLayout row = Ui.row(this);
        startBtn = Ui.button(this, "启动监听", Ui.GREEN, Ui.BG);
        btBtn = Ui.button(this, "蓝牙监听：关", Ui.CARD2, Ui.PURPLE);
        TextView clearBtn = Ui.button(this, "清空日志", Ui.CARD2, Ui.MUTED);
        for (TextView b : new TextView[]{startBtn, btBtn, clearBtn}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, 0, Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
            row.addView(b);
        }
        ctrl.addView(row);
        TextView tip = Ui.text(this,
                "同机双开：客户端填 127.0.0.1:端口；同 WiFi：填本机局域网 IP；内网穿透：把本机端口映射出去，客户端填公网域名:端口。端口可自定义，UDP "
                        + Protocol.DISCOVERY_PORT + " 用于局域网自动发现。",
                10.5f, Ui.MUTED, false);
        tip.setLineSpacing(Ui.dp(this, 3), 1f);
        tip.setPadding(0, Ui.dp(this, 10), 0, 0);
        ctrl.addView(tip);
        root.addView(ctrl);

        LinearLayout log = Ui.card(this);
        log.addView(Ui.label(this, "运行日志"));
        logTv = Ui.text(this, "等待服务启动…", 10.5f, Ui.GREEN, false);
        logTv.setLineSpacing(Ui.dp(this, 3), 1f);
        log.addView(logTv);
        root.addView(log);

        startBtn.setOnClickListener(v -> toggleService());
        btBtn.setOnClickListener(v -> toggleBluetooth());
        clearBtn.setOnClickListener(v -> { logTv.setText(""); });
        return sc;
    }

    private int port() {
        try {
            int p = Integer.parseInt(portEdit.getText().toString().trim());
            return (p > 0 && p <= 65535) ? p : Protocol.DEFAULT_PORT;
        } catch (Exception e) { return Protocol.DEFAULT_PORT; }
    }

    private void toggleService() {
        if (RunnerService.isRunning()) {
            RunnerService.stop(this);
            statusTv.setText("已停止");
            statusTv.setTextColor(Ui.YELLOW);
            startBtn.setText("启动监听");
            startBtn.setBackground(Ui.round(Ui.GREEN, 10, this));
        } else {
            int p = port();
            RunnerService.start(this, p);
            statusTv.setText("启动中…");
            statusTv.setTextColor(Ui.ACCENT);
            startBtn.setText("停止监听");
            startBtn.setBackground(Ui.round(Ui.RED, 10, this));
        }
    }

    private void toggleBluetooth() {
        boolean on = !RunnerService.bluetoothEnabled();
        if (on && !RunnerService.isRunning()) {
            appendLog("请先启动监听服务");
            return;
        }
        RunnerService.toggleBluetooth(on);
        btBtn.setText("蓝牙监听：" + (on ? "开" : "关"));
    }

    private void refreshStatus() {
        boolean running = RunnerService.isRunning();
        statusTv.setText(running ? "● 监听中" : "○ 未启动");
        statusTv.setTextColor(running ? Ui.GREEN : Ui.YELLOW);
        startBtn.setText(running ? "停止监听" : "启动监听");
        btBtn.setText("蓝牙监听：" + (RunnerService.bluetoothEnabled() ? "开" : "关"));
        metaTv.setText("TCP 0.0.0.0:" + (running ? RunnerService.port() : port())
                + " · 连接客户端 " + RunnerService.clientCount()
                + "\n设备：" + SysInfo.deviceLine()
                + "\n处理器：" + SysInfo.cpuModel()
                + "\nABI：" + SysInfo.abi()
                + "\n核心数：" + Runtime.getRuntime().availableProcessors());

        long[] cur = SysInfo.cpuSnapshot();
        float u = SysInfo.cpuUsage(prevCpu, cur);
        prevCpu = cur;
        float[] m = SysInfo.memory();
        int f = SysInfo.cpuFreqMhz();
        float t = SysInfo.temperature();
        statTv.setText(String.format(Locale.US,
                "CPU %.1f%% · 内存 %.0f%% (%.0f/%.0f MB) · 频率 %s · 温度 %s · 电池 %s",
                Math.max(0, u), m[2], m[1], m[0],
                f > 0 ? f + " MHz" : "受限",
                t >= 0 ? String.format(Locale.US, "%.1f°C", t) : "受限",
                SysInfo.battery(this)));
    }

    private void renderLogs() {
        List<String> logs = RunnerService.logs();
        if (logs.isEmpty()) return;
        StringBuilder b = new StringBuilder();
        int from = Math.max(0, logs.size() - 60);
        for (int i = from; i < logs.size(); i++) {
            if (b.length() > 0) b.append('\n');
            b.append(logs.get(i));
        }
        logTv.setText(b.toString());
    }

    private void appendLog(String s) {
        String old = logTv.getText().toString();
        if ("等待服务启动…".equals(old)) old = "";
        String[] lines = (old + (old.isEmpty() ? "" : "\n") + s).split("\n");
        int from = Math.max(0, lines.length - 60);
        StringBuilder b = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            if (b.length() > 0) b.append('\n');
            b.append(lines[i]);
        }
        logTv.setText(b.toString());
    }

    @Override
    protected void onDestroy() {
        alive = false;
        RunnerService.setListener(null);
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
