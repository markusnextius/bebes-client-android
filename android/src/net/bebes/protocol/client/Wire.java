package net.bebes.protocol.client;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

final class Wire {
    static final int HELLO = 1, READY = 2, IP = 3, CLOSE = 4, CHECK = 5, ACK = 6;
    static final int MIN_MTU = 576;
    static final int MAX_MTU = 65535;

    static final class Frame {
        final int kind;
        final byte[] body;
        Frame(int kind, byte[] body) { this.kind = kind; this.body = body; }
    }

    static Frame read(DataInputStream in, int mtu) throws IOException {
        int kind = in.readUnsignedByte();
        int length = in.readUnsignedShort();
        boolean valid;
        switch (kind) {
            case HELLO: valid = length == 33; break;
            case READY: valid = length == 7; break;
            case IP: valid = length >= 20 && length <= mtu; break;
            case CLOSE: valid = length == 0; break;
            case CHECK: case ACK: valid = length == 16; break;
            default: valid = false;
        }
        if (!valid) throw new IOException("frame");
        byte[] body = new byte[length];
        in.readFully(body);
        return new Frame(kind, body);
    }

    static void write(DataOutputStream out, int kind, byte[] body, int size) throws IOException {
        synchronized (out) {
            out.writeByte(kind);
            out.writeShort(size);
            out.write(body, 0, size);
            out.flush();
        }
    }

    static boolean ipv4(byte[] packet, int size, int mtu) {
        if (size < 20 || size > mtu || size > packet.length || ((packet[0] & 255) >>> 4) != 4) return false;
        int header = (packet[0] & 15) * 4;
        int length = ((packet[2] & 255) << 8) | (packet[3] & 255);
        return header >= 20 && header <= size && length == size;
    }

    static boolean matchesAddress(byte[] packet, int offset, byte[] address) {
        for (int i = 0; i < 4; i++) {
            if (packet[offset + i] != address[i]) return false;
        }
        return true;
    }
}
