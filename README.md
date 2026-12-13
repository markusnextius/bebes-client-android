# Bebes Client for Android

**[Download the Android APK · 0.4.0 beta 1](https://github.com/markusnextius/bebes-client-android/releases/download/v0.4.0-beta.1/Bebes-Client-0.4.0.apk)** · [Release notes, checksums and signing certificate fingerprint](https://github.com/markusnextius/bebes-client-android/releases/tag/v0.4.0-beta.1) · [Bebes Protocol](https://github.com/markusnextius/bebes-protocol/releases/tag/v0.4.0-beta.1)

| Language | Add your HTTPS subscription | Illustrated guide |
| --- | --- | --- |
| English | Profiles → Add → Subscription | [English PDF](https://github.com/markusnextius/bebes-client-android/releases/download/v0.4.0-beta.1/Bebes-Client-Android-EN.pdf) |
| Русский | Профили → Добавить → Подписка | [Инструкция в PDF](https://github.com/markusnextius/bebes-client-android/releases/download/v0.4.0-beta.1/Bebes-Client-Android-RU.pdf) |
| 简体中文 | 配置 → 添加 → 订阅 | [中文指南 PDF](https://github.com/markusnextius/bebes-client-android/releases/download/v0.4.0-beta.1/Bebes-Client-Android-ZH.pdf) |

The APK does not contain a subscription. Get a personal link from a provider you trust. Keep links and QR codes private. The public package installs separately from the early development build.

Android 10 or later. This source preview contains a subscription guide in English, Russian and Simplified Chinese. Choose a language on first launch or change it in Settings. On the Connection screen, select Guide.

Bebes/1 is recommended. Add a profile under Profiles → Add, or choose Subscription for an HTTPS feed. The app stores one subscription, plus separate local profiles. Each provider is responsible for issuing, rotating and revoking its own credentials. Treat URLs and QR codes as passwords.

## Import scope

| Profile | Supported subset |
| --- | --- |
| Bebes/1 | Individual invitations and HTTPS feeds |
| VLESS | UUID and TLS, TCP, WebSocket or gRPC |
| VMess | Modern UUID, zero alterId, supported AEAD modes |
| Trojan | Password with TLS |
| Hysteria 2 | hy2 or hysteria2 with TLS, single port |
| Shadowsocks | SIP002 with AES-GCM or ChaCha20-IETF-Poly1305 |
| SOCKS5 | TCP and UDP-capable servers. SOCKS5 alone has no encryption |
| WireGuard | One peer with an IPv4 address, full IPv4 AllowedIPs and no scripts or custom DNS |

JSON accepts a profile object with a url field and optional name, or a subscription list of links. Arbitrary core configuration files are rejected. SSH and AmneziaWG profiles are not implemented. Unsupported profiles in a mixed subscription can be skipped. Check the preview and provider address before accepting. A parse test is not a network interoperability guarantee.

## Build

Use a patched Go toolchain (tested with 1.26.12), JDK 17, Android SDK 36, Build Tools 35, NDK 27 and the matching golang.org/x/mobile tools. Export JAVA_HOME, ANDROID_HOME and ANDROID_NDK_HOME. Run `sh android/build-debug.sh` from the root. A local development signature cannot update the public channel.

Use a separate release keystore with alias bebes-release for your own distribution. Keep it outside the checkout. The release channel requires BEBES_CHANNEL=release, BEBES_APK_OUTPUT, BEBES_RELEASE_KEY and BEBES_PASSWORD_FILE (path to a local password file). Set your own application identifier and brand for a fork.

The build uses temporary copies of x/net to advertise the QUIC idle timeout when needed and anet to keep its interface caches private on Android. Original module hashes are pinned in go.sum.

## Privacy and tests

Profile secrets stay in encrypted application storage. A trusted provider receives a subscription request on import or refresh. The speed test sends traffic to Cloudflare on demand. Third-party profiles check reachability via a TLS handshake to one.one.one.one through the chosen outbound. Test traffic is not zero. The gateway operator can see destination metadata. Use end-to-end TLS for sensitive applications.

The Android project uses Xray-core under MPL 2.0. See android/assets/licenses/Modules.txt and android/assets/qr for the component notices and corresponding source references. Original Bebes code is available under Apache-2.0.

The [Xray-core source at the revision used by this build](https://github.com/XTLS/Xray-core/tree/50231eaff98c) is available under MPL 2.0. The dependency list and build-time adjustments are recorded in the source tree.
