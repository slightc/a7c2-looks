package app.a7c2.looks;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class CameraDiscovery {
    private static final String TARGET = "urn:schemas-sony-com:service:DigitalImaging:1";
    private static final String GROUP = "239.255.255.250";
    private static final int PORT = 1900;
    private static final byte[] QUERY = ("M-SEARCH * HTTP/1.1\r\nHOST: " + GROUP + ":" + PORT
            + "\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: " + TARGET + "\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII);

    private CameraDiscovery() {}

    static List<String> find(Context context) throws IOException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Set<String> candidates = new LinkedHashSet<>();
        IOException failure = null;
        boolean searched = false;
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            LinkProperties links = manager.getLinkProperties(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || links == null
                    || links.getLinkAddresses().stream().noneMatch(link -> link.getAddress() instanceof Inet4Address)) {
                continue;
            }
            try (DatagramSocket socket = new DatagramSocket(null)) {
                socket.bind(new InetSocketAddress(0));
                network.bindSocket(socket);
                receive(socket, links, candidates);
                searched = true;
            } catch (IOException error) {
                failure = error;
            }
        }
        if (!searched) {
            if (failure != null) throw failure;
            throw new IOException("请先连接相机热点或与相机接入同一 Wi-Fi");
        }
        return new ArrayList<>(candidates);
    }

    private static void receive(DatagramSocket socket, LinkProperties links, Set<String> candidates) throws IOException {
        InetAddress group = InetAddress.getByName(GROUP);
        DatagramPacket request = new DatagramPacket(QUERY, QUERY.length, group, PORT);
        socket.send(request);
        byte[] buffer = new byte[4096];
        DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1800);
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return;
            socket.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            reply.setLength(buffer.length);
            try { socket.receive(reply); }
            catch (SocketTimeoutException done) { return; }
            InetAddress sender = reply.getAddress();
            if (!(sender instanceof Inet4Address) || sender.isLoopbackAddress() || sender.isAnyLocalAddress()
                    || sender.isMulticastAddress() || links.getRoutes().stream().noneMatch(route ->
                    route.getDestination().getPrefixLength() > 0 && route.matches(sender))) continue;
            String message = new String(reply.getData(), reply.getOffset(), reply.getLength(), StandardCharsets.US_ASCII);
            if (sonyResponse(message)) candidates.add(sender.getHostAddress());
        }
    }

    static boolean sonyResponse(String message) {
        String[] lines = message.split("\\r?\\n");
        if (lines.length == 0 || !lines[0].matches("(?i)HTTP/1\\.[01] +200(?: +.*)?")) return false;
        for (int i = 1; i < lines.length && !lines[i].isEmpty(); i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0 && lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT).equals("st")) {
                return TARGET.equalsIgnoreCase(lines[i].substring(colon + 1).trim());
            }
        }
        return false;
    }
}
