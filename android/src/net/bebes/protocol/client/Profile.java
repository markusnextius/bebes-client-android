package net.bebes.protocol.client;

import java.util.Base64;
import java.util.Locale;

/** Forwarding endpoints match the canonical invite grammar used by the reference client. */
final class Profile {
    static final String PILOT_PATH = "/bebes-pilot/v1";
    static final String PQ_PATH = "/bebes-pilot/pq";
    final String host, peer;
    static final String QUIC_PATH = "/lab/quic";
    final boolean viaHttps, quic;
    final int port;
    final byte[] token;
    final String external;
    private Profile(String link,String[] fields){
        external=link;host=fields[1];port=Integer.parseInt(fields[2]);token=new byte[0];
        viaHttps=quic=false;peer=null;
    }
    static Profile forConnection(String link) throws java.io.IOException {
        if(link!=null&&ExternalProfile.supported(link))return new Profile(link,ExternalProfile.describe(link));
        return parse(link);
    }

    private Profile(String host, int port, byte[] token, boolean viaHttps, String peer, boolean quic) {
        this.external=null;this.quic = quic;
        this.peer = peer;
        this.viaHttps = viaHttps;
        this.host = host;
        this.port = port;
        this.token = token;
    }

    static Profile parse(String value) {
        try {
            if (value == null || value.length() > 1024) throw new IllegalArgumentException();
            String link = value.trim();
            if (!link.startsWith("bebes://")) throw new IllegalArgumentException();
            int colon = link.indexOf(':', 8);
            int hash = link.indexOf('#', 8);
            if (colon <= 8 || hash <= colon + 1) throw new IllegalArgumentException();
            String host = link.substring(8, colon);
            if (!validHost(host)) throw new IllegalArgumentException();
            int slash = link.indexOf('/', colon + 1);
            boolean viaHttps = slash >= 0 && slash < hash;
            String peer = null;
            boolean quic = false;
            if (viaHttps) {
                String route = link.substring(slash, hash);
                if (route.startsWith(PQ_PATH + "?peer=")) {
                    peer = route.substring((PQ_PATH + "?peer=").length()).toLowerCase(Locale.ROOT);
                    if (!validHost(peer)) throw new IllegalArgumentException();
                } else if (route.equals(QUIC_PATH)) quic = true;
                else if (!PILOT_PATH.equals(route)) throw new IllegalArgumentException();
            }
            String portText = link.substring(colon + 1, viaHttps ? slash : hash);
            int port = Integer.parseInt(portText);
            if (port < 1 || port > 65535 || !Integer.toString(port).equals(portText)) throw new IllegalArgumentException();
            String secret = link.substring(hash + 1);
            if (!secret.matches("[a-zA-Z0-9_-]{43}")) throw new IllegalArgumentException();
            byte[] token = Base64.getUrlDecoder().decode(secret);
            if (token.length != 32 || !Base64.getUrlEncoder().withoutPadding().encodeToString(token).equals(secret))
                throw new IllegalArgumentException();
            return new Profile(host.toLowerCase(Locale.ROOT), port, token, viaHttps && !quic, peer, quic);
        } catch (IllegalArgumentException invalid) {
            // Input parser exceptions can contain the complete invite.
            throw new IllegalArgumentException("Некорректная ссылка Bebes");
        }
    }

    String authority() { return host + ":" + port; }
    String endpoint() { return authority() + (quic ? QUIC_PATH : peer != null ? PQ_PATH + "?peer=" + peer : viaHttps ? PILOT_PATH : ""); }

    private static boolean validHost(String host) {
        if (host.length() > 253) return false;
        String[] labels = host.split("\\.", -1);
        if (host.matches("[0-9.]+")) {
            if (labels.length != 4) return false;
            for (String label : labels) {
                if (label.isEmpty() || label.length() > 3) return false;
                int octet = Integer.parseInt(label);
                if (octet > 255 || !Integer.toString(octet).equals(label)) return false;
            }
        } else {
            for (String label : labels) {
                if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-")
                        || !label.matches("[A-Za-z0-9-]+")) return false;
            }
        }
        return true;
    }
}
