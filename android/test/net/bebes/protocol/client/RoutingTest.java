package net.bebes.protocol.client;

import java.nio.file.*;
import java.util.*;

public final class RoutingTest {
    private static void expect(boolean condition){if(!condition)throw new AssertionError();}
    private static void coverage(List<RoutePolicy.Range> exceptions){
        List<String> cover=RoutePolicy.tunnelRoutes(exceptions);
        long cursor=0;List<RoutePolicy.Range> complement=new ArrayList<>();
        for(String cidr:cover){
            RoutePolicy.Range r=new RoutePolicy.Range(cidr);expect(r.start>=cursor);cursor=r.end+1;complement.add(r);
        }
        Set<Long> edges=new HashSet<>(Arrays.asList(0L,0xffffffffL));
        List<RoutePolicy.Range> all=new ArrayList<>(exceptions);all.addAll(complement);
        for(RoutePolicy.Range r:all)for(long edge:new long[]{r.start-1,r.start,r.end,r.end+1})
            if(edge>=0&&edge<=0xffffffffL)edges.add(edge);
        for(long ip:edges){
            boolean direct=exceptions.stream().anyMatch(r->r.contains(ip));
            expect(complement.stream().anyMatch(r->r.contains(ip))!=direct);
        }
    }
    public static void main(String[] args) throws Exception{
        coverage(Collections.emptyList());
        coverage(Arrays.asList(new RoutePolicy.Range("0.0.0.0/32"),new RoutePolicy.Range("255.255.255.255")));
        coverage(Arrays.asList(new RoutePolicy.Range("10.1.2.3/8"),new RoutePolicy.Range("10.1.0.0/16"),new RoutePolicy.Range("192.0.2.1")));
        coverage(Arrays.asList(new RoutePolicy.Range("0.0.0.0/1"),new RoutePolicy.Range("128.0.0.0/1")));
        Set<String> sites=new HashSet<>();
        for(String file:new String[]{"ru-sites.txt","ru-bank-sites.txt"})
            for(String line:Files.readAllLines(Paths.get("assets",file)))sites.add(RoutePolicy.domain(line));
        for(String v:new String[]{"maps.yandex.ru","eats.yandex.ru","www.kinopoisk.ru","wb.ru","ozon.ru","megamarket.ru",
            "ESIA.GOSUSLUGI.RU.","online.otpbank.ru","www.tbank.ru","online.alfabank.ru","www.sberbank.ru","гибдд.рф"})expect(RoutePolicy.matchesDomain(sites,v));
        for(String v:new String[]{"example.ru","notyandex.ru","yandex.ru.example.com","vk.com","t.me","google.com","ya.ru@elsewhere.ru"})
            expect(!RoutePolicy.matchesDomain(sites,v));
        List<String> apps=Files.readAllLines(Paths.get("assets","ru-apps.txt"));
        expect(apps.containsAll(Arrays.asList("ru.rostel","ru.gosuslugi.auto","ru.otpbank.mobile","ru.tinkoff.sme","ru.alfabank.oavdo.amc")));
        for(String app:apps)expect(app.matches("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*)+"));
        SiteProxy.Request tls=new SiteProxy.Request("CONNECT esia.gosuslugi.ru:443 HTTP/1.1\r\n\r\n");
        expect(tls.host.equals("esia.gosuslugi.ru")&&tls.port==443&&tls.originHeader==null);
        SiteProxy.Request http=new SiteProxy.Request("GET http://example.org/a?x=1 HTTP/1.1\r\nProxy-Authorization: Basic abc\r\nHost: other.example\r\n\r\n");
        expect(http.originHeader.equals("GET /a?x=1 HTTP/1.1\r\nHost: example.org\r\nConnection: close\r\n\r\n"));
        for(String bad:new String[]{"CONNECT bank.ru@other.org:443","CONNECT bank.ru:443/extra","GET file:///tmp/test","GET /relative"})
            try{new SiteProxy.Request(bad+" HTTP/1.1\r\n\r\n");throw new AssertionError();}catch(java.io.IOException expected){}
        System.out.println("Split routes, service catalogs, domain boundaries and browser proxy requests verified.");
    }
}
