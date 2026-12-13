package net.bebes.protocol.client;

import hybrid.Hybrid;
import hybrid.Session;
import hybrid.Stream;
import java.io.*;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.*;

final class HybridSocket extends Socket {
    static final class Failure extends IOException {
        Failure(Throwable cause) { super("Защищённый сеанс X25519MLKEM768 со шлюзом не установлен",cause); }
    }

    private final Socket outer;
    private final Session session;
    private final String group;
    private final String path;
    private static volatile byte[] rootPEM;

    private HybridSocket(Socket outer, Session session, String path) {
        this.outer = outer;
        this.session = session;
        this.path = path;
        this.group = session.group();
    }

    static synchronized byte[] roots() throws GeneralSecurityException, IOException {
        if (rootPEM != null) return rootPEM;
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init((KeyStore)null);
        ByteArrayOutputStream pem = new ByteArrayOutputStream();
        for (TrustManager manager : factory.getTrustManagers()) {
            if (!(manager instanceof X509TrustManager)) continue;
            for (X509Certificate cert : ((X509TrustManager)manager).getAcceptedIssuers()) {
                String entry = "-----BEGIN CERTIFICATE-----\n"
                        + Base64.getEncoder().encodeToString(cert.getEncoded()) + "\n-----END CERTIFICATE-----\n";
                pem.write(entry.getBytes(StandardCharsets.US_ASCII));
            }
        }
        if (pem.size() == 0) throw new IOException("Нет корневых сертификатов Android");
        rootPEM = pem.toByteArray();
        return rootPEM;
    }

    static byte[] admission(byte[] token, byte[] challenge) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token,"HmacSHA256"));
        byte[] key = mac.doFinal("Bebes pilot PQ relay key v1".getBytes(StandardCharsets.US_ASCII));
        try {
            mac.init(new SecretKeySpec(key,"HmacSHA256"));
            return mac.doFinal(challenge);
        } finally { Arrays.fill(key,(byte)0); }
    }

    static HybridSocket connect(SSLSocket outer, Profile profile) throws IOException {
        DataInputStream input = new DataInputStream(outer.getInputStream());
        DataOutputStream output = new DataOutputStream(outer.getOutputStream());
        boolean padded = PilotUpgrade.open(input, output, profile);
        try {
            byte[] challenge = new byte[32];
            input.readFully(challenge);
            output.write(admission(profile.token,challenge));
            output.flush();
            return openPQ(outer,profile,input,output,padded, padded ? "Основной HTTPS-вход · блоки 128 Б" : "Основной HTTPS-вход · без выравнивания");
        } catch (Exception | LinkageError error) { throw new Failure(error); }
    }

    static HybridSocket direct(Socket raw, Profile profile) throws IOException {
        return openPQ(raw,profile,new DataInputStream(raw.getInputStream()),new DataOutputStream(raw.getOutputStream()),false,"Прямой резерв PQ");
    }

    private static HybridSocket openPQ(Socket outer,Profile profile,DataInputStream input,DataOutputStream output, boolean padded, String path) throws IOException {
        try {
            Stream stream = new Stream() {
                public byte[] receive(long maximum) throws Exception {
                    int size = (int)Math.min(maximum, 65536);
                    byte[] block = new byte[size];
                    int n = input.read(block);
                    return n <= 0 ? null : n == size ? block : Arrays.copyOf(block,n);
                }
                public void send(byte[] block) throws Exception { output.write(block); output.flush(); }
                public void shutdown() throws Exception { outer.close(); }
            };
            Session session = padded ? Hybrid.openPadded(stream, profile.peer, roots()) : Hybrid.open(stream, profile.peer, roots());
            return new HybridSocket(outer, session, path);
        } catch (Exception | LinkageError error) {
            throw new Failure(error);
        }
    }

    private android.content.Context pinContext;
    private String pinPeer;
    void verifyKey(android.content.Context context, String peer) throws IOException {
        pinContext=context.getApplicationContext(); pinPeer=peer;
        PeerKeys.verify(pinContext,pinPeer,session.peerKey(),false);
    }
    void verifyKnownKey(android.content.Context context,String peer) throws IOException {
        pinContext=context.getApplicationContext();pinPeer=peer;
        PeerKeys.requireKnown(pinContext,peer,session.peerKey());
    }
    void rememberVerifiedKey() throws IOException { PeerKeys.verify(pinContext,pinPeer,session.peerKey(),true); }

    String negotiated() { return path + " · TLS 1.3 · " + group; }

    private final InputStream input = new BufferedInputStream(new InputStream() {
        @Override public int read() throws IOException {
            byte[] one = new byte[1]; return read(one,0,1) < 0 ? -1 : one[0] & 255;
        }
        @Override public int read(byte[] target, int offset, int length) throws IOException {
            if (offset < 0 || length < 0 || offset > target.length - length) throw new IndexOutOfBoundsException();
            if (length == 0) return 0;
            try {
                byte[] data = session.receive(Math.min(length,65536));
                if (data == null || data.length == 0) return -1;
                System.arraycopy(data,0,target,offset,data.length);
                return data.length;
            } catch (Exception e) { throw new IOException("Чтение TLS",e); }
        }
    });
    private final OutputStream output = new OutputStream() {
        @Override public void write(int value) throws IOException { write(new byte[]{(byte)value}); }
        @Override public void write(byte[] data,int off,int len) throws IOException {
            if (off < 0 || len < 0 || off > data.length - len) throw new IndexOutOfBoundsException();
            if (len == 0) return;
            try { session.send(off == 0 && len == data.length ? data : Arrays.copyOfRange(data,off,off+len)); }
            catch (Exception e) { throw new IOException("Запись TLS",e); }
        }
    };

    @Override public InputStream getInputStream() { return input; }
    @Override public OutputStream getOutputStream() { return output; }
    @Override public void setSoTimeout(int ms) throws SocketException { outer.setSoTimeout(ms); }
    @Override public synchronized void close() throws IOException { outer.close(); }
}
