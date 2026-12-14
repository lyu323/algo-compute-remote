package com.lyu323.algocompute.shared;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * 算法算力引擎：所有内核都由客户端下发的参数驱动，运行端只负责执行与回传。
 * 纯本地计算，不联网、不挖矿、不读写用户数据。
 */
public final class Bench {

    public interface Sink {
        void log(String text);
        void progress(String stage, int percent);
    }

    private static final int MAX_THREADS = 16;

    private interface Worker { long run(long start, long count); }

    private static long parallel(long iters, int threads, Worker w) {
        int t = clamp(threads, 1, Math.min(MAX_THREADS,
                (int) Math.max(1, Math.min(iters, Integer.MAX_VALUE))));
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
            String detail(JSONObject p) { return "分段试除并行 · 上限 " + ip(p, "primeLimit", 60000); }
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
            long ops(JSONObject p) {
                return 2L * ip(p, "matrixN", 100) * ip(p, "matrixN", 100) * ip(p, "matrixN", 100);
            }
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
                for (int i = 0; i < n; i++)
                    re[i] = Math.sin(2 * Math.PI * 3 * i / n) + 0.3 * Math.cos(2 * Math.PI * 7 * i / n);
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

        new Kernel("sha256", "SHA-256吞吐", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 4L; }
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
        },

        // ---------------- 扩展内核 ----------------

        new Kernel("merge_sort", "归并排序", "MOPS", 60) {
            long ops(JSONObject p) {
                int n = ip(p, "sortN", 12000);
                return (long) (n * (Math.log(Math.max(2, n)) / Math.log(2)) * 3);
            }
            String detail(JSONObject p) { return "自底向上归并 · " + ip(p, "sortN", 12000) + " 元素"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "sortN", 12000), 100, 300000);
                int[] a = new int[n], t = new int[n];
                long s = 0x1234567L;
                for (int i = 0; i < n; i++) { s = s * 6364136223846793005L + 1; a[i] = (int) (s >>> 35); }
                for (int w = 1; w < n; w <<= 1) {
                    for (int lo = 0; lo < n; lo += w << 1) {
                        int m = Math.min(lo + w, n), hi = Math.min(lo + (w << 1), n);
                        int i = lo, j = m, k = lo;
                        while (i < m && j < hi) t[k++] = a[i] <= a[j] ? a[i++] : a[j++];
                        while (i < m) t[k++] = a[i++];
                        while (j < hi) t[k++] = a[j++];
                    }
                    System.arraycopy(t, 0, a, 0, n);
                }
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) a[i] * (i % 17 + 1);
                return acc;
            }
        },

        new Kernel("heap_sort", "堆排序", "MOPS", 60) {
            long ops(JSONObject p) {
                int n = ip(p, "sortN", 12000);
                return (long) (n * (Math.log(Math.max(2, n)) / Math.log(2)) * 3);
            }
            String detail(JSONObject p) { return "原地最大堆 · " + ip(p, "sortN", 12000) + " 元素"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "sortN", 12000), 100, 300000);
                int[] a = new int[n];
                long s = 0x7654321L;
                for (int i = 0; i < n; i++) { s = s * 6364136223846793005L + 1; a[i] = (int) (s >>> 35); }
                for (int i = n / 2 - 1; i >= 0; i--) sift(a, i, n);
                for (int end = n - 1; end > 0; end--) {
                    int v = a[0]; a[0] = a[end]; a[end] = v;
                    sift(a, 0, end);
                }
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) a[i] * (i % 23 + 1);
                return acc;
            }
            private void sift(int[] a, int root, int size) {
                while (true) {
                    int c = root * 2 + 1;
                    if (c >= size) return;
                    if (c + 1 < size && a[c + 1] > a[c]) c++;
                    if (a[root] >= a[c]) return;
                    int t = a[root]; a[root] = a[c]; a[c] = t;
                    root = c;
                }
            }
        },

        new Kernel("radix_sort", "基数排序", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "sortN", 12000) * 8L; }
            String detail(JSONObject p) { return "LSD 256 桶 4 轮 · " + ip(p, "sortN", 12000) + " 元素"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "sortN", 12000), 100, 300000);
                int[] a = new int[n], t = new int[n], cnt = new int[256];
                long s = 0xabcdefL;
                for (int i = 0; i < n; i++) { s = s * 6364136223846793005L + 1; a[i] = (int) (s >>> 34) & 0x7fffffff; }
                for (int shift = 0; shift < 32; shift += 8) {
                    Arrays.fill(cnt, 0);
                    for (int i = 0; i < n; i++) cnt[(a[i] >>> shift) & 255]++;
                    int sum = 0;
                    for (int i = 0; i < 256; i++) { int c = cnt[i]; cnt[i] = sum; sum += c; }
                    for (int i = 0; i < n; i++) t[cnt[(a[i] >>> shift) & 255]++] = a[i];
                    System.arraycopy(t, 0, a, 0, n);
                }
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) a[i] * (i % 13 + 1);
                return acc;
            }
        },

        new Kernel("kmp", "KMP字符串匹配", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "kmpLen", 100000) * 2L; }
            String detail(JSONObject p) { return "前缀表 + 单模式搜索 · " + ip(p, "kmpLen", 100000) + " 字符"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "kmpLen", 100000), 1000, 2000000);
                byte[] text = new byte[n], pat = new byte[64];
                for (int i = 0; i < n; i++) text[i] = (byte) ('a' + ((i * 31 + i / 7) % 23));
                for (int i = 0; i < pat.length; i++) pat[i] = (byte) ('a' + ((i * 31 + i / 7) % 23));
                int[] next = new int[pat.length];
                for (int i = 1, j = 0; i < pat.length; i++) {
                    while (j > 0 && pat[i] != pat[j]) j = next[j - 1];
                    if (pat[i] == pat[j]) j++;
                    next[i] = j;
                }
                long hits = 0;
                for (int i = 0, j = 0; i < n; i++) {
                    while (j > 0 && text[i] != pat[j]) j = next[j - 1];
                    if (text[i] == pat[j]) j++;
                    if (j == pat.length) { hits++; j = next[j - 1]; }
                }
                return hits + next[pat.length - 1];
            }
        },

        new Kernel("bfs", "图BFS遍历", "MOPS", 60) {
            long ops(JSONObject p) { return (long) ip(p, "graphN", 512) * 12; }
            String detail(JSONObject p) { return "邻接矩阵稀疏图 · " + ip(p, "graphN", 512) + " 节点"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "graphN", 512), 64, 2048);
                boolean[] adj = new boolean[n * n];
                for (int i = 0; i < n; i++)
                    for (int k = 1; k <= 6; k++) adj[i * n + ((i * 7 + k * 131) % n)] = true;
                int[] q = new int[n], dist = new int[n];
                Arrays.fill(dist, -1);
                int head = 0, tail = 0;
                q[tail++] = 0; dist[0] = 0;
                long acc = 0;
                while (head < tail) {
                    int u = q[head++];
                    acc += dist[u];
                    for (int v = 0; v < n; v++) {
                        if (adj[u * n + v] && dist[v] < 0) { dist[v] = dist[u] + 1; q[tail++] = v; }
                    }
                }
                return acc;
            }
        },

        new Kernel("nqueens", "N皇后回溯", "MOPS", 60) {
            long ops(JSONObject p) { return (long) ip(p, "extIters", 200000) * 8; }
            String detail(JSONObject p) { return "位运算剪枝 · " + ip(p, "nqueensN", 12) + " 皇后"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "nqueensN", 12), 8, 16);
                return solve((1 << n) - 1, 0, 0, 0);
            }
            private long solve(int all, int cols, int d1, int d2) {
                if (cols == all) return 1;
                int free = all & ~(cols | d1 | d2);
                long cnt = 0;
                while (free != 0) {
                    int bit = free & -free;
                    free ^= bit;
                    cnt += solve(all, cols | bit, ((d1 | bit) << 1) & all, (d2 | bit) >>> 1);
                }
                return cnt;
            }
        },

        new Kernel("mandelbrot", "曼德博集合", "MOPS", 60) {
            long ops(JSONObject p) {
                int s = ip(p, "mandelSize", 128);
                return (long) s * s * ip(p, "mandelIters", 200);
            }
            String detail(JSONObject p) {
                return ip(p, "mandelSize", 128) + "² 像素 · 最多 " + ip(p, "mandelIters", 200) + " 迭代";
            }
            long run(JSONObject p, int threads) {
                final int s = clamp(ip(p, "mandelSize", 128), 16, 512);
                final int mx = clamp(ip(p, "mandelIters", 200), 10, 2000);
                return parallel(s, threads, (start, count) -> {
                    long acc = 0;
                    for (int py = (int) start; py < start + count; py++) {
                        double cy = 2.0 * py / s - 1.0;
                        for (int px = 0; px < s; px++) {
                            double cx = 3.0 * px / s - 2.0, zr = 0, zi = 0;
                            int it = 0;
                            while (it < mx && zr * zr + zi * zi <= 4.0) {
                                double nr = zr * zr - zi * zi + cx;
                                zi = 2 * zr * zi + cy; zr = nr; it++;
                            }
                            acc += it;
                        }
                    }
                    return acc;
                });
            }
        },

        new Kernel("miller_rabin", "Miller-Rabin素性", "MOPS", 60) {
            long ops(JSONObject p) { return ip(p, "extIters", 200000) * 8L; }
            String detail(JSONObject p) { return "3 轮底数概率素性 · " + clamp(ip(p, "extIters", 200000) / 50, 100, 20000) + " 个候选"; }
            long run(JSONObject p, int threads) {
                final int cnt = clamp(ip(p, "extIters", 200000) / 50, 100, 20000);
                return parallel(cnt, threads, (start, count) -> {
                    long primes = 0;
                    for (long k = 0; k < count; k++) {
                        long m = (start + k) * 2654435761L % 2147483647L | 1L;
                        if (m < 3) m = 3;
                        if (isPrime(m)) primes++;
                    }
                    return primes;
                });
            }
            private boolean isPrime(long n) {
                if (n < 2 || (n & 1) == 0) return n == 2;
                long d = n - 1;
                int s = 0;
                while ((d & 1) == 0) { d >>= 1; s++; }
                for (long a : new long[]{2, 3, 5, 7, 11}) {
                    if (a % n == 0) continue;
                    long x = modPow(a, d, n);
                    if (x == 1 || x == n - 1) continue;
                    boolean comp = true;
                    for (int r = 1; r < s; r++) {
                        x = x * x % n;
                        if (x == n - 1) { comp = false; break; }
                    }
                    if (comp) return false;
                }
                return true;
            }
            private long modPow(long b, long e, long m) {
                long r = 1;
                while (e > 0) {
                    if ((e & 1) == 1) r = r * b % m;
                    b = b * b % m; e >>= 1;
                }
                return r;
            }
        },

        new Kernel("gauss", "高斯消元", "MOPS", 60) {
            long ops(JSONObject p) {
                return (long) ip(p, "gaussN", 100) * ip(p, "gaussN", 100) * ip(p, "gaussN", 100) / 3;
            }
            String detail(JSONObject p) { return "部分主元 LU · " + ip(p, "gaussN", 100) + " 阶"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "gaussN", 100), 8, 400);
                double[] a = new double[n * (n + 1)];
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j <= n; j++) a[i * (n + 1) + j] = ((i * 31 + j * 17) % 97) * 0.01 + 0.5;
                    a[i * (n + 1) + i] += n;
                    a[i * (n + 1) + n] += i;
                }
                for (int k = 0; k < n; k++) {
                    int piv = k;
                    for (int i = k + 1; i < n; i++)
                        if (Math.abs(a[i * (n + 1) + k]) > Math.abs(a[piv * (n + 1) + k])) piv = i;
                    if (piv != k) {
                        for (int j = k; j <= n; j++) {
                            double t = a[k * (n + 1) + j];
                            a[k * (n + 1) + j] = a[piv * (n + 1) + j];
                            a[piv * (n + 1) + j] = t;
                        }
                    }
                    double pk = a[k * (n + 1) + k];
                    if (pk == 0) continue;
                    for (int i = k + 1; i < n; i++) {
                        double f = a[i * (n + 1) + k] / pk;
                        for (int j = k; j <= n; j++) a[i * (n + 1) + j] -= f * a[k * (n + 1) + j];
                    }
                }
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) (a[i * (n + 1) + n] * 1000);
                return acc;
            }
        },

        new Kernel("crc32", "CRC32校验", "MB/s", 60) {
            long ops(JSONObject p) { return (long) ip(p, "extIters", 200000) * 64; }
            String detail(JSONObject p) { return "64B 分块 CRC · " + ip(p, "extIters", 200000) + " 次"; }
            long run(JSONObject p, int threads) {
                return parallel(ip(p, "extIters", 200000), threads, (start, count) -> {
                    CRC32 crc = new CRC32();
                    byte[] buf = new byte[64];
                    for (int i = 0; i < 64; i++) buf[i] = (byte) (i * 37 + 3);
                    long acc = 0;
                    for (long i = 0; i < count; i++) {
                        buf[0] = (byte) (start + i);
                        crc.update(buf, 0, 64);
                        acc += crc.getValue() & 255;
                    }
                    return acc;
                });
            }
        },

        new Kernel("aes", "AES加密吞吐", "MB/s", 60) {
            long ops(JSONObject p) { return (long) clamp(ip(p, "extIters", 200000) / 8, 1000, 200000) * 16; }
            String detail(JSONObject p) { return "AES-128/ECB 16B 分块 · " + clamp(ip(p, "extIters", 200000) / 8, 1000, 200000) + " 块"; }
            long run(JSONObject p, int threads) {
                final int blocks = clamp(ip(p, "extIters", 200000) / 8, 1000, 200000);
                return parallel(blocks, threads, (start, count) -> {
                    try {
                        Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
                        c.init(Cipher.ENCRYPT_MODE,
                                new SecretKeySpec("AlgoComputeKey01".getBytes("UTF-8"), "AES"));
                        byte[] in = new byte[16];
                        long acc = 0;
                        for (long i = 0; i < count; i++) {
                            in[0] = (byte) (start + i); in[1] = (byte) ((start + i) >>> 8);
                            byte[] out = c.doFinal(in);
                            acc += out[0] + out[15];
                        }
                        return acc;
                    } catch (Exception e) { return 0; }
                });
            }
        },

        new Kernel("deflate", "Deflate压缩", "MB/s", 60) {
            long ops(JSONObject p) {
                return Math.max(4096L, Math.min(4000000L, ip(p, "extIters", 200000) * 2L));
            }
            String detail(JSONObject p) { return "zlib deflate · " + ops(p) + " B 输入"; }
            long run(JSONObject p, int threads) {
                int len = (int) ops(p);
                byte[] in = new byte[len];
                for (int i = 0; i < len; i++) in[i] = (byte) ('a' + ((i / 37) % 19));
                byte[] out = new byte[len + 1024];
                Deflater def = new Deflater(Deflater.DEFAULT_COMPRESSION);
                def.setInput(in);
                def.finish();
                int n = 0;
                while (!def.finished()) {
                    int k = def.deflate(out, n, out.length - n);
                    if (k <= 0) break;
                    n += k;
                }
                def.end();
                long acc = n;
                for (int i = 0; i < Math.min(n, 4096); i++) acc += out[i];
                return acc;
            }
        },

        new Kernel("stream", "内存带宽STREAM", "MB/s", 60) {
            long ops(JSONObject p) { return (long) clamp(ip(p, "extIters", 200000) / 4, 4096, 500000) * 8 * 4; }
            String detail(JSONObject p) { return "Copy/Scale/Add/Triad · " + clamp(ip(p, "extIters", 200000) / 4, 4096, 500000) + " doubles"; }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "extIters", 200000) / 4, 4096, 500000);
                double[] a = new double[n], b = new double[n], c = new double[n];
                for (int i = 0; i < n; i++) { b[i] = 0.5 + i % 97 * 0.001; c[i] = 0.25 + i % 89 * 0.002; }
                double q = 0.375;
                for (int i = 0; i < n; i++) a[i] = b[i];
                for (int i = 0; i < n; i++) b[i] = q * c[i];
                for (int i = 0; i < n; i++) c[i] = a[i] + b[i];
                for (int i = 0; i < n; i++) a[i] = b[i] + q * c[i];
                long acc = 0;
                for (int i = 0; i < n; i++) acc += (long) (a[i] * 1000);
                return acc;
            }
        },

        new Kernel("integral", "数值积分Simpson", "MOPS", 60) {
            long ops(JSONObject p) { return (long) ip(p, "extIters", 200000) * 6; }
            String detail(JSONObject p) { return "sin·exp 复合求积 · " + ip(p, "extIters", 200000) + " 节点"; }
            long run(JSONObject p, int threads) {
                final int n = clamp(ip(p, "extIters", 200000), 1000, 2000000);
                final double h = 20.0 / n;
                return parallel(n, threads, (start, count) -> {
                    long acc = 0;
                    for (long i = 0; i < count; i++) {
                        int k = (int) (start + i);
                        double x = k * h;
                        double v = Math.sin(x) * Math.exp(-x / 10.0) + Math.cos(x * 3) * 0.1;
                        double w = (k == 0 || k == n) ? 1 : (k % 2 == 1 ? 4 : 2);
                        acc += (long) (v * w * 1000);
                    }
                    return acc;
                });
            }
        },

        new Kernel("life", "生命游戏演化", "MOPS", 60) {
            long ops(JSONObject p) {
                return (long) ip(p, "lifeN", 96) * ip(p, "lifeN", 96) * ip(p, "lifeGens", 120);
            }
            String detail(JSONObject p) {
                return ip(p, "lifeN", 96) + "² 网格 · " + ip(p, "lifeGens", 120) + " 代";
            }
            long run(JSONObject p, int threads) {
                int n = clamp(ip(p, "lifeN", 96), 16, 160);
                int gens = clamp(ip(p, "lifeGens", 120), 10, 500);
                byte[] cur = new byte[n * n], next = new byte[n * n];
                for (int i = 0; i < n * n; i++) cur[i] = (byte) ((i * 2654435761L >>> 13) & 1);
                long alive = 0;
                for (int g = 0; g < gens; g++) {
                    for (int y = 0; y < n; y++) {
                        int ym = (y - 1 + n) % n, yp = (y + 1) % n;
                        for (int x = 0; x < n; x++) {
                            int xm = (x - 1 + n) % n, xp = (x + 1) % n;
                            int nb = cur[ym * n + xm] + cur[ym * n + x] + cur[ym * n + xp]
                                    + cur[y * n + xm] + cur[y * n + xp]
                                    + cur[yp * n + xm] + cur[yp * n + x] + cur[yp * n + xp];
                            byte v = (byte) (nb == 3 || (cur[y * n + x] == 1 && nb == 2) ? 1 : 0);
                            next[y * n + x] = v;
                            alive += v;
                        }
                    }
                    byte[] t = cur; cur = next; next = t;
                }
                return alive;
            }
        },

        new Kernel("fib_big", "大整数Fib", "MOPS", 60) {
            long ops(JSONObject p) { return (long) ip(p, "fibCount", 3000) * 8; }
            String detail(JSONObject p) { return "BigInteger 累加 · " + ip(p, "fibCount", 3000) + " 项"; }
            long run(JSONObject p, int threads) {
                int cnt = clamp(ip(p, "fibCount", 3000), 100, 20000);
                BigInteger a = BigInteger.ONE, b = BigInteger.ONE;
                for (int i = 0; i < cnt; i++) {
                    BigInteger t = a.add(b);
                    a = b; b = t;
                }
                return a.bitLength() + a.bitCount() + b.bitLength();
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

    public static String[] kernelNames() {
        String[] r = new String[KERNELS.length];
        for (int i = 0; i < KERNELS.length; i++) r[i] = KERNELS[i].name;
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

    private static final class Cancelled extends RuntimeException {
        Cancelled() { super("任务已取消"); }
    }

    private static Item measure(Kernel k, JSONObject p, int threads, Sink sink,
                                AtomicBoolean cancel, int idx, int total) {
        if (cancel != null && cancel.get()) throw new Cancelled();
        if (sink != null) sink.progress(k.name, total > 0 ? idx * 100 / total : 0);
        int repeat = clamp(ip(p, "repeat", 1), 1, 5);
        long totalNs = 0, checksum = 0;
        for (int r = 1; r <= repeat; r++) {
            if (cancel != null && cancel.get()) throw new Cancelled();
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
    public static JSONObject execute(String task, JSONObject p, Sink sink, AtomicBoolean cancel) {
        if ("throttle".equals(task)) return executeThrottle(p, sink, cancel);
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

            List<Kernel> todo = new ArrayList<>();
            if ("custom".equals(task)) {
                String raw = Protocol.getStr(p, "customKernels", "");
                for (String id : raw.split("[,;\\s]+")) {
                    Kernel k = byId(id.trim());
                    if (k != null) todo.add(k);
                }
                if (todo.isEmpty()) todo.add(byId("alu"));
            } else if ("suite".equals(task)) {
                for (String id : Protocol.SUITE_KERNELS) { Kernel k = byId(id); if (k != null) todo.add(k); }
            } else if ("all".equals(task)) {
                todo.addAll(Arrays.asList(KERNELS));
            } else {
                Kernel k = byId(task);
                if (k == null) throw new IllegalArgumentException("未知任务: " + task);
                todo.add(k);
            }

            for (int i = 0; i < todo.size(); i++)
                items.add(measure(todo.get(i), p, threads, sink, cancel, i, todo.size()));
            if (sink != null) sink.progress("汇总评分", 100);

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
            res.put("kernelCount", items.size());
            res.put("engineVersion", Protocol.ENGINE_VERSION);
            res.put("mode", threads <= 1 ? "单核" : (threads + " 核并行"));
            res.put("referenceRatio", Math.round(score / Protocol.REFERENCE_SCORE * 1000) / 10.0);
            if (sink != null) sink.log("任务完成 · 综合 " + score + " 分 · 总耗时 " + totalMs + " ms");
        } catch (Cancelled c) {
            JSONObject o = Protocol.msg(Protocol.TYPE_CANCELLED);
            try { o.put("ok", false); o.put("task", task); o.put("message", "任务已取消"); }
            catch (JSONException ignored) { }
            if (sink != null) sink.log("✗ 任务已取消");
            return o;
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

    /** 持续负载 + 温度/频率采样，做节流与稳定性分析（借鉴 XThrottlingTest 思路）。 */
    private static JSONObject executeThrottle(JSONObject p, Sink sink, AtomicBoolean cancel) {
        JSONObject res = Protocol.msg(Protocol.TYPE_RESULT);
        int duration = Math.max(3000, Math.min(60000, ip(p, "durationMs", 10000)));
        int threads = clamp(ip(p, "threads", 4), 1, MAX_THREADS);
        final long perWindow = 300000; // 每窗口固定 ALU 迭代数
        List<Double> thr = new ArrayList<>(), temps = new ArrayList<>(), freqs = new ArrayList<>();
        long wall = System.nanoTime();
        try {
            res.put("task", "throttle");
            res.put("name", Protocol.taskName("throttle"));
            res.put("label", Protocol.getStr(p, "label", ""));
            res.put("threads", threads);
            res.put("repeat", 1);
            res.put("engineVersion", Protocol.ENGINE_VERSION);
            res.put("mode", threads <= 1 ? "单核" : (threads + " 核并行"));
            if (sink != null) sink.log("开始节流稳定性测试 · " + duration / 1000 + " 秒 · " + threads + " 线程");

            int windows = Math.max(3, duration / 500);
            JSONArray samples = new JSONArray();
            long totalOps = 0, checksum = 0;
            for (int w = 0; w < windows; w++) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                long t = System.nanoTime();
                checksum += parallel(perWindow, threads, (start, count) -> {
                    long x = 0x123456789abcdefL ^ (start + 1), acc = 0;
                    for (long i = 0; i < count; i++) {
                        x ^= x << 13; x ^= x >>> 7; x ^= x << 17;
                        acc += x ^ (x >>> 31);
                    }
                    return acc;
                });
                long ns = System.nanoTime() - t;
                long ops = perWindow * 4L;
                totalOps += ops;
                double v = (ops / 1e6) / Math.max(0.001, ns / 1e9);
                float temp = SysInfo.temperature();
                int freq = SysInfo.cpuFreqMhz();
                thr.add(v);
                temps.add((double) temp);
                freqs.add((double) freq);
                JSONObject s = new JSONObject();
                s.put("t", w * 500);
                s.put("throughput", Math.round(v * 100) / 100.0);
                s.put("temp", temp);
                s.put("freq", freq);
                samples.put(s);
                if (sink != null) {
                    sink.progress("节流采样 " + (w + 1) + "/" + windows, (w + 1) * 100 / windows);
                    sink.log(String.format(Locale.US, "  窗口 %d/%d · %.1f MOPS · %s · %s",
                            w + 1, windows, v,
                            temp >= 0 ? String.format(Locale.US, "%.1f°C", temp) : "温度受限",
                            freq > 0 ? freq + " MHz" : "频率受限"));
                }
            }
            double peak = 0, sum = 0, last = 0;
            for (double v : thr) { peak = Math.max(peak, v); sum += v; last = v; }
            double avg = sum / thr.size();
            double stability = peak > 0 ? last / peak * 100 : 0;
            double peakDrop = peak > 0 ? (peak - Math.min(peak, minOf(thr))) / peak * 100 : 0;
            long score = Math.round(peak / 60.0 * 1000);
            double tempStart = temps.get(0), tempEnd = temps.get(temps.size() - 1);
            double freqAvg = 0;
            for (double f : freqs) freqAvg += f;
            freqAvg /= freqs.size();

            JSONArray arr = new JSONArray();
            JSONObject it = new JSONObject();
            it.put("task", "throttle");
            it.put("name", "节流稳定性");
            it.put("unit", "MOPS");
            it.put("ops", totalOps);
            it.put("ms", (System.nanoTime() - wall) / 1000000L);
            it.put("throughput", Math.round(avg * 100) / 100.0);
            it.put("score", score);
            it.put("checksum", checksum);
            it.put("detail", windows + " 个采样窗口 · 每窗口 30 万轮 ALU");
            arr.put(it);

            res.put("ok", true);
            res.put("elapsedMs", (System.nanoTime() - wall) / 1000000L);
            res.put("ops", totalOps);
            res.put("throughput", Math.round(avg * 100) / 100.0);
            res.put("unit", "MOPS");
            res.put("score", score);
            res.put("rank", thermalLevel(stability));
            res.put("checksum", checksum);
            res.put("detail", String.format(Locale.US,
                    "稳定性 %.1f%% · 峰值下降 %.1f%% · 温度 %.1f→%.1f°C · 均频 %.0f MHz",
                    stability, peakDrop, tempStart, tempEnd, freqAvg));
            res.put("items", arr);
            res.put("kernelCount", 1);
            res.put("stability", Math.round(stability * 10) / 10.0);
            res.put("peakDrop", Math.round(peakDrop * 10) / 10.0);
            res.put("thermalLevel", thermalLevel(stability));
            res.put("tempStart", tempStart);
            res.put("tempEnd", tempEnd);
            res.put("freqAvg", Math.round(freqAvg));
            res.put("samples", samples);
            res.put("referenceRatio", Math.round(score / Protocol.REFERENCE_SCORE * 1000) / 10.0);
            res.put("wallMs", (System.nanoTime() - wall) / 1000000L);
            if (sink != null) sink.log("节流测试完成 · 稳定性 " + thermalLevel(stability));
            return res;
        } catch (Cancelled c) {
            JSONObject o = Protocol.msg(Protocol.TYPE_CANCELLED);
            try { o.put("ok", false); o.put("task", "throttle"); o.put("message", "任务已取消"); }
            catch (JSONException ignored) { }
            if (sink != null) sink.log("✗ 任务已取消");
            return o;
        } catch (Exception e) {
            try {
                res = Protocol.msg(Protocol.TYPE_ERROR);
                res.put("ok", false);
                res.put("task", "throttle");
                res.put("message", String.valueOf(e.getMessage()));
            } catch (JSONException ignored) { }
            return res;
        }
    }

    private static double minOf(List<Double> l) {
        double m = Double.MAX_VALUE;
        for (double v : l) m = Math.min(m, v);
        return m;
    }

    /** 稳定性等级（参考 XThrottlingTest 的分级口径）。 */
    public static String thermalLevel(double s) {
        if (s >= 95) return "优秀 · 无节流";
        if (s >= 90) return "很好 · 极轻微";
        if (s >= 85) return "良好 · 轻度节流";
        if (s >= 80) return "一般 · 中度节流";
        if (s >= 75) return "警告 · 明显节流";
        if (s >= 70) return "节流 · 显著下降";
        if (s >= 65) return "重度节流";
        return "严重节流";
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
