package net.bebes.protocol.client;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.function.Consumer;
import javax.net.ssl.*;

/** The diagnostic and the VPN use the same server identity and Bebes/1 handshake. */
final class GatewayTransport {
    static final int CONNECT_TIMEOUT = 10000;

    static String networkName(NetworkCapabilities caps) {
        if (caps == null) return "Сеть Android";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "Системный VPN";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "Мобильная сеть";
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
        return "Сеть Android";
    }

    static InetAddress resolve(Network network, String host) throws IOException {
        InetAddress[] addresses = network.getAllByName(host);
        for (InetAddress address : addresses) if (address instanceof Inet4Address) return address;
        if (addresses.length == 0) throw new UnknownHostException();
        return addresses[0];
    }

    static Socket secure(android.content.Context context, Socket raw, Profile profile) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket socket = (SSLSocket) factory.createSocket(raw, profile.host, profile.port, true);
        try {
            socket.setEnabledProtocols(new String[]{"TLSv1.3"});
            SSLParameters params = socket.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(params);
            socket.setSoTimeout(12000);
            socket.startHandshake();
            if (profile.peer == null) return socket;
            HybridSocket pq = HybridSocket.connect(socket,profile);
            pq.verifyKey(context,profile.peer);
            return pq;
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    static HybridSocket reserve(android.content.Context context, Network network, Socket raw, Profile profile) throws IOException {
        if (!PeerKeys.known(context,profile.peer)) throw new IOException("Сначала подтвердите ключ через основной вход");
        raw.connect(new InetSocketAddress(resolve(network,profile.peer),443),CONNECT_TIMEOUT);
        raw.setTcpNoDelay(true);
        raw.setSoTimeout(12000);
        HybridSocket direct=HybridSocket.direct(raw,profile);
        direct.verifyKnownKey(context,profile.peer);
        return direct;
    }
    static String checkReserve(android.content.Context context,Network network,Profile p) {
        try(Socket raw=new Socket(Proxy.NO_PROXY)){
            network.bindSocket(raw);
            try(Socket secure=reserve(context,network,raw,p)){return checkSession(secure,p);}
        } catch(PeerKeys.Changed changed){return changed.getMessage();}
          catch(IOException e){return "Резервный адрес PQ · "+failureDetail(e);}
    }

    static Wire.Frame login(DataInputStream input, DataOutputStream output, Profile profile) throws IOException {
        if (profile.quic) return Wire.read(input, Wire.MAX_MTU);
        if (profile.viaHttps && profile.peer == null) PilotUpgrade.open(input, output, profile);
        byte[] hello = new byte[33];
        hello[0] = 1;
        System.arraycopy(profile.token, 0, hello, 1, 32);
        try { Wire.write(output, Wire.HELLO, hello, hello.length); }
        finally { Arrays.fill(hello, (byte) 0); }
        return Wire.read(input, Wire.MAX_MTU);
    }

    static String failureDetail(Exception failure) {
        if (failure instanceof SocketTimeoutException) return "истекло время ожидания";
        if (failure instanceof NoRouteToHostException) return "нет маршрута";
        if (failure instanceof SecurityException) return "Android запретил операцию";
        if (failure instanceof UnknownHostException) return "адрес не найден";
        return "ошибка соединения";
    }

    static void check(android.content.Context context, ConnectivityManager manager, Network network, NetworkCapabilities caps,
                      Profile profile, Consumer<String> log) {
        if (network == null || caps == null) {
            log.accept("У Android нет активного подключения к сети");
            return;
        }
        String prefix = networkName(caps) + " · " + profile.endpoint() + " · ";
        if (profile.quic) {
            try (Socket socket = QuicSocket.open(network, null, profile)) {
                socket.setSoTimeout(12000);
                log.accept(prefix + checkSession(socket, profile));
            } catch (IOException | RuntimeException e) { log.accept(prefix + "не удалось проверить тестовый шлюз QUIC/UDP"); }
            return;
        }
        InetSocketAddress target;
        try {
            target = new InetSocketAddress(resolve(network, profile.host), profile.port);
        } catch (IOException | RuntimeException error) {
            log.accept(prefix + "не удалось определить адрес шлюза: " + failureDetail(error));
            return;
        }

        boolean allowReserve=context.getSharedPreferences("client-options",android.content.Context.MODE_PRIVATE).getBoolean("directPQ",false)
                && PeerKeys.known(context,profile.peer);
        String stage = "привязка сокета к сети";
        try (Socket raw = new Socket(Proxy.NO_PROXY)) {
            network.bindSocket(raw);
            stage = "TCP до шлюза";
            raw.connect(target, CONNECT_TIMEOUT);
            log.accept(prefix + verifyGateway(context, raw, profile));
            return;
        } catch (PilotUpgrade.Rejected rejected) {
            log.accept(prefix + rejected.getMessage());
            if(allowReserve && rejected.entryUnavailable()) log.accept("Резерв PQ · "+checkReserve(context,network,profile));
            return;
        } catch (IOException | RuntimeException error) {
            log.accept(prefix + stage + " · " + failureDetail(error));
        }

        if(allowReserve && stage.equals("TCP до шлюза")) {
            log.accept("Резерв PQ · "+checkReserve(context,network,profile));
            return;
        }
        // Compare the exact same destination with the route Android normally gives apps.
        if (!network.equals(manager.getActiveNetwork())) {
            log.accept(prefix + "сеть сменилась до контрольной попытки");
            return;
        }
        String control = prefix + "обычное подключение Android · ";
        try (Socket raw = new Socket(Proxy.NO_PROXY)) {
            raw.connect(target, CONNECT_TIMEOUT);
            if (network.equals(manager.getActiveNetwork())) log.accept(control + verifyGateway(context, raw, profile));
            else log.accept(control + "сеть сменилась во время проверки");
        } catch (PilotUpgrade.Rejected rejected) { log.accept(control+rejected.getMessage());
        } catch (IOException | RuntimeException error) {
            log.accept(control + (network.equals(manager.getActiveNetwork())
                    ? "TCP до шлюза · " + failureDetail(error) : "сеть сменилась во время проверки"));
        }
    }

    private static String verifyGateway(android.content.Context context, Socket raw, Profile profile) throws PilotUpgrade.Rejected {
        try (Socket socket = secure(context,raw, profile)) {
            return checkSession(socket, profile);
        } catch (PilotUpgrade.Rejected rejected) {throw rejected;
        } catch (PeerKeys.Changed error) { return error.getMessage();
        } catch (HybridSocket.Failure error) {
            return error.getMessage();
        } catch (IOException | RuntimeException error) {
            return "TCP установлен · ошибка TLS · " + failureDetail(error);
        }
    }

    static String checkSession(Socket socket, Profile profile) {
        String stage = "TLS работает, шлюз не подтвердил профиль";
        try {
            DataInputStream input = new DataInputStream(socket.getInputStream());
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            Wire.Frame ready = login(input, output, profile);
            if (ready.kind != Wire.READY) return stage;
            if(socket instanceof HybridSocket)((HybridSocket)socket).rememberVerifiedKey();
            stage = "профиль принят, шлюз не ответил на проверку Bebes";
            byte[] nonce = new byte[16];
            SecureRandom random = new SecureRandom();
            random.nextBytes(nonce);
            GatewayDnsProbe dns = new GatewayDnsProbe(Arrays.copyOf(ready.body,4),
                49152 + random.nextInt(16384), random.nextInt(65536));
            Wire.write(output, Wire.CHECK, nonce, nonce.length);
            boolean sentDns = false;
            long deadline = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime())+12000;
            for (int i = 0; i < 64; i++) {
                long remaining = deadline-java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
                if (remaining<=0) throw new SocketTimeoutException();
                socket.setSoTimeout((int)remaining);
                Wire.Frame frame = Wire.read(input, Wire.MAX_MTU);
                if (!sentDns && frame.kind == Wire.ACK && Arrays.equals(nonce, frame.body)) {
                    stage = "профиль работает, ответ DNS через туннель не получен";
                    Wire.write(output, Wire.IP, dns.packet, dns.packet.length);
                    sentDns = true;
                } else if (sentDns && frame.kind == Wire.IP && dns.answeredBy(frame.body)) {
                    return (socket instanceof QuicSocket ? "QUIC/UDP · TLS 1.3 · X25519MLKEM768 · " : socket instanceof HybridSocket ? ((HybridSocket)socket).negotiated() + " · " : "")
                            + "профиль работает, получен ответ DNS из интернета через Bebes";
                } else if (frame.kind == Wire.CHECK) {
                    Wire.write(output, Wire.ACK, frame.body, frame.body.length);
                } else if (frame.kind != Wire.IP) {
                    break;
                }
            }
        } catch (PilotUpgrade.Rejected e) {
            return e.getMessage();
        } catch (SocketTimeoutException e) {
            return stage + " (истекло время ожидания)";
        } catch (IOException e) {
            // EOF can indicate an expired credential or another session using the same profile.
        }
        return stage;
    }
}
