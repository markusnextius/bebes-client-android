package net.bebes.protocol.client;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;

/** Extra key continuity after ordinary CA and hostname verification. Only public key hashes are saved. */
final class PeerKeys {
    static final class Changed extends IOException {
        Changed() { super("Изменился ключ PQ-шлюза. Подключение остановлено."); }
    }
    static boolean matches(String stored, String presented) {
        return presented != null && !presented.isEmpty() && (stored == null || stored.equals(presented));
    }
    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("lab-peer-keys",Context.MODE_PRIVATE);
    }
    static synchronized boolean known(Context context,String name) { return name!=null && store(context).contains(name); }
    static synchronized void requireKnown(Context context,String name,String actual) throws IOException {
        String expected=store(context).getString(name,null);
        if(expected==null || !expected.equals(actual)) throw new Changed();
    }
    static synchronized void verify(Context context, String name, String hash, boolean remember) throws IOException {
        SharedPreferences prefs = store(context);
        String previous = prefs.getString(name,null);
        if (!matches(previous,hash)) throw new Changed();
        if (remember && previous == null && !prefs.edit().putString(name,hash).commit())
            throw new IOException("Не удалось сохранить ключ PQ-шлюза");
    }
    static synchronized void forget(Context context, String peer) throws IOException {
        if (!store(context).edit().remove(peer).commit()) throw new IOException("Не удалось сбросить ключ");
    }
}
