package com.lyu323.algocompute.client;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.lyu323.algocompute.shared.BarChart;
import com.lyu323.algocompute.shared.Bench;
import com.lyu323.algocompute.shared.Discovery;
import com.lyu323.algocompute.shared.Link;
import com.lyu323.algocompute.shared.Protocol;
import com.lyu323.algocompute.shared.SysInfo;
import com.lyu323.algocompute.shared.TrendChart;
import com.lyu323.algocompute.shared.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** 客户端：自定义算法算力参数、下发指令、接收运行端回传结果。 */
public class MainActivity extends Activity {

    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean alive = true;
    private volatile Link link;
    private Socket tcpSocket;
    private android.bluetooth.BluetoothSocket btSocket;
    private Thread reader;
    private final AtomicBoolean connecting = new AtomicBoolean(false);
    private volatile boolean autoReconnect = false;
    private volatile String lastTaskId = "";
    private final List<JSONObject> history = new ArrayList<>();
    private JSONObject lastResult;

    private final JSONObject params = Protocol.defaultParams();
    private EditText hostEdit, portEdit, kernelsEdit, labelEdit, durationEdit;
    private TextView connStatus, cpuTv, logTv, resultTitle, resultBody, progressTv, capsTv;
    private TextView connectBtn, autoBtn, deviceTv, compareTv;
    private LinearLayout resultItems, historyList;
    private ProgressBar progressBar;
    private BarChart barChart;
    private TrendChart trendChart;
    private long[] prevCpu;
    private int heartBeat = 0;
    private String lastHost = "127.0.0.1";
    private int lastPort = Protocol.DEFAULT_PORT;

    private static final String[] S_KEYS = {
            "primeLimit", "mcSamples", "matrixN", "sortN", "fftN", "extIters",
            "threads", "repeat", "mandelSize", "lifeGens", "kmpLen", "graphN" };
    private static final String[] S_LABELS = {
            "素数上限", "蒙特卡洛采样", "矩阵尺寸", "排序数组长度",
            "FFT采样点数", "扩展迭代次数", "并行线程数", "重复次数",
            "曼德博边长", "生命游戏世代", "KMP文本长度", "图节点数" };
    private static final int[] S_MIN = {
            1000, 10000, 16, 1000, 64, 10000, 1, 1, 16, 10, 1000, 64 };
    private static final int[] S_MAX = {
            300000, 2000000, 200, 100000, 8192, 2000000, 16, 5, 512, 500, 2000000, 2048 };
    private final SeekBar[] seeks = new SeekBar[S_KEYS.length];
    private final TextView[] sliderLabels = new TextView[S_KEYS.length];

    private static final int[][] PRESETS = {
            {10000, 50000, 32, 3000, 256, 50000, 2, 1, 64, 40, 10000, 128},      // 省电
            {60000, 200000, 100, 12000, 1024, 200000, 4, 1, 128, 120, 100000, 512}, // 均衡
            {150000, 800000, 160, 50000, 4096, 800000, 8, 2, 256, 200, 500000, 1024}, // 极限
            {300000, 2000000, 200, 100000, 8192, 2000000, 16, 5, 512, 500, 2000000, 2048} // 压力
    };
    private static final String[] PRESET_NAMES = {"省电", "均衡", "极限", "压力"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        prevCpu = SysInfo.cpuSnapshot();
        requestNeededPermissions();
        h.post(cpuTick);
    }

    private void requestNeededPermissions() {
        try {
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1001);
            }
        } catch (Exception ignored) { }
    }

    private boolean btPerm() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private final Runnable cpuTick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            long[] cur = SysInfo.cpuSnapshot();
            float u = SysInfo.cpuUsage(prevCpu, cur);
            prevCpu = cur;
            float[] m = SysInfo.memory();
            cpuTv.setText(u < 0 ? "实时CPU占用：读取失败" : String.format(Locale.US,
                    "实时CPU占用：%.1f%%  ·  内存 %.0f%%  ·  %s", u, m[2], SysInfo.deviceLine()));
            refreshDeviceInfo(m, u);
            if (++heartBeat % 15 == 0 && link != null && !connecting.get())
                sendSimple(Protocol.msg(Protocol.TYPE_PING));
            h.postDelayed(this, 1000);
        }
    };

    private void refreshDeviceInfo(float[] m, float cpu) {
        if (!alive || deviceTv == null) return;
        int f = SysInfo.cpuFreqMhz();
        float t = SysInfo.temperature();
        deviceTv.setText("型号：" + SysInfo.deviceLine()
                + "\n处理器：" + SysInfo.cpuModel()
                + "\nABI：" + SysInfo.abi()
                + "\n内存：" + String.format(Locale.US, "%.0f / %.0f MB (%.0f%%)", m[1], m[0], m[2])
                + "\nCPU：".concat(cpu < 0 ? "读取失败" : String.format(Locale.US, "%.1f%%", cpu))
                + " · 频率：" + (f > 0 ? f + " MHz" : "受限")
                + "\n温度：" + (t >= 0 ? String.format(Locale.US, "%.1f°C", t) : "受限")
                + " · 电池：" + SysInfo.battery(this)
                + "\n内核：" + SysInfo.kernelVersion()
                + "\n已开机：" + String.format(Locale.US, "%.1f", SysInfo.uptimeHours())
                + " 小时 · 引擎 v" + Protocol.ENGINE_VERSION);
    }

    private android.view.View buildUi() {
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 28));
        sc.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = Ui.text(this, "算法算力 · 控制台", 30, Ui.TEXT, true);
        root.addView(title, Ui.matchWidth(2, this));
        TextView sub = Ui.text(this, "客户端 / 自定义指令下发 · 运行端负责计算并回传", 12, Ui.MUTED, false);
        root.addView(sub, Ui.matchWidth(12, this));

        // 连接设置
        LinearLayout conn = Ui.card(this);
        conn.addView(Ui.label(this, "连接运行端 · IP / 域名 / 蓝牙 / 内网穿透"));
        LinearLayout line1 = Ui.row(this);
        line1.setLayoutParams(Ui.matchWidth(8, this));
        hostEdit = edit("127.0.0.1", false);
        hostEdit.setHint("IP 或域名，如 example.com:8080");
        hostEdit.setHintTextColor(Ui.MUTED);
        hostEdit.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        line1.addView(hostEdit);
        portEdit = edit("8080", true);
        portEdit.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 78),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        line1.addView(portEdit);
        conn.addView(line1);

        LinearLayout line2 = Ui.row(this);
        line2.setLayoutParams(Ui.matchWidth(6, this));
        connectBtn = Ui.button(this, "连接", Ui.BLUE, Ui.TEXT);
        TextView discoverBtn = Ui.button(this, "局域网发现", Ui.CARD2, Ui.ACCENT);
        TextView btBtn = Ui.button(this, "蓝牙设备", Ui.CARD2, Ui.PURPLE);
        TextView pingBtn = Ui.button(this, "Ping", Ui.CARD2, Ui.GREEN);
        for (TextView b : new TextView[]{connectBtn, discoverBtn, btBtn, pingBtn}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, 0, Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            line2.addView(b);
        }
        conn.addView(line2);

        LinearLayout line3 = Ui.row(this);
        line3.setLayoutParams(Ui.matchWidth(8, this));
        autoBtn = Ui.button(this, "自动重连：关", Ui.CARD2, Ui.MUTED);
        TextView capsBtn = Ui.button(this, "查询能力", Ui.CARD2, Ui.ACCENT);
        TextView cancelBtn = Ui.button(this, "取消任务", Ui.CARD2, Ui.RED);
        for (TextView b : new TextView[]{autoBtn, capsBtn, cancelBtn}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, 0, Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            line3.addView(b);
        }
        conn.addView(line3);

        connStatus = Ui.text(this, "未连接 · 默认 127.0.0.1:8080", 11, Ui.YELLOW, false);
        conn.addView(connStatus);
        capsTv = Ui.text(this, "运行端能力：未知", 10.5f, Ui.MUTED, false);
        capsTv.setPadding(0, Ui.dp(this, 4), 0, 0);
        conn.addView(capsTv);
        cpuTv = Ui.text(this, "实时CPU占用：读取中…", 11, Ui.MUTED, false);
        cpuTv.setPadding(0, Ui.dp(this, 4), 0, 0);
        conn.addView(cpuTv);
        TextView tip = Ui.text(this,
                "支持直接粘贴域名或穿透地址（如 https://abc.example.com:12345），会自动去掉协议与路径并拆出端口。同机双开填 127.0.0.1；同 WiFi 用局域网发现或填 IP。",
                10.5f, Ui.MUTED, false);
        tip.setPadding(0, Ui.dp(this, 8), 0, 0);
        tip.setLineSpacing(Ui.dp(this, 3), 1f);
        conn.addView(tip);
        root.addView(conn);

        // 设备信息（借鉴 GitHub 开源跑分项目的 Device Info 模块）
        LinearLayout dev = Ui.card(this);
        dev.addView(Ui.label(this, "设备信息 · 本机"));
        deviceTv = Ui.text(this, "", 11, Ui.TEXT, false);
        deviceTv.setLineSpacing(Ui.dp(this, 3), 1f);
        deviceTv.setPadding(0, Ui.dp(this, 8), 0, 0);
        dev.addView(deviceTv);
        root.addView(dev);

        connectBtn.setOnClickListener(v -> toggleConnect());
        discoverBtn.setOnClickListener(v -> discover());
        btBtn.setOnClickListener(v -> pickBluetooth());
        pingBtn.setOnClickListener(v -> sendSimple(Protocol.msg(Protocol.TYPE_PING)));
        capsBtn.setOnClickListener(v -> sendSimple(Protocol.msg(Protocol.TYPE_CAPS)));
        cancelBtn.setOnClickListener(v -> sendCancel());
        autoBtn.setOnClickListener(v -> {
            autoReconnect = !autoReconnect;
            autoBtn.setText("自动重连：" + (autoReconnect ? "开" : "关"));
            autoBtn.setBackground(Ui.round(autoReconnect ? 0xFF224B63 : Ui.CARD2, 10, this));
        });

        // 参数预设 + 滑块
        LinearLayout param = Ui.card(this);
        param.addView(Ui.text(this, "🏁 内置跑分 + 参数调节", 15, Ui.TEXT, true));
        LinearLayout presetRow = Ui.row(this);
        presetRow.setLayoutParams(Ui.matchWidth(4, this));
        for (int i = 0; i < PRESET_NAMES.length; i++) {
            final int k = i;
            TextView b = Ui.button(this, PRESET_NAMES[k], Ui.CARD2, Ui.ACCENT);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            b.setOnClickListener(v -> applyPreset(k));
            presetRow.addView(b);
        }
        param.addView(presetRow);
        for (int i = 0; i < S_KEYS.length; i++) addSlider(param, i);
        root.addView(param);

        // 自定义组合
        LinearLayout custom = Ui.card(this);
        custom.addView(Ui.text(this, "⚙ 自定义算法算力", 15, Ui.TEXT, true));
        TextView cdesc = Ui.text(this,
                "内核 ID 逗号分隔，按顺序串联执行。可用 " + Protocol.CUSTOM_KERNELS.length + " 项："
                        + join(Protocol.CUSTOM_KERNELS), 10.5f, Ui.MUTED, false);
        cdesc.setLineSpacing(Ui.dp(this, 3), 1f);
        cdesc.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        custom.addView(cdesc);
        kernelsEdit = edit("alu,sha256,cache,binary_search", false);
        kernelsEdit.setLayoutParams(Ui.matchWidth(6, this));
        custom.addView(kernelsEdit);
        labelEdit = edit("备注（可选）", false);
        custom.addView(labelEdit);
        TextView dlabel = Ui.label(this, "节流稳定性测试时长（秒，3–60）");
        dlabel.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        custom.addView(dlabel);
        durationEdit = edit("10", true);
        durationEdit.setLayoutParams(Ui.matchWidth(0, this));
        custom.addView(durationEdit);
        root.addView(custom);

        // 任务按钮
        LinearLayout tasks = Ui.card(this);
        tasks.addView(Ui.text(this, "▶ 下发算力任务（" + Protocol.TASK_IDS.length + " 项）", 15, Ui.TEXT, true));
        LinearLayout grid = null;
        for (int i = 0; i < Protocol.TASK_IDS.length; i++) {
            if (i % 3 == 0) {
                grid = Ui.row(this);
                grid.setLayoutParams(Ui.matchWidth(6, this));
                tasks.addView(grid);
            }
            final String id = Protocol.TASK_IDS[i];
            boolean special = "custom".equals(id) || "suite".equals(id) || "all".equals(id);
            TextView b = Ui.button(this, Protocol.TASK_NAMES[i],
                    special ? 0xFF224B63 : Ui.CARD2, special ? Ui.ACCENT : Ui.TEXT);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            b.setPadding(Ui.dp(this, 2), Ui.dp(this, 9), Ui.dp(this, 2), Ui.dp(this, 9));
            b.setOnClickListener(v -> sendTask(id));
            grid.addView(b);
        }
        root.addView(tasks);

        // 进度
        LinearLayout prog = Ui.card(this);
        prog.addView(Ui.label(this, "执行进度"));
        progressTv = Ui.text(this, "空闲", 12, Ui.ACCENT, true);
        progressTv.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        prog.addView(progressTv);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setLayoutParams(Ui.matchWidth(0, this));
        prog.addView(progressBar);
        root.addView(prog);

        // 结果
        LinearLayout res = Ui.card(this);
        res.addView(Ui.label(this, "运行端回传结果"));
        resultTitle = Ui.text(this, "等待任务", 22, Ui.ACCENT, true);
        resultTitle.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        res.addView(resultTitle);
        resultBody = Ui.text(this, "连接运行端并点击任意任务按钮", 11.5f, Ui.MUTED, false);
        resultBody.setLineSpacing(Ui.dp(this, 3), 1f);
        res.addView(resultBody);
        barChart = new BarChart(this);
        barChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        barChart.setPadding(0, Ui.dp(this, 8), 0, 0);
        res.addView(barChart);
        resultItems = Ui.column(this);
        resultItems.setPadding(0, Ui.dp(this, 6), 0, 0);
        res.addView(resultItems);
        LinearLayout exportRow = Ui.row(this);
        String[] fmts = {"复制TXT", "导出CSV", "导出JSON", "分享"};
        int[] fmtColors = {Ui.GREEN, Ui.ACCENT, Ui.PURPLE, Ui.YELLOW};
        for (int i = 0; i < fmts.length; i++) {
            final int mode = i;
            TextView b = Ui.button(this, fmts[i], Ui.CARD2, fmtColors[i]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, Ui.dp(this, 8), Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            b.setOnClickListener(v -> exportResult(mode));
            exportRow.addView(b);
        }
        res.addView(exportRow);
        root.addView(res);

        // 历史 / 趋势 / 与上次对比（借鉴 GitHub 开源跑分项目的 History + Trend）
        LinearLayout hist = Ui.card(this);
        hist.addView(Ui.label(this, "历史成绩 · 趋势与对比"));
        compareTv = Ui.text(this, "暂无对比数据", 11.5f, Ui.ACCENT, true);
        compareTv.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        hist.addView(compareTv);
        trendChart = new TrendChart(this);
        trendChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 90)));
        hist.addView(trendChart);
        historyList = Ui.column(this);
        historyList.setPadding(0, Ui.dp(this, 8), 0, 0);
        hist.addView(historyList);
        root.addView(hist);

        // 日志
        LinearLayout log = Ui.card(this);
        log.addView(Ui.label(this, "运行日志"));
        logTv = Ui.text(this, "尚未连接", 10.5f, Ui.GREEN, false);
        logTv.setLineSpacing(Ui.dp(this, 3), 1f);
        log.addView(logTv);
        root.addView(log);

        return sc;
    }

    private EditText edit(String hintOrText, boolean number) {
        EditText e = new EditText(this);
        e.setText(hintOrText);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        e.setBackground(Ui.round(Ui.BG, 8, this));
        e.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private void addSlider(LinearLayout parent, final int idx) {
        final TextView tv = Ui.text(this, "", 12, Ui.TEXT, true);
        sliderLabels[idx] = tv;
        int cur = Protocol.getInt(params, S_KEYS[idx], S_MIN[idx]);
        tv.setText(S_LABELS[idx] + "：" + fmt(cur));
        LinearLayout.LayoutParams tp = Ui.matchWidth(4, this);
        tp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        tv.setLayoutParams(tp);
        parent.addView(tv);
        SeekBar sb = new SeekBar(this);
        seeks[idx] = sb;
        sb.setMax(100);
        sb.setProgress(pctOf(cur, idx));
        sb.setLayoutParams(Ui.matchWidth(2, this));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = S_MIN[idx] + (int) Math.round((S_MAX[idx] - S_MIN[idx]) * p / 100.0);
                tv.setText(S_LABELS[idx] + "：" + fmt(v));
                try { params.put(S_KEYS[idx], v); } catch (Exception ignored) { }
            }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(sb);
    }

    private int pctOf(int v, int idx) {
        return Math.max(0, Math.min(100,
                (int) Math.round(100.0 * (v - S_MIN[idx]) / (S_MAX[idx] - S_MIN[idx]))));
    }

    private void applyPreset(int k) {
        int[] p = PRESETS[k];
        for (int i = 0; i < S_KEYS.length; i++) {
            int v = Math.max(S_MIN[i], Math.min(S_MAX[i], p[i]));
            try { params.put(S_KEYS[i], v); } catch (Exception ignored) { }
            if (seeks[i] != null) seeks[i].setProgress(pctOf(v, i));
            if (sliderLabels[i] != null) sliderLabels[i].setText(S_LABELS[i] + "：" + fmt(v));
        }
        appendLog("已应用「" + PRESET_NAMES[k] + "」参数预设");
    }

    private String fmt(int v) { return String.format(Locale.US, "%,d", v); }

    private String join(String[] a) {
        StringBuilder s = new StringBuilder();
        for (String x : a) { if (s.length() > 0) s.append(", "); s.append(x); }
        return s.toString();
    }

    // ---------- 连接 ----------

    private void toggleConnect() {
        if (link != null) { disconnect("已断开", true); return; }
        if (!connecting.compareAndSet(false, true)) return;

        String raw = hostEdit.getText().toString();
        String host = Protocol.cleanHost(raw);
        int embedded = Protocol.splitPort(host);
        if (embedded > 0) {
            host = Protocol.stripPort(host);
            portEdit.setText(String.valueOf(embedded));
        }
        hostEdit.setText(host);
        final String hst = host;
        final int port = parsePort();
        lastHost = hst;
        lastPort = port;
        connectBtn.setText("连接中…");
        status("解析 " + hst + " …", Ui.YELLOW);
        new Thread(() -> {
            try {
                InetAddress addr = InetAddress.getByName(hst);
                final String ip = addr.getHostAddress();
                h.post(() -> { if (alive) status("正在连接 " + hst + " (" + ip + "):" + port + " …", Ui.YELLOW); });
                Socket s = new Socket();
                s.connect(new InetSocketAddress(addr, port), 6000);
                s.setKeepAlive(true);
                tcpSocket = s;
                Link l = Link.fromTcp(s);
                link = l;
                startReader(l);
                h.post(() -> {
                    if (!alive) return;
                    status("已连接 " + hst + ":" + port + "（TCP）", Ui.GREEN);
                    appendLog("✓ TCP 连接成功 " + hst + ":" + port);
                });
                sendSimple(Protocol.msg(Protocol.TYPE_PING));
                sendSimple(Protocol.msg(Protocol.TYPE_CAPS));
            } catch (UnknownHostException e) {
                h.post(() -> { if (alive) status("域名解析失败：" + hst + "，请检查地址或网络", Ui.RED); });
                appendLog("✗ 域名解析失败：" + hst);
            } catch (Exception e) {
                final String msg = friendly(e);
                h.post(() -> { if (alive) status("连接失败：" + msg, Ui.RED); });
                appendLog("✗ TCP 连接失败：" + msg);
            } finally {
                connecting.set(false);
                h.post(() -> { if (alive) connectBtn.setText(link != null ? "断开" : "连接"); });
            }
        }, "client-connect").start();
    }

    private String friendly(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (m.contains("ECONNREFUSED") || m.contains("Connection refused")) return "端口未开放，请确认运行端已启动监听";
        if (m.contains("ETIMEDOUT") || m.contains("timed out")) return "连接超时，检查 IP / 端口 / 防火墙 / 穿透映射";
        if (m.contains("ENETUNREACH") || m.contains("Network is unreachable")) return "网络不可达，检查 WiFi 或移动数据";
        return m;
    }

    private int parsePort() {
        try {
            int p = Integer.parseInt(portEdit.getText().toString().trim());
            return (p > 0 && p <= 65535) ? p : Protocol.DEFAULT_PORT;
        } catch (Exception e) { return Protocol.DEFAULT_PORT; }
    }

    private void disconnect(String why, boolean user) {
        Link l = link;
        link = null;
        Thread r = reader;
        if (r != null) r.interrupt();
        try { if (l != null) l.close(); } catch (Exception ignored) { }
        try { if (tcpSocket != null) tcpSocket.close(); } catch (Exception ignored) { }
        try { if (btSocket != null) btSocket.close(); } catch (Exception ignored) { }
        tcpSocket = null; btSocket = null; reader = null;
        if (!alive) return;
        status(why + " · 未连接", Ui.YELLOW);
        connectBtn.setText("连接");
        if (!user && autoReconnect && !lastHost.isEmpty()) {
            appendLog("3 秒后自动重连 " + lastHost + ":" + lastPort);
            h.postDelayed(() -> {
                if (alive && link == null && autoReconnect) {
                    hostEdit.setText(lastHost);
                    portEdit.setText(String.valueOf(lastPort));
                    toggleConnect();
                }
            }, 3000);
        }
    }

    private void startReader(final Link l) {
        reader = new Thread(() -> {
            try {
                while (alive && link == l) {
                    JSONObject o = l.recv();
                    if (o == null) break;
                    h.post(() -> { if (alive) handle(o); });
                }
            } catch (Exception e) {
                if (alive && link == l) appendLog("连接中断：" + friendly(e));
            } finally {
                if (alive && link == l) h.post(() -> disconnect("连接已关闭", false));
            }
        }, "client-reader");
        reader.start();
    }

    private void showDialogSafe(AlertDialog.Builder b) {
        if (!alive || isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed())) return;
        try { b.show(); } catch (Exception ignored) { }
    }

    private void discover() {
        status("正在搜索局域网运行端…", Ui.YELLOW);
        appendLog("UDP 广播探测中");
        new Thread(() -> {
            List<Discovery.Node> nodes = Discovery.probe(2600);
            h.post(() -> {
                if (!alive) return;
                if (nodes.isEmpty()) { status("未发现运行端，可手填 IP / 域名", Ui.YELLOW); return; }
                String[] labels = new String[nodes.size()];
                for (int i = 0; i < nodes.size(); i++)
                    labels[i] = nodes.get(i).host + ":" + nodes.get(i).port + "\n" + nodes.get(i).device;
                List<Discovery.Node> ref = nodes;
                showDialogSafe(new AlertDialog.Builder(this).setTitle("选择运行端")
                        .setItems(labels, (d, which) -> {
                            if (!alive) return;
                            Discovery.Node n = ref.get(which);
                            hostEdit.setText(n.host);
                            portEdit.setText(String.valueOf(n.port));
                            if (link != null) disconnect("切换目标", true);
                            toggleConnect();
                        }));
            });
        }, "client-discover").start();
    }

    private void pickBluetooth() {
        if (!btPerm()) {
            status("缺少蓝牙权限，请授权 BLUETOOTH_CONNECT 后重试", Ui.RED);
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1001);
            return;
        }
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null) { status("本机不支持蓝牙", Ui.RED); return; }
            if (!ad.isEnabled()) { status("请先开启蓝牙", Ui.RED); return; }
            Set<BluetoothDevice> bonded = ad.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) { status("没有已配对设备", Ui.YELLOW); return; }
            final List<BluetoothDevice> devs = new ArrayList<>(bonded);
            String[] names = new String[devs.size()];
            for (int i = 0; i < devs.size(); i++) names[i] = devs.get(i).getName() + "\n" + devs.get(i).getAddress();
            List<BluetoothDevice> ref = devs;
            showDialogSafe(new AlertDialog.Builder(this)
                    .setTitle("已配对设备（需先在运行端开启蓝牙监听）")
                    .setItems(names, (d, which) -> { if (alive) connectBt(ref.get(which)); }));
        } catch (SecurityException e) {
            status("缺少蓝牙权限，请授权 BLUETOOTH_CONNECT", Ui.RED);
        } catch (Exception e) {
            status("蓝牙不可用：" + e.getMessage(), Ui.RED);
        }
    }

    private void connectBt(final BluetoothDevice dev) {
        if (!btPerm()) { status("缺少蓝牙权限", Ui.RED); return; }
        if (link != null) disconnect("切换通道", true);
        if (!connecting.compareAndSet(false, true)) return;
        status("蓝牙连接中…", Ui.YELLOW);
        new Thread(() -> {
            try {
                android.bluetooth.BluetoothSocket s =
                        dev.createRfcommSocketToServiceRecord(UUID.fromString(Protocol.BT_UUID));
                s.connect();
                btSocket = s;
                Link l = Link.fromBluetooth(s);
                link = l;
                startReader(l);
                h.post(() -> {
                    if (!alive) return;
                    status("已连接 " + dev.getName() + "（蓝牙 RFCOMM）", Ui.GREEN);
                    appendLog("✓ 蓝牙连接成功");
                });
                sendSimple(Protocol.msg(Protocol.TYPE_PING));
                sendSimple(Protocol.msg(Protocol.TYPE_CAPS));
            } catch (Exception e) {
                final String msg = friendly(e);
                h.post(() -> { if (alive) status("蓝牙连接失败：" + msg, Ui.RED); });
                appendLog("✗ 蓝牙连接失败：" + msg);
            } finally {
                connecting.set(false);
                h.post(() -> { if (alive) connectBtn.setText(link != null ? "断开" : "连接"); });
            }
        }, "client-bt").start();
    }

    // ---------- 指令 ----------

    private void send(JSONObject o) {
        final Link l = link;
        if (l == null) return;
        new Thread(() -> {
            try { l.send(o); }
            catch (Exception e) { h.post(() -> { if (alive) appendLog("发送失败：" + friendly(e)); }); }
        }, "client-send").start();
    }

    private void sendSimple(JSONObject o) {
        if (link == null) { status("请先连接运行端", Ui.RED); return; }
        send(o);
    }

    private void sendCancel() {
        if (link == null) { status("请先连接运行端", Ui.RED); return; }
        JSONObject o = Protocol.msg(Protocol.TYPE_CANCEL);
        try { o.put("id", lastTaskId); } catch (Exception ignored) { }
        send(o);
        appendLog("→ 取消任务请求");
        status("已请求取消，将在当前轮次结束后生效", Ui.YELLOW);
    }

    private void sendTask(String task) {
        final Link l = link;
        if (l == null) { status("请先连接运行端", Ui.RED); return; }
        try {
            params.put("customKernels", kernelsEdit.getText().toString().trim());
            String lab = labelEdit.getText().toString().trim();
            params.put("label", "备注（可选）".equals(lab) ? "" : lab);
            int sec = 10;
            try { sec = Integer.parseInt(durationEdit.getText().toString().trim()); }
            catch (Exception ignored) { }
            params.put("durationMs", Math.max(3, Math.min(60, sec)) * 1000);
        } catch (Exception ignored) { }
        String id = Long.toHexString(System.nanoTime());
        lastTaskId = id;
        JSONObject msg = Protocol.taskMsg(id, task, params);
        status("已下发：" + Protocol.taskName(task) + "，等待运行端…", Ui.YELLOW);
        appendLog("→ 下发 " + Protocol.taskName(task) + "（" + id + "）");
        progressTv.setText("排队中 · 0%");
        progressBar.setProgress(0);
        send(msg);
    }

    private void handle(JSONObject o) {
        String type = o.optString("type", "");
        switch (type) {
            case Protocol.TYPE_LOG:
                appendLog(o.optString("text", ""));
                break;
            case Protocol.TYPE_ACK:
                if (!"cancel".equals(o.optString("task", ""))) {
                    appendLog("✓ 运行端已接收 " + o.optString("task", "") + " / " + o.optString("id", ""));
                    status("运行端执行中…", Ui.YELLOW);
                }
                break;
            case Protocol.TYPE_PONG:
                status("已连接 · 运行端 " + o.optString("device", ""), Ui.GREEN);
                capsTv.setText("运行端：" + o.optString("device", "") + " · 端口 " + o.optInt("port", lastPort));
                appendLog("✓ PONG " + o.optString("device", ""));
                break;
            case Protocol.TYPE_CAPS_REPLY: {
                int n = o.optJSONArray("kernels") == null ? 0 : o.optJSONArray("kernels").length();
                capsTv.setText("运行端能力：" + n + " 项内核 · " + o.optInt("cores", 0) + " 核 · 端口 "
                        + o.optInt("port", lastPort) + " · 蓝牙 " + (o.optBoolean("bluetooth", false) ? "开" : "关")
                        + " · 引擎 v" + o.optString("engineVersion", "?"));
                appendLog("✓ 能力查询：" + n + " 项内核");
                break;
            }
            case Protocol.TYPE_PROGRESS:
                String stage = o.optString("stage", "");
                int pct = o.optInt("percent", 0);
                progressTv.setText(stage + " · " + pct + "%");
                progressBar.setProgress(Math.max(0, Math.min(100, pct)));
                break;
            case Protocol.TYPE_RESULT:
                showResult(o);
                break;
            case Protocol.TYPE_CANCELLED:
                appendLog("✗ 任务已取消");
                status("任务已取消", Ui.YELLOW);
                progressTv.setText("已取消");
                break;
            case Protocol.TYPE_ERROR:
                appendLog("✗ 运行端错误：" + o.optString("message", ""));
                status("任务执行失败", Ui.RED);
                progressTv.setText("执行失败");
                break;
            default:
                appendLog("← " + o.toString());
        }
    }

    private void showResult(JSONObject r) {
        lastResult = r;
        long score = r.optLong("score", 0);
        resultTitle.setText(String.format(Locale.US, "%,d 分 · %s", score,
                r.optString("rank", Bench.rank(score))));
        String lab = r.optString("label", "");
        StringBuilder b = new StringBuilder();
        b.append("任务：").append(r.optString("name", "")).append(lab.isEmpty() ? "" : "（" + lab + "）")
                .append('\n')
                .append("设备：").append(r.optString("device", "未知")).append('\n')
                .append("耗时：").append(r.optLong("elapsedMs", 0)).append(" ms")
                .append(" · 吞吐：").append(r.optDouble("throughput", 0))
                .append(" ").append(r.optString("unit", "")).append('\n')
                .append("操作数：").append(Bench.humanOps(r.optLong("ops", 0)))
                .append(" · 线程：").append(r.optInt("threads", 1))
                .append(" · 重复：").append(r.optInt("repeat", 1))
                .append(" · 内核：").append(r.optInt("kernelCount", 0)).append('\n');
        String detail = r.optString("detail", "");
        if (!detail.isEmpty()) b.append(detail).append('\n');
        b.append("校验和：").append(r.optLong("checksum", 0));
        b.append("\n模式：").append(r.optString("mode", "—"))
                .append(" · 相对参考基线：").append(r.optDouble("referenceRatio", 0)).append("%")
                .append(" · 引擎 v").append(r.optString("engineVersion", "—"));
        if (r.has("stability")) {
            b.append(String.format(Locale.US,
                    "\n稳定性：%.1f%% · %s · 峰值下降 %.1f%% · 温度 %.1f→%.1f°C · 均频 %d MHz",
                    r.optDouble("stability", 0), r.optString("thermalLevel", ""),
                    r.optDouble("peakDrop", 0), r.optDouble("tempStart", 0),
                    r.optDouble("tempEnd", 0), r.optInt("freqAvg", 0)));
            JSONArray ss = r.optJSONArray("samples");
            if (ss != null && ss.length() > 0) {
                StringBuilder line = new StringBuilder("\n采样：");
                for (int i = 0; i < ss.length(); i += Math.max(1, ss.length() / 6)) {
                    JSONObject q = ss.optJSONObject(i);
                    if (q == null) continue;
                    if (line.length() > 4) line.append("  ");
                    line.append(String.format(Locale.US, "%.0fMOPS/%.0f°C",
                            q.optDouble("throughput", 0), q.optDouble("temp", 0)));
                }
                b.append(line);
            }
        } else if (r.has("tempNow")) {
            b.append(String.format(Locale.US, "\n运行端状态：%.1f°C · %s · 内存 %.1f%% · 电池 %s",
                    r.optDouble("tempNow", 0),
                    r.optInt("freqNow", 0) > 0 ? r.optInt("freqNow", 0) + " MHz" : "频率受限",
                    r.optDouble("memNow", 0), r.optString("battery", "")));
        }
        resultBody.setText(b.toString());
        resultItems.removeAllViews();
        barChart.clear();
        List<String> names = new ArrayList<>();
        List<Double> vals = new ArrayList<>();
        JSONArray arr = r.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                names.add(it.optString("name", ""));
                vals.add(it.optDouble("score", 0));
                TextView t = Ui.text(this, String.format(Locale.US,
                        "%s · %.2f %s · %d ms · %.0f 分 · %s",
                        it.optString("name", ""), it.optDouble("throughput", 0),
                        it.optString("unit", ""), it.optLong("ms", 0),
                        it.optDouble("score", 0), it.optString("detail", "")),
                        10.5f, Ui.MUTED, false);
                t.setLayoutParams(Ui.matchWidth(5, this));
                resultItems.addView(t);
            }
        }
        barChart.setData(names, vals);
        progressTv.setText("完成 · 100%");
        progressBar.setProgress(100);
        status("完成 · " + r.optString("name", "") + " " + score + " 分", Ui.GREEN);
        appendLog("← 回传 " + score + " 分 / " + r.optLong("elapsedMs", 0) + " ms");

        if (history.isEmpty() || history.get(0) != r) {
            history.add(0, r);
            if (history.size() > 8) history.remove(history.size() - 1);
        }
        renderHistory();
        renderComparison(r);
        renderTrend();
    }

    private static String major(String v) {
        int i = v == null ? -1 : v.indexOf('.');
        return i > 0 ? v.substring(0, i) : (v == null ? "?" : v);
    }

    private void renderComparison(JSONObject r) {
        if (compareTv == null) return;
        JSONObject prev = null;
        for (int i = 1; i < history.size(); i++) {
            JSONObject q = history.get(i);
            if (q != r && q.optString("task", "").equals(r.optString("task", ""))) { prev = q; break; }
        }
        if (prev == null) { compareTv.setText("同任务暂无上一次成绩可比"); return; }
        double p = prev.optLong("score", 0), c = r.optLong("score", 0);
        if (p <= 0) { compareTv.setText("上一次成绩无效，无法对比"); return; }
        double d = (c - p) / p * 100;
        String same = major(prev.optString("engineVersion", "")).equals(major(r.optString("engineVersion", "")))
                ? "" : "（引擎大版本不同，仅供参考）";
        compareTv.setText(String.format(Locale.US,
                "对比上次 %s：%,d → %,d 分  ·  %+.1f%% %s",
                r.optString("name", ""), (long) p, (long) c, d, same));
        compareTv.setTextColor(d >= 0 ? Ui.GREEN : Ui.RED);
    }

    private void renderTrend() {
        if (trendChart == null) return;
        List<Long> v = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0; i--) v.add(history.get(i).optLong("score", 0));
        trendChart.setData(v);
    }

    private void renderHistory() {
        historyList.removeAllViews();
        for (int i = 0; i < history.size(); i++) {
            final JSONObject r = history.get(i);
            TextView t = Ui.text(this, String.format(Locale.US,
                    "#%d  %s  ·  %,d 分  ·  %d ms  ·  %d 项",
                    i + 1, r.optString("name", ""), r.optLong("score", 0),
                    r.optLong("elapsedMs", 0), r.optInt("kernelCount", 0)),
                    11, i == 0 ? Ui.ACCENT : Ui.MUTED, i == 0);
            t.setLayoutParams(Ui.matchWidth(6, this));
            t.setOnClickListener(v -> showResult(r));
            historyList.addView(t);
        }
    }

    private String exportText(int mode) {
        JSONObject r = lastResult;
        if (r == null) return "";
        if (mode == 2) {
            try { return r.toString(2); } catch (Exception e) { return r.toString(); }
        }
        if (mode != 1) return "算法算力 · 跑分报告\n" + resultTitle.getText() + "\n"
                + resultBody.getText() + "\n\n分项明细：\n" + itemsText(r);
        StringBuilder b = new StringBuilder();
        b.append("engine,task,name,device,mode,threads,repeat,score,rank,elapsed_ms,ops,throughput,unit,")
                .append("kernel,kernel_name,kernel_unit,kernel_ms,kernel_throughput,kernel_score,checksum\n");
        String base = q(r.optString("engineVersion", "")) + "," + q(r.optString("task", "")) + ","
                + q(r.optString("name", "")) + "," + q(r.optString("device", "")) + ","
                + q(r.optString("mode", "")) + "," + r.optInt("threads", 0) + ","
                + r.optInt("repeat", 0) + "," + r.optLong("score", 0) + ","
                + q(r.optString("rank", "")) + "," + r.optLong("elapsedMs", 0) + ","
                + r.optLong("ops", 0) + "," + r.optDouble("throughput", 0) + ","
                + q(r.optString("unit", "")) + ",";
        JSONArray arr = r.optJSONArray("items");
        if (arr == null || arr.length() == 0) {
            b.append(base).append("\n");
        } else {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                b.append(base).append(q(it.optString("task", ""))).append(",")
                        .append(q(it.optString("name", ""))).append(",")
                        .append(q(it.optString("unit", ""))).append(",")
                        .append(it.optLong("ms", 0)).append(",")
                        .append(it.optDouble("throughput", 0)).append(",")
                        .append(it.optDouble("score", 0)).append(",")
                        .append(r.optLong("checksum", 0)).append("\n");
            }
        }
        return b.toString();
    }

    private String itemsText(JSONObject r) {
        StringBuilder b = new StringBuilder();
        JSONArray arr = r.optJSONArray("items");
        if (arr == null) return "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            b.append(String.format(Locale.US, "%s · %.2f %s · %d ms · %.0f 分 · %s\n",
                    it.optString("name", ""), it.optDouble("throughput", 0),
                    it.optString("unit", ""), it.optLong("ms", 0),
                    it.optDouble("score", 0), it.optString("detail", "")));
        }
        return b.toString();
    }

    private static String q(String s) {
        return "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\"";
    }

    private void exportResult(int mode) {
        if (lastResult == null) { status("暂无结果可导出", Ui.YELLOW); return; }
        String text = exportText(mode);
        String label = mode == 1 ? "CSV" : (mode == 2 ? "JSON" : "TXT");
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("算法算力结果", text));
            if (mode == 3) {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, "算法算力跑分报告");
                send.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(send, "分享跑分报告"));
                status("已调起分享（文本同时已复制）", Ui.GREEN);
            } else {
                status(label + " 已复制到剪贴板", Ui.GREEN);
            }
            appendLog("✓ 导出 " + label + " · " + text.length() + " 字符");
        } catch (Exception e) {
            status("导出失败：" + e.getMessage(), Ui.RED);
        }
    }

    private void status(String s, int color) {
        if (!alive) return;
        connStatus.setText(s);
        connStatus.setTextColor(color);
    }

    private void appendLog(String s) {
        if (!alive) return;
        String old = logTv.getText().toString();
        if ("尚未连接".equals(old)) old = "";
        String[] lines = (old + (old.isEmpty() ? "" : "\n") + s).split("\n");
        int keep = 40;
        int from = Math.max(0, lines.length - keep);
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
        Link l = link;
        link = null;
        if (reader != null) reader.interrupt();
        try { if (l != null) l.close(); } catch (Exception ignored) { }
        try { if (tcpSocket != null) tcpSocket.close(); } catch (Exception ignored) { }
        try { if (btSocket != null) btSocket.close(); } catch (Exception ignored) { }
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
