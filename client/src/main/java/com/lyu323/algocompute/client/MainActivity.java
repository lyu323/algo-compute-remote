package com.lyu323.algocompute.client;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.lyu323.algocompute.shared.Bench;
import com.lyu323.algocompute.shared.Discovery;
import com.lyu323.algocompute.shared.Link;
import com.lyu323.algocompute.shared.Protocol;
import com.lyu323.algocompute.shared.SysInfo;
import com.lyu323.algocompute.shared.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** 客户端：自定义算法算力参数、发送指令、接收运行端回传结果。 */
public class MainActivity extends Activity {

    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean alive = true;
    private volatile Link link;
    private Socket tcpSocket;
    private android.bluetooth.BluetoothSocket btSocket;
    private Thread reader;

    private final JSONObject params = Protocol.defaultParams();
    private EditText hostEdit, portEdit, kernelsEdit, labelEdit;
    private TextView connStatus, cpuTv, logTv, resultTitle, resultBody;
    private LinearLayout resultItems;
    private long[] prevCpu;

    private static final String[] S_KEYS = {
            "primeLimit", "mcSamples", "matrixN", "sortN", "fftN", "extIters", "threads", "repeat" };
    private static final String[] S_LABELS = {
            "素数上限", "蒙特卡洛采样", "矩阵尺寸", "排序数组长度",
            "FFT采样点数", "扩展迭代次数", "并行线程数", "重复次数" };
    private static final int[] S_MIN = {1000, 10000, 16, 1000, 64, 10000, 1, 1};
    private static final int[] S_MAX = {300000, 2000000, 200, 100000, 8192, 2000000, 16, 5};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        prevCpu = SysInfo.cpuSnapshot();
        h.post(cpuTick);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1001);
                }
            } catch (Exception ignored) { }
        }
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

        TextView title = Ui.text(this, "算法算力 · 控制台", 30, Ui.TEXT, true);
        root.addView(title, Ui.matchWidth(2, this));
        TextView sub = Ui.text(this, "客户端 / 自定义指令下发 · 运行端负责计算并回传", 12, Ui.MUTED, false);
        root.addView(sub, Ui.matchWidth(12, this));

        // 连接设置
        LinearLayout conn = Ui.card(this);
        conn.addView(Ui.label(this, "连接运行端 · TCP / 蓝牙 / 内网穿透"));
        LinearLayout line1 = Ui.row(this);
        line1.setLayoutParams(Ui.matchWidth(8, this));
        hostEdit = edit("127.0.0.1", false);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hostEdit.setLayoutParams(hp);
        line1.addView(hostEdit);
        portEdit = edit("8080", true);
        portEdit.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 78),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        line1.addView(portEdit);
        conn.addView(line1);

        LinearLayout line2 = Ui.row(this);
        line2.setLayoutParams(Ui.matchWidth(8, this));
        TextView connectBtn = Ui.button(this, "连接", Ui.BLUE, Ui.TEXT);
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
        connStatus = Ui.text(this, "未连接 · 默认 127.0.0.1:8080，可填域名做内网穿透", 11, Ui.YELLOW, false);
        conn.addView(connStatus);
        cpuTv = Ui.text(this, "实时CPU占用：读取中…", 11, Ui.MUTED, false);
        cpuTv.setPadding(0, Ui.dp(this, 6), 0, 0);
        conn.addView(cpuTv);
        TextView tip = Ui.text(this,
                "同机双开填 127.0.0.1；同 WiFi 填运行端局域网 IP；穿透后填公网域名，端口与运行端一致即可自定义。",
                10.5f, Ui.MUTED, false);
        tip.setPadding(0, Ui.dp(this, 8), 0, 0);
        tip.setLineSpacing(Ui.dp(this, 3), 1f);
        conn.addView(tip);
        root.addView(conn);

        connectBtn.setOnClickListener(v -> toggleConnect());
        discoverBtn.setOnClickListener(v -> discover());
        btBtn.setOnClickListener(v -> pickBluetooth());
        pingBtn.setOnClickListener(v -> sendSimple(Protocol.msg(Protocol.TYPE_PING)));

        // 参数滑块
        LinearLayout param = Ui.card(this);
        TextView ph = Ui.text(this, "🏁 内置跑分 + 参数调节", 15, Ui.TEXT, true);
        param.addView(ph);
        for (int i = 0; i < S_KEYS.length; i++) addSlider(param, i);
        root.addView(param);

        // 自定义组合
        LinearLayout custom = Ui.card(this);
        custom.addView(Ui.text(this, "⚙ 自定义算法算力", 15, Ui.TEXT, true));
        TextView cdesc = Ui.text(this,
                "内核 ID 逗号分隔，按顺序串联执行；可用：" + join(Protocol.CUSTOM_KERNELS),
                10.5f, Ui.MUTED, false);
        cdesc.setLineSpacing(Ui.dp(this, 3), 1f);
        cdesc.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        custom.addView(cdesc);
        kernelsEdit = edit("alu,sha256,cache,binary_search", false);
        kernelsEdit.setLayoutParams(Ui.matchWidth(6, this));
        custom.addView(kernelsEdit);
        labelEdit = edit("备注（可选）", false);
        custom.addView(labelEdit);
        root.addView(custom);

        // 任务按钮
        LinearLayout tasks = Ui.card(this);
        tasks.addView(Ui.text(this, "▶ 下发算力任务", 15, Ui.TEXT, true));
        LinearLayout grid = null;
        for (int i = 0; i < Protocol.TASK_IDS.length; i++) {
            if (i % 3 == 0) {
                grid = Ui.row(this);
                grid.setLayoutParams(Ui.matchWidth(6, this));
                tasks.addView(grid);
            }
            final String id = Protocol.TASK_IDS[i];
            TextView b = Ui.button(this, Protocol.TASK_NAMES[i],
                    ("custom".equals(id) || "all".equals(id)) ? 0xFF224B63 : Ui.CARD2,
                    ("custom".equals(id) || "all".equals(id)) ? Ui.ACCENT : Ui.TEXT);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 4), 0);
            b.setLayoutParams(p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setPadding(Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9));
            b.setOnClickListener(v -> sendTask(id));
            grid.addView(b);
        }
        root.addView(tasks);

        // 结果
        LinearLayout res = Ui.card(this);
        res.addView(Ui.label(this, "运行端回传结果"));
        resultTitle = Ui.text(this, "等待任务", 22, Ui.ACCENT, true);
        resultTitle.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        res.addView(resultTitle);
        resultBody = Ui.text(this, "连接运行端并点击任意任务按钮", 11.5f, Ui.MUTED, false);
        resultBody.setLineSpacing(Ui.dp(this, 3), 1f);
        res.addView(resultBody);
        resultItems = Ui.column(this);
        resultItems.setPadding(0, Ui.dp(this, 10), 0, 0);
        res.addView(resultItems);
        root.addView(res);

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
        int cur = Protocol.getInt(params, S_KEYS[idx], S_MIN[idx]);
        tv.setText(S_LABELS[idx] + "：" + fmt(cur));
        LinearLayout.LayoutParams tp = Ui.matchWidth(4, this);
        tp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        tv.setLayoutParams(tp);
        parent.addView(tv);
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress((int) Math.round(100.0 * (cur - S_MIN[idx]) / (S_MAX[idx] - S_MIN[idx])));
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

    private String fmt(int v) {
        return String.format(Locale.US, "%,d", v);
    }

    private String join(String[] a) {
        StringBuilder s = new StringBuilder();
        for (String x : a) { if (s.length() > 0) s.append(", "); s.append(x); }
        return s.toString();
    }

    // ---------- 连接 ----------

    private void toggleConnect() {
        if (link != null) { disconnect("已断开"); return; }
        String host = hostEdit.getText().toString().trim();
        if (host.isEmpty()) host = "127.0.0.1";
        int port = parsePort();
        final String hst = host;
        status("正在连接 " + hst + ":" + port + " …", Ui.YELLOW);
        new Thread(() -> {
            try {
                Socket s = new Socket();
                s.connect(new java.net.InetSocketAddress(hst, port), 5000);
                s.setSoTimeout(0);
                tcpSocket = s;
                Link l = Link.fromTcp(s);
                link = l;
                startReader(l);
                h.post(() -> status("已连接 " + hst + ":" + port + "（TCP）", Ui.GREEN));
                sendSimple(Protocol.msg(Protocol.TYPE_PING));
            } catch (Exception e) {
                h.post(() -> status("连接失败：" + e.getMessage(), Ui.RED));
                appendLog("TCP 连接失败：" + e.getMessage());
            }
        }, "client-connect").start();
    }

    private int parsePort() {
        try {
            int p = Integer.parseInt(portEdit.getText().toString().trim());
            return (p > 0 && p <= 65535) ? p : Protocol.DEFAULT_PORT;
        } catch (Exception e) { return Protocol.DEFAULT_PORT; }
    }

    private void disconnect(String why) {
        Link l = link;
        link = null;
        if (reader != null) reader.interrupt();
        try { if (l != null) l.close(); } catch (Exception ignored) { }
        try { if (tcpSocket != null) tcpSocket.close(); } catch (Exception ignored) { }
        try { if (btSocket != null) btSocket.close(); } catch (Exception ignored) { }
        tcpSocket = null; btSocket = null; reader = null;
        status(why + " · 未连接", Ui.YELLOW);
    }

    private void startReader(final Link l) {
        reader = new Thread(() -> {
            try {
                while (alive && link == l) {
                    JSONObject o = l.recv();
                    if (o == null) break;
                    h.post(() -> handle(o));
                }
            } catch (Exception e) {
                if (alive && link == l) appendLog("连接中断：" + e.getMessage());
            } finally {
                if (alive && link == l) h.post(() -> disconnect("连接已关闭"));
            }
        }, "client-reader");
        reader.start();
    }

    private void discover() {
        status("正在搜索局域网运行端…", Ui.YELLOW);
        appendLog("UDP 广播探测中");
        new Thread(() -> {
            List<Discovery.Node> nodes = Discovery.probe(2600);
            h.post(() -> {
                if (nodes.isEmpty()) { status("未发现运行端，可手填 IP / 域名", Ui.YELLOW); return; }
                String[] labels = new String[nodes.size()];
                for (int i = 0; i < nodes.size(); i++)
                    labels[i] = nodes.get(i).host + ":" + nodes.get(i).port + "\n" + nodes.get(i).device;
                new AlertDialog.Builder(this).setTitle("选择运行端")
                        .setItems(labels, (d, which) -> {
                            Discovery.Node n = nodes.get(which);
                            hostEdit.setText(n.host);
                            portEdit.setText(String.valueOf(n.port));
                            if (link != null) disconnect("切换目标");
                            toggleConnect();
                        }).show();
            });
        }, "client-discover").start();
    }

    private void pickBluetooth() {
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null) { status("本机不支持蓝牙", Ui.RED); return; }
            if (!ad.isEnabled()) { status("请先开启蓝牙", Ui.RED); return; }
            Set<BluetoothDevice> bonded = ad.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) { status("没有已配对设备", Ui.YELLOW); return; }
            final List<BluetoothDevice> devs = new ArrayList<>(bonded);
            String[] names = new String[devs.size()];
            for (int i = 0; i < devs.size(); i++) names[i] = devs.get(i).getName() + "\n" + devs.get(i).getAddress();
            new AlertDialog.Builder(this).setTitle("已配对设备（需先在运行端开启蓝牙监听）")
                    .setItems(names, (d, which) -> connectBt(devs.get(which))).show();
        } catch (SecurityException e) {
            status("缺少蓝牙权限，请授权 BLUETOOTH_CONNECT", Ui.RED);
        } catch (Exception e) {
            status("蓝牙不可用：" + e.getMessage(), Ui.RED);
        }
    }

    private void connectBt(final BluetoothDevice dev) {
        if (link != null) disconnect("切换通道");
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
                h.post(() -> status("已连接 " + dev.getName() + "（蓝牙 RFCOMM）", Ui.GREEN));
                sendSimple(Protocol.msg(Protocol.TYPE_PING));
            } catch (Exception e) {
                h.post(() -> status("蓝牙连接失败：" + e.getMessage(), Ui.RED));
            }
        }, "client-bt").start();
    }

    // ---------- 指令 ----------

    private void sendSimple(JSONObject o) {
        final Link l = link;
        if (l == null) { status("请先连接运行端", Ui.RED); return; }
        new Thread(() -> {
            try { l.send(o); }
            catch (Exception e) { h.post(() -> appendLog("发送失败：" + e.getMessage())); }
        }, "client-send").start();
    }

    private void sendTask(String task) {
        final Link l = link;
        if (l == null) { status("请先连接运行端", Ui.RED); return; }
        try {
            params.put("customKernels", kernelsEdit.getText().toString().trim());
            String lab = labelEdit.getText().toString().trim();
            params.put("label", "备注（可选）".equals(lab) ? "" : lab);
        } catch (Exception ignored) { }
        String id = Long.toHexString(System.nanoTime());
        JSONObject msg = Protocol.taskMsg(id, task, params);
        status("已下发：" + Protocol.taskName(task) + "，等待运行端…", Ui.YELLOW);
        appendLog("→ 下发 " + Protocol.taskName(task) + "（" + id + "）");
        new Thread(() -> {
            try { l.send(msg); }
            catch (Exception e) {
                h.post(() -> { status("下发失败：" + e.getMessage(), Ui.RED); appendLog("发送失败：" + e.getMessage()); });
            }
        }, "client-send").start();
    }

    private void handle(JSONObject o) {
        String type = o.optString("type", "");
        switch (type) {
            case Protocol.TYPE_LOG:
                appendLog(o.optString("text", ""));
                break;
            case Protocol.TYPE_ACK:
                appendLog("✓ 运行端已接收 " + o.optString("task", "") + " / " + o.optString("id", ""));
                status("运行端执行中…", Ui.YELLOW);
                break;
            case Protocol.TYPE_PONG:
                status("已连接 · 运行端 " + o.optString("device", ""), Ui.GREEN);
                appendLog("✓ PONG " + o.optString("device", ""));
                break;
            case Protocol.TYPE_RESULT:
                showResult(o);
                break;
            case Protocol.TYPE_ERROR:
                appendLog("✗ 运行端错误：" + o.optString("message", ""));
                status("任务执行失败", Ui.RED);
                break;
            default:
                appendLog("← " + o.toString());
        }
    }

    private void showResult(JSONObject r) {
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
                .append(" · 重复：").append(r.optInt("repeat", 1)).append('\n');
        String detail = r.optString("detail", "");
        if (!detail.isEmpty()) b.append(detail).append('\n');
        b.append("校验和：").append(r.optLong("checksum", 0));
        resultBody.setText(b.toString());
        resultItems.removeAllViews();
        JSONArray arr = r.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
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
        status("完成 · " + r.optString("name", "") + " " + score + " 分", Ui.GREEN);
        appendLog("← 回传 " + score + " 分 / " + r.optLong("elapsedMs", 0) + " ms");
    }

    private void status(String s, int color) {
        connStatus.setText(s);
        connStatus.setTextColor(color);
    }

    private void appendLog(String s) {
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
