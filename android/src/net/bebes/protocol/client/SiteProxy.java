package net.bebes.protocol.client;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Local HTTP proxy advertised only on this VPN. HTTPS remains end-to-end via CONNECT. */
final class SiteProxy implements Closeable {
    interface Connector { void connect(Socket socket,String host,int port) throws IOException; }
    interface ClientAccess { boolean permitted(Socket client); }
    private final ClientAccess access;
    private final Connector connector;
    private final ServerSocket listener;
    private final Set<Socket> sockets=new HashSet<>();
    private final ExecutorService sessions=new ThreadPoolExecutor(0,48,30,TimeUnit.SECONDS,new SynchronousQueue<>());
    private boolean stopped;

    SiteProxy(ClientAccess access,Connector connector) throws IOException {
        this.access=access;
        this.connector=connector;
        listener=new ServerSocket(0,32,InetAddress.getByAddress(new byte[]{127,0,0,1}));
        new Thread(this::accept,"Bebes site routing").start();
    }
    int port(){return listener.getLocalPort();}
    private synchronized boolean track(Socket s){
        if(stopped){quietClose(s);return false;}
        sockets.add(s);return true;
    }
    private synchronized void release(Socket s){sockets.remove(s);quietClose(s);}
    private static void quietClose(Closeable s){try{s.close();}catch(IOException ignored){}}
    @Override public synchronized void close(){
        stopped=true;quietClose(listener);
        for(Socket s:sockets)quietClose(s);
        sockets.clear();sessions.shutdownNow();
    }
    private void accept(){
        while(!listener.isClosed()){
            try{
                Socket client=listener.accept();
                if(!track(client))return;
                try{sessions.execute(()->serve(client));}
                catch(RejectedExecutionException full){release(client);}
            }catch(IOException failure){return;}
        }
    }

    private static String readHeader(InputStream in) throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        int tail=0;
        while(data.size()<32768){
            int b=in.read();
            if(b<0)throw new EOFException();
            data.write(b);tail=(tail<<8)|b;
            if(tail==0x0d0a0d0a)return data.toString("ISO-8859-1");
        }
        throw new IOException("header too long");
    }

    static final class Request {
        final String host;
        final int port;
        final String originHeader;
        Request(String header) throws IOException {
            String[] lines=header.split("\r\n");
            String[] first=lines[0].split(" ",-1);
            if(first.length!=3||!first[0].matches("[A-Z]+")||!first[2].matches("HTTP/1[.][01]"))throw new IOException("request");
            boolean connect="CONNECT".equals(first[0]);
            URI target;
            try{target=new URI(connect?"http://"+first[1]:first[1]);}
            catch(URISyntaxException e){throw new IOException("target",e);}
            host=target.getHost();port=target.getPort()==-1?(connect?443:80):target.getPort();
            if(!"http".equalsIgnoreCase(target.getScheme())||host==null||target.getRawUserInfo()!=null||target.getRawFragment()!=null
                ||port<1||port>65535)throw new IOException("target");
            if(connect){
                if(!first[1].equals(target.getRawAuthority()))throw new IOException("authority");
                originHeader=null;return;
            }
            String path=target.getRawPath().isEmpty()?"/":target.getRawPath();
            if(target.getRawQuery()!=null)path+="?"+target.getRawQuery();
            StringBuilder out=new StringBuilder(first[0]).append(' ').append(path).append(' ').append(first[2])
                .append("\r\nHost: ").append(target.getRawAuthority()).append("\r\n");
            for(int i=1;i<lines.length;i++){
                int colon=lines[i].indexOf(':');
                if(colon<1||!lines[i].substring(0,colon).matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+"))throw new IOException("header");
                String name=lines[i].substring(0,colon).toLowerCase(Locale.ROOT);
                if(!name.equals("host")&&!name.startsWith("proxy-")&&!name.equals("connection")&&!name.equals("keep-alive"))
                    out.append(lines[i]).append("\r\n");
            }
            originHeader=out.append("Connection: close\r\n\r\n").toString();
        }
    }
    private void serve(Socket client){
        Socket remote=new Socket();
        boolean sent=false;
        try{
            if(!track(remote))return;
            if(!access.permitted(client)){
                write(client,"HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");return;
            }
            client.setSoTimeout(12000);
            InputStream input=new BufferedInputStream(client.getInputStream());
            Request request=new Request(readHeader(input));
            connector.connect(remote,request.host,request.port);
            client.setSoTimeout(60000);remote.setSoTimeout(60000);
            AtomicLong activity=new AtomicLong(System.nanoTime());
            if(request.originHeader==null)write(client,"HTTP/1.1 200 Connection Established\r\n\r\n");
            else write(remote,request.originHeader);
            sent=true;
            Thread upstream=new Thread(()->{
                try{copy(input,remote.getOutputStream(),activity);remote.shutdownOutput();}
                catch(IOException closed){quietClose(remote);}
            },"Bebes browser upload");
            upstream.start();
            copy(remote.getInputStream(),client.getOutputStream(),activity);
        }catch(IOException failure){
            if(!sent)try{write(client,"HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");}catch(IOException ignored){}
        }finally{release(client);release(remote);}
    }
    private static void write(Socket s,String value) throws IOException {
        s.getOutputStream().write(value.getBytes(StandardCharsets.ISO_8859_1));
    }
    private static void copy(InputStream in,OutputStream out,AtomicLong activity) throws IOException {
        byte[] buffer=new byte[16384];
        while(true){
            int n;
            try{n=in.read(buffer);}
            catch(SocketTimeoutException timeout){
                if(System.nanoTime()-activity.get()>TimeUnit.MINUTES.toNanos(3))throw timeout;
                continue;
            }
            if(n<0)return;
            activity.set(System.nanoTime());
            out.write(buffer,0,n);
        }
    }
}
