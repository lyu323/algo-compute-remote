package com.lyu323.algocompute.runner;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lyu323.algocompute.shared.BarChart;
import com.lyu323.algocompute.shared.Bench;
import com.lyu323.algocompute.shared.MetricChart;
import com.lyu323.algocompute.shared.Protocol;
import com.lyu323.algocompute.shared.SysInfo;
import com.lyu323.algocompute.shared.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 运行端界面：监听控制 + 实时曲线 + 任务进度 + 结果柱状图 + 彩色日志。 */
public class MainActivity extends Activity {

    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean alive = true;
    private EditText portEdit;
    private TextView statusTv, metaTv, statTv, logTv;
    private TextView startBtn, btBtn, progressTv, resultTv, summaryTv;
    private ProgressBar progressBar;
    private MetricChart chart;
    private BarChart barChart;
    private long[] prevCpu;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        prevCpu = SysInfo.cpuSnapshot();
        RunnerService.setCallback(new RunnerService.Callback() {
            public void onLog(String text) { h.post(() -> appendLog(text)); }
            public void onProgress(String stage, int percent) { h.post(() -> renderProgress(stage, percent)); }
            public void onResult(JSONObject r) { h.post(() -> renderResult(r)); }
            public void onStatus() { h.post(MainActivity.this::refreshStatus); }
        });
        requestNeededPermissions();
        renderLogs();
        JSONObject last = RunnerService.lastResult();
        if (last != null) renderResult(last);
        renderProgress(RunnerService.progressStage(), RunnerService.progressPercent());
        h.post(tick);
    }

    private void requestNeededPermissions() {
        try {
            List<String> need = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add("android.permission.POST_NOTIFICATIONS");
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add("android.permission.BLUETOOTH_CONNECT");
            if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1001);
        } catch (Exception ignored) { }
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
        TextView sub = Ui.text(this, "执行下发的算法算力任务 · 全程可视化回传", 12, Ui.MUTED, false);
        root.addView(sub, Ui.matchWidth(12, this));

        // 状态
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

        // 实时曲线
        LinearLayout curve = Ui.card(this);
        curve.addView(Ui.label(this, "实时算力状态 · 最近 60 秒"));
        chart = new MetricChart(this);
        chart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 130)));
        curve.addView(chart);
        TextView legend = Ui.text(this, "━ CPU 占用    ━ 内存占用", 10, Ui.MUTED, false);
        curve.addView(legend);
        root.addView(curve);

        // 任务进度
        LinearLayout prog = Ui.card(this);
        prog.addView(Ui.label(this, "当前任务进度"));
        progressTv = Ui.text(this, "空闲", 14, Ui.ACCENT, true);
        progressTv.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        prog.addView(progressTv);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setLayoutParams(Ui.matchWidth(8, this));
        prog.addView(progressBar);
        LinearLayout prow = Ui.row(this);
        TextView cancelBtn = Ui.button(this, "取消当前任务", Ui.CARD2, Ui.RED);
        TextView clearBtn2 = Ui.button(this, "重置图表", Ui.CARD2, Ui.MUTED);
        for (TextView b : new TextView[]{cancelBtn, clearBtn2}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, 0, Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            prow.addView(b);
        }
        prog.addView(prow);
        cancelBtn.setOnClickListener(v -> RunnerService.cancelTask());
        clearBtn2.setOnClickListener(v -> { barChart.clear(); chart.push(0, 0); });
        root.addView(prog);

        // 结果可视化
        LinearLayout result = Ui.card(this);
        result.addView(Ui.label(this, "最近一次结果 · 分项得分"));
        resultTv = Ui.text(this, "等待任务", 20, Ui.ACCENT, true);
        resultTv.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        result.addView(resultTv);
        summaryTv = Ui.text(this, "尚无结果", 10.5f, Ui.MUTED, false);
        summaryTv.setLineSpacing(Ui.dp(this, 3), 1f);
        result.addView(summaryTv);
        barChart = new BarChart(this);
        barChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        barChart.setPadding(0, Ui.dp(this, 8), 0, 0);
        result.addView(barChart);
        root.addView(result);

        // 服务控制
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
        btBtn = Ui.button(this, "蓝牙：关", Ui.CARD2, Ui.PURPLE);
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
                "同机双开：客户端填 127.0.0.1:端口；同 WiFi 填本机局域网 IP；内网穿透映射本机端口后，客户端填公网域名:端口。端口可自定义，UDP "
                        + Protocol.DISCOVERY_PORT + " 用于局域网自动发现。",
                10.5f, Ui.MUTED, false);
        tip.setLineSpacing(Ui.dp(this, 3), 1f);
        tip.setPadding(0, Ui.dp(this, 10), 0, 0);
        ctrl.addView(tip);
        root.addView(ctrl);

        // 日志
        LinearLayout log = Ui.card(this);
        log.addView(Ui.label(this, "运行日志（绿=完成 / 红=异常 / 紫=任务）"));
        logTv = Ui.text(this, "等待服务启动…", 10.5f, Ui.GREEN, false);
        logTv.setLineSpacing(Ui.dp(this, 3), 1f);
        log.addView(logTv);
        root.addView(log);

        startBtn.setOnClickListener(v -> toggleService());
        btBtn.setOnClickListener(v -> toggleBluetooth());
        clearBtn.setOnClickListener(v -> logTv.setText(""));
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
            RunnerService.start(this, port());
            statusTv.setText("启动中…");
            statusTv.setTextColor(Ui.ACCENT);
            startBtn.setText("停止监听");
            startBtn.setBackground(Ui.round(Ui.RED, 10, this));
        }
    }

    private void toggleBluetooth() {
        boolean on = !RunnerService.bluetoothEnabled();
        if (on && !RunnerService.isRunning()) { appendLog("请先启动监听服务"); return; }
        RunnerService.toggleBluetooth(on);
        btBtn.setText("蓝牙：" + (on ? "开" : "关"));
    }

    private void refreshStatus() {
        if (!alive) return;
        boolean running = RunnerService.isRunning();
        statusTv.setText(running ? "● 监听中" : "○ 未启动");
        statusTv.setTextColor(running ? Ui.GREEN : Ui.YELLOW);
        startBtn.setText(running ? "停止监听" : "启动监听");
        btBtn.setText("蓝牙：" + (RunnerService.bluetoothEnabled() ? "开" : "关"));
        metaTv.setText("TCP 0.0.0.0:" + (running ? RunnerService.port() : port())
                + " · 连接客户端 " + RunnerService.clientCount()
                + "\n设备：" + SysInfo.deviceLine()
                + "\n处理器：" + SysInfo.cpuModel()
                + "\nABI：" + SysInfo.abi()
                + " · 核心 " + Runtime.getRuntime().availableProcessors()
                + "\n内核：" + SysInfo.kernelVersion()
                + "\n已开机 " + String.format(Locale.US, "%.1f", SysInfo.uptimeHours())
                + " 小时 · 引擎 v" + Protocol.ENGINE_VERSION);

        long[] cur = SysInfo.cpuSnapshot();
        float u = SysInfo.cpuUsage(prevCpu, cur);
        prevCpu = cur;
        float[] m = SysInfo.memory();
        int f = SysInfo.cpuFreqMhz();
        float t = SysInfo.temperature();
        float cpuV = Math.max(0, u);
        chart.push(cpuV, m[2]);
        statTv.setText(String.format(Locale.US,
                "CPU %.1f%% · 内存 %.0f%% (%.0f/%.0f MB) · 频率 %s · 温度 %s · 电池 %s\n累计任务 %d · 总操作数 %s · 总耗时 %d ms",
                cpuV, m[2], m[1], m[0],
                f > 0 ? f + " MHz" : "受限",
                t >= 0 ? String.format(Locale.US, "%.1f°C", t) : "受限",
                SysInfo.battery(this),
                RunnerService.taskCount(), Bench.humanOps(RunnerService.totalOps()),
                RunnerService.totalMs()));
    }

    private void renderProgress(String stage, int percent) {
        if (!alive) return;
        progressTv.setText(stage + " · " + percent + "%");
        progressBar.setProgress(Math.max(0, Math.min(100, percent)));
        progressTv.setTextColor(percent >= 100 ? Ui.GREEN : Ui.ACCENT);
    }

    private void renderResult(JSONObject r) {
        if (!alive || r == null) return;
        long score = r.optLong("score", 0);
        resultTv.setText(String.format(Locale.US, "%,d 分 · %s", score, r.optString("rank", "")));
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.US,
                "%s · %d 项内核 · %d ms · %.2f %s · %s ops · %s · 重复 %d 次\n%s",
                r.optString("name", ""), r.optInt("kernelCount", 0), r.optLong("elapsedMs", 0),
                r.optDouble("throughput", 0), r.optString("unit", ""),
                Bench.humanOps(r.optLong("ops", 0)), r.optString("mode", ""), r.optInt("repeat", 1),
                r.optString("detail", "")));
        if (r.has("stability")) s.append(String.format(Locale.US,
                "\n稳定性 %.1f%% · %s · 峰值下降 %.1f%% · 温度 %.1f→%.1f°C · 均频 %d MHz",
                r.optDouble("stability", 0), r.optString("thermalLevel", ""),
                r.optDouble("peakDrop", 0), r.optDouble("tempStart", 0),
                r.optDouble("tempEnd", 0), r.optInt("freqAvg", 0)));
        else if (r.has("tempNow")) s.append(String.format(Locale.US,
                "\n设备温度 %.1f°C · 频率 %s · 内存 %.1f%% · 电池 %s",
                r.optDouble("tempNow", 0),
                r.optInt("freqNow", 0) > 0 ? r.optInt("freqNow", 0) + " MHz" : "受限",
                r.optDouble("memNow", 0), r.optString("battery", "")));
        s.append(String.format(Locale.US, "\n参考基线 %.1f%% · 引擎 v%s · 设备：%s",
                r.optDouble("referenceRatio", 0), r.optString("engineVersion", ""),
                r.optString("device", "")));
        summaryTv.setText(s.toString());
        List<String> names = new ArrayList<>();
        List<Double> vals = new ArrayList<>();
        JSONArray arr = r.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                names.add(it.optString("name", ""));
                vals.add(it.optDouble("score", 0));
            }
        }
        barChart.setData(names, vals);
    }

    private void renderLogs() {
        List<String> logs = RunnerService.logs();
        if (logs.isEmpty()) return;
        SpannableStringBuilder b = new SpannableStringBuilder();
        int from = Math.max(0, logs.size() - 60);
        for (int i = from; i < logs.size(); i++) appendColored(b, logs.get(i));
        logTv.setText(b, TextView.BufferType.SPANNABLE);
    }

    private void appendColored(SpannableStringBuilder b, String s) {
        int start = b.length();
        if (start > 0) b.append('\n');
        b.append(s);
        int color = Ui.MUTED;
        if (s.contains("✓") || s.contains("完成") || s.contains("就绪")) color = Ui.GREEN;
        else if (s.contains("✗") || s.contains("失败") || s.contains("异常") || s.contains("权限"))
            color = Ui.RED;
        else if (s.contains("接收任务") || s.contains("[")) color = Ui.PURPLE;
        else if (s.contains("服务") || s.contains("监听")) color = Ui.ACCENT;
        b.setSpan(new ForegroundColorSpan(color), start, b.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void appendLog(String s) {
        if (!alive) return;
        CharSequence old = logTv.getText();
        if ("等待服务启动…".contentEquals(old)) old = "";
        SpannableStringBuilder b = new SpannableStringBuilder(old);
        // 只保留最近 60 行
        String all = b.toString();
        int lines = all.split("\n", -1).length;
        if (lines > 60) {
            int seen = 0, cut = 0;
            for (int i = all.length() - 1; i >= 0; i--) {
                if (all.charAt(i) == '\n' && ++seen == 60) { cut = i + 1; break; }
            }
            if (cut > 0) b.delete(0, cut);
        }
        appendColored(b, s);
        logTv.setText(b, TextView.BufferType.SPANNABLE);
    }

    @Override
    protected void onDestroy() {
        alive = false;
        RunnerService.setCallback(null);
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
