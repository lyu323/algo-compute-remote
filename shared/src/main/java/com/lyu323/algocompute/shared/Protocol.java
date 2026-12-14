package com.lyu323.algocompute.shared;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

/** 客户端 ↔ 运行端 的行式 JSON 协议、任务字典与默认参数。 */
public final class Protocol {

    public static final int DEFAULT_PORT = 8080;
    public static final int DISCOVERY_PORT = 18080;
    public static final String DISCOVERY_REQUEST = "ALGO_DISCOVER_V2";
    public static final String DISCOVERY_REPLY_PREFIX = "ALGO_HERE_V2 ";
    public static final String BT_SERVICE_NAME = "AlgoComputeRunner";
    public static final String BT_UUID = "fa87c0d0-afac-11de-8a39-0800200c9a66";

    public static final String TYPE_TASK = "task";
    public static final String TYPE_PING = "ping";
    public static final String TYPE_PONG = "pong";
    public static final String TYPE_ACK = "ack";
    public static final String TYPE_LOG = "log";
    public static final String TYPE_RESULT = "result";
    public static final String TYPE_ERROR = "error";

    /** 图一六项 + 五项扩展内核 + 自定义组合 / 一键全套。 */
    public static final String[] TASK_IDS = {
            "prime_single", "prime_4thread", "monte_carlo", "matrix", "quicksort", "fft",
            "sha256", "cache", "alu", "binary_search", "custom", "all"
    };
    public static final String[] TASK_NAMES = {
            "素数-单线程", "素数-4线程", "蒙特卡洛π", "原生矩阵乘法", "快速排序", "手写FFT",
            "SHA-256吞吐", "缓存访存", "整数ALU", "二分查找", "自定义组合", "一键全套"
    };
    public static final String[] TASK_UNITS = {
            "MOPS", "MOPS", "MOPS", "MOPS", "MOPS", "MOPS",
            "MB/s", "MOPS", "MOPS", "MOPS", "MOPS", "分"
    };

    /** 可作为自定义组合成员的内核。 */
    public static final String[] CUSTOM_KERNELS = {
            "alu", "sha256", "cache", "binary_search", "monte_carlo", "prime_single", "fft", "matrix"
    };

    private Protocol() {}

    public static String taskName(String id) {
        for (int i = 0; i < TASK_IDS.length; i++) if (TASK_IDS[i].equals(id)) return TASK_NAMES[i];
        return id;
    }

    public static String taskUnit(String id) {
        for (int i = 0; i < TASK_IDS.length; i++) if (TASK_IDS[i].equals(id)) return TASK_UNITS[i];
        return "MOPS";
    }

    /** 客户端可调的全部参数，运行端完全按指令执行，不在本地写死算力规模。 */
    public static JSONObject defaultParams() {
        JSONObject p = new JSONObject();
        try {
            p.put("primeLimit", 60000);
            p.put("mcSamples", 200000);
            p.put("matrixN", 100);
            p.put("sortN", 12000);
            p.put("fftN", 1024);
            p.put("extIters", 200000);
            p.put("threads", 4);
            p.put("repeat", 1);
            p.put("customKernels", "alu,sha256,cache,binary_search");
            p.put("label", "");
        } catch (JSONException ignored) { }
        return p;
    }

    public static int getInt(JSONObject p, String key, int def) {
        try { return p.getInt(key); } catch (Exception e) { return def; }
    }

    public static String getStr(JSONObject p, String key, String def) {
        try { return p.getString(key); } catch (Exception e) { return def; }
    }

    public static JSONObject device(Context c) {
        JSONObject d = new JSONObject();
        try {
            d.put("model", SysInfo.deviceLine());
            d.put("cpu", SysInfo.cpuModel());
            d.put("abi", SysInfo.abi());
            d.put("cores", Runtime.getRuntime().availableProcessors());
        } catch (JSONException ignored) { }
        return d;
    }

    public static String deviceShort(Context c) {
        return SysInfo.deviceLine();
    }

    public static JSONObject msg(String type) {
        JSONObject o = new JSONObject();
        try { o.put("type", type); o.put("ts", System.currentTimeMillis()); }
        catch (JSONException ignored) { }
        return o;
    }

    public static JSONObject taskMsg(String id, String task, JSONObject params) {
        JSONObject o = msg(TYPE_TASK);
        try {
            o.put("id", id);
            o.put("task", task);
            o.put("params", params);
        } catch (JSONException ignored) { }
        return o;
    }
}
