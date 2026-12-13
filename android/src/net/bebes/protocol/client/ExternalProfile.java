package net.bebes.protocol.client;

import hybrid.Hybrid;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.*;
import org.json.*;

/** Only produce a single outbound. Never execute directives supplied by an imported file. */
final class ExternalProfile {
    static boolean supported(String s) {
        int i=s.indexOf("://");
        return i>0 && i<12 && Arrays.asList("vless","vmess","trojan","hysteria2","hy2","socks5","socks","ss","wireguard","wg").contains(s.substring(0,i));
    }
    static String[] describe(String link) throws IOException {
        if(link.length()<=8192 && supported(link) && (link.startsWith("vmess://") || link.startsWith("ss://") || link.indexOf(':',link.indexOf("://")+3)>0)) {
            try {
                String[] r=Hybrid.describeExternal(link).split("[|]",-1);
                if(r.length==3)return r;
            } catch(Exception ignored) { /* do not display parser diagnostics or tokens */ }
        }
        throw new IOException("Unsupported profile or options");
    }
    static String unwrap(String value)throws IOException{
        if(value.length()>8192)throw new IOException("Profile too large");
        if(value.startsWith("{")){
            try {
                ClientStore.checkNesting(value);
                JSONTokener t=new JSONTokener(value);
                JSONObject o=(JSONObject)t.nextValue();
                if(t.nextClean()!=0||o.length()>2||o.length()==2&&!o.has("name")||!(o.get("url") instanceof String))throw new IOException();
                return o.getString("url").trim();
            } catch(Exception e){throw new IOException("Expected a JSON profile with a url field");}
        }
        if(!value.startsWith("[Interface]"))return value;
        try{
            Map<String,String> m=new HashMap<>();
            boolean peer=false,iface=false;
            for(String raw:value.split("\\r?\\n")){
                String s=raw.split("#",2)[0].trim();
                if(s.isEmpty()) continue;
                if(s.equals("[Interface]")&&!iface){iface=true;continue;}
                if(s.equals("[Peer]")&&iface&&!peer){peer=true;continue;}
                String[] pair=s.split("=",2);
                String k=pair[0].trim().toLowerCase(Locale.ROOT);
                if(!k.matches(peer?"publickey|presharedkey|endpoint|allowedips":"privatekey|address|mtu")||pair.length!=2||m.put(k,pair[1].trim())!=null)throw new IOException();
            }
            if(!"0.0.0.0/0".equals(m.get("allowedips")))throw new IOException();
            URI authority=new URI("wg://"+m.get("endpoint"));
            if(authority.getHost()==null||authority.getPort()<1||authority.getUserInfo()!=null||authority.getQuery()!=null||authority.getFragment()!=null||!authority.getPath().isEmpty())throw new IOException();
            String link="wg://"+URLEncoder.encode(m.get("privatekey"),"UTF-8")+"@"+m.get("endpoint")+"?address="+URLEncoder.encode(m.get("address"),"UTF-8");
            for(String k:new String[]{"publickey","presharedkey","mtu"})if(m.containsKey(k))link+="&"+k+"="+URLEncoder.encode(m.get(k),"UTF-8");
            return link;
        }catch(Exception e){throw new IOException("Unsupported WireGuard configuration");}
    }
}
