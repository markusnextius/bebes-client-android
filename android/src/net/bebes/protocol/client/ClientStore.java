package net.bebes.protocol.client;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/** Profile invitations and subscription URLs are credentials. Public summaries never include them. */
final class ClientStore {
    private static final String ALIAS = "net.bebes.client.profiles.v1";
    private static final int MAX_PROFILES = 256, MAX_FEED = 512 * 1024, MAX_FILE = 1024 * 1024;
    private static final byte[] MAGIC = {'B','B','P',1};
    private static final String BAD_FEED = "Некорректная подписка. Сохранённые профили не изменены.";
    private static final String BAD_STORE = "Не удалось открыть или сохранить защищённое хранилище профилей.";
    private static Shared shared;
    private final Shared state;

    ClientStore(Context context) {
        synchronized (ClientStore.class) {
            if (shared == null) shared = new Shared(new File(context.getNoBackupFilesDir(), "bebes-profiles.v1"));
            state = shared;
        }
    }

    static final class Entry {
        final String link, id, host, name, protocol;
        final boolean external;
        Entry(String text, String title) throws IOException {
            String fallback;
            external=ExternalProfile.supported(text);
            if(external){
                String[] summary=ExternalProfile.describe(text);
                protocol=summary[0];
                host=summary[1]+":"+summary[2];
                link=text;
                fallback=protocol;
            }else{
                final Profile parsed;
                try { parsed = Profile.parse(text); }
                catch (IllegalArgumentException invalid) { throw new IOException("Проверьте ссылку профиля."); }
                protocol="Bebes/1";
                host=parsed.endpoint();
                link="bebes://" + host + "#" + Base64.getUrlEncoder().withoutPadding().encodeToString(parsed.token);
                Arrays.fill(parsed.token,(byte)0);
                fallback=parsed.host + (parsed.quic ? " · QUIC PQ" : parsed.peer == null ? "" : " · PQ");
            }
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(link.getBytes(StandardCharsets.UTF_8));
                id = Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
            } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
            String clean = title == null ? "" : title.trim().replaceAll("[\\p{Cc}\\p{Cf}]", "");
            name = clean.isEmpty() || clean.length() > 64 || clean.contains("://") || clean.contains("#")
                    || clean.contains("<") || clean.contains(">") || clean.matches(".*[A-Za-z0-9_-]{40,}.*") ? fallback : clean;
        }
        JSONObject publicData() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("host", host).put("external",external).put("protocol",protocol);
        }
    }

    static final class Candidate {
        final String source;
        final LinkedHashMap<String,Entry> entries = new LinkedHashMap<>();
        int skipped;
        Candidate(String source) { this.source = source; }
        void add(String link, String title) throws IOException {
            if (link == null || link.length() > 8192) throw new IOException(BAD_FEED);
            if (link.startsWith("bebes://")) {
                Entry entry = new Entry(link, title);
                entries.put(entry.id, entry);
             } else if (ExternalProfile.supported(link)) {
                try { Entry e=new Entry(link,title); entries.put(e.id,e); }
                catch(IOException bad){skipped++;}
            } else if (link.matches("[A-Za-z][A-Za-z0-9+.-]{0,31}://[^\\s]+")) {
                skipped++;
            } else throw new IOException(BAD_FEED);
        }
        JSONObject preview() throws JSONException {
            JSONArray names = new JSONArray();
            boolean external=false;
            for (Entry e : entries.values()){names.put(e.external?e.name+" · "+e.host:e.name); external|=e.external;}
            return new JSONObject().put("kind", source == null ? "profile" : "sub")
                    .put("host", source == null ? entries.values().iterator().next().host : URI.create(source).getHost())
                    .put("external",external).put("protocol",entries.values().iterator().next().protocol).put("count", entries.size()).put("skipped", skipped).put("names", names);
        }
    }

    static final class Data {
        final LinkedHashMap<String,Entry> local = new LinkedHashMap<>(), remote = new LinkedHashMap<>();
        final Set<String> hidden = new LinkedHashSet<>();
        String selected = "", source = "";
        long updated;
        Data copy() {
            Data out = new Data();
            out.local.putAll(local); out.remote.putAll(remote); out.hidden.addAll(hidden);
            out.selected = selected; out.source = source; out.updated = updated;
            return out;
        }
        LinkedHashMap<String,Entry> visible() {
            LinkedHashMap<String,Entry> merged = new LinkedHashMap<>(local);
            for (Entry e : remote.values()) if (!merged.containsKey(e.id)) merged.put(e.id, e);
            return merged;
        }
        private static String firstId(Map<String,Entry> entries) {
            return entries.isEmpty() ? "" : entries.keySet().iterator().next();
        }

        Data change(String id, Entry replacement) throws IOException {
            Map<String,Entry> before = visible();
            if (!before.containsKey(id)) throw new IOException("Профиль уже изменился.");
            if (replacement != null && !id.equals(replacement.id) && before.containsKey(replacement.id))
                throw new IOException("Такой профиль уже есть в списке.");
            Data out = copy();
            if (out.remote.remove(id) != null) out.hidden.add(id);
            out.local.remove(id);
            if (replacement != null) {
                out.local.put(replacement.id, replacement);
                if (out.local.size() > MAX_PROFILES) throw new IOException("Достигнут лимит локальных профилей.");
            }
            if (id.equals(selected)) out.selected = replacement == null ? firstId(out.visible()) : replacement.id;
            return out;
        }

        Data with(Candidate candidate, long now, boolean selectImported) throws IOException {
            Data out = copy();
            if (candidate.source == null) {
                out.local.putAll(candidate.entries);
                if (selectImported && candidate.entries.size() == 1) {
                    out.selected = candidate.entries.keySet().iterator().next();
                }
                if (out.local.size() > MAX_PROFILES) throw new IOException("Достигнут лимит локальных профилей.");
            } else {
                if (candidate.entries.isEmpty()) throw new IOException(BAD_FEED);
                out.source = candidate.source;
                out.updated = now;
                out.remote.clear();
                if (!source.equals(candidate.source)) out.hidden.clear();
                out.remote.putAll(candidate.entries);
                out.remote.keySet().removeAll(out.hidden);
            }
            LinkedHashMap<String,Entry> visible = out.visible();
            if (!visible.containsKey(out.selected)) {
                Entry previous = remote.get(selected);
                Entry rotated = null;
                if (previous != null && source.equals(out.source)) {
                    for (Entry entry : out.remote.values()) {
                        if (!previous.host.equals(entry.host)||!previous.protocol.equals(entry.protocol)) continue;
                        if (rotated != null) { rotated = null; break; }
                        rotated = entry;
                    }
                }
                out.selected = rotated != null ? rotated.id : firstId(visible);
            }
            return out;
        }
    }

    private static final class Shared {
        final AtomicFile file;
        Data data;
        Candidate pending;
        long imports, refreshes;
        Shared(File f) { file = new AtomicFile(f); }
        Data load() throws IOException {
            if (data != null) return data;
            boolean present = file.getBaseFile().exists() || new File(file.getBaseFile().getPath() + ".bak").exists();
            if (!present) return data = new Data();
            try (InputStream in = file.openRead()) {
                byte[] disk = readLimited(in, MAX_FILE);
                if (disk.length < 32 || !Arrays.equals(MAGIC, Arrays.copyOf(disk, 4))) throw new IOException();
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, disk, 4, 12));
                cipher.updateAAD(MAGIC);
                byte[] clear = cipher.doFinal(disk, 16, disk.length - 16);
                try {
                    JSONObject root = new JSONObject(utf8(clear));
                    Data loaded = new Data();
                    loaded.source = root.getString("source"); loaded.selected = root.getString("selected");
                    loaded.updated = root.getLong("updated");
                    if (!loaded.source.isEmpty()) https(loaded.source);
                    JSONArray hidden = root.optJSONArray("hidden");
                    if (hidden != null) for (int i=0; i<hidden.length(); i++) loaded.hidden.add(hidden.getString(i));
                    restore(root.getJSONArray("local"), loaded.local);
                    restore(root.getJSONArray("remote"), loaded.remote);
                    if (!loaded.visible().containsKey(loaded.selected) && !loaded.visible().isEmpty()) throw new IOException();
                    data = loaded;
                } finally { Arrays.fill(clear, (byte)0); }
                return data;
            } catch (Exception failure) { throw new IOException(BAD_STORE); }
        }
        void persist(Data next) throws IOException {
            FileOutputStream stream = null;
            try {
                JSONObject doc = new JSONObject().put("selected",next.selected).put("source",next.source).put("updated",next.updated)
                        .put("hidden",new JSONArray(next.hidden)).put("local",privateEntries(next.local)).put("remote",privateEntries(next.remote));
                byte[] clear = doc.toString().getBytes(StandardCharsets.UTF_8);
                byte[] encrypted, iv;
                try {
                    if (clear.length > MAX_FILE - 32) throw new IOException();
                    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(MAGIC);
                    iv = cipher.getIV();
                    if (iv.length != 12) throw new IOException();
                    encrypted = cipher.doFinal(clear);
                } finally { Arrays.fill(clear, (byte)0); }
                stream = file.startWrite();
                stream.write(MAGIC); stream.write(iv); stream.write(encrypted); stream.getFD().sync();
                file.finishWrite(stream); stream = null;
                // Some platform AtomicFile versions report a failed rename only in logcat.
                try (DataInputStream check = new DataInputStream(file.openRead())) {
                    byte[] head = new byte[4], nonce = new byte[12];
                    check.readFully(head); check.readFully(nonce);
                    if (!Arrays.equals(MAGIC,head) || !Arrays.equals(iv,nonce) || !Arrays.equals(encrypted,readLimited(check,MAX_FILE)))
                        throw new IOException();
                }
                data = next;
            } catch (Exception failure) {
                if (stream != null) file.failWrite(stream);
                throw new IOException(BAD_STORE);
            }
        }
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS, null);
        if (!create) throw new IOException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static JSONArray privateEntries(Map<String,Entry> entries) throws JSONException {
        JSONArray result = new JSONArray();
        for (Entry e : entries.values()) result.put(new JSONObject().put("name",e.name).put("url",e.link));
        return result;
    }

    private static void restore(JSONArray rows, Map<String,Entry> target) throws Exception {
        if (rows.length() > MAX_PROFILES) throw new IOException();
        for (int i=0; i<rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Entry e = new Entry(row.getString("url"), row.getString("name")); target.put(e.id, e);
        }
    }

    JSONObject prepare(String value, String kind) throws Exception {
        final long ticket;
        synchronized (state) { state.pending = null; ticket = ++state.imports; }
        String url = value == null ? "" : value.trim();
        Candidate candidate;
        if ("sub".equals(kind)) candidate = fetch(url);
        else if ("profile".equals(kind)) {
            candidate = new Candidate(null);
            Entry entry = new Entry(ExternalProfile.unwrap(url), null); candidate.entries.put(entry.id, entry);
        } else throw new IOException("Неизвестный тип импорта.");
        synchronized (state) {
            if (ticket != state.imports) throw new IOException("Импорт отменён.");
            state.pending = candidate;
            return candidate.preview();
        }
    }

    void commit(boolean selectImported) throws Exception {
        synchronized (state) {
            if (state.pending == null) throw new IOException("Нет профиля для добавления.");
            Candidate candidate = state.pending;
            state.persist(state.load().with(candidate,System.currentTimeMillis(),selectImported));
            if (candidate.source != null) state.refreshes++;
            state.pending = null; state.imports++;
        }
    }
    void cancel() { synchronized (state) { state.pending = null; state.imports++; } }
    void refresh() throws Exception {
        final String source;
        final long ticket;
        synchronized (state) {
            source = state.load().source;
            if (source.isEmpty()) throw new IOException("Сначала добавьте подписку.");
            ticket = ++state.refreshes;
        }
        Candidate replacement = fetch(source);
        synchronized (state) {
            Data current = state.load();
            if (state.refreshes != ticket || !source.equals(current.source)) throw new IOException("Подписка уже изменилась.");
            state.persist(current.with(replacement,System.currentTimeMillis(),false));
        }
    }
    void change(String id, String name, String address, boolean protectSelected) throws Exception {
        synchronized (state) {
            Data current = state.load();
            if (protectSelected && id.equals(current.selected)) throw new IOException("Сначала отключите этот профиль.");
            Entry old = current.visible().get(id);
            if (old == null) throw new IOException("Профиль уже изменился.");
            Entry next = null;
            if (address != null) {
                // Keep the credential inside the encrypted store when editing the public endpoint.
                String endpoint = address.trim();
                String link = old.external && endpoint.equals(old.host) ? old.link : ExternalProfile.supported(endpoint) || endpoint.startsWith("bebes://") ? endpoint
                        : old.external ? ""
                        : "bebes://" + endpoint + old.link.substring(old.link.indexOf('#'));
                next = new Entry(link, name);
                if (name != null && !name.trim().isEmpty() && !name.trim().equals(next.name))
                    throw new IOException("Проверьте название профиля.");
            }
            state.persist(current.change(id, next));
        }
    }
    void select(String id) throws Exception {
        synchronized (state) {
            Data current = state.load();
            if (!current.visible().containsKey(id)) throw new IOException("Профиль не найден.");
            if (current.selected.equals(id)) return;
            Data next = current.copy(); next.selected = id; state.persist(next);
        }
    }
    String getSelectedLink() throws Exception {
        synchronized (state) {
            Data data = state.load(); Entry e = data.visible().get(data.selected); return e == null ? null : e.link;
        }
    }
    JSONObject summary() throws Exception {
        synchronized (state) {
            Data d = state.load(); JSONArray profiles = new JSONArray();
            for (Entry e : d.visible().values()) profiles.put(e.publicData());
            return new JSONObject().put("profiles",profiles).put("selected",d.selected)
                    .put("subscriptionHost",d.source.isEmpty() ? "" : URI.create(d.source).getHost())
                    .put("updated",d.updated).put("pending",state.pending == null ? JSONObject.NULL : state.pending.preview());
        }
    }

    private static URI https(String text) throws IOException {
        if (text == null || text.length() > 8192) throw new IOException("Нужна HTTPS-ссылка подписки.");
        try {
            URI uri = new URI(text);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
                    || uri.getRawFragment()!=null || uri.getPort()==0 || uri.getPort()>65535) throw new IllegalArgumentException();
            return uri;
        } catch (Exception failure) { throw new IOException("Нужна HTTPS-ссылка подписки."); }
    }

    private static Candidate fetch(String text) throws IOException {
        URI initial = https(text), uri = initial;
        long deadline = System.nanoTime() + 25_000_000_000L;
        for (int step=0; step<4; step++) {
            HttpsURLConnection connection = null;
            byte[] bytes;
            try {
                connection = (HttpsURLConnection)uri.toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setConnectTimeout(timeout(deadline)); connection.setReadTimeout(timeout(deadline));
                connection.setRequestProperty("Accept-Encoding","gzip");
                connection.setRequestProperty("Accept","application/json, text/plain");
                int status = connection.getResponseCode();
                if (status==301 || status==302 || status==303 || status==307 || status==308) {
                    String dest = connection.getHeaderField("Location");
                    if (dest==null) throw new IOException();
                    uri = https(uri.resolve(dest).toString());
                    int from = initial.getPort()==-1 ? 443 : initial.getPort(), to = uri.getPort()==-1 ? 443 : uri.getPort();
                    if (!initial.getHost().equalsIgnoreCase(uri.getHost()) || from != to) throw new IOException();
                    continue;
                }
                if (status!=200 || connection.getContentLengthLong()>MAX_FEED) throw new IOException();
                String encoding = connection.getContentEncoding();
                try (InputStream raw = new BoundedResponse(connection.getInputStream(),deadline)) {
                    if (encoding!=null && !encoding.equalsIgnoreCase("gzip") && !encoding.equalsIgnoreCase("identity")) throw new IOException();
                    try (InputStream decoded = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(raw) : raw) {
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                        byte[] block = new byte[8192]; int n;
                        while (true) {
                            connection.setReadTimeout(timeout(deadline));
                            n=decoded.read(block);
                            if (n<0) break;
                            if (buffer.size()+n>MAX_FEED) throw new IOException();
                            buffer.write(block,0,n);
                        }
                        bytes = buffer.toByteArray();
                    }
                }
            } catch (Exception failure) { throw new IOException("Не удалось загрузить подписку. Сохранённые профили доступны."); }
            finally { if (connection != null) connection.disconnect(); }
            try { return parseFeed(initial.toString(),utf8(bytes)); }
            finally { Arrays.fill(bytes,(byte)0); }
        }
        throw new IOException("Не удалось загрузить подписку. Сохранённые профили доступны.");
    }

    // Cap compressed bytes as well as decoded bytes, even for chunked responses.
    private static final class BoundedResponse extends FilterInputStream {
        final long deadline;
        int count;
        BoundedResponse(InputStream upstream,long deadline) { super(upstream); this.deadline=deadline; }
        @Override public int read(byte[] bytes,int off,int len) throws IOException {
            timeout(deadline);
            int n=in.read(bytes,off,Math.min(len,MAX_FEED-count+1));
            if (n>0 && (count+=n)>MAX_FEED) throw new IOException();
            return n;
        }
        @Override public int read() throws IOException {
            timeout(deadline);
            int b=in.read();
            if (b!=-1 && ++count>MAX_FEED) throw new IOException();
            return b;
        }
    }
    private static int timeout(long deadline) throws IOException {
        long millis = (deadline - System.nanoTime())/1_000_000;
        if (millis<=0) throw new IOException();
        return (int)Math.min(10000,millis);
    }
    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] chunk = new byte[8192]; int n;
        while ((n = input.read(chunk)) != -1) {
            if (out.size()+n>limit) throw new IOException(BAD_FEED);
            out.write(chunk,0,n);
        }
        return out.toByteArray();
    }
    private static String utf8(byte[] bytes) throws IOException {
        try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException invalid) { throw new IOException(BAD_FEED); }
    }

    // Android JSONTokener is recursive and accepts non-JSON comments and quoting.
    // A bounded feed can still otherwise cause a stack overflow before schema validation.
    static void checkNesting(String text) throws IOException {
        int depth=0;
        boolean quoted=false;
        for (int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if (quoted) {
                if (c=='\\') i++;
                else if (c=='"') quoted=false;
            } else if (c=='"') quoted=true;
            else if (c=='[' || c=='{') { if (++depth>12) throw new IOException(BAD_FEED); }
            else if (c==']' || c=='}') { if (--depth<0) throw new IOException(BAD_FEED); }
            else if (c=='/' || c=='#' || c==39) throw new IOException(BAD_FEED);
        }
        if (quoted || depth!=0) throw new IOException(BAD_FEED);
    }

    static Candidate parseFeed(String source,String input) throws IOException {
        String text=input.trim();
        if (text.startsWith("\uFEFF")) text=text.substring(1).trim();
        if (text.isEmpty() || text.length()>MAX_FEED) throw new IOException(BAD_FEED);
        if (!text.startsWith("{") && !text.startsWith("[") && !text.contains("://")) {
            String base = text.replaceAll("[\\t\\r\\n ]","");
            byte[] decoded;
            try {
                if (base.indexOf('_')>=0 || base.indexOf('-')>=0) decoded=Base64.getUrlDecoder().decode(base);
                else decoded=Base64.getDecoder().decode(base);
            } catch (IllegalArgumentException invalid) { throw new IOException(BAD_FEED); }
            try { text=utf8(decoded).trim(); }
            finally { Arrays.fill(decoded,(byte)0); }
        }
        Candidate c = new Candidate(source);
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                checkNesting(text);
                JSONTokener parser = new JSONTokener(text);
                Object root = parser.nextValue();
                if (parser.nextClean()!=0) throw new JSONException("trailing data");
                JSONArray rows = root instanceof JSONObject ? ((JSONObject)root).getJSONArray("profiles") : (JSONArray)root;
                if (rows.length()>MAX_PROFILES) throw new IOException(BAD_FEED);
                for (int i=0;i<rows.length();i++) {
                    Object item=rows.get(i);
                    if (item instanceof String) c.add(((String)item).trim(),null);
                    else {
                        JSONObject row=(JSONObject)item;
                        Object url=row.get("url");
                        if (!(url instanceof String)) throw new IOException(BAD_FEED);
                        c.add(((String)url).trim(),row.optString("name",""));
                    }
                }
            } catch (JSONException | ClassCastException malformed) { throw new IOException(BAD_FEED); }
        } else {
            int rows=0;
            for (String line:text.split("\\r?\\n")) {
                line=line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (++rows>MAX_PROFILES) throw new IOException(BAD_FEED);
                c.add(line,null);
            }
        }
        if (c.entries.isEmpty()) throw new IOException("В подписке нет совместимых профилей. Сохранённый список не изменён.");
        return c;
    }
}
