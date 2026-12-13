package net.bebes.protocol.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** A user-initiated, single-stream HTTPS measurement on the app's normal Android route. */
final class SpeedProbe {
    interface Endpoint { HttpURLConnection open(String path) throws IOException; }
    interface Listener { void report(String stage, int ping, double down, double up); }
    private static final int PILOT = 128 * 1024, BLOCK = 32 * 1024;
    private final Endpoint endpoint;
    private final BooleanSupplier sameNetwork;
    private final byte[] buffer = new byte[BLOCK];
    private volatile boolean cancelled;
    private HttpURLConnection current;

    SpeedProbe(BooleanSupplier sameNetwork) {
        this(path -> (HttpURLConnection)new URL("https://speed.cloudflare.com" + path).openConnection(), sameNetwork);
    }
    SpeedProbe(Endpoint endpoint, BooleanSupplier sameNetwork) {
        this.endpoint = endpoint;
        this.sameNetwork = sameNetwork;
    }
    void cancel() {
        final HttpURLConnection active;
        synchronized (this) { cancelled = true; active = current; }
        // disconnect may block on platform I/O locks, never call it on the activity thread.
        if (active != null) new Thread(active::disconnect, "speed-close").start();
    }
    private void check() throws IOException {
        if (cancelled || !sameNetwork.getAsBoolean()) throw new IOException("network changed");
    }

    void run(Listener listener) throws IOException {
        transfer(false, 0); // Warm DNS, TLS and HTTP before sampling round trips.
        long[] latency = new long[3];
        for (int i = 0; i < latency.length; i++) latency[i] = transfer(false, 0);
        Arrays.sort(latency);
        int ping = (int)Math.max(1, Math.round(latency[1] / 1e6));
        listener.report("down", ping, -1, -1);
        double down = throughput(false, 8 * 1024 * 1024);
        listener.report("up", ping, down, -1);
        new SecureRandom().nextBytes(buffer);
        double up = throughput(true, 4 * 1024 * 1024);
        check();
        listener.report("done", ping, down, up);
    }

    private double throughput(boolean upload, int limit) throws IOException {
        long pilotNanos = transfer(upload, PILOT);
        int size = (int)Math.max(PILOT, Math.min(limit, PILOT * 1.5e9 / pilotNanos));
        return size * 8000.0 / transfer(upload, size); // payload bits / wall time, in decimal Mbit/s
    }

    private long transfer(boolean upload, int size) throws IOException {
        check();
        String path = upload ? "/__up?" : "/__down?bytes=" + size + "&";
        HttpURLConnection conn = endpoint.open(path + "nonce=" + System.nanoTime());
        synchronized (this) { if (cancelled) throw new IOException("cancelled"); current = conn; }
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(10000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Cache-Control", "no-store");
            conn.setRequestProperty("Accept-Encoding", "identity");
            long start = System.nanoTime();
            if (upload) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/octet-stream");
                conn.setFixedLengthStreamingMode(size);
                try (OutputStream out = conn.getOutputStream()) {
                    for (int left = size; left > 0; left -= BLOCK) {
                        if (cancelled) throw new IOException("cancelled");
                        out.write(buffer, 0, Math.min(left, BLOCK));
                    }
                }
            }
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("invalid response");
            int count = 0;
            try (InputStream in = conn.getInputStream()) {
                byte[] response = upload ? new byte[1024] : buffer;
                int length;
                while ((length = in.read(response)) != -1) {
                    count += length;
                    if (cancelled || count > (upload ? 8192 : size)) throw new IOException("invalid response");
                }
            }
            if (!upload && count != size) throw new IOException("incomplete measurement");
            long duration = Math.max(1, System.nanoTime() - start);
            check();
            return duration;
        } finally {
            synchronized (this) { current = null; }
            conn.disconnect();
        }
    }
}
