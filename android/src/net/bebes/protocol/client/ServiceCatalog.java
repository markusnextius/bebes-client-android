package net.bebes.protocol.client;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.os.Build;
import java.io.*;
import java.util.*;

final class ServiceCatalog {
    static Set<String> read(Context context,String file,boolean domains) throws IOException {
        Set<String> result=new HashSet<>();
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(context.getAssets().open(file),"UTF-8"))){
            for(String line;(line=reader.readLine())!=null;){
                line=line.trim();
                if(!line.isEmpty())result.add(domains?RoutePolicy.domain(line):line);
            }
        }
        return result;
    }

    static List<ResolveInfo> launchers(Context context){
        Intent launcher=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return context.getPackageManager().queryIntentActivities(launcher,0);
    }

    static Set<String> packages(Context context,List<ResolveInfo> apps,Set<String> banks) throws IOException{
        Set<String> result=read(context,"ru-apps.txt",false);
        if(Build.VERSION.SDK_INT<31)return result;
        DomainVerificationManager manager=context.getSystemService(DomainVerificationManager.class);
        if(manager==null)return result;
        for(ResolveInfo app:apps){
            String pkg=app.activityInfo.packageName;
            if(result.contains(pkg))continue;
            try{
                DomainVerificationUserState verified=manager.getDomainVerificationUserState(pkg);
                if(verified==null)continue;
                for(Map.Entry<String,Integer> entry:verified.getHostToStateMap().entrySet()){
                    String host=entry.getKey();
                    if(host.startsWith("*."))host=host.substring(2);
                    if(entry.getValue()==DomainVerificationUserState.DOMAIN_STATE_VERIFIED && RoutePolicy.matchesDomain(banks,host)){
                        result.add(pkg);break;
                    }
                }
            }catch(PackageManager.NameNotFoundException|SecurityException ignored){/* Fallback to packaged IDs. */}
        }
        return result;
    }
}
