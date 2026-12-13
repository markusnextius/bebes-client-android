package net.bebes.protocol.client;

import java.io.*;
import java.net.*;
import java.util.*;

public final class SpeedProbeTest {
    private static final class Reply extends HttpURLConnection {
        final int size;
        int output;
        Reply(String path, boolean truncate) throws IOException {
            super(new URL("https://test.invalid" + path));
            String query = url.getQuery();
            size = path.startsWith("/__up") ? 2 : Math.max(0,Integer.parseInt(query.split("[=&]")[1]) - (truncate ? 1 : 0));
        }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        @Override public int getResponseCode() { return 200; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[size]); }
        @Override public OutputStream getOutputStream() {
            return new OutputStream() {
                public void write(int value) { output++; }
                public void write(byte[] data,int start,int count) { output+=count; }
            };
        }
    }

    public static void main(String[] args) throws Exception {
        List<Reply> calls = new ArrayList<>();
        SpeedProbe probe = new SpeedProbe(path -> {
            Reply reply = new Reply(path,false);
            calls.add(reply);
            return reply;
        }, () -> true);
        List<String> stages = new ArrayList<>();
        probe.run((stage,ping,down,up) -> {
            stages.add(stage);
            if (ping<=0 || (stage.equals("done") && (down<=0 || up<=0))) throw new AssertionError();
        });
        int bytes = 0;
        for (Reply call:calls) bytes += call.size + call.output;
        if (!stages.equals(Arrays.asList("down","up","done")) || calls.size()!=8 ||
                bytes>13*1024*1024 || calls.get(7).output<=0) throw new AssertionError();
        SpeedProbe truncated = new SpeedProbe(path -> new Reply(path,true), () -> true);
        try { truncated.run((s,p,d,u)->{}); throw new AssertionError("Accepted short download"); }
        catch (IOException expected) {}
        probe.cancel();
        try { probe.run((s,p,d,u)->{}); throw new AssertionError("Restarted cancelled probe"); }
        catch (IOException expected) {}
        System.out.println("Speed test stages, transfer budget, incomplete responses and cancellation verified");
    }
}
