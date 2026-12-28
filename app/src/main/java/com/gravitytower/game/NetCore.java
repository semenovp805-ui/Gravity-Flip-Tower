package com.gravitytower.game;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Сеть мультиплеера без интернета: TCP — игра, UDP — поиск комнат.
 * Протокол общий с desktop/net.js. Android-классы не используются.
 */
public class NetCore {
    public interface Listener { void event(String json); }

    private static final int TCP_PORT = 47778, UDP_PORT = 47777, MAX_LINE = 4096, MAX_CONNS = 8;

    private final Listener out;
    private volatile Session session;
    private volatile DatagramSocket finder;

    public NetCore(Listener out) { this.out = out; }

    /** Всё, что открыто сейчас. После close() старые потоки молчат. */
    private static class Session {
        final Map<Integer, Conn> conns = new ConcurrentHashMap<>();
        volatile ServerSocket server;
        volatile DatagramSocket udp;
        volatile boolean closed;
        volatile String info = "1|0|?";
        int nextId = 1;
    }

    private class Conn {
        final Session s;
        final int id;
        final Socket sock = new Socket();
        Socket accepted;
        final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(400);
        volatile boolean dead;

        Conn(Session s, int id) { this.s = s; this.id = id; }

        Socket socket() { return accepted != null ? accepted : sock; }

        void run() {
            try {
                final Socket k = socket();
                k.setTcpNoDelay(true);
                k.setSoTimeout(8000);                    // тишина 8 с — связь потеряна
                final OutputStream o = k.getOutputStream();
                spawn(() -> {
                    try {
                        while (!dead) {
                            String line = queue.poll(2, TimeUnit.SECONDS);
                            o.write(((line == null ? "" : line) + "\n").getBytes(StandardCharsets.UTF_8));   // пустая строка — «я жив»
                            o.flush();
                        }
                    } catch (IOException | InterruptedException e) { /* закрыто */ }
                    drop();
                });
                InputStream in = k.getInputStream();
                byte[] buf = new byte[2048], line = new byte[MAX_LINE];
                int len = 0, n;
                while (!dead && (n = in.read(buf)) > 0) {
                    for (int i = 0; i < n; i++) {
                        if (buf[i] == '\n') {
                            if (len > 0) fire(s, "{\"e\":\"msg\",\"id\":" + id + ",\"d\":" + quote(new String(line, 0, len, StandardCharsets.UTF_8)) + "}");
                            len = 0;
                        } else {
                            if (len >= MAX_LINE) throw new IOException("line too long");
                            line[len++] = buf[i];
                        }
                    }
                }
            } catch (IOException e) { /* разрыв */ }
            drop();
        }

        void send(String text) {
            if (!queue.offer(text.replace('\n', ' '))) drop();   // собеседник не читает
        }

        void close() {
            dead = true;
            try { socket().close(); } catch (IOException e) { /* уже */ }
        }

        void drop() {
            close();
            if (s.conns.remove(id, this)) fire(s, "{\"e\":\"close\",\"id\":" + id + "}");
        }
    }

    private static void spawn(Runnable r) {
        Thread t = new Thread(r, "gft-net");
        t.setDaemon(true);
        t.start();
    }

    private void fire(Session s, String json) {
        if (s == session && !s.closed) out.event(json);
    }

    private synchronized Session newSession() {
        close();
        Session s = new Session();
        session = s;
        return s;
    }

    public synchronized void close() {
        stopFind();
        Session s = session;
        session = null;
        if (s == null) return;
        s.closed = true;
        try { if (s.server != null) s.server.close(); } catch (IOException e) { /* уже */ }
        if (s.udp != null) s.udp.close();
        final List<Conn> old = new ArrayList<>(s.conns.values());
        s.conns.clear();
        spawn(() -> {
            try { Thread.sleep(200); } catch (InterruptedException e) { /* ничего */ }
            for (Conn c : old) c.close();
        });
    }

    public synchronized void host() {
        final Session s = newSession();
        final ServerSocket server;
        try {
            ServerSocket srv;
            try {
                srv = new ServerSocket();
                srv.setReuseAddress(true);
                srv.bind(new InetSocketAddress(TCP_PORT));
            } catch (IOException busy) {
                srv = new ServerSocket(0);
            }
            server = srv;
        } catch (IOException e) {
            fire(s, "{\"e\":\"err\",\"m\":\"listen\"}");
            return;
        }
        s.server = server;
        StringBuilder ips = new StringBuilder();
        for (String ip : addresses()) ips.append(ips.length() > 0 ? "," : "").append(quote(ip));
        fire(s, "{\"e\":\"hosted\",\"ips\":[" + ips + "],\"port\":" + server.getLocalPort() + "}");
        spawn(() -> {
            while (!s.closed) {
                try {
                    Socket sock = server.accept();
                    if (s.conns.size() >= MAX_CONNS) { sock.close(); continue; }
                    Conn c = new Conn(s, s.nextId++);
                    c.accepted = sock;
                    s.conns.put(c.id, c);
                    fire(s, "{\"e\":\"open\",\"id\":" + c.id + "}");
                    spawn(c::run);
                } catch (IOException e) { break; }
            }
        });
        try {
            final DatagramSocket udp = new DatagramSocket(null);
            udp.setReuseAddress(true);
            udp.bind(new InetSocketAddress(UDP_PORT));
            s.udp = udp;
            spawn(() -> {
                byte[] buf = new byte[64];
                while (!s.closed) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        udp.receive(p);
                        if (!"GFT?1".equals(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8))) continue;
                        byte[] r = ("GFT1|" + server.getLocalPort() + "|" + s.info).getBytes(StandardCharsets.UTF_8);
                        udp.send(new DatagramPacket(r, r.length, p.getSocketAddress()));
                    } catch (IOException e) { if (udp.isClosed()) break; }
                }
            });
        } catch (SocketException e) { /* без поиска всё равно можно войти по IP */ }
    }

    public void info(String name, int count, boolean busy) {
        Session s = session;
        if (s != null) s.info = count + "|" + (busy ? 1 : 0) + "|" + name.replace("|", "");
    }

    public synchronized void find() {
        stopFind();
        final DatagramSocket udp;
        try {
            udp = new DatagramSocket();
            udp.setBroadcast(true);
            udp.setSoTimeout(1000);
        } catch (SocketException e) { return; }
        finder = udp;
        spawn(() -> {
            byte[] ask = "GFT?1".getBytes(StandardCharsets.UTF_8), buf = new byte[256];
            long next = 0;
            while (finder == udp) {
                try {
                    if (System.currentTimeMillis() >= next) {
                        next = System.currentTimeMillis() + 1000;
                        for (InetAddress a : broadcasts()) {
                            try { udp.send(new DatagramPacket(ask, ask.length, a, UDP_PORT)); } catch (IOException e) { /* этот интерфейс не умеет */ }
                        }
                    }
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    udp.receive(p);
                    String[] f = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).split("\\|", 5);
                    if (finder != udp || f.length < 5 || !"GFT1".equals(f[0])) continue;
                    out.event("{\"e\":\"found\",\"ip\":" + quote(p.getAddress().getHostAddress()) + ",\"port\":" + Integer.parseInt(f[1])
                            + ",\"n\":" + Integer.parseInt(f[2]) + ",\"busy\":" + "1".equals(f[3]) + ",\"name\":" + quote(f[4]) + "}");
                } catch (SocketTimeoutException e) {
                    /* просто спрашиваем ещё раз */
                } catch (IOException | NumberFormatException e) {
                    if (udp.isClosed()) break;
                }
            }
        });
    }

    public synchronized void stopFind() {
        DatagramSocket f = finder;
        finder = null;
        if (f != null) f.close();
    }

    public synchronized void join(final String ip, final int port) {
        final Session s = newSession();
        if (ip == null || !ip.matches("(\\d{1,3}\\.){3}\\d{1,3}")) { fire(s, "{\"e\":\"err\",\"m\":\"ip\"}"); return; }
        final Conn c = new Conn(s, 0);
        s.conns.put(0, c);
        spawn(() -> {
            try {
                c.sock.connect(new InetSocketAddress(ip, port > 0 && port < 65536 ? port : TCP_PORT), 6000);
            } catch (IOException e) {
                c.drop();
                return;
            }
            fire(s, "{\"e\":\"open\",\"id\":0}");
            c.run();
        });
    }

    public void send(int id, String text) {
        Session s = session;
        if (s == null || text == null) return;
        Conn c = s.conns.get(id);
        if (c != null) c.send(text);
    }

    private static List<NetworkInterface> interfaces() {
        try { return Collections.list(NetworkInterface.getNetworkInterfaces()); }
        catch (SocketException | NullPointerException e) { return new ArrayList<>(); }
    }

    private static List<String> addresses() {
        List<String> ips = new ArrayList<>();
        for (NetworkInterface n : interfaces())
            for (InterfaceAddress a : n.getInterfaceAddresses())
                if (a.getAddress() instanceof Inet4Address && !a.getAddress().isLoopbackAddress()) {
                    String ip = a.getAddress().getHostAddress();
                    if (ip.startsWith("192.168.")) ips.add(0, ip); else ips.add(ip);
                }
        return ips;
    }

    private static List<InetAddress> broadcasts() {
        List<InetAddress> list = new ArrayList<>();
        try { list.add(InetAddress.getByName("255.255.255.255")); } catch (IOException e) { /* не бывает */ }
        for (NetworkInterface n : interfaces())
            for (InterfaceAddress a : n.getInterfaceAddresses())
                if (a.getBroadcast() != null) list.add(a.getBroadcast());
        return list;
    }

    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32 || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
