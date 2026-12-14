package com.lyu323.algocompute.shared;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 算法算力引擎：所有内核都由客户端下发的参数驱动，运行端只负责执行与回传。
 * 纯本地计算，不联网、不挖矿、不读写用户数据。
 */
public final class Bench {

    public interface Sink { void log(String text); }

    private static final int MAX_THREADS = 16;

    private interface Worker { long run(long start, long count); }

    /** 把 iters 切成 threads 段并行执行，累加各段校验和。 */
    private static long parallel(long iters, int threads, Worker w) {
        int t = clamp(threads, 1, Math.min(MAX_THREADS, (int) Math.max(1, Math.min(iters, Integer.MAX_VALUE))));
        if (t == 1) return w.run(0, iters);
        ExecutorService ex = Executors.newFixedThreadPool(t);
        List<Future<Long>> fs = new ArrayList<>();
        long per = Math.max(1, iters / t);
        for (int i = 0; i < t; i++) {
            final long start = per * i;
            final long count = (i == t - 1) ? iters - start : per;
            fs.add(ex.submit((java.util.concurrent.Callable<Long>) () -> w.run(start, count)));
        }
        long acc = 0;
        for (Future<Long> f : fs) {
            try { acc += f.get(); } catch (Exception ignored) { }
        }
        ex.shutdownNow();
        return acc;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static int ip(JSONObject p, String k, int d) { return Protocol.getInt(p, k, d); }

    private abstract static class Kernel {
        final String id, name, unit;
        final double ref;
        Kernel(String id, String name, String unit, double ref) {
            this.id = id; this.name = name; this.unit = unit; this.ref = ref;
        }
        abstract long ops(JSONObject p);
        abstract long run(JSONObject p, int threads);
        String detail(JSONObject p) { return ""; }
    }

    private static final Kernel[] KERNELS = new Kernel[]{

        new Kernel("prime_single", "素数-单线程", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "primeLimit", 60000) * 4L; }
            String detail(JSONObject p) { return "埃氏筛 · 上限 " + ip(p, "primeLimit", 60000); }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "primeLimit", 60000), 1000, 500000);
                boolean[] s = new boolean[n + 1];
                Arrays.fill(s, true);
                s[0] = false;
                if (n >= 1) s[1] = false;
                for (int i = 2; (long) i * i <= n; i++)
                    if (s[i]) for (long j = (long) i * i; j <= n; j += i) s[(int) j] = false;
                long cnt = 0, last = 0;
                for (int i = 2; i <= n; i++) if (s[i]) { cnt++; last = i; }
                return cnt + last;
            }
        },

        new Kernel("prime_4thread", "素数-4线程", "MOPS", 60) {
            long ops(JSONObject p) { return (ip(p, "primeLimit", 60000) - 2L) * 8L; }
            String detail(JSONObject p) {
                return "分段试除并行 · 上限 " + ip(p, "primeLimit", 60000);
            }
            long run(JSONObject p, int threads) {
                final int n = clamp(ip(p, "primeLimit", 60000), 1000, 500000);
                return parallel(n - 2L, threads, (start, count) -> {
                    long cnt = 0;
                    for (long k = 0; k < count; k++) {
                        int v = (int) (2 + start + k);
                        if (v < 2) continue;
                        boolean prime = true;
                        for (int d = 2; (long) d * d <= v; d++) {
                            if (v % d == 0) { prime = false; break; }
                        }
                        if (prime) cnt++;
                    }
                    return cnt;
                });
            }
        },

        new Kernel("monte_carlo", "蒙特卡洛π", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "mcSamples", 200000) * 6L; }
            String detail(JSONObject p) { return "LCG 伪随机 · " + ip(p, "mcSamples", 200000) + " 次采样"; }
            long run(JSONObject p, int threads) {
                return parallel(ip(p, "mcSamples", 200000), threads, (start, count) -> {
                    long s = 0x9e3779b97f4a7c15L ^ (start * 2654435761L + 1);
                    long inside = 0;
                    for (long i = 0; i < count; i++) {
                        s = s * 6364136223846793005L + 1442695040888963407L;
                        double x = ((s >>> 11) & 0xffffff) / 16777216.0;
                        s = s * 6364136223846793005L + 1442695040888963407L;
                        double y = ((s >>> 11) & 0xffffff) / 16777216.0;
                        if (x * x + y * y <= 1.0) inside++;
                    }
                    return inside;
                });
            }
        },

        new Kernel("matrix", "原生矩阵乘法", "MOPS", 60) {
            long ops(JSONObject p) { return 2L * ip(p, "matrixN", 100) * ip(p, "matrixN", 100) * ip(p, "matrixN", 100); }
            String detail(JSONObject p) { int n = ip(p, "matrixN", 100); return n + "×" + n + " 双精度三重循环"; }
            long run(JSONObject p, int threads) {
                final int n = clamp(ip(p, "matrixN", 100), 8, 300);
                final double[] a = new double[n * n], b = new double[n * n], c = new double[n * n];
                for (int i = 0; i < n * n; i++) {
                    a[i] = (i % 97) * 0.001 + 0.5;
                    b[i] = (i % 89) * 0.002 + 0.25;
                }
                return parallel(n, threads, (start, count) -> {
                    long acc = 0;
                    for (int i = (int) start; i < start + count; i++) {
                        for (int k = 0; k < n; k++) {
                            double av = a[i * n + k];
                            for (int j = 0; j < n; j++) c[i * n + j] += av * b[k * n + j];
                        }
                        for (int j = 0; j < n; j++) acc += (long) c[i * n + j];
                    }
                    return acc;
                });
            }
        },

        new Kernel("quicksort", "快速排序", "MOPS", 60) {
            long ops(JSONObject p) {
                int n = ip(p, "sortN", 12000);
                return (long) (n * (Math.log(Math.max(2, n)) / Math.log(2)) * 2);
            }
            String detail(JSONObject p) { return "手写原地快排 · " + ip(p, "sortN", 12000) + " 元素"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "sortN", 12000), 100, 300000);
                int[] a = new int[n];
                long s = 0x2545f4914f6cdd1dL;
                for (int i = 0; i < n; i++) {
                    s = s * 6364136223846793005L + 1442695040888963407L;
                    a[i] = (int) (s >>> 33);
                }
                quickSort(a, 0, n - 1);
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) a[i] * (i % 31 + 1);
                return acc;
            }
            private void quickSort(int[] a, int lo, int hi) {
                while (lo < hi) {
                    if (hi - lo < 16) {
                        for (int i = lo + 1; i <= hi; i++) {
                            int v = a[i], j = i - 1;
                            while (j >= lo && a[j] > v) { a[j + 1] = a[j]; j--; }
                            a[j + 1] = v;
                        }
                        break;
                    }
                    int mid = lo + (hi - lo) / 2;
                    int pivot = median(a[lo], a[mid], a[hi]);
                    int i = lo, j = hi;
                    while (i <= j) {
                        while (a[i] < pivot) i++;
                        while (a[j] > pivot) j--;
                        if (i <= j) { int t = a[i]; a[i] = a[j]; a[j] = t; i++; j--; }
                    }
                    if (j - lo < hi - i) { quickSort(a, lo, j); lo = i; }
                    else { quickSort(a, i, hi); hi = j; }
                }
            }
            private int median(int x, int y, int z) {
                return Math.max(Math.min(x, y), Math.min(Math.max(x, y), z));
            }
        },

        new Kernel("fft", "手写FFT", "MOPS", 60) {
            long ops(JSONObject p) {
                int n = fftSize(ip(p, "fftN", 1024));
                return 5L * n * (long) (Math.log(n) / Math.log(2));
            }
            String detail(JSONObject p) { return "迭代 Cooley-Tukey · " + fftSize(ip(p, "fftN", 1024)) + " 点"; }
            long run(JSONObject p, int threads) {
                int n = fftSize(ip(p, "fftN", 1024));
                double[] re = new double[n], im = new double[n];
                for (int i = 0; i < n; i++) re[i] = Math.sin(2 * Math.PI * 3 * i / n) + 0.3 * Math.cos(2 * Math.PI * 7 * i / n);
                for (int i = 1, j = 0; i < n; i++) {
                    int bit = n >> 1;
                    for (; (j & bit) != 0; bit >>= 1) j ^= bit;
                    j ^= bit;
                    if (i < j) {
                        double t = re[i]; re[i] = re[j]; re[j] = t;
                        t = im[i]; im[i] = im[j]; im[j] = t;
                    }
                }
                for (int len = 2; len <= n; len <<= 1) {
                    double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
                    for (int i = 0; i < n; i += len) {
                        double cr = 1, ci = 0;
                        for (int k = 0; k < len / 2; k++) {
                            int u = i + k, v = u + len / 2;
                            double vr = re[v] * cr - im[v] * ci, vi = re[v] * ci + im[v] * cr;
                            re[v] = re[u] - vr; im[v] = im[u] - vi;
                            re[u] += vr; im[u] += vi;
                            double nr = cr * wr - ci * wi;
                            ci = cr * wi + ci * wr; cr = nr;
                        }
                    }
                }
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) (re[i] * 1000) + (long) (im[i] * 100);
                return acc;
            }
            private int fftSize(int req) {
                int n = 16;
                while (n * 2 <= clamp(req, 16, 65536)) n *= 2;
                return n;
            }
        },

        new Kernel("sha256", "SHA-256吞吐", "MB/s", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 256L; }
            String detail(JSONObject p) { return "256B 分块摘要 · " + ip(p, "extIters", 200000) + " 次"; }
            long run(JSONObject p, int threads) {
                return parallel(ip(p, "extIters", 200000), threads, (start, count) -> {
                    try {
                        MessageDigest md = MessageDigest.getInstance("SHA-256");
                        byte[] buf = new byte[256];
                        for (int i = 2; i < 256; i++) buf[i] = (byte) (i * 31 + 7);
                        long acc = 0;
                        for (long i = 0; i < count; i++) {
                            long g = start + i;
                            buf[0] = (byte) g; buf[1] = (byte) (g >>> 8);
                            byte[] out = md.digest(buf);
                            acc += out[0] + out[31];
                        }
                        return acc;
                    } catch (Exception e) { return 0; }
                });
            }
        },

        new Kernel("cache", "缓存/分支访存", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 3L; }
            String detail(JSONObject p) { return "链式随机访存 · " + ip(p, "extIters", 200000) + " 步"; }
            long run(JSONObject p, int threads) {
                final int[] a = new int[1 << 16];
                for (int i = 0; i < a.length; i++) {
                    a[i] = (int) ((i * 2654435761L >>> 7) & 65535);
                    if (a[i] == 0) a[i] = 1;
                }
                return parallel(ip(p, "extIters", 200000), threads, (start, count) -> {
                    int idx = (int) (start & 65535), hits = 0;
                    for (long i = 0; i < count; i++) {
                        idx = (idx + a[idx & 65535]) & 65535;
                        if ((a[idx] & 1) == 0) hits++; else hits--;
                    }
                    return hits;
                });
            }
        },

        new Kernel("alu", "整数逻辑ALU", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 4L; }
            String detail(JSONObject p) { return "64 位异或/移位混合 · " + ip(p, "extIters", 200000) + " 轮"; }
            long run(JSONObject p, int threads) {
                return parallel(ip(p, "extIters", 200000), threads, (start, count) -> {
                    long x = 0x123456789abcdefL ^ (start + 1), acc = 0;
                    for (long i = 0; i < count; i++) {
                        x ^= x << 13; x ^= x >>> 7; x ^= x << 17;
                        acc += x ^ (x >>> 31);
                    }
                    return acc;
                });
            }
        },

        new Kernel("binary_search", "二分查找", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 12L; }
            String detail(JSONObject p) { return "4096 元素有序数组 · " + ip(p, "extIters", 200000) + " 次"; }
            long run(JSONObject p, int threads) {
                final int[] s = new int[4096];
                for (int i = 0; i < 4096; i++) s[i] = i * 3;
                return parallel(ip(p, "extIters", 200000), threads, (start, count) -> {
                    long acc = 0;
                    for (long i = 0; i < count; i++) {
                        int key = (int) (((start + i) * 2654435761L >>> 12) & 4095) * 3;
                        int lo = 0, hi = 4095;
                        while (lo <= hi) {
                            int m = (lo + hi) >>> 1;
                            if (s[m] < key) lo = m + 1;
                            else if (s[m] > key) hi = m - 1;
                            else { acc += m; break; }
                        }
                    }
                    return acc;
                });
            }
        }
    };

    private static Kernel byId(String id) {
        for (Kernel k : KERNELS) if (k.id.equals(id)) return k;
        return null;
    }

    public static String[] kernelIds() {
        String[] r = new String[KERNELS.length];
        for (int i = 0; i < KERNELS.length; i++) r[i] = KERNELS[i].id;
        return r;
    }

    private static final class Item {
        Kernel k;
        long ops, ms, checksum;
        double throughput, score;
        int repeat;
        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("task", k.id);
                o.put("name", k.name);
                o.put("unit", k.unit);
                o.put("ops", ops);
                o.put("ms", ms);
                o.put("throughput", Math.round(throughput * 100) / 100.0);
                o.put("score", Math.round(score));
                o.put("checksum", checksum);
                o.put("detail", "");
            } catch (JSONException ignored) { }
            return o;
        }
    }

    private static Item measure(Kernel k, JSONObject p, int threads, Sink sink) {
        int repeat = clamp(ip(p, "repeat", 1), 1, 5);
        long totalNs = 0, checksum = 0;
        for (int r = 1; r <= repeat; r++) {
            if (sink != null) sink.log("[" + k.name + "] 第 " + r + "/" + repeat + " 轮 · " + threads + " 线程");
            long t = System.nanoTime();
            checksum += k.run(p, threads);
            totalNs += System.nanoTime() - t;
        }
        Item it = new Item();
        it.k = k;
        it.ops = k.ops(p) * repeat;
        it.ms = totalNs / 1000000L;
        it.checksum = checksum;
        it.repeat = repeat;
        double sec = Math.max(0.001, totalNs / 1e9);
        it.throughput = (it.ops / 1e6) / sec;
        it.score = it.throughput / k.ref * 1000.0;
        if (sink != null) sink.log(String.format(Locale.US,
                "  ✓ %s · %d ms · %.2f %s · %.0f 分",
                k.name, it.ms, it.throughput, k.unit, it.score));
        return it;
    }

    /** 执行一条任务指令，返回可回传的 result JSON（device 由调用方补充）。 */
    public static JSONObject execute(String task, JSONObject p, Sink sink) {
        JSONObject res = Protocol.msg(Protocol.TYPE_RESULT);
        long wall = System.nanoTime();
        List<Item> items = new ArrayList<>();
        String label = Protocol.getStr(p, "label", "");
        int threads = clamp(ip(p, "threads", 4), 1, MAX_THREADS);
        try {
            res.put("task", task);
            res.put("name", Protocol.taskName(task));
            res.put("label", label);
            res.put("threads", threads);
            res.put("repeat", clamp(ip(p, "repeat", 1), 1, 5));
            if (sink != null) sink.log("开始任务 " + Protocol.taskName(task)
                    + (label.isEmpty() ? "" : "（" + label + "）"));

            if ("custom".equals(task)) {
                String raw = Protocol.getStr(p, "customKernels", "");
                for (String id : raw.split("[,;\\s]+")) {
                    Kernel k = byId(id.trim());
                    if (k != null) items.add(measure(k, p, threads, sink));
                }
                if (items.isEmpty()) items.add(measure(KERNELS[8], p, threads, sink));
            } else if ("all".equals(task)) {
                for (Kernel k : KERNELS) items.add(measure(k, p, threads, sink));
            } else {
                Kernel k = byId(task);
                if (k == null) throw new IllegalArgumentException("未知任务: " + task);
                items.add(measure(k, p, threads, sink));
            }

            long totalOps = 0, totalMs = 0;
            double geo = 1, thrSum = 0;
            JSONArray arr = new JSONArray();
            for (Item it : items) {
                JSONObject o = it.toJson();
                try { o.put("detail", it.k.detail(p)); } catch (JSONException ignored) { }
                arr.put(o);
                totalOps += it.ops;
                totalMs += it.ms;
                geo *= Math.max(1.0, it.score);
                thrSum += it.throughput;
            }
            long score = Math.round(Math.pow(geo, 1.0 / items.size()));
            res.put("ok", true);
            res.put("elapsedMs", totalMs);
            res.put("ops", totalOps);
            res.put("throughput", Math.round(thrSum / items.size() * 100) / 100.0);
            res.put("unit", items.size() == 1 ? items.get(0).k.unit : "MOPS(均值)");
            res.put("score", score);
            res.put("rank", rank(score));
            res.put("checksum", items.isEmpty() ? 0 : items.get(0).checksum);
            res.put("detail", detailOf(task, p, items));
            res.put("items", arr);
            if (sink != null) sink.log("任务完成 · 综合 " + score + " 分 · 总耗时 " + totalMs + " ms");
        } catch (Exception e) {
            try {
                res = Protocol.msg(Protocol.TYPE_ERROR);
                res.put("ok", false);
                res.put("task", task);
                res.put("message", String.valueOf(e.getMessage()));
            } catch (JSONException ignored) { }
            if (sink != null) sink.log("执行失败：" + e.getMessage());
        }
        try { res.put("wallMs", (System.nanoTime() - wall) / 1000000L); }
        catch (JSONException ignored) { }
        return res;
    }

    private static String detailOf(String task, JSONObject p, List<Item> items) {
        if ("monte_carlo".equals(task) && !items.isEmpty()) {
            long samples = (long) ip(p, "mcSamples", 200000) * items.get(0).repeat;
            if (samples > 0)
                return String.format(Locale.US, "π ≈ %.6f · 命中 %d / %d",
                        4.0 * items.get(0).checksum / samples, items.get(0).checksum, samples);
        }
        if (items.size() > 1) return items.size() + " 项内核串联，综合分取几何平均";
        if (!items.isEmpty()) return items.get(0).k.detail(p);
        return "";
    }

    public static String rank(long score) {
        if (score >= 12000) return "旗舰级算力";
        if (score >= 6000) return "高性能";
        if (score >= 3000) return "主流水平";
        if (score >= 1200) return "日常够用";
        return "入门级";
    }

    public static String humanOps(long ops) {
        if (ops >= 1000000000L) return String.format(Locale.US, "%.2f G", ops / 1e9);
        if (ops >= 1000000L) return String.format(Locale.US, "%.1f M", ops / 1e6);
        return String.valueOf(ops);
    }
}
