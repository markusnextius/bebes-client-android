package net.bebes.protocol.client;

import java.io.*;
import java.net.Socket;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class GatewayCheckTest {
    private static final byte[] QUERY=Base64.getDecoder().decode(
        "RQAAOQAAAABAESDyCr9NAgEBAQHUMQA1ACUAAERVAQAAAQAAAAAAAAdleGFtcGxlA2NvbQAAAQAB");
    private static final byte[] REPLY=Base64.getDecoder().decode(
        "RQAASQAAAABAESDiAQEBAQq/TQIANdQxADUAAERVgYAAAQABAAAAAAdleGFtcGxlA2NvbQAAAQABwAwAAQABAAAAPAAEwAACAQ==");
    private static void require(boolean value) { if (!value) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        Profile upgraded = Profile.parse("bebes://example.com:443/bebes-pilot/v1#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
        for (String headers : new String[]{"HTTP/1.1 200 OK", "HTTP/1.1 101 Switching Protocols\r\nUpgrade: other\r\nConnection: upgrade",
                "HTTP/1.1 101 Switching Protocols\r\nUpgrade: bebes-1\r\nConnection: upgrade"}) {
            boolean good = headers.contains("Upgrade: bebes-1");
            ByteArrayOutputStream reply = new ByteArrayOutputStream();
            reply.write((headers+"\r\n\r\n").getBytes("US-ASCII"));
            Wire.write(new DataOutputStream(reply),Wire.READY,new byte[7],7);
            ByteArrayOutputStream sent = new ByteArrayOutputStream();
            try {
                Wire.Frame result = GatewayTransport.login(new DataInputStream(new ByteArrayInputStream(reply.toByteArray())),
                        new DataOutputStream(sent), upgraded);
                require(good && result.kind==Wire.READY);
            } catch (PilotUpgrade.Rejected e) { require(!good); }
            String request = sent.toString("ISO-8859-1");
            require(request.startsWith("GET /bebes-pilot/v1 HTTP/1.1\r\nHost: example.com:443\r\n"));
            require(request.length() - request.indexOf("\r\n\r\n") - 4 == (good ? 36 : 0));
        }
        for(int status:new int[]{200,301,400,401,403,404,410,429,500,502,503,504}){
            String response="HTTP/1.1 "+status+" Response\r\nConnection: close\r\n\r\n";
            boolean retry=status==401||status==404||status==410||status==502||status==503||status==504;
            try{PilotUpgrade.open(new DataInputStream(new ByteArrayInputStream(response.getBytes("US-ASCII"))),
                    new DataOutputStream(new ByteArrayOutputStream()),Profile.parse("bebes://example.com:443/bebes-pilot/v1#"+java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32])));
                throw new AssertionError("entry refusal accepted");
            }catch(PilotUpgrade.Rejected e){require(e.status==status && e.entryUnavailable()==retry);}
        }
        Profile pq = Profile.parse("bebes://entry.test:443/bebes-pilot/pq?peer=gateway.test#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
        for (String extension : new String[]{"", "Bebes-Padding: block128-v1\r\n", "Bebes-Padding: unknown\r\n",
                "Bebes-Padding: block128-v1\r\nBebes-Padding: block128-v1\r\n"}) {
            String response = "HTTP/1.1 101 Switch\r\nUpgrade: bebes-1\r\nConnection: Upgrade\r\n" + extension + "\r\n";
            ByteArrayOutputStream sent = new ByteArrayOutputStream();
            boolean expected = extension.equals("Bebes-Padding: block128-v1\r\n");
            try {
                boolean active = PilotUpgrade.open(new DataInputStream(new ByteArrayInputStream(response.getBytes("US-ASCII"))),
                        new DataOutputStream(sent), pq);
                require((extension.isEmpty() || expected) && active == expected);
            } catch (PilotUpgrade.Rejected e) {
                require(!extension.isEmpty() && !expected && !e.entryUnavailable());
            }
            require(sent.toString("US-ASCII").contains("\r\nBebes-Padding: block128-v1\r\n"));
        }
        byte[] challenge = new byte[32];
        for (int n = 0; n < challenge.length; n++) challenge[n] = (byte)n;
        StringBuilder proof = new StringBuilder();
        for (byte b : HybridSocket.admission(new byte[32], challenge)) proof.append(String.format("%02x",b & 255));
        require(proof.toString().equals("5c091d51f11824c9cade3a27b67ee5f87b6941dcd74fb6a4e17b2486006ebecc"));
        byte[] address={10,(byte)191,77,2};
        GatewayDnsProbe fixed=new GatewayDnsProbe(address,54321,0x4455);
        require(Arrays.equals(fixed.packet,QUERY));
        require(fixed.answeredBy(REPLY));
        for (int i : new int[]{9,12,16,20,22,28,33,41}) {
            byte[] bad=REPLY.clone();
            bad[i]^=1;
            require(!fixed.answeredBy(bad));
        }
        for (int len=0;len<REPLY.length;len++) require(!fixed.answeredBy(Arrays.copyOf(REPLY,len)));
        for (boolean validDns : new boolean[]{true,false}) {
            try(PipedInputStream clientIn=new PipedInputStream(); PipedInputStream serverIn=new PipedInputStream();
                PipedOutputStream serverOut=new PipedOutputStream(clientIn); PipedOutputStream clientOut=new PipedOutputStream(serverIn)) {
                Profile profile=Profile.parse("bebes://example.com:443#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
                FutureTask<Void> peer=new FutureTask<>(()->{
                    try(DataOutputStream output=new DataOutputStream(serverOut)){
                        DataInputStream input=new DataInputStream(serverIn);
                        Wire.Frame hello=Wire.read(input,1400);
                        require(hello.kind==Wire.HELLO && hello.body[0]==1);
                        require(Arrays.equals(profile.token,Arrays.copyOfRange(hello.body,1,33)));
                        Wire.write(output,Wire.READY,new byte[]{10,(byte)191,77,2,24,5,120},7);
                        Wire.Frame check=Wire.read(input,1400);
                        require(check.kind==Wire.CHECK);
                        Wire.write(output,Wire.CHECK,new byte[16],16);
                        require(Wire.read(input,1400).kind==Wire.ACK);
                        Wire.write(output,Wire.ACK,check.body,16);
                        Wire.Frame request=Wire.read(input,1400);
                        require(request.kind==Wire.IP && Wire.ipv4(request.body,request.body.length,1400));
                        int checksum=0;
                        for(int i=0;i<20;i+=2) checksum+=((request.body[i]&255)<<8)|(request.body[i+1]&255);
                        while((checksum>>>16)!=0) checksum=(checksum&65535)+(checksum>>>16);
                        require(checksum==65535);
                        byte[] expected=QUERY.clone();
                        require((request.body[20]&255)>=192);
                        System.arraycopy(request.body,20,expected,20,2);
                        System.arraycopy(request.body,28,expected,28,2);
                        require(Arrays.equals(request.body,expected));
                        byte[] response=REPLY.clone();
                        System.arraycopy(request.body,20,response,22,2);
                        System.arraycopy(request.body,28,response,28,2);
                        if(!validDns)response[28]^=1;
                        Wire.write(output,Wire.IP,response,response.length);
                    }
                    return null;
                });
                Thread thread=new Thread(peer);thread.setDaemon(true);thread.start();
                Socket stream=new Socket(){
                    public InputStream getInputStream(){return clientIn;}
                    public OutputStream getOutputStream(){return clientOut;}
                    public void setSoTimeout(int timeout){require(timeout>0);}
                };
                String message=GatewayTransport.checkSession(stream,profile);
                peer.get(3,TimeUnit.SECONDS);
                require(validDns ? message.contains("получен ответ DNS") : message.contains("ответ DNS через туннель не получен"));
            }
        }
        System.out.println("Gateway profile, interleaved CHECK/ACK, DNS return path and failure reporting verified.");
    }
}
