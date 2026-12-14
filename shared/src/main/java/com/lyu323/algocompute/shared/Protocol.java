package com.lyu323.algocompute.shared;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

/** 客户端 ↔ 运行端 的行式 JSON 协议、任务字典与默认参数。 */
public final class Protocol {

    /** 引擎版本：历史成绩只在同一 MAJOR 内比较，避免口径变化导致误判。 */
    public static final String ENGINE_VERSION = "3.1.0";
    /** 相对性能参考基线（6000 分 = 100%）。 */
    public static final double REFERENCE_SCORE = 6000.0;

    public static final int DEFAULT_PORT = 8080;
    public static final int DISCOVERY_PORT = 18080;
    public static final String DISCOVERY_REQUEST = "ALGO_DISCOVER_V3";
    public static final String DISCOVERY_REPLY_PREFIX = "ALGO_HERE_V3 ";
    public static final String BT_SERVICE_NAME = "AlgoComputeRunner";
    public static final String BT_UUID = "fa87c0d0-afac-11de-8a39-0800200c9a66";

    public static final String TYPE_TASK = "task";
    public static final String TYPE_CANCEL = "cancel";
    public static final String TYPE_CANCELLED = "cancelled";
    public static final String TYPE_CAPS = "caps";
    public static final String TYPE_CAPS_REPLY = "caps_reply";
    public static final String TYPE_PING = "ping";
    public static final String TYPE_PONG = "pong";
    public static final String TYPE_ACK = "ack";
    public static final String TYPE_LOG = "log";
    public static final String TYPE_PROGRESS = "progress";
    public static final String TYPE_RESULT = "result";
    public static final String TYPE_ERROR = "error";

    /** 图一六项 + 扩展内核 + 组合任务。 */
    public static final String[] TASK_IDS = {
            "prime_single", "prime_4thread", "monte_carlo", "matrix", "quicksort", "fft",
            "sha256", "cache", "alu", "binary_search",
            "merge_sort", "heap_sort", "radix_sort", "kmp", "bfs", "nqueens", "mandelbrot",
            "miller_rabin", "gauss", "crc32", "aes", "deflate", "stream", "integral",
            "life", "fib_big", "throttle",
            "custom", "suite", "all"
    };
    public static final String[] TASK_NAMES = {
            "素数-单线程", "素数-4线程", "蒙特卡洛π", "原生矩阵乘法", "快速排序", "手写FFT",
            "SHA-256吞吐", "缓存访存", "整数ALU", "二分查找",
            "归并排序", "堆排序", "基数排序", "KMP匹配", "图BFS", "N皇后回溯", "曼德博集合",
            "Miller-Rabin", "高斯消元", "CRC32校验", "AES加密", "Deflate压缩", "内存带宽",
            "数值积分", "生命游戏", "大整数Fib", "节流稳定性",
            "自定义组合", "标准套装", "一键全套"
    };
    public static final String[] TASK_UNITS = {
            "MOPS", "MOPS", "MOPS", "MOPS", "MOPS", "MOPS",
            "MOPS", "MOPS", "MOPS", "MOPS",
            "MOPS", "MOPS", "MOPS", "MOPS", "MOPS", "MOPS", "MOPS",
            "MOPS", "MOPS", "MB/s", "MB/s", "MB/s", "MB/s",
            "MOPS", "MOPS", "MOPS", "MOPS",
            "MOPS", "MOPS", "分"
    };

    /** 可作为自定义组合成员的全部内核。 */
    public static final String[] CUSTOM_KERNELS = {
            "prime_single", "prime_4thread", "monte_carlo", "matrix", "quicksort", "fft",
            "sha256", "cache", "alu", "binary_search",
            "merge_sort", "heap_sort", "radix_sort", "kmp", "bfs", "nqueens", "mandelbrot",
            "miller_rabin", "gauss", "crc32", "aes", "deflate", "stream", "integral",
            "life", "fib_big"
    };

    /** 标准套装：图一六项 + 四项扩展。 */
    public static final String[] SUITE_KERNELS = {
            "prime_single", "prime_4thread", "monte_carlo", "matrix", "quicksort", "fft",
            "sha256", "cache", "alu", "binary_search"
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

    /** 清洗用户输入：支持 IP、域名、带 http(s) 前缀、带端口、带路径的穿透地址。 */
    public static String cleanHost(String raw) {
        if (raw == null) return "127.0.0.1";
        String s = raw.trim();
        if (s.isEmpty()) return "127.0.0.1";
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        // 去掉明显的协议端口残留如 ":8080/" 已由上面处理
        s = s.replaceAll("\\s+", "");
        if (s.isEmpty()) return "127.0.0.1";
        return s;
    }

    /** 从 "域名:端口" 中拆出端口；无端口或 IPv6 时返回 -1。 */
    public static int splitPort(String host) {
        int last = host.lastIndexOf(':');
        if (last <= 0 || host.indexOf(':') != last) return -1; // IPv6 不拆
        try {
            int p = Integer.parseInt(host.substring(last + 1).trim());
            return (p > 0 && p <= 65535) ? p : -1;
        } catch (Exception e) { return -1; }
    }

    public static String stripPort(String host) {
        int p = splitPort(host);
        return p < 0 ? host : host.substring(0, host.lastIndexOf(':'));
    }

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
            p.put("nqueensN", 12);
            p.put("mandelSize", 128);
            p.put("mandelIters", 200);
            p.put("graphN", 512);
            p.put("gaussN", 100);
            p.put("lifeN", 96);
            p.put("lifeGens", 120);
            p.put("kmpLen", 100000);
            p.put("fibCount", 3000);
            p.put("durationMs", 10000);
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
