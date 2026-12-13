package net.bebes.protocol.client;

public class NativeTextTest {
    public static void main(String[] args) {
        expect("Connected", NativeText.text("Подключено","en"));
        expect("已连接", NativeText.text("Подключено","zh"));
        expect("Подключено", NativeText.text("Подключено","ru"));
        expect("Протокол или параметры профиля не поддерживаются", NativeText.text("Unsupported profile or options","ru"));
        expect("14:01  TCP established · TLS error · timed out",NativeText.text("14:01  TCP установлен · ошибка TLS · истекло время ожидания","en"));
        expect("14:01  主 HTTPS 入口 · 128 字节分块",NativeText.text("14:01  Основной HTTPS-вход · блоки 128 Б","zh"));
        System.out.println("Native notices and activity log translations passed.");
    }
    private static void expect(String a,String b){if(!a.equals(b)) throw new AssertionError(b);}
}
