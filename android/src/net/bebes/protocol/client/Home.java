package net.bebes.protocol.client;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.net.VpnService;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Home extends Activity {
    private static final String DOMAIN="app.bebes.invalid",ORIGIN="https://"+DOMAIN;
    private static final int CONSENT=40, IMAGE=41, CAMERA=42, FILE=43;
    private final ExecutorService tasks=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private WebView web;
    private ClientStore store;
    private ClientPrefs prefs;
    private volatile boolean busy,closed;
    private SpeedProbe speedProbe;
    private String measuredRoute = "";
    private final ExecutorService speedWorker = Executors.newSingleThreadExecutor();
    private volatile JSONObject speed = new JSONObject();
    private final Runnable speedTimeout = () -> stopSpeed("failed");
    private String qrKind="profile",pendingConnect;
    private boolean cameraRequested;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        store=new ClientStore(this);prefs=new ClientPrefs(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        FrameLayout viewport=new FrameLayout(this);
        web=new WebView(this);
        viewport.addView(web);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        viewport.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                Insets space=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(space.left,space.top,space.right,space.bottom);
                return WindowInsets.CONSUMED;
            }
            DisplayCutout cut=insets.getDisplayCutout();
            v.setPadding(Math.max(insets.getSystemWindowInsetLeft(),cut==null?0:cut.getSafeInsetLeft()),
                Math.max(insets.getSystemWindowInsetTop(),cut==null?0:cut.getSafeInsetTop()),
                Math.max(insets.getSystemWindowInsetRight(),cut==null?0:cut.getSafeInsetRight()),
                Math.max(insets.getSystemWindowInsetBottom(),cut==null?0:cut.getSafeInsetBottom()));
            return insets.consumeSystemWindowInsets().consumeDisplayCutout();
        });
        setContentView(viewport);
        viewport.requestApplyInsets();
        bars();
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.addJavascriptInterface(new Bridge(),"Bebes");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req){
                Uri u=req.getUrl();String p=u.getPath();
                if("https".equals(u.getScheme())&&DOMAIN.equals(u.getHost())&&u.getPort()==-1&&"GET".equals(req.getMethod())&&p!=null&&p.matches("/[A-Za-z0-9_/-]+(?:[.][A-Za-z0-9_-]+)+")){
                    try{
                        String mime=p.endsWith(".html")?"text/html":p.endsWith(".js")?"application/javascript":p.endsWith(".css")?"text/css":p.endsWith(".png")?"image/png":"text/plain";
                        Map<String,String> headers=new HashMap<>();headers.put("Cache-Control","no-store");
                        headers.put("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src blob: 'self'; connect-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'");
                        return new WebResourceResponse(mime,mime.startsWith("image")?null:"UTF-8",200,"OK",headers,getAssets().open(p.substring(1)));
                    }catch(IOException ignored){}
                }
                return new WebResourceResponse("text/plain","UTF-8",403,"Forbidden",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v,String url){if((ORIGIN+"/index.html").equals(url))refresh();}
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onPermissionRequest(PermissionRequest r){
                if(cameraRequested && (ORIGIN.equals(r.getOrigin().toString())||(ORIGIN+"/").equals(r.getOrigin().toString()))
                    && Arrays.asList(r.getResources()).contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    && checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){
                    r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                }else r.deny();
            }
        });
        web.loadUrl(ORIGIN+"/index.html");
        acceptIntent(getIntent());
    }
    private void bars(){try{
        boolean dark="dark".equals(prefs.snapshot().getString("theme"));
        int color=Color.parseColor(dark?"#21192d":"#f7f8fb");getWindow().setStatusBarColor(color);getWindow().setNavigationBarColor(color);
        int light=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController controller=getWindow().getInsetsController();
            int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if(controller!=null) controller.setSystemBarsAppearance(dark?0:mask,mask);
        } else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | (dark?0:light));
        ((View)web.getParent()).setBackgroundColor(color);
        web.setBackgroundColor(color);
    }catch(Exception ignored){}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);acceptIntent(intent);}
    private void acceptIntent(Intent i){
        if(i!=null && Intent.ACTION_VIEW.equals(i.getAction())&&i.getDataString()!=null){
            String link=i.getDataString();setIntent(new Intent(this,Home.class));if(link.startsWith("bebes://"))prepare(link,"profile");}
    }
    private final class Bridge{
        @JavascriptInterface public String applications(){
            PackageManager pm=getPackageManager();
            List<android.content.pm.ResolveInfo> launchers=ServiceCatalog.launchers(Home.this);
            Set<String> preset;
            try{preset=ServiceCatalog.packages(Home.this,launchers,ServiceCatalog.read(Home.this,"ru-bank-sites.txt",true));}
            catch(IOException e){preset=Collections.emptySet();}
            Map<String,String> apps=new HashMap<>();
            for(android.content.pm.ResolveInfo entry:launchers){
                String pkg=entry.activityInfo.packageName;
                if(!pkg.equals(getPackageName())) apps.put(pkg,entry.loadLabel(pm).toString());
            }
            JSONArray result=new JSONArray();
            for(Map.Entry<String,String> item:apps.entrySet()){
                result.put(new JSONArray().put(item.getKey()).put(item.getValue()).put(preset.contains(item.getKey())));
            }
            return result.toString();
        }
        @JavascriptInterface public String state(){
            try{
                JSONObject o=store.summary();
                JSONObject current=prefs.snapshot();
                // Existing installs with saved profiles keep their current language.
                if (current.optBoolean("chooseLanguage") && o.getJSONArray("profiles").length()>0) {
                    prefs.set("lang",current.getString("lang"));
                    current.put("chooseLanguage",false);
                }
                o.put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                return o.put("phase",TunnelService.phase).put("message",NativeText.text(TunnelService.message,current.getString("lang"))).put("host",TunnelService.host)
                    .put("down",TunnelService.down.get()).put("up",TunnelService.up.get()).put("downRate",TunnelService.downRate).put("upRate",TunnelService.upRate)
                    .put("ping",TunnelService.ping).put("seconds",TunnelService.since==0?0:(SystemClock.elapsedRealtime()-TunnelService.since)/1000)
                    .put("speed",speed).put("settings",current).put("events",NativeText.history(TunnelService.history(),current.getString("lang"))).put("busy",busy).toString();
            }catch(Exception e){try{return new JSONObject().put("phase","error").put("message",local("Не удалось прочитать сохранённые профили.")).put("profiles",new JSONArray()).put("settings",prefs.snapshot()).put("events",new JSONArray()).toString();}catch(Exception ignored){return "{}";}}
        }
        @JavascriptInterface public void act(String action,String raw){
            if(closed||action==null||raw==null||raw.length()>180000)return;
            main.post(()->{if(!closed)dispatch(action,raw);});
        }
    }
    private void dispatch(String action,String raw){
        try{
            JSONObject o=new JSONObject(raw);
            String kind="sub".equals(o.optString("kind"))?"sub":"profile";
            switch(action){
                case "set":{
                    String k=o.getString("key");
                    if(TunnelService.running()&&!k.equals("theme")&&!k.equals("lang")){
                        notice("Отключите VPN перед изменением параметров соединения.");break;}
                    prefs.set(k,o.get("value"));bars();break;
                }
                case "routes":
                    if(TunnelService.running()) notice("Отключите VPN перед изменением маршрутов.");
                    else {
                        try{prefs.setRoutes(o);js("window.bebesRoutesSaved()");}
                        catch(IllegalArgumentException|JSONException invalid){js("window.bebesRoutesFailed()");}
                    }
                    break;
                case "select":if(!TunnelService.running())store.select(o.getString("id"));else notice("Отключите VPN перед сменой профиля.");break;
                case "profile-edit":
                case "profile-delete": {
                    if (busy) { notice("Дождитесь завершения операции."); break; }
                    String id = o.getString("id");
                    boolean editing = action.equals("profile-edit");
                    boolean protect = TunnelService.running() || pendingConnect != null;
                    String name = editing ? o.getString("name") : null;
                    String address = editing ? o.getString("address") : null;
                    work(() -> {
                        store.change(id, name, address, protect);
                        main.post(() -> js("window.bebesProfileChanged(" + JSONObject.quote(id) + ")"));
                    });
                    break;
                }
                case "peer-forget":
                    if (!busy && !TunnelService.running() && pendingConnect == null) {
                        String target = store.getSelectedLink();
                        if (target == null) break;
                        String peer = Profile.parse(target).peer;
                        if (peer != null) new android.app.AlertDialog.Builder(this)
                            .setTitle(local("Сбросить сохранённый ключ?"))
                            .setMessage(local("Шлюз ")+peer+local(". После сброса следующий подтверждённый сертификат закрепит новый ключ. При неожиданной смене уточните ключ у владельца шлюза."))
                            .setNegativeButton(local("Отмена"),null)
                            .setPositiveButton(local("Сбросить"),(dialog,which)->work(()->PeerKeys.forget(this,peer))).show();
                    }
                    break;
                case "udp-check":
                    if (!busy && !TunnelService.running()) work(() -> {
                        ConnectivityManager mgr = getSystemService(ConnectivityManager.class);
                        Network n = mgr.getActiveNetwork();
                        android.net.NetworkCapabilities cap = n == null ? null : mgr.getNetworkCapabilities(n);
                        if (cap == null || cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN))
                            throw new IOException("Для проверки оператора отключите VPN.");
                        try {
                            String result;
                            result=GatewayTransport.networkName(cap)+" · "+QuicSocket.externalCheck(n,"cloudflare-dns.com");
                            final String status=result;
                            TunnelService.log(status);main.post(()->notice(status));
                        } catch (Exception e) {
                            TunnelService.log("Внешний UDP · контрольный узел не подтвердил QUIC");
                            throw new IOException("Шлюз не подтвердил QUIC. Подробности в журнале.");
                        }
                    });
                    break;
                case "lab-check":
                    if (!busy) work(() -> {
                        try {
                            QuicSocket.localCheck();
                            TunnelService.log("Локальный тест пройден · QUIC/UDP · X25519MLKEM768 · 4 обмена");
                            main.post(() -> notice("Локальный тест QUIC + PQ пройден"));
                        } catch (Exception e) {
                            TunnelService.log("Локальный тест QUIC + PQ завершился ошибкой");
                            throw new IOException("Локальный тест QUIC + PQ завершился ошибкой");
                        }
                    });
                    break;
                case "speed-start": startSpeed(); break;
                case "speed-cancel": stopSpeed("cancelled"); break;
                case "link":prepare(o.optString("url"),kind);break;
                case "paste":{
                    android.content.ClipboardManager cm=getSystemService(android.content.ClipboardManager.class);
                    ClipData clip=cm.getPrimaryClip();if(clip==null||clip.getItemCount()==0){notice("В буфере нет ссылки.");break;}
                    CharSequence text=clip.getItemAt(0).getText();if(text==null){notice("В буфере нет текста.");break;}
                    prepare(text.toString(),kind);break;
                }
                case "refresh":work(()->{store.refresh();TunnelService.log("Подписка обновлена");});break;
                case "confirm":{
                    boolean selectImported = !TunnelService.running() && pendingConnect == null;
                    work(()->{store.commit(selectImported);TunnelService.log("Профили сохранены");});break;
                }
                case "cancel":store.cancel();break;
                case "gateway-check":
                    if(!TunnelService.running() && !busy && pendingConnect==null){
                        String link=store.getSelectedLink();
                        if(link==null){notice("Сначала выберите профиль.");break;}
                        Profile selected=Profile.parse(link);
                        ConnectivityManager manager=getSystemService(ConnectivityManager.class);
                        Network network=manager.getActiveNetwork();
                        android.net.NetworkCapabilities caps=network==null?null:manager.getNetworkCapabilities(network);
                        TunnelService.log("Проверка шлюза " + selected.endpoint() + "…");
                        work(()->GatewayTransport.check(this,manager,network,caps,selected,TunnelService::log));
                    }
                    break;
                case "connect":if(!TunnelService.running() && !busy){
                    String link=store.getSelectedLink();if(link==null){notice("Сначала добавьте профиль.");break;}
                    JSONObject settings=prefs.snapshot();
                    if("selected".equals(settings.getString("mode"))&&settings.getJSONArray("rules").length()==0){notice("Добавьте хотя бы один адрес IPv4 или подсеть.");break;}
                    pendingConnect=link;Intent consent=VpnService.prepare(this);
                    if(consent!=null)startActivityForResult(consent,CONSENT);else connect();
                }break;
                case "stop":pendingConnect=null;startService(new Intent(this,TunnelService.class).setAction(TunnelService.STOP));break;
                case "file":qrKind=kind;pick("*/*",FILE);break;
                case "photo":qrKind=kind;pick("image/*",IMAGE);break;
                case "camera":qrKind=kind;cameraRequested=true;
                    if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)openScanner();
                    else requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);
                    break;
                case "qr-result":cameraRequested=false;prepare(o.optString("url"),kind);break;
                case "qr-close":cameraRequested=false;break;
                case "qr-error":cameraRequested=false;notice("QR-код не распознан. Попробуйте другой снимок или вставьте ссылку.");break;
                default:return;
            }
        }catch(Exception e){notice("Проверьте введённые данные.");}
        refresh();
    }
    private void setSpeed(String stage, int ping, double down, double up) {
        try {
            speed = new JSONObject().put("stage", stage).put("route", measuredRoute).put("ping", ping).put("down", down).put("up", up);
            refresh();
        } catch (JSONException invalid) { throw new IllegalArgumentException(invalid); }
    }

    private void startSpeed() {
        if (speedProbe != null) return;
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network network = cm.getActiveNetwork();
        String phase = TunnelService.phase;
        android.net.NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
        measuredRoute = caps == null ? "" : caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ? "vpn" : "device";
        if (network == null) { setSpeed("failed", -1, -1, -1); return; }
        SpeedProbe probe = new SpeedProbe(() -> network.equals(cm.getActiveNetwork()) && phase.equals(TunnelService.phase));
        speedProbe = probe;
        setSpeed("ping", -1, -1, -1);
        main.postDelayed(speedTimeout, 45000);
        speedWorker.execute(() -> {
            try {
                probe.run((stage, ping, down, up) -> main.post(() -> {
                    if (speedProbe != probe || closed) return;
                    if ("done".equals(stage)) { main.removeCallbacks(speedTimeout); speedProbe = null; }
                    setSpeed(stage, ping, down, up);
                }));
            } catch (Exception failed) {
                main.post(() -> { if (speedProbe == probe) stopSpeed("failed"); });
            }
        });
    }

    private void stopSpeed(String stage) {
        if (speedProbe == null) return;
        speedProbe.cancel();
        speedProbe = null;
        main.removeCallbacks(speedTimeout);
        setSpeed(stage, speed.optInt("ping",-1), speed.optDouble("down",-1), speed.optDouble("up",-1));
    }

    private interface Operation{void run() throws Exception;}
    private void work(Operation op){
        if(busy){notice("Дождитесь завершения операции.");return;}
        busy=true;refresh();
        tasks.execute(()->{try{op.run();}
            catch(Exception e){String msg=e instanceof IOException?e.getMessage():null;
                main.post(()->notice(msg!=null&&msg.length()<145&&!msg.contains("://")&&!msg.contains("#")?msg:"Операция не выполнена. Сохранённые профили доступны."));}
            finally{busy=false;main.post(this::refresh);}});
    }
    private void prepare(String url,String kind){
        if(url==null||url.isEmpty()){notice("Введите ссылку.");return;}
        work(()->store.prepare(url.trim(),kind));
    }
    private void connect(){String link=pendingConnect;pendingConnect=null;
        if(link!=null)startForegroundService(new Intent(this,TunnelService.class).setAction(TunnelService.CONNECT).putExtra(TunnelService.PROFILE,link));}
    private void pick(String type,int request){startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type),request);}
    private void openScanner(){js("window.bebesScan && window.bebesScan("+JSONObject.quote(qrKind)+")");}
    @Override public void onRequestPermissionsResult(int code,String[] perm,int[] grants){
        super.onRequestPermissionsResult(code,perm,grants);if(code==CAMERA){
            if(grants.length>0 && grants[0]==PackageManager.PERMISSION_GRANTED)openScanner();
            else{cameraRequested=false;notice("Доступ к камере закрыт. Можно выбрать фото или вставить ссылку.");}
        }}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==CONSENT){if(result==RESULT_OK)connect();else{pendingConnect=null;notice("Подключение отменено.");}return;}
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();if(!"content".equals(uri.getScheme()))return;
        String kind=qrKind;
        if(request==IMAGE)work(()->{
            BitmapFactory.Options b=new BitmapFactory.Options();b.inJustDecodeBounds=true;
            try(InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,b);}
            if(b.outWidth<1||b.outHeight<1||b.outWidth>50000||b.outHeight>50000)throw new IOException("Невозможно прочитать изображение.");
            int sample=1;while(Math.max(b.outWidth,b.outHeight)/sample>1500)sample*=2;
            b.inJustDecodeBounds=false;b.inSampleSize=sample;
            Bitmap bmp;try(InputStream in=getContentResolver().openInputStream(uri)){bmp=BitmapFactory.decodeStream(in,null,b);}
            if(bmp==null)throw new IOException("Невозможно прочитать изображение.");
            ByteArrayOutputStream out=new ByteArrayOutputStream();bmp.compress(Bitmap.CompressFormat.JPEG,90,out);bmp.recycle();
            String base=android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
            main.post(()->js("window.bebesImage && window.bebesImage("+JSONObject.quote(base)+","+JSONObject.quote(kind)+")"));
        });
        if(request==FILE)work(()->{try(InputStream in=getContentResolver().openInputStream(uri)){
            if(in==null)throw new IOException("Файл недоступен.");ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[512];int n;while((n=in.read(buf))!=-1){if(out.size()+n>8192)throw new IOException("Файл слишком велик.");out.write(buf,0,n);}
            store.prepare(out.toString("UTF-8").trim(),kind);
        }});
    }
    private String local(String text){return NativeText.text(text,NativeText.language(this));}
    private void notice(String text){if(!closed)Toast.makeText(this,local(text),Toast.LENGTH_LONG).show();}
    private void js(String code){if(!closed)web.evaluateJavascript(code,null);}
    private void refresh(){js("window.refreshBebes && window.refreshBebes()");}
    @Override public void onBackPressed(){web.evaluateJavascript("window.closeBebesScanner?.() || window.backBebes?.() || false",answer->{if(!"true".equals(answer))super.onBackPressed();});}
    @Override protected void onStop(){super.onStop();stopSpeed("cancelled");if(cameraRequested)js("window.closeBebesScanner && window.closeBebesScanner()");}
    @Override protected void onDestroy(){closed=true;stopSpeed("cancelled");speedWorker.shutdownNow();tasks.shutdownNow();web.removeJavascriptInterface("Bebes");web.destroy();super.onDestroy();}
}
