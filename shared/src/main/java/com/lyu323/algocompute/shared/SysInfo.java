package com.lyu323.algocompute.shared;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;

/** 只读系统状态：/proc、/sys 与电池系统广播，不需要敏感权限。 */
public final class SysInfo {
    private SysInfo() {}

    public static String readFirstLine(String path) {
        BufferedReader r = null;
        try { r = new BufferedReader(new FileReader(path)); return r.readLine(); }
        catch (Exception e) { return null; }
        finally { close(r); }
    }

    public static String readAll(String path) {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(path));
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        } catch (Exception ignored) { }
        finally { close(r); }
        return sb.toString();
    }

    private static void close(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Exception ignored) { }
    }

    public static long[] cpuSnapshot() {
        long[] v = new long[8];
        String line = readFirstLine("/proc/stat");
        if (line == null || !line.startsWith("cpu ")) return v;
        String[] p = line.trim().split("\\s+");
        for (int i = 1; i < p.length && i <= 8; i++) {
            try { v[i - 1] = Long.parseLong(p[i]); } catch (Exception ignored) { }
        }
        return v;
    }

    public static float cpuUsage(long[] prev, long[] cur) {
        long idle = (cur[3] + cur[4]) - (prev[3] + prev[4]);
        long total = sum(cur) - sum(prev);
        if (total <= 0) return -1;
        return Math.max(0, Math.min(100, 100f * (total - idle) / total));
    }

    private static long sum(long[] a) { long s = 0; for (long x : a) s += x; return s; }

    /** {总内存MB, 可用内存MB, 使用率%} */
    public static float[] memory() {
        String s = readAll("/proc/meminfo");
        long total = 0, avail = 0;
        for (String line : s.split("\n")) {
            if (line.startsWith("MemTotal:")) total = parseKb(line);
            else if (line.startsWith("MemAvailable:")) avail = parseKb(line);
        }
        if (total <= 0) return new float[]{0, 0, 0};
        if (avail <= 0) avail = total / 2;
        return new float[]{total / 1024f, avail / 1024f, 100f * (total - avail) / total};
    }

    private static long parseKb(String line) {
        try { return Long.parseLong(line.trim().split("\\s+")[1]); }
        catch (Exception e) { return 0; }
    }

    public static int cpuFreqMhz() {
        for (int i = 0; i < Math.max(1, Runtime.getRuntime().availableProcessors()); i++) {
            String[] paths = {
                "/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq",
                "/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_cur_freq" };
            for (String p : paths) {
                try {
                    int khz = Integer.parseInt((readFirstLine(p) == null ? "" : readFirstLine(p)).trim());
                    if (khz > 10000) return khz / 1000;
                } catch (Exception ignored) { }
            }
        }
        return -1;
    }

    public static float temperature() {
        File[] zones = new File("/sys/class/thermal").listFiles();
        if (zones == null) return -1;
        for (File z : zones) {
            if (!z.getName().startsWith("thermal_zone")) continue;
            try {
                float raw = Float.parseFloat((readFirstLine(z.getAbsolutePath() + "/temp") == null
                        ? "" : readFirstLine(z.getAbsolutePath() + "/temp")).trim());
                float c = raw > 1000 ? raw / 1000f : raw;
                if (c > -50 && c < 150) return c;
            } catch (Exception ignored) { }
        }
        return -1;
    }

    public static String battery(Context c) {
        Intent i = c.registerReceiver(null,
                new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return "不可用";
        int level = i.getIntExtra("level", -1);
        int scale = i.getIntExtra("scale", 100);
        int temp = i.getIntExtra("temperature", -1);
        if (level < 0) return "不可用";
        String s = String.format(Locale.US, "%d%%", Math.round(100f * level / Math.max(1, scale)));
        if (temp > 0) s += String.format(Locale.US, " · %.1f°C", temp / 10f);
        return s;
    }

    public static String cpuModel() {
        for (String line : readAll("/proc/cpuinfo").split("\n")) {
            if (line.startsWith("Hardware") || line.startsWith("model name")) {
                String[] p = line.split(":", 2);
                if (p.length == 2 && !p[1].trim().isEmpty()) return p[1].trim();
            }
        }
        return Build.HARDWARE;
    }

    public static String abi() {
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (String a : Build.SUPPORTED_ABIS) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(a);
            }
            return sb.toString();
        }
        return Build.CPU_ABI;
    }

    public static String kernelVersion() {
        String s = readFirstLine("/proc/version");
        return s == null ? "未知" : s;
    }

    /** 开机时长（小时）。 */
    public static float uptimeHours() {
        String s = readFirstLine("/proc/uptime");
        try {
            return Float.parseFloat(s == null ? "0" : s.trim().split("\\s+")[0]) / 3600f;
        } catch (Exception e) { return 0; }
    }

    public static String deviceLine() {
        return Build.MANUFACTURER + " " + Build.MODEL + " · "
                + Runtime.getRuntime().availableProcessors() + " 核 · Android " + Build.VERSION.RELEASE;
    }
}
