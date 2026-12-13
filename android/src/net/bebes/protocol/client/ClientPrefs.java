package net.bebes.protocol.client;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashSet;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ClientPrefs {
    private final SharedPreferences prefs;
    ClientPrefs(Context context) { prefs=context.getSharedPreferences("client-options",Context.MODE_PRIVATE); }

    private static final String[] LISTS={"rules","directRules","domains","directApps","vpnApps","forceVpnApps"};

    synchronized JSONObject snapshot() throws JSONException {
        String language=Locale.getDefault().getLanguage();
        if (!"zh".equals(language) && !"en".equals(language)) language="ru";
        JSONObject result=new JSONObject().put("chooseLanguage",!prefs.contains("lang")).put("lang",prefs.getString("lang",language)).put("theme",prefs.getString("theme","light"))
            .put("directPQ",prefs.getBoolean("directPQ",false)).put("reconnect",prefs.getBoolean("reconnect",true)).put("guard",prefs.getBoolean("guard",true))
            .put("mode",prefs.getString("mode","all")).put("ruDirect",prefs.getBoolean("ruDirect",false));
        for(String key:LISTS) result.put(key,new JSONArray(prefs.getString(key,"[]")));
        return result;
    }

    synchronized void set(String key,Object value) throws JSONException {
        SharedPreferences.Editor edit=prefs.edit();
        if ("directPQ".equals(key)||"reconnect".equals(key)||"guard".equals(key)) {
            if (!(value instanceof Boolean)) throw new IllegalArgumentException();
            edit.putBoolean(key,(Boolean)value);
        } else if (("theme".equals(key)&&("light".equals(value)||"dark".equals(value)))||
                  ("lang".equals(key)&&("en".equals(value)||"ru".equals(value)||"zh".equals(value)))) {
            edit.putString(key,(String)value);
        } else throw new IllegalArgumentException();
        edit.apply();
    }

    synchronized void setRoutes(JSONObject input) throws JSONException {
        String mode=input.getString("mode");
        if(!mode.equals("all")&&!mode.equals("selected")&&!mode.equals("apps")) throw new IllegalArgumentException();
        SharedPreferences.Editor edit=prefs.edit().putString("mode",mode).putBoolean("ruDirect",input.getBoolean("ruDirect"));
        for(String key:LISTS){
            JSONArray list=input.getJSONArray(key);
            boolean required=(mode.equals("apps")&&key.equals("vpnApps")) || (mode.equals("selected")&&key.equals("rules"));
            if(list.length()>256 || (required && list.length()==0))
                throw new IllegalArgumentException();
            LinkedHashSet<String> clean=new LinkedHashSet<>();
            for(int i=0;i<list.length();i++){
                String value=list.getString(i);
                if(key.equals("domains")) value=RoutePolicy.domain(value);
                else if(key.equals("directApps")||key.equals("vpnApps")||key.equals("forceVpnApps")){
                    if(value.length()>255||!value.matches("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*)+")) throw new IllegalArgumentException();
                } else {
                    value=cidr(value);
                    if(key.equals("directRules") && value.endsWith("/0")) throw new IllegalArgumentException();
                }
                clean.add(value);
            }
            if(key.equals("directRules")&&!clean.isEmpty()){
                java.util.ArrayList<RoutePolicy.Range> excluded=new java.util.ArrayList<>();
                for(String cidr:clean)excluded.add(new RoutePolicy.Range(cidr));
                if(RoutePolicy.tunnelRoutes(excluded).isEmpty())throw new IllegalArgumentException();
            }
            edit.putString(key,new JSONArray(clean).toString());
        }
        edit.apply();
    }

    static String cidr(String input) {
        String[] pair=input.trim().split("/",-1);
        if(pair.length>2 || pair[0].length()>15) throw new IllegalArgumentException();
        String[] parts=pair[0].split("\\.",-1);
        if(parts.length!=4 || (pair.length==2&&!pair[1].matches("0|[1-9][0-9]?"))) throw new IllegalArgumentException();
        int prefix=pair.length==2?Integer.parseInt(pair[1]):32;
        if(prefix>32) throw new IllegalArgumentException();
        long address=0;
        for(String part:parts) {
            if(!part.matches("0|[1-9][0-9]{0,2}")) throw new IllegalArgumentException();
            int octet=Integer.parseInt(part);
            if(octet>255) throw new IllegalArgumentException();
            address=(address<<8)|octet;
        }
        long network=address & (0xffffffffL << (32-prefix));
        return ((network>>24)&255)+"."+((network>>16)&255)+"."+((network>>8)&255)+"."+(network&255)+"/"+prefix;
    }
}
