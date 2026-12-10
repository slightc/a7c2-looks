package app.a7c2.looks;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.UserInfo;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class CameraClient implements AutoCloseable {
    private static final String API = "/usr/bin/a7c2-api ";
    private final Session session;

    CameraClient(Context context, String ip, boolean trustFirstConnection) throws Exception {
        JSch jsch = new JSch();
        File knownHosts = new File(context.getFilesDir(), "camera-known-hosts");
        knownHosts.createNewFile();
        jsch.setKnownHosts(knownHosts.getPath());
        session = jsch.getSession("root", ip, 2222);
        session.setPassword("A7C2Tools");
        session.setConfig("PreferredAuthentications", "password");
        session.setConfig("StrictHostKeyChecking", trustFirstConnection ? "ask" : "yes");
        if (trustFirstConnection) {
            session.setUserInfo(new UserInfo() {
                @Override public boolean promptYesNo(String message) {
                    return message.startsWith("The authenticity of host");
                }
                @Override public String getPassword() { return null; }
                @Override public String getPassphrase() { return null; }
                @Override public boolean promptPassword(String message) { return false; }
                @Override public boolean promptPassphrase(String message) { return false; }
                @Override public void showMessage(String message) {}
            });
        }
        session.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519");
        session.setConfig("xdh", "com.jcraft.jsch.bc.XDH");
        session.setConfig("kex", "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,diffie-hellman-group14-sha256");
        Network wifi = wifiFor(context, ip);
        if (wifi != null) {
            session.setSocketFactory(new SocketFactory() {
                @Override public Socket createSocket(String host, int port) throws java.io.IOException {
                    Socket socket = wifi.getSocketFactory().createSocket();
                    try {
                        socket.connect(new InetSocketAddress(host, port), 8000);
                        return socket;
                    } catch (java.io.IOException error) {
                        socket.close();
                        throw error;
                    }
                }

                @Override public InputStream getInputStream(Socket socket) throws java.io.IOException {
                    return socket.getInputStream();
                }

                @Override public java.io.OutputStream getOutputStream(Socket socket) throws java.io.IOException {
                    return socket.getOutputStream();
                }
            });
        }
        try {
            session.connect(10000);
        } catch (Exception error) {
            session.disconnect();
            throw error;
        }
    }

    private static Network wifiFor(Context context, String ip) throws Exception {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        InetAddress target = InetAddress.getByName(ip);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            LinkProperties links = manager.getLinkProperties(network);
            if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && links != null && links.getRoutes().stream().anyMatch(route ->
                    route.getDestination().getPrefixLength() > 0 && route.matches(target))) {
                return network;
            }
        }
        return null;
    }

    JSONObject info() throws Exception {
        JSONObject response = request("info", null);
        if (response.optInt("api_protocol") != 2) {
            throw new IllegalStateException("相机没有兼容的 3.11 外观接口。");
        }
        return response;
    }

    void checkSlot(JSONObject info, int slot, boolean nativeLook, boolean icon) {
        JSONArray slots = info.optJSONArray("slots");
        boolean enabled = false;
        for (int i = 0; slots != null && i < slots.length(); i++) {
            enabled |= slots.optInt(i) == slot;
        }
        if (!enabled) {
            throw new IllegalStateException("机身未启用自订 " + slot + "。");
        }
        String state = info.optString("state");
        if (!Arrays.asList("idle", "active", "rolled_back", "pending_reload").contains(state)) {
            throw new IllegalStateException("相机任务状态为 " + state + "，请先核对上次操作。");
        }
        if ((icon && info.optInt("menu_icons_protocol") != 2) ||
                (nativeLook && (!info.optBoolean("native_photo") || info.optInt("native_look_protocol") != 2))) {
            throw new IllegalStateException("相机接口不支持此滤镜或机内图标。");
        }
    }

    JSONObject write(int slot, String name, byte[] packet) throws Exception {
        return request("look " + slot + " '" + name.replace("'", "'\"'\"'") + "'", packet);
    }

    JSONObject task() throws Exception {
        return request("task", null);
    }

    private JSONObject request(String operation, byte[] input) throws Exception {
        ChannelExec channel = (ChannelExec) session.openChannel("exec");
        long deadline = android.os.SystemClock.elapsedRealtime() + (input == null ? 15000 : 120000);
        try {
            channel.setCommand(API + operation);
            channel.setInputStream(new ByteArrayInputStream(input == null ? new byte[0] : input));
            InputStream stdout = channel.getInputStream();
            InputStream stderr = channel.getExtInputStream();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            channel.connect(8000);
            while (true) {
                while (stdout.available() > 0) {
                    int count = stdout.read(buffer);
                    if (count > 0) data.write(buffer, 0, count);
                    if (data.size() > 65536) throw new IllegalStateException("相机响应超出预期。");
                }
                while (stderr.available() > 0) stderr.read(buffer);
                if (channel.isClosed() && stdout.available() == 0) break;
                if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                    throw new java.io.IOException("等待相机响应超时。");
                }
                Thread.sleep(25);
            }
            String output = new String(data.toByteArray(), StandardCharsets.UTF_8).trim();
            if (output.isEmpty()) throw new java.io.IOException("相机没有返回任务结果。");
            JSONObject response = new JSONObject(output);
            if (channel.getExitStatus() != 0 && !response.has("error")) {
                throw new java.io.IOException("相机命令退出异常。");
            }
            return response;
        } finally {
            channel.disconnect();
        }
    }

    @Override public void close() {
        session.disconnect();
    }
}
