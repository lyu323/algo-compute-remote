package com.lyu323.algocompute.shared;

import android.bluetooth.BluetoothSocket;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.Charset;

/** 一行一条 UTF-8 JSON；TCP 与蓝牙 RFCOMM 共用同一套读写逻辑。 */
public final class Link implements Closeable {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_LINE = 2 * 1024 * 1024; // 防止畸形长行吃光内存
    private final BufferedReader in;
    private final BufferedWriter out;
    private Socket tcp;
    private BluetoothSocket bt;
    private volatile boolean closed = false;

    private Link(BufferedReader in, BufferedWriter out) {
        this.in = in;
        this.out = out;
    }

    public static Link fromTcp(Socket s) throws IOException {
        Link l = new Link(new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8), 8192),
                new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), UTF8), 8192));
        l.tcp = s;
        return l;
    }

    public static Link fromBluetooth(BluetoothSocket s) throws IOException {
        Link l = new Link(new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8), 8192),
                new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), UTF8), 8192));
        l.bt = s;
        return l;
    }

    /** 发送一条消息（同步，保证多线程写不交错）。 */
    public synchronized void send(JSONObject o) throws IOException {
        if (closed) throw new IOException("link closed");
        if (o == null) return;
        String s = o.toString();
        if (s.length() > MAX_LINE) throw new IOException("message too large");
        out.write(s);
        out.write('\n');
        out.flush();
    }

    /** 阻塞读取一条消息；返回 null 表示对端关闭。 */
    public JSONObject recv() throws IOException {
        String line = in.readLine();
        if (line == null) return null;
        if (line.length() > MAX_LINE) throw new IOException("line too large");
        line = line.trim();
        if (line.isEmpty()) return recv();
        try { return new JSONObject(line); }
        catch (JSONException e) { throw new IOException("bad json: " + e.getMessage()); }
    }

    public boolean isClosed() { return closed; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try { if (tcp != null) tcp.close(); } catch (Exception ignored) { }
        try { if (bt != null) bt.close(); } catch (Exception ignored) { }
        try { in.close(); } catch (Exception ignored) { }
        try { out.close(); } catch (Exception ignored) { }
    }
}
