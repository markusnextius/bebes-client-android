package net.bebes.protocol.client;

import java.io.*;
import java.util.Arrays;

public final class WireTest {
    static void require(boolean value) { if (!value) throw new AssertionError(); }
    interface Op { void run() throws Exception; }
    static void reject(Op operation) {
        try { operation.run(); }
        catch (IOException | IllegalArgumentException expected) { return; }
        catch (Exception unexpected) { throw new AssertionError(unexpected); }
        throw new AssertionError("unexpected acceptance");
    }
    static Wire.Frame decode(byte[] bytes) throws IOException {
        return Wire.read(new DataInputStream(new ByteArrayInputStream(bytes)), 1400);
    }
    public static void main(String[] args) throws Exception {
        String token = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        Profile profile = Profile.parse("bebes://vpn.example:443#" + token);
        require(profile.token.length == 32 && profile.port == 443 && profile.host.equals("vpn.example"));
        reject(() -> Profile.parse("bebes://vpn.example#" + token));
        reject(() -> Profile.parse("bebes://user@vpn.example:443#" + token));
        reject(() -> Profile.parse("bebes://vpn.example:443/?x=1#" + token));
        reject(() -> Profile.parse("bebes://[::1]:443#" + token));
        reject(() -> Profile.parse("bebes://127.1:443#" + token));
        reject(() -> Profile.parse("bebes://host:0443#" + token));
        reject(() -> Profile.parse("bebes://host.:443#" + token));
        reject(() -> Profile.parse("bebes://vpn.example:443#" + token.substring(1) + "B"));
        Wire.Frame ready = decode(new byte[]{2, 0, 7, 10, 77, 0, 2, 30, 5, 120});
        require(ready.kind == Wire.READY && ready.body[3] == 2);
        reject(() -> decode(new byte[]{3, 5, 121}));
        reject(() -> decode(new byte[]{9, 0, 0}));
        reject(() -> decode(new byte[]{5, 0, 16, 1}));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] packet = new byte[20]; packet[0] = 0x45; packet[3] = 20;
        require(Wire.ipv4(packet, 20, 1400));
        Wire.write(new DataOutputStream(buffer), Wire.IP, packet, packet.length);
        require(Arrays.equals(decode(buffer.toByteArray()).body, packet));
        packet[0] = 0x46;
        require(!Wire.ipv4(packet, 20, 1400));
        System.out.println("Android profile and wire vectors passed.");
    }
}
