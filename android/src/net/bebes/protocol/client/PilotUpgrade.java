package net.bebes.protocol.client;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Switch the exact HTTPS resource to Bebes/1 before sending any profile bytes. */
final class PilotUpgrade {
    static final class Rejected extends IOException {
        final int status;
        Rejected() { this(0); }
        Rejected(int status) {
            super(status == 0 ? "Некорректный ответ HTTPS-входа Bebes" : "HTTPS-вход Bebes ответил HTTP " + status);
            this.status=status;
        }
        boolean entryUnavailable() {
            // The initial GET has no user credentials. Authentication at the actual gateway still follows.
            return status==401 || status==404 || status==410 || status==502 || status==503 || status==504;
        }
    }

    static boolean open(DataInputStream input, DataOutputStream output, Profile profile) throws IOException {
        String path = profile.peer == null ? Profile.PILOT_PATH : Profile.PQ_PATH;
        String request = "GET " + path + " HTTP/1.1\r\nHost: " + profile.authority()
                + (profile.peer == null ? "" : "\r\nBebes-Padding: block128-v1")
                + "\r\nUpgrade: bebes-1\r\nConnection: Upgrade\r\n\r\n";
        output.write(request.getBytes(StandardCharsets.US_ASCII));
        output.flush();
        byte[] headers = new byte[8192];
        int length = 0;
        final long deadline = System.nanoTime() + 12_000_000_000L;
        do {
            if (length == headers.length || System.nanoTime() >= deadline) throw new Rejected();
            headers[length++] = input.readByte();
        } while (length < 4 || headers[length - 4] != '\r' || headers[length - 3] != '\n'
                || headers[length - 2] != '\r' || headers[length - 1] != '\n');
        String[] lines = new String(headers, 0, length, StandardCharsets.US_ASCII).split("\r\n");
        if (!lines[0].matches("HTTP/1\\.1 [0-9]{3}(?: .*|$)")) throw new Rejected();
        int status=Integer.parseInt(lines[0].substring(9,12));
        if (status != 101) throw new Rejected(status);
        boolean upgrade = false, connection = false, padded = false;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) throw new Rejected();
            String key = lines[i].substring(0, colon);
            String value = lines[i].substring(colon + 1).trim();
            if (key.equalsIgnoreCase("Upgrade")) {
                if (upgrade || !value.equalsIgnoreCase("bebes-1")) throw new Rejected();
                upgrade = true;
            }
            if (key.equalsIgnoreCase("Bebes-Padding")) {
                if (padded || profile.peer == null || !value.equals("block128-v1")) throw new Rejected();
                padded = true;
            }
            if (key.equalsIgnoreCase("Connection")) {
                for (String token : value.split(",")) connection |= token.trim().equalsIgnoreCase("upgrade");
            }
        }
        if (!upgrade || !connection) throw new Rejected();
        return padded;
    }
}
