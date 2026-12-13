package net.bebes.protocol.client;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** One IPv4/UDP A query for example.com, sent through the pilot to the VPN's normal resolver. */
final class GatewayDnsProbe {
    static final String RESOLVER = "1.1.1.1";
    private static final byte[] SERVER = {1,1,1,1};
    private static final byte[] QUESTION = {7,'e','x','a','m','p','l','e',3,'c','o','m',0,0,1,0,1};
    final byte[] packet;
    private final byte[] client;
    private final int port, id;

    GatewayDnsProbe(byte[] address, int port, int id) {
        this.client = address.clone();
        this.port = port;
        this.id = id;
        packet = new byte[20 + 8 + 12 + QUESTION.length];
        ByteBuffer b = ByteBuffer.wrap(packet);
        b.put((byte)0x45).put((byte)0).putShort((short)packet.length);
        b.putInt(0).put((byte)64).put((byte)17).putShort((short)0).put(client).put(SERVER);
        int sum = 0;
        for (int i=0; i<20; i+=2) sum += u16(packet,i);
        while ((sum >>> 16) != 0) sum = (sum & 0xffff) + (sum >>> 16);
        b.putShort(10,(short)~sum);
        b.putShort((short)port).putShort((short)53).putShort((short)(packet.length-20)).putShort((short)0);
        b.putShort((short)id).putShort((short)0x0100).putShort((short)1).putShort((short)0).putInt(0).put(QUESTION);
    }

    private static int u16(byte[] bytes, int index) {
        return ((bytes[index]&255) << 8) | (bytes[index+1]&255);
    }

    boolean answeredBy(byte[] reply) {
        if (!Wire.ipv4(reply,reply.length,Wire.MAX_MTU) || reply[9]!=17 ||
            !Wire.matchesAddress(reply,12,SERVER) || !Wire.matchesAddress(reply,16,client)) return false;
        int udp = (reply[0]&15)*4;
        int dns = udp+8, question = dns+12;
        if (reply.length <= question+QUESTION.length || (u16(reply,6)&0x3fff)!=0 ||
            u16(reply,udp)!=53 || u16(reply,udp+2)!=port || u16(reply,udp+4)!=reply.length-udp) return false;
        if (u16(reply,dns)!=id || (u16(reply,dns+2)&0xfa0f)!=0x8000 || u16(reply,dns+4)!=1 ||
            !Arrays.equals(QUESTION,Arrays.copyOfRange(reply,question,question+QUESTION.length))) return false;
        int cursor=question+QUESTION.length;
        for (int i=0; i<u16(reply,dns+6); i++) {
            while (cursor<reply.length) {
                int label=reply[cursor++]&255;
                if (label==0) break;
                if ((label&0xc0)==0xc0) {
                    if (cursor>=reply.length || (((label&63)<<8)|(reply[cursor++]&255))>=reply.length-dns) return false;
                    break;
                }
                if (label>63) return false;
                cursor+=label;
            }
            if (cursor+10>reply.length) return false;
            int bytes=u16(reply,cursor+8);
            if (cursor+10+bytes>reply.length) return false;
            if (u16(reply,cursor)==1 && u16(reply,cursor+2)==1 && bytes==4) return true;
            cursor+=10+bytes;
        }
        return false;
    }
}
