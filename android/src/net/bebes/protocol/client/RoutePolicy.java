package net.bebes.protocol.client;

import java.net.IDN;
import java.util.*;

final class RoutePolicy {
    static String domain(String raw) {
        String value=raw.trim();
        if(value.endsWith(".")) value=value.substring(0,value.length()-1);
        value=IDN.toASCII(value,IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        if(value.length()>253 || !value.matches("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*"))
            throw new IllegalArgumentException("domain");
        return value;
    }

    static boolean matchesDomain(Set<String> domains,String host) {
        String part;
        try { part=domain(host); } catch(IllegalArgumentException invalid){ return false; }
        while(part.contains(".")){
            if(domains.contains(part)) return true;
            part=part.substring(part.indexOf('.')+1);
        }
        return false;
    }

    static long number(String address) {
        long value=0;
        for(String octet:address.split("\\.")) value=value*256+Integer.parseInt(octet);
        return value;
    }

    static final class Range {
        final long start,end;
        Range(String cidr) {
            String[] parts=ClientPrefs.cidr(cidr).split("/");
            start=number(parts[0]);
            end=start+(1L<<(32-Integer.parseInt(parts[1])))-1;
        }
        boolean contains(long ip){return start<=ip && ip<=end;}
    }

    // A minimal CIDR cover of the gaps also works on Android 10–12 (before excludeRoute).
    static List<String> tunnelRoutes(List<Range> bypass) {
        ArrayList<Range> sorted=new ArrayList<>(bypass);
        sorted.sort(Comparator.comparingLong(range->range.start));
        List<String> routes=new ArrayList<>();
        long cursor=0;
        for(Range r:sorted){
            appendGap(routes,cursor,r.start);
            cursor=Math.max(cursor,r.end+1);
        }
        appendGap(routes,cursor,1L<<32);
        return routes;
    }

    private static void appendGap(List<String> routes,long start,long end) {
        while(start<end){
            long size=Long.highestOneBit(end-start);
            if(start!=0) size=Math.min(size,Long.lowestOneBit(start));
            routes.add((start>>>24)+"."+((start>>>16)&255)+"."+((start>>>8)&255)+"."+(start&255)
                +"/"+(32-Long.numberOfTrailingZeros(size)));
            start+=size;
        }
    }
}
