package net.bebes.protocol.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Run with the Android SDK jar on the JVM classpath. No device or network is used. */
public final class ClientStoreTest {
    private static final String TOKEN = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static String link(String host) { return "bebes://" + host + ":443#" + TOKEN; }
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    private static void rejects(String text) throws Exception {
        try { ClientStore.parseFeed("https://example.test/list", text); }
        catch (IOException expected) { return; }
        throw new AssertionError("Invalid feed accepted");
    }
    public static void main(String[] args) throws Exception {
        String source = "https://feed.example.test/a";
        String rows = "# Examples\n" + link("one.test") + "\r\n" + "vless://unsupported\n"
                + link("TWO.test") + "\n" + link("two.test");
        String base64 = Base64.getEncoder().encodeToString(rows.getBytes(StandardCharsets.UTF_8));
        ClientStore.Candidate feed = ClientStore.parseFeed(source,base64);
        check(feed.entries.size()==2 && feed.skipped==1);
        ClientStore.Data empty = new ClientStore.Data();
        ClientStore.Candidate local = ClientStore.parseFeed(null, link("local.test"));
        ClientStore.Data localOnly = empty.with(local,10,false);
        ClientStore.Data current = localOnly.with(feed,20,false);
        check(empty.visible().isEmpty() && localOnly.remote.isEmpty() && current.visible().size()==3);
        check(current.selected.equals(localOnly.selected) && current.updated==20 && current.source.equals(source));
        ClientStore.Candidate otherPort = ClientStore.parseFeed(null, link("local.test").replace(":443#",":8443#"));
        ClientStore.Data imported = current.with(otherPort,21,true);
        check(imported.visible().get(imported.selected).host.equals("local.test:8443"));
        check(current.visible().get(current.selected).host.equals("local.test:443"));
        check(current.with(otherPort,21,false).selected.equals(current.selected));
        check(imported.with(feed,22,true).selected.equals(imported.selected));
        String upgraded = link("local.test").replace(":443#", ":443/bebes-pilot/v1#");
        ClientStore.Entry via = new ClientStore.Entry(upgraded, null);
        check(via.link.equals(upgraded) && !via.id.equals(localOnly.selected));
        String pqLink = upgraded.replace("/v1#", "/pq?peer=192.0.2.10#");
        ClientStore.Entry pq = new ClientStore.Entry(pqLink, null);
        check(!pq.id.equals(via.id) && pq.link.equals(pqLink) && pq.name.endsWith(" · PQ"));
        check(Profile.parse(pqLink).peer.equals("192.0.2.10"));
        rejects(pqLink.replace("?peer=", "?other="));
        rejects(pqLink.replace("192.0.2.10", "bad/identity"));
        rejects(upgraded.replace("/v1", "/elsewhere"));
        rejects("");
        rejects("vless://only-unsupported");
        rejects(link("one.test")+"\nbebes://broken:443#AAA");
        rejects(link("one.test")+"\nnot a profile");
        rejects("<html>access denied</html>");
        rejects(Base64.getEncoder().encodeToString(new byte[]{(byte)0xc3,0x28}));
        StringBuilder tooMany = new StringBuilder();
        for (int n=0;n<257;n++) tooMany.append(link("one.test")).append('\n');
        rejects(tooMany.toString());
        check(current.visible().size()==3 && current.updated==20);
        ClientStore.checkNesting("{\"profiles\":[{\"name\":\"[]{}/#\",\"url\":\"bebes://example\"}]}");
        rejects("[[[[[[[[[[[[[[[[]]]]]]]]]]]]]]]]");
        ClientStore.Entry original=feed.entries.values().iterator().next();
        current.selected=original.id;
        String rotated=link("one.test").replace(TOKEN, Base64.getUrlEncoder().withoutPadding()
                .encodeToString("new credential for one host!!!!!".getBytes(StandardCharsets.UTF_8)));
        ClientStore.Data rotation=current.with(ClientStore.parseFeed(source,rotated),25,false);
        check(!rotation.selected.equals(original.id) && rotation.visible().get(rotation.selected).host.equals(original.host));
        current.selected=localOnly.selected;
        String nextUrl="https://other.test/list";
        ClientStore.Data refreshed=current.with(ClientStore.parseFeed(nextUrl,link("new.test")),30,false);
        check(refreshed.source.equals(nextUrl) && refreshed.visible().size()==2 && current.visible().size()==3);
        check(refreshed.selected.equals(localOnly.selected));
        // Editing/removing must survive refresh, including the last visible item and local/feed duplicates.
        ClientStore.Data only = new ClientStore.Data().with(feed,1,false);
        ClientStore.Data removed = only.change(original.id,null);
        check(removed.visible().size()==1 && !removed.selected.equals(original.id));
        check(!removed.with(feed,2,false).visible().containsKey(original.id));
        check(!removed.with(ClientStore.parseFeed(source,link("temporary.test")),2,false)
                .with(feed,3,false).visible().containsKey(original.id));
        removed = removed.change(removed.selected,null).with(feed,3,false);
        check(removed.selected.isEmpty() && removed.visible().isEmpty());
        check(removed.with(ClientStore.parseFeed(nextUrl,rows),4,false).visible().size()==2);
        ClientStore.Entry renamed = new ClientStore.Entry(original.link,"New label");
        ClientStore.Data edited = only.change(original.id,renamed).with(feed,4,false);
        check(edited.visible().get(renamed.id).name.equals("New label"));
        edited = edited.change(renamed.id,via);
        check(edited.selected.equals(via.id) && edited.visible().get(via.id).link.equals(upgraded));
        check(edited.change(via.id,null).visible().size()==1);
        ClientStore.Entry other = null;
        for (ClientStore.Entry entry:edited.visible().values()) if (!entry.id.equals(via.id)) other=entry;
        try { edited.change(via.id,other); throw new AssertionError("Duplicate edit accepted"); }
        catch (IOException expected) { check(edited.selected.equals(via.id)); }
        ClientStore.Data overlap = only.with(ClientStore.parseFeed(null,original.link),5,false);
        check(!overlap.change(original.id,null).with(feed,6,false).visible().containsKey(original.id));
        ClientStore.Entry hidden = new ClientStore.Entry(link("secret.test"), "bebes://example#"+TOKEN);
        check(hidden.name.equals("secret.test") && !hidden.id.contains(TOKEN));
        System.out.println("Feed bounds, mixed/base64 subscriptions, rollback, source replacement and local profiles verified");
    }
}
