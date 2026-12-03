package org.foxholers.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Short-lived same-LAN receiver for OAuth authorization codes; never receives account tokens. */
final class TvPairingServer implements AutoCloseable {
    interface Listener {
        void onCode(String code);
        void onError(String message);
    }

    private static final long LIFETIME_MS = 5 * 60 * 1000L;
    private final ServerSocket server;
    private final ExecutorService acceptor = Executors.newSingleThreadExecutor();
    private final String secret;
    private final String callbackUrl;
    private final long expiresAt;
    private volatile boolean closed;

    private TvPairingServer(ServerSocket server, String secret, String callbackUrl, long expiresAt) {
        this.server = server;
        this.secret = secret;
        this.callbackUrl = callbackUrl;
        this.expiresAt = expiresAt;
    }

    static TvPairingServer start(Context context, Listener listener) throws Exception {
        String ip = activeLanIpv4(context);
        if (ip == null) throw new IllegalStateException("Connect the TV and phone to the same Wi-Fi network.");
        InetAddress local = InetAddress.getByName(ip);
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(false);
        server.bind(new InetSocketAddress(local, 0), 2);
        server.setSoTimeout(1000);

        long expiresAt = System.currentTimeMillis() + LIFETIME_MS;
        String callback = "http://" + ip + ":" + server.getLocalPort() + "/complete";
        String secret = randomToken();
        TvPairingServer pairing = new TvPairingServer(server, secret, callback, expiresAt);
        pairing.acceptor.execute(() -> pairing.acceptCodes(listener));
        return pairing;
    }

    String qrPayload(String authUrl) throws Exception {
        JSONObject data = new JSONObject();
        data.put("version", 1);
        data.put("authUrl", authUrl);
        data.put("callbackUrl", callbackUrl);
        data.put("pairSecret", secret);
        data.put("expiresAt", expiresAt);
        return data.toString();
    }

    private void acceptCodes(Listener listener) {
        try {
            while (!closed && System.currentTimeMillis() < expiresAt) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    String body = readRequest(socket);
                    JSONObject request = new JSONObject(body);
                    String code = request.optString("code", "");
                    String suppliedSecret = request.optString("pairSecret", "");
                    boolean secretMatches = java.security.MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.US_ASCII),
                        suppliedSecret.getBytes(StandardCharsets.US_ASCII));
                    if (!secretMatches || !code.matches("[A-Za-z0-9._~-]{8,4096}")) {
                        respond(socket, 403, "Rejected");
                        continue;
                    }
                    respond(socket, 200, "Code received. Return to Foxray on your TV.");
                    close();
                    listener.onCode(code);
                    return;
                } catch (java.net.SocketTimeoutException ignored) {
                    // Keep the pairing window alive until its fixed expiry.
                } catch (Exception malformedRequest) {
                    // Ignore malformed requests without exposing details to LAN clients.
                }
            }
            if (!closed) listener.onError("The TV sign-in code expired. Create a new QR code.");
        } catch (Exception error) {
            if (!closed) listener.onError("The TV could not receive the sign-in code.");
        } finally {
            close();
        }
    }

    private static String readRequest(Socket socket) throws Exception {
        InputStream input = socket.getInputStream();
        ByteArrayOutputStream headers = new ByteArrayOutputStream();
        int state = 0;
        while (headers.size() < 8192) {
            int b = input.read();
            if (b < 0) throw new IllegalStateException("Incomplete request");
            headers.write(b);
            if ((state == 0 && b == '\r') || (state == 2 && b == '\r')) state++;
            else if ((state == 1 && b == '\n') || (state == 3 && b == '\n')) state++;
            else state = b == '\r' ? 1 : 0;
            if (state == 4) break;
        }
        if (state != 4) throw new IllegalStateException("Invalid request headers");
        String headerText = headers.toString(StandardCharsets.US_ASCII.name());
        String firstLine = headerText.substring(0, headerText.indexOf("\r\n"));
        if (!"POST /complete HTTP/1.1".equals(firstLine) && !"POST /complete HTTP/1.0".equals(firstLine)) {
            throw new IllegalStateException("Unexpected request path");
        }
        int length = -1;
        for (String line : headerText.split("\r\n")) {
            if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                length = Integer.parseInt(line.substring(15).trim());
            }
        }
        if (length < 2 || length > 8192) throw new IllegalStateException("Invalid request size");
        byte[] body = new byte[length];
        int offset = 0;
        while (offset < body.length) {
            int count = input.read(body, offset, body.length - offset);
            if (count < 0) throw new IllegalStateException("Incomplete request body");
            offset += count;
        }
        try { return new String(body, StandardCharsets.UTF_8); }
        finally { Arrays.fill(body, (byte) 0); }
    }

    private static void respond(Socket socket, int status, String message) throws Exception {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        String reason = status == 200 ? "OK" : "Forbidden";
        OutputStream output = socket.getOutputStream();
        output.write(("HTTP/1.1 " + status + " " + reason + "\r\n"
            + "Content-Type: text/plain; charset=utf-8\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        output.write(body);
        output.flush();
        Arrays.fill(body, (byte) 0);
    }

    private static String activeLanIpv4(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return null;
        Network active = manager.getActiveNetwork();
        LinkProperties properties = active == null ? null : manager.getLinkProperties(active);
        if (properties == null) return null;
        for (LinkAddress link : properties.getLinkAddresses()) {
            InetAddress address = link.getAddress();
            if (address instanceof Inet4Address && address.isSiteLocalAddress() && !address.isLoopbackAddress()) {
                return address.getHostAddress();
            }
        }
        return null;
    }

    private static String randomToken() {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token = Base64.encodeToString(random,
            Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        Arrays.fill(random, (byte) 0);
        return token;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try { server.close(); } catch (Exception ignored) {}
        acceptor.shutdownNow();
    }
}
