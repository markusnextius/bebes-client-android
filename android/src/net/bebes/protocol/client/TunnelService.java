package net.bebes.protocol.client;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.*;
import org.json.*;

public final class TunnelService extends VpnService {
    static final String CONNECT="net.bebes.protocol.client.CONNECT", STOP="net.bebes.protocol.client.STOP", PROFILE="profile";
    static volatile String phase="idle",message="",host="";
    static volatile long ping=-1,since=0,downRate=0,upRate=0;
    static final AtomicLong down=new AtomicLong(),up=new AtomicLong();
    static final ArrayDeque<String> events=new ArrayDeque<>();
    static synchronized void log(String message) {
        String at=new java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(new Date());
        events.addFirst(at+"  "+message);
        while(events.size()>35) events.removeLast();
    }
    static synchronized JSONArray history(){return new JSONArray(events);}
    static boolean running(){return !phase.equals("idle")&&!phase.equals("error");}
    private final Handler main=new Handler(Looper.getMainLooper());
    private final LinkedHashMap<Network,NetworkCapabilities> links=new LinkedHashMap<>();
    private final Map<Network,Integer> connectionFailures=new HashMap<>();
    private static final String CHANNEL="tunnel";
    private ConnectivityManager networks;
    private Profile profile;
    private volatile Network selected;
    private volatile InetAddress tunnelAddress;
    private SiteProxy siteProxy;
    private Set<String> appRoutes=Collections.emptySet();
    private List<String> ipRoutes=Collections.emptyList();
    private Attempt attempt;
    private ParcelFileDescriptor tun;
    private int tunnelPrefix, tunnelMtu;
    private JSONObject options;
    private boolean desired=false,watching=false,waitingForManual=false;
    private int failures;
    private long prevDown,prevUp,sampleTime;
    private final Runnable retry=()->{
        if(desired && attempt==null && !waitingForManual){
            networkChanged();
            startAttempt();
        }
    };
    private final ConnectivityManager.NetworkCallback watcher=new ConnectivityManager.NetworkCallback(){
        @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){links.put(n,c);networkChanged();}
        @Override public void onLost(Network n){links.remove(n);connectionFailures.remove(n);networkChanged();}
    };
    private int rank(NetworkCapabilities c){
        int base=c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)?10:0;
        return base+(c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)?3:c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)?2:1);
    }
    private void networkChanged(){
        if(!desired || waitingForManual)return;
        Network best=null;long score=Long.MIN_VALUE;
        for(Map.Entry<Network,NetworkCapabilities> e:links.entrySet()){
            long n=RecoveryPolicy.networkScore(rank(e.getValue()),connectionFailures.getOrDefault(e.getKey(),0));
            if(n>score || (n==score && e.getKey().equals(selected))){best=e.getKey();score=n;}
        }
        if(Objects.equals(best,selected))return;
        boolean changed=selected!=null;
        selected=best;
        setUnderlyingNetworks(best==null?new Network[0]:new Network[]{best});
        if(changed && attempt!=null) {
            suspendTunnel("Сеть изменилась",false);
            if(!desired||waitingForManual)return;
        }
        main.removeCallbacks(retry);
        if(best!=null)startAttempt();
        else state(options.optBoolean("guard")?"blocked":"retry","Ожидание сети");
    }
    private Notification notification(String text){
        int f=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Bebes Client").setContentText(NativeText.text(text,NativeText.language(this))).setOnlyAlertOnce(true).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this,1,new Intent(this,Home.class),f))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,NativeText.text("Отключить",NativeText.language(this)),PendingIntent.getService(this,2,new Intent(this,TunnelService.class).setAction(STOP),f)).build();
    }
    private void state(String value,String text){
        if(!value.equals(phase)||!text.equals(message))log(text);
        phase=value;message=text;
        if(desired)getSystemService(NotificationManager.class).notify(1,notification(text));
    }
    @Override public void onCreate(){super.onCreate();networks=getSystemService(ConnectivityManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"VPN",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||!CONNECT.equals(intent.getAction())){stop("Отключено","idle");return START_NOT_STICKY;}
        if(desired)return START_NOT_STICKY;
        startForeground(1,notification("Подключение…"));
        try{
            profile=Profile.forConnection(intent.getStringExtra(PROFILE));intent.removeExtra(PROFILE);
            options=new ClientPrefs(this).snapshot();
            if(options.getString("mode").equals("selected")&&options.getJSONArray("rules").length()==0)
                throw new IllegalArgumentException("Добавьте хотя бы один IPv4-адрес или подсеть.");
            desired=true;host=profile.host;failures=0;waitingForManual=false;
            down.set(0);up.set(0);prevDown=prevUp=downRate=upRate=since=0;ping=-1;
            sampleTime=SystemClock.elapsedRealtime();
            prepareRouting();
            if(options.getBoolean("guard")) installInterface(new byte[]{10,77,0,2},32,1280);
            state("connecting","Ожидание доступной сети");
            NetworkRequest req=new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
            networks.registerNetworkCallback(req,watcher,main);watching=true;
            main.postDelayed(tick,1000);
        }catch(Exception e){
            String reason="Не удалось запустить VPN.";
            if(options!=null && "apps".equals(options.optString("mode")) && appRoutes.isEmpty())reason="Выберите установленное приложение для VPN.";
            else if(options!=null && "selected".equals(options.optString("mode")))reason="Проверьте правила IPv4.";
            stop(reason,"error");
        }
        return START_NOT_STICKY;
    }
    private void installInterface(byte[] address,int prefix,int mtu) throws Exception{
        InetAddress assigned = InetAddress.getByAddress(address);
        if (tun != null && assigned.equals(tunnelAddress) && prefix == tunnelPrefix && mtu == tunnelMtu) {
            if (selected != null) setUnderlyingNetworks(new Network[]{selected});
            log("VPN-интерфейс сохранён при восстановлении");
            return;
        }
        Builder b=new Builder().setSession("Bebes Client").setMtu(mtu).addAddress(InetAddress.getByAddress(address),prefix).setBlocking(false);
        boolean includeApps="apps".equals(options.getString("mode"));
        int installed=0;
        for(String pkg:appRoutes){
            try{
                if(includeApps)b.addAllowedApplication(pkg);else b.addDisallowedApplication(pkg);
                installed++;
            }catch(android.content.pm.PackageManager.NameNotFoundException removed){/* Rules survive uninstall. */}
        }
        if(includeApps && installed==0)throw new IllegalArgumentException("Не установлены выбранные приложения.");
        for(String cidr:ipRoutes){
            String[] parts=cidr.split("/");
            b.addRoute(parts[0],Integer.parseInt(parts[1]));
        }
        if("selected".equals(options.getString("mode"))) b.allowFamily(OsConstants.AF_INET6);
        else b.addDnsServer(GatewayDnsProbe.RESOLVER);
        if(siteProxy!=null)b.setHttpProxy(android.net.ProxyInfo.buildDirectProxy("127.0.0.1",siteProxy.port()));
        if(selected!=null)b.setUnderlyingNetworks(new Network[]{selected});
        ParcelFileDescriptor next=b.establish();
        if(next==null)throw new IOException("permission");
        ParcelFileDescriptor old=tun;tun=next;tunnelAddress=assigned;tunnelMtu=mtu;tunnelPrefix=prefix;close(old);
    }
    private static Set<String> values(JSONArray list) throws JSONException{
        Set<String> items=new LinkedHashSet<>();
        for(int i=0;i<list.length();i++) items.add(list.getString(i));
        return items;
    }
    private void prepareRouting() throws Exception{
        String mode=options.getString("mode");
        appRoutes=new LinkedHashSet<>();
        if("selected".equals(mode)){
            ipRoutes=new ArrayList<>(values(options.getJSONArray("rules")));
            return;
        }
        if("apps".equals(mode)){
            appRoutes=values(options.getJSONArray("vpnApps"));
            Set<String> installed=new HashSet<>();
            for(android.content.pm.ResolveInfo r:ServiceCatalog.launchers(this))installed.add(r.activityInfo.packageName);
            appRoutes.retainAll(installed);
            if(appRoutes.isEmpty())throw new IllegalStateException("Выберите установленное приложение для VPN.");
            ipRoutes=Collections.singletonList("0.0.0.0/0");
            return;
        }
        appRoutes=values(options.getJSONArray("directApps"));
        Set<String> sites=values(options.getJSONArray("domains"));
        if(options.getBoolean("ruDirect")){
            Set<String> banks=ServiceCatalog.read(this,"ru-bank-sites.txt",true);
            sites.addAll(banks);
            sites.addAll(ServiceCatalog.read(this,"ru-sites.txt",true));
            appRoutes.addAll(ServiceCatalog.packages(this,ServiceCatalog.launchers(this),banks));
            appRoutes.removeAll(values(options.getJSONArray("forceVpnApps")));
        }
        List<RoutePolicy.Range> direct=new ArrayList<>();
        for(String cidr:values(options.getJSONArray("directRules")))direct.add(new RoutePolicy.Range(cidr));
        ipRoutes=RoutePolicy.tunnelRoutes(direct);
        if(ipRoutes.isEmpty())throw new IllegalArgumentException("Все адреса исключены.");
        if(!sites.isEmpty())siteProxy=new SiteProxy(this::ownsProxyClient,
            (socket,hostname,port)->connectWebsite(socket,hostname,port,sites,direct));
    }
    private boolean ownsProxyClient(Socket client){
        // Query the initiating socket. Android only reveals UIDs covered by this VPN.
        try{return networks.getConnectionOwnerUid(OsConstants.IPPROTO_TCP,
            (InetSocketAddress)client.getRemoteSocketAddress(),(InetSocketAddress)client.getLocalSocketAddress())>=0;}
        catch(SecurityException noActiveVpn){return false;}
    }
    private Network vpnNetwork() throws IOException{
        InetAddress expected=tunnelAddress;
        if(expected==null || !"online".equals(phase))throw new IOException("VPN offline");
        for(Network network:networks.getAllNetworks()){
            NetworkCapabilities caps=networks.getNetworkCapabilities(network);
            android.net.LinkProperties link=networks.getLinkProperties(network);
            if(caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && link!=null){
                for(android.net.LinkAddress address:link.getLinkAddresses())
                    if(expected.equals(address.getAddress()))return network;
            }
        }
        throw new IOException("VPN unavailable");
    }
    private void connectWebsite(Socket socket,String hostname,int port,Set<String> sites,List<RoutePolicy.Range> exclusions) throws IOException{
        boolean direct=RoutePolicy.matchesDomain(sites,hostname);
        Network physical=selected;
        if(physical==null)throw new IOException("Network unavailable");
        Network resolver=direct?physical:vpnNetwork();
        InetAddress address=null;
        for(InetAddress candidate:resolver.getAllByName(hostname)){
            if(candidate instanceof Inet4Address){address=candidate;break;}
            if(direct && address==null)address=candidate;
        }
        if(address==null||address.isLoopbackAddress()||address.isAnyLocalAddress())throw new IOException("Unroutable host");
        if(!direct && address instanceof Inet4Address){
            long ip=RoutePolicy.number(address.getHostAddress());
            for(RoutePolicy.Range r:exclusions)if(r.contains(ip)){direct=true;break;}
        }
        (direct?physical:resolver).bindSocket(socket);
        if(direct && !protect(socket))throw new IOException("Physical network unavailable");
        socket.connect(new InetSocketAddress(address,port),10000);
    }
    private void startAttempt(){
        if(!desired||attempt!=null||selected==null||waitingForManual)return;
        attempt=new Attempt(profile,selected,GatewayTransport.networkName(links.get(selected)));
        state(failures==0?"connecting":(options.optBoolean("guard")?"blocked":"retry"),
            (failures==0?"Подключение":"Восстановление соединения")+" · "+attempt.networkName);
        new Thread(attempt,"Bebes uplink").start();
    }
    private void suspendTunnel(String why,boolean fatal){
        main.removeCallbacks(retry);
        Attempt old=attempt;attempt=null;if(old!=null)old.cancel();
        ping=-1;downRate=upRate=0;
        RecoveryPolicy.Action action=RecoveryPolicy.afterLoss(desired,options.optBoolean("reconnect"),options.optBoolean("guard"),fatal);
        switch(action){
            case STOP: stop(why,"error");break;
            case HOLD:
                waitingForManual=true;state("blocked",why+" · маршруты заблокированы до отключения");break;
            case RETRY:
                close(tun);tun=null;state("retry",why+" · ожидаем восстановления");break;
            case GUARDED_RETRY:
                state("blocked",why+" · ожидаем восстановления");break;
        }
    }
    private void failed(Attempt a,String reason,boolean permanent,boolean pathFailure){
        if(!desired||a!=attempt)return;
        if(pathFailure)connectionFailures.put(a.network,connectionFailures.getOrDefault(a.network,0)+1);
        failures++;suspendTunnel(a.networkName+" · "+a.invite.endpoint()+" · "+reason,permanent);
        if(desired&&!waitingForManual&&selected!=null){
            long delay=RecoveryPolicy.retryDelay(failures,a.invite.quic && since!=0);
            main.postDelayed(retry,delay);
        }
    }
    private final Runnable tick=new Runnable(){public void run(){
        if(!desired)return;long now=SystemClock.elapsedRealtime(),dt=Math.max(1,now-sampleTime),d=down.get(),u=up.get();
        downRate=phase.equals("online")?(d-prevDown)*1000/dt:0;upRate=phase.equals("online")?(u-prevUp)*1000/dt:0;
        // Also interrupt a stalled socket write, which cannot run its own timeout check.
        if(phase.equals("online") && attempt!=null && attempt.invite.external==null && now-attempt.lastAck>23500)attempt.failData("Шлюз перестал отвечать на проверку связи");
        prevDown=d;prevUp=u;sampleTime=now;main.postDelayed(this,1000);
    }};
    private void stop(String why,String target){
        desired=false;main.removeCallbacks(retry);main.removeCallbacks(tick);
        if(watching){networks.unregisterNetworkCallback(watcher);watching=false;}
        if(siteProxy!=null){siteProxy.close();siteProxy=null;}
        tunnelAddress=null;
        links.clear();connectionFailures.clear();selected=null;Attempt old=attempt;attempt=null;if(old!=null)old.cancel();
        close(tun);tun=null;profile=null;since=downRate=upRate=0;ping=-1;host="";
        state(target,why);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onRevoke(){main.post(()->stop("Разрешение VPN отозвано","idle"));}
    @Override public void onDestroy(){if(desired)stop("VPN остановлен","idle");super.onDestroy();}
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}

    private final class Attempt implements Runnable{
        final Socket socket=new Socket(Proxy.NO_PROXY);
        private volatile Socket reserveSocket;
        final Network network;final Profile invite;
        final String networkName;
        final java.util.concurrent.CountDownLatch opened=new java.util.concurrent.CountDownLatch(1);
        volatile boolean live=true;
        private volatile QuicSocket quicSocket;
        volatile ParcelFileDescriptor inbound,outbound;
        private byte[] challenge;
        private long sent,lastProbe;
        volatile long lastAck;
        private volatile String dataError;
        private final SecureRandom random=new SecureRandom();
        Attempt(Profile p,Network n,String label){invite=p;network=n;networkName=label;}
        void cancel(){
            live=false;
            // Closing the raw TCP socket wakes the worker, which owns the TLS close.
            close(socket);
            close(reserveSocket);
            close(quicSocket);
            opened.countDown();
        }
        synchronized void failData(String reason){
            if(live && dataError==null)dataError=reason;
            cancel();
        }
        private void attach(byte[] ip,int prefix,int mtu){
            try{if(attempt==this && desired&&live){
                installInterface(ip,prefix,mtu);inbound=tun.dup();outbound=tun.dup();
                connectionFailures.remove(network);failures=0;if(since==0)since=SystemClock.elapsedRealtime();
                lastAck=SystemClock.elapsedRealtime();state("online","Подключено");
            }}catch(Exception ex){cancel();}finally{opened.countDown();}
        }
        private void runExternal() throws Exception {
            InetAddress dst=GatewayTransport.resolve(network,invite.host);
            main.post(()->{
                try{
                    if(attempt==this && desired && live){
                        installInterface(new byte[]{10,77,0,2},32,1280);
                        inbound=tun.dup();
                    }
                }catch(Exception e){cancel();}finally{opened.countDown();}
            });
            if(!opened.await(8,java.util.concurrent.TimeUnit.SECONDS)||!live||inbound==null)throw new IOException();
            hybrid.ExternalSession engine=hybrid.Hybrid.startExternal(invite.external,dst.getHostAddress(),inbound.getFd(),
                fd-> live && fd>=0 && fd<=Integer.MAX_VALUE && TunnelService.this.protect((int)fd));
            try {
                while(live){
                    long begin=SystemClock.elapsedRealtime();
                    engine.check();
                    long elapsed=SystemClock.elapsedRealtime()-begin;
                    main.post(()->{
                        if(attempt==this&&live&&desired){
                            connectionFailures.remove(network);failures=0;
                            if(since==0){since=SystemClock.elapsedRealtime();}
                            ping=elapsed;
                            if(!phase.equals("online"))state("online","Подключено");
                        }
                    });
                    for(int i=0;i<60&&live;i++)Thread.sleep(500);
                }
            }finally{engine.close();}
        }
        @Override public void run(){
            boolean terminal=false,pathFailure=true;
            String reason="Android не смог выбрать сеть для соединения со шлюзом";
            try{
                if(invite.external!=null){
                    reason="Не удалось проверить соединение через выбранный профиль";
                    runExternal();return;
                }
                Socket transport;
                if (invite.quic) {
                    reason="Не удалось установить QUIC/UDP с обязательным PQ";
                    quicSocket=QuicSocket.open(network,TunnelService.this,invite);
                    transport=quicSocket;
                } else {
                    network.bindSocket(socket);
                    if(!protect(socket)) throw new IOException();
                    reason="Не удалось открыть TCP-соединение со шлюзом";
                    boolean allowReserve=options.optBoolean("directPQ") && PeerKeys.known(TunnelService.this,invite.peer);
                    boolean reachedEntry=false;
                    transport=null;
                    try {
                        InetAddress addr=GatewayTransport.resolve(network,invite.host);
                        if(!live)throw new IOException();
                        socket.connect(new InetSocketAddress(addr,invite.port),GatewayTransport.CONNECT_TIMEOUT);
                        reachedEntry=true;pathFailure=false;socket.setTcpNoDelay(true);
                        reason="Не удалось установить защищённое соединение TLS";
                        transport=GatewayTransport.secure(TunnelService.this,socket,invite);
                    } catch (PilotUpgrade.Rejected rejected) {
                        if(!live || !allowReserve || !rejected.entryUnavailable())throw rejected;
                        log(rejected.getMessage()+" · пробуем резервный адрес PQ");
                    } catch (UnknownHostException | NoRouteToHostException | SocketTimeoutException | ConnectException unavailable) {
                        if(!live || !allowReserve || reachedEntry)throw unavailable;
                    }
                    if(transport==null){
                        close(socket);
                        Socket raw=new Socket(Proxy.NO_PROXY);reserveSocket=raw;
                        if(!live)throw new IOException();
                        network.bindSocket(raw);
                        if(!protect(raw))throw new IOException();
                        pathFailure=true;reason="Резервный адрес PQ недоступен";
                        transport=GatewayTransport.reserve(TunnelService.this,network,raw,invite);
                        log("Резервный адрес · подтверждён сохранённый ключ PQ-шлюза");
                    }
                }
                try(Socket secure=transport){
                    if(!live)throw new IOException();
                    pathFailure=false;
                    secure.setSoTimeout(12000);
                    DataInputStream input=new DataInputStream(new BufferedInputStream(secure.getInputStream()));
                    DataOutputStream output=new DataOutputStream(new BufferedOutputStream(secure.getOutputStream()));
                    reason="Шлюз не подтвердил профиль";
                    Wire.Frame ready=GatewayTransport.login(input,output,invite);
                    if(ready.kind!=Wire.READY){terminal=true;throw new IOException();}
                    if(secure instanceof QuicSocket) log("QUIC/UDP · TLS 1.3 · X25519MLKEM768 · блоки 128 Б");
                    if(secure instanceof HybridSocket) {
                        HybridSocket pq=(HybridSocket)secure;pq.rememberVerifiedKey();
                        log(pq.negotiated()+" · ключ шлюза закреплён");
                    }
                    reason="Шлюз прислал некорректные параметры VPN";
                    byte[] ip=Arrays.copyOf(ready.body,4);int prefix=ready.body[4]&255,mtu=((ready.body[5]&255)<<8)|(ready.body[6]&255);
                    int first=ip[0]&255;
                    if(first==0||first==127||first>=224||prefix>32||mtu<Wire.MIN_MTU)throw new IOException();
                    reason="Android не смог открыть VPN-интерфейс";
                    main.post(()->attach(ip,prefix,mtu));opened.await();
                    if(!live||inbound==null||outbound==null)throw new IOException();
                    reason="Соединение со шлюзом прервалось при передаче данных";
                    secure.setSoTimeout(0);
                    Thread writer=new Thread(()->upload(output,ip,mtu),"Bebes packet sender");writer.start();
                    try{while(live){
                        Wire.Frame f=Wire.read(input,mtu);
                        if(f.kind==Wire.CLOSE)break;
                        if(f.kind==Wire.CHECK){Wire.write(output,Wire.ACK,f.body,16);continue;}
                        if(f.kind==Wire.ACK){synchronized(this){if(challenge!=null&&Arrays.equals(challenge,f.body)){
                            lastAck=SystemClock.elapsedRealtime();long rtt=lastAck-sent;
                            main.post(()->{if(attempt==this)ping=rtt;});challenge=null;}}continue;}
                        if(f.kind!=Wire.IP||!Wire.ipv4(f.body,f.body.length,mtu)||!Wire.matchesAddress(f.body,16,ip))throw new IOException();
                        if(!live)break;
                        try{if(Os.write(outbound.getFileDescriptor(),f.body,0,f.body.length)==f.body.length)down.addAndGet(f.body.length);}
                        catch(android.system.ErrnoException e){if(e.errno!=OsConstants.EAGAIN)throw e;}
                    }}finally{cancel();writer.join(1500);}
                }
            }catch(PeerKeys.Changed e){reason=e.getMessage();terminal=true;}catch(SSLHandshakeException e){
                for(Throwable cause=e;cause!=null;cause=cause.getCause()){
                    if(cause instanceof java.security.cert.CertificateException){
                        reason="Android не подтвердил сертификат шлюза";terminal=true;break;
                    }
                }
            }catch(SSLPeerUnverifiedException e){reason="Android не подтвердил подлинность шлюза";terminal=true;}
            catch(HybridSocket.Failure e){reason=e.getMessage();}
            catch(PilotUpgrade.Rejected e){reason=e.getMessage();}
            catch(SocketTimeoutException e){reason+=" (истекло время ожидания)";}
            catch(Exception ignored){/* Report the failing stage without logging profile or traffic. */}
            finally{
                cancel();close(inbound);close(outbound);
                final String detail=dataError!=null?dataError:reason;
                boolean fatal=terminal, failedPath=pathFailure;
                main.post(()->failed(this,detail,fatal,failedPath));
            }
        }
        private void upload(DataOutputStream output,byte[] ip,int mtu){
            try{
                byte[] packet=new byte[mtu+1];
                StructPollfd p=new StructPollfd();p.fd=inbound.getFileDescriptor();p.events=(short)OsConstants.POLLIN;
                while(live){
                    long now=SystemClock.elapsedRealtime();byte[] request=null;
                    synchronized(this){
                        if(challenge!=null && now-sent>18000){failData("Шлюз перестал отвечать на проверку связи");return;}
                        if(challenge==null && (lastProbe==0||now-lastProbe>=5000)){
                            request=new byte[16];random.nextBytes(request);challenge=request;sent=lastProbe=now;
                        }
                    }
                    if(request!=null)Wire.write(output,Wire.CHECK,request,16);
                    p.revents=0;if(Os.poll(new StructPollfd[]{p},400)<=0)continue;
                    if(!live)break;
                    if((p.revents&OsConstants.POLLIN)==0)throw new IOException();
                    int n;
                    try{n=Os.read(p.fd,packet,0,packet.length);}
                    catch(android.system.ErrnoException e){if(e.errno==OsConstants.EAGAIN)continue;throw e;}
                    if(n>0&&Wire.ipv4(packet,n,mtu)&&Wire.matchesAddress(packet,12,ip)){Wire.write(output,Wire.IP,packet,n);up.addAndGet(n);}
                }
            }catch(Exception e){failData("Не удалось передать данные с телефона в туннель");}finally{cancel();}
        }
    }
}
