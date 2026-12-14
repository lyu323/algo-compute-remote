package com.lyu323.algocompute.shared;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** 局域网 UDP 广播发现：客户端探测，运行端应答自己的 TCP 端口。 */
public final class Discovery {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    public static final class Node {
        public String host;
        public int port;
        public String device;
    }

    private Discovery() {}

    /** 运行端：后台常驻应答，stop=true 时退出。 */
    public static void serve(final int tcpPort, final String device,
                             final java.util.concurrent.atomic.AtomicBoolean stop) {
        new Thread(() -> {
            DatagramSocket s = null;
            try {
                s = new DatagramSocket(Protocol.DISCOVERY_PORT);
                s.setBroadcast(true);
                s.setSoTimeout(800);
                byte[] buf = new byte[1024];
                while (!stop.get()) {
                    DatagramPacket req = new DatagramPacket(buf, buf.length);
                    try { s.receive(req); } catch (java.net.SocketTimeoutException e) { continue; }
                    catch (Exception e) { if (stop.get()) break; else continue; }
                    String text = new String(req.getData(), req.getOffset(), req.getLength(), UTF8).trim();
                    if (!Protocol.DISCOVERY_REQUEST.equals(text)) continue;
                    JSONObject o = new JSONObject();
                    try { o.put("port", tcpPort); o.put("device", device); }
                    catch (Exception ignored) { }
                    byte[] reply = (Protocol.DISCOVERY_REPLY_PREFIX + o).getBytes(UTF8);
                    try {
                        s.send(new DatagramPacket(reply, reply.length, req.getAddress(), req.getPort()));
                    } catch (Exception ignored) { }
                }
            } catch (Exception ignored) { }
            finally { if (s != null) s.close(); }
        }, "algo-discovery").start();
    }

    /** 客户端：广播探测并收集运行端，约 timeoutMs 毫秒返回。 */
    public static List<Node> probe(int timeoutMs) {
        final List<Node> out = new ArrayList<>();
        DatagramSocket s = null;
        try {
            s = new DatagramSocket(0);
            s.setBroadcast(true);
            s.setSoTimeout(Math.max(200, timeoutMs));
            byte[] req = Protocol.DISCOVERY_REQUEST.getBytes(UTF8);
            for (String target : new String[]{"255.255.255.255", "192.168.255.255"}) {
                try {
                    s.send(new DatagramPacket(req, req.length,
                            InetAddress.getByName(target), Protocol.DISCOVERY_PORT));
                } catch (Exception ignored) { }
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { s.receive(p); } catch (Exception e) { break; }
                String text = new String(p.getData(), p.getOffset(), p.getLength(), UTF8).trim();
                if (!text.startsWith(Protocol.DISCOVERY_REPLY_PREFIX)) continue;
                try {
                    JSONObject o = new JSONObject(text.substring(Protocol.DISCOVERY_REPLY_PREFIX.length()));
                    Node n = new Node();
                    n.host = p.getAddress().getHostAddress();
                    n.port = o.optInt("port", Protocol.DEFAULT_PORT);
                    n.device = o.optString("device", "运行端");
                    boolean dup = false;
                    for (Node q : out) if (q.host.equals(n.host) && q.port == n.port) dup = true;
                    if (!dup) out.add(n);
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        finally { if (s != null) s.close(); }
        return out;
    }
}
