package net.bebes.protocol.client;

import android.net.Network;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import hybrid.Hybrid;
import hybrid.LabSession;
import java.io.*;
import java.net.*;
import java.util.Arrays;

/** Bind and exempt the UDP socket before giving a duplicate descriptor to the QUIC stack. */
final class QuicSocket extends Socket {
    private final LabSession session;
    private boolean closed;

    private QuicSocket(LabSession session) { this.session = session; }

    static QuicSocket open(Network network, VpnService vpn, Profile profile) throws IOException {
        InetAddress address = GatewayTransport.resolve(network, profile.host);
        try (DatagramSocket udp = new DatagramSocket(null)) {
            network.bindSocket(udp);
            if (vpn != null && !vpn.protect(udp)) throw new IOException("UDP не привязан к физической сети");
            udp.bind(new InetSocketAddress(0));
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.fromDatagramSocket(udp)) {
                LabSession session = Hybrid.openQUIC(descriptor.getFd(), address.getHostAddress(),
                        profile.port, profile.host, profile.token, HybridSocket.roots());
                return new QuicSocket(session);
            }
        } catch (Exception error) {
            throw new IOException("Не удалось подтвердить QUIC/UDP и PQ на тестовом шлюзе", error);
        }
    }

    static void localCheck() throws Exception {
        try (DatagramSocket udp = new DatagramSocket(new InetSocketAddress("127.0.0.1",0));
             ParcelFileDescriptor fd = ParcelFileDescriptor.fromDatagramSocket(udp)) {
            Hybrid.checkLocalSocket(fd.getFd());
        }
    }

    static String externalCheck(Network network,String peer) throws Exception {
        InetAddress address = GatewayTransport.resolve(network,peer);
        try (DatagramSocket udp = new DatagramSocket(null)) {
            network.bindSocket(udp);
            udp.bind(new InetSocketAddress(0));
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.fromDatagramSocket(udp)) {
                return peer+" · "+Hybrid.probeUDP(fd.getFd(),address.getHostAddress(),peer,HybridSocket.roots());
            }
        }
    }

    private final InputStream input = new BufferedInputStream(new InputStream() {
        @Override public int read() throws IOException {
            byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
        }
        @Override public int read(byte[] target, int off, int len) throws IOException {
            if (off < 0 || len < 0 || off > target.length - len) throw new IndexOutOfBoundsException();
            if (len == 0) return 0;
            try {
                byte[] bytes = session.receive(Math.min(len, 65536));
                if (bytes == null || bytes.length == 0) return -1;
                System.arraycopy(bytes, 0, target, off, bytes.length);
                return bytes.length;
            } catch (Exception e) { throw new IOException("Чтение QUIC", e); }
        }
    });
    private final OutputStream output = new OutputStream() {
        @Override public void write(int value) throws IOException { write(new byte[]{(byte)value}); }
        @Override public void write(byte[] bytes, int off, int len) throws IOException {
            if (off < 0 || len < 0 || off > bytes.length - len) throw new IndexOutOfBoundsException();
            if (len == 0) return;
            try { session.send(off == 0 && len == bytes.length ? bytes : Arrays.copyOfRange(bytes, off, off + len)); }
            catch (Exception e) { throw new IOException("Запись QUIC", e); }
        }
    };
    @Override public InputStream getInputStream() { return input; }
    @Override public OutputStream getOutputStream() { return output; }
    @Override public void setSoTimeout(int milliseconds) { session.readTimeout(milliseconds); }
    @Override public synchronized void close() { if (!closed) { closed = true; session.close(); } }
}
