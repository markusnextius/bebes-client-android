package hybrid

// Only locally constructed outbound settings reach the engine. A subscription
// must never be able to create listeners, supply file paths or override trust.
import (
	"context"
	"crypto/tls"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net"
	"net/url"
	"os"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/google/uuid"
	_ "github.com/xtls/xray-core/app/dispatcher"
	_ "github.com/xtls/xray-core/app/log"
	_ "github.com/xtls/xray-core/app/proxyman/inbound"
	_ "github.com/xtls/xray-core/app/proxyman/outbound"
	xnet "github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/platform"
	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/infra/conf"
	_ "github.com/xtls/xray-core/proxy/hysteria"
	_ "github.com/xtls/xray-core/proxy/shadowsocks"
	_ "github.com/xtls/xray-core/proxy/socks"
	_ "github.com/xtls/xray-core/proxy/trojan"
	_ "github.com/xtls/xray-core/proxy/tun"
	_ "github.com/xtls/xray-core/proxy/vless/outbound"
	_ "github.com/xtls/xray-core/proxy/vmess/outbound"
	_ "github.com/xtls/xray-core/proxy/wireguard"
	"github.com/xtls/xray-core/transport/internet"
	_ "github.com/xtls/xray-core/transport/internet/grpc"
	_ "github.com/xtls/xray-core/transport/internet/hysteria"
	_ "github.com/xtls/xray-core/transport/internet/tcp"
	_ "github.com/xtls/xray-core/transport/internet/tls"
	_ "github.com/xtls/xray-core/transport/internet/udp"
	_ "github.com/xtls/xray-core/transport/internet/websocket"
)

type jsonMap = map[string]any

var badProfile = errors.New("unsupported profile or options")
var hostPattern = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9.-]{0,251}[a-zA-Z0-9]$`)

func validServer(s string) bool {
	if ip := net.ParseIP(s); ip != nil {
		return !ip.IsUnspecified() && !ip.IsLoopback() && !ip.IsMulticast() && !ip.IsLinkLocalUnicast()
	}
	return hostPattern.MatchString(s) && !strings.EqualFold(s, "localhost") && !strings.Contains(s, "..")
}
func decode64(s string) string {
	for _, enc := range []*base64.Encoding{base64.RawStdEncoding, base64.RawURLEncoding} {
		b, err := enc.DecodeString(strings.TrimRight(s, "="))
		if err == nil {
			return string(b)
		}
	}
	return ""
}

type endpointSpec struct {
	label, host string
	port        int
	outbound    jsonMap
}

func vmessURL(raw string) (string, error) {
	var a map[string]any
	if json.Unmarshal([]byte(decode64(raw)), &a) != nil {
		return "", badProfile
	}
	get := func(key string) string {
		switch v := a[key].(type) {
		case string:
			return v
		case float64:
			return strconv.FormatFloat(v, 'f', -1, 64)
		}
		return ""
	}
	if get("aid") != "" && get("aid") != "0" || get("type") != "" && get("type") != "none" || get("allowInsecure") == "1" || a["allowInsecure"] == true {
		return "", badProfile
	}
	q := url.Values{"type": {get("net")}, "security": {get("tls")}, "sni": {get("sni")}, "host": {get("host")}, "path": {get("path")}, "scy": {get("scy")}}
	u := url.URL{Scheme: "vmess", User: url.User(get("id")), Host: net.JoinHostPort(get("add"), get("port")), RawQuery: q.Encode()}
	return u.String(), nil
}
func parseExternal(raw, ip string) (endpointSpec, error) {
	var empty endpointSpec
	if len(raw) > 8192 || strings.ContainsAny(raw, "\x00\r\n") {
		return empty, badProfile
	}
	if strings.HasPrefix(raw, "vmess://") && !strings.Contains(raw, "@") {
		var err error
		raw, err = vmessURL(strings.TrimPrefix(raw, "vmess://"))
		if err != nil {
			return empty, err
		}
	}
	if strings.HasPrefix(raw, "ss://") && !strings.Contains(raw, "@") {
		decoded := decode64(strings.Split(strings.TrimPrefix(raw, "ss://"), "#")[0])
		methodPass, server, ok := strings.Cut(decoded, "@")
		if !ok {
			return empty, badProfile
		}
		raw = "ss://" + base64.RawURLEncoding.EncodeToString([]byte(methodPass)) + "@" + server
	}
	u, err := url.Parse(raw)
	if err != nil || !validServer(u.Hostname()) || (u.Path != "" && u.Path != "/") {
		return empty, badProfile
	}
	port, err := strconv.Atoi(u.Port())
	if err != nil || port < 1 || port > 65535 {
		return empty, badProfile
	}
	q, err := url.ParseQuery(u.RawQuery)
	if err != nil {
		return empty, badProfile
	}
	for k, items := range q {
		if len(items) != 1 || strings.ContainsAny(items[0], "\r\n\x00") {
			return empty, badProfile
		}
		switch k {
		case "security", "type", "sni", "host", "path", "serviceName", "encryption", "scy", "alpn", "peer", "address", "publickey", "presharedkey", "mtu":
		case "insecure", "allowInsecure":
			if items[0] != "0" && items[0] != "false" {
				return empty, badProfile
			}
		default:
			return empty, badProfile
		}
	}
	server := u.Hostname()
	if ip != "" {
		if net.ParseIP(ip) == nil || !validServer(ip) {
			return empty, badProfile
		}
		server = ip
	}
	label := u.Scheme
	name := u.User.Username()
	pass, hasPass := u.User.Password()
	if name == "" && label != "socks" && label != "socks5" {
		return empty, badProfile
	}
	if strings.ContainsAny(name+pass, "\r\n\x00") {
		return empty, badProfile
	}
	address := jsonMap{"address": server, "port": port}
	settings := jsonMap{"servers": []any{address}}
	proto := label
	security := q.Get("security")
	network := q.Get("type")
	if network == "" {
		network = "tcp"
	}
	if network != "tcp" && network != "ws" && network != "grpc" {
		return empty, badProfile
	}
	stream := jsonMap{"network": network}
	switch label {
	case "vless", "vmess":
		id, e := uuid.Parse(name)
		if e != nil || id == uuid.Nil || hasPass {
			return empty, badProfile
		}
		user := jsonMap{"id": id.String()}
		if label == "vless" {
			if security != "tls" || q.Get("encryption") != "" && q.Get("encryption") != "none" {
				return empty, badProfile
			}
			user["encryption"] = "none"
			label = "VLESS"
		} else {
			method := q.Get("scy")
			if method == "" {
				method = "auto"
			}
			switch method {
			case "auto", "aes-128-gcm", "chacha20-poly1305":
			default:
				return empty, badProfile
			}
			user["security"] = method
			label = "VMess"
		}
		address["users"] = []any{user}
		settings = jsonMap{"vnext": []any{address}}
	case "trojan":
		if hasPass || security != "" && security != "tls" {
			return empty, badProfile
		}
		label = "Trojan"
		security = "tls"
		address["password"] = name
	case "hysteria2", "hy2":
		if security != "" && security != "tls" || network != "tcp" {
			return empty, badProfile
		}
		if hasPass {
			name += ":" + pass
		}
		proto = "hysteria"
		label = "Hysteria 2"
		security = "tls"
		settings = address
		settings["version"] = 2
		stream["network"] = "hysteria"
		stream["hysteriaSettings"] = jsonMap{"version": 2, "auth": name}
	case "socks5", "socks":
		if network != "tcp" || security != "" {
			return empty, badProfile
		}
		proto = "socks"
		label = "SOCKS5"
		if name != "" && !hasPass {
			name, pass, hasPass = strings.Cut(decode64(name), ":")
		}
		if u.User != nil && (!hasPass || name == "" || pass == "") {
			return empty, badProfile
		}
		if hasPass {
			address["users"] = []any{jsonMap{"user": name, "pass": pass}}
		}
	case "ss":
		if network != "tcp" || security != "" {
			return empty, badProfile
		}
		proto = "shadowsocks"
		label = "Shadowsocks"
		if !hasPass {
			name, pass, hasPass = strings.Cut(decode64(name), ":")
		}
		if !hasPass || pass == "" {
			return empty, badProfile
		}
		switch name {
		case "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305":
		default:
			return empty, badProfile
		}
		address["method"] = name
		address["password"] = pass
	case "wireguard", "wg":
		if network != "tcp" || security != "" || hasPass {
			return empty, badProfile
		}
		proto = "wireguard"
		label = "WireGuard"
		pub, psk := q.Get("publickey"), q.Get("presharedkey")
		if len(decode64(name)) != 32 || len(decode64(pub)) != 32 || psk != "" && len(decode64(psk)) != 32 {
			return empty, badProfile
		}
		v, _, e := net.ParseCIDR(q.Get("address"))
		if e != nil || v.To4() == nil {
			return empty, badProfile
		}
		peer := jsonMap{"endpoint": net.JoinHostPort(server, u.Port()), "publicKey": pub, "allowedIPs": []string{"0.0.0.0/0"}}
		if psk != "" {
			peer["preSharedKey"] = psk
		}
		mtu := 1280
		if q.Get("mtu") != "" {
			mtu, err = strconv.Atoi(q.Get("mtu"))
			if err != nil || mtu < 1280 || mtu > 1500 {
				return empty, badProfile
			}
		}
		settings = jsonMap{"address": []string{v.String() + "/32"}, "mtu": mtu, "noKernelTun": true, "secretKey": name, "peers": []any{peer}}
	default:
		return empty, badProfile
	}
	if security == "tls" {
		sni := q.Get("sni")
		if sni == "" {
			sni = q.Get("peer")
		}
		if sni == "" {
			sni = u.Hostname()
		}
		if !validServer(sni) {
			return empty, badProfile
		}
		ts := jsonMap{"serverName": sni}
		if q.Get("alpn") != "" {
			ts["alpn"] = strings.Split(q.Get("alpn"), ",")
		}
		stream["security"] = "tls"
		stream["tlsSettings"] = ts
	} else if security != "" && security != "none" {
		return empty, badProfile
	}
	if network == "ws" {
		host := q.Get("host")
		if host == "" {
			host = u.Hostname()
		}
		if !validServer(host) {
			return empty, badProfile
		}
		stream["wsSettings"] = jsonMap{"host": host, "path": q.Get("path")}
	}
	if network == "grpc" {
		stream["grpcSettings"] = jsonMap{"serviceName": q.Get("serviceName")}
	}
	return endpointSpec{label, u.Hostname(), port, jsonMap{"protocol": proto, "settings": settings, "streamSettings": stream}}, nil
}

func makeConfig(s endpointSpec, tunnel bool) (cfg *core.Config, err error) {
	defer func() {
		if recover() != nil {
			cfg = nil
			err = badProfile
		}
	}()
	cfgMap := jsonMap{"log": jsonMap{"loglevel": "none"}, "outbounds": []any{s.outbound}}
	if tunnel {
		cfgMap["inbounds"] = []any{jsonMap{"protocol": "tun", "settings": jsonMap{"name": "bebes", "MTU": 1280}}}
	}
	raw, e := json.Marshal(cfgMap)
	if e != nil {
		return nil, badProfile
	}
	var spec conf.Config
	if json.Unmarshal(raw, &spec) != nil {
		return nil, badProfile
	}
	cfg, err = spec.Build()
	if err != nil {
		return nil, badProfile
	}
	return cfg, nil
}

// DescribeExternal returns only non-secret fields. Never expose a raw config
// or a downstream parser error to the WebView, analytics or Android logs.
func DescribeExternal(raw string) (string, error) {
	s, err := parseExternal(raw, "")
	if err != nil {
		return "", badProfile
	}
	if _, err = makeConfig(s, true); err != nil {
		return "", badProfile
	}
	return s.label + "|" + s.host + "|" + strconv.Itoa(s.port), nil
}

type SocketGuard interface{ ProtectFD(fd int) bool }
type guarded struct{ guard SocketGuard }

var owner atomic.Pointer[guarded]
var foreignMu sync.Mutex
var controllerFailure error

func init() {
	protect := func(_, _ string, raw syscall.RawConn) error {
		g := owner.Load()
		if g == nil {
			return badProfile
		}
		ok := false
		if e := raw.Control(func(fd uintptr) { ok = g.guard.ProtectFD(int(fd)) }); e != nil || !ok {
			return badProfile
		}
		return nil
	}
	controllerFailure = internet.RegisterDialerController(protect)
	if controllerFailure == nil {
		controllerFailure = internet.RegisterListenerController(protect)
	}
}

type ExternalSession struct {
	instance *core.Instance
	once     sync.Once
}

func StartExternal(raw, ip string, fd int, guard SocketGuard) (session *ExternalSession, err error) {
	if guard == nil || fd < 0 || controllerFailure != nil || !foreignMu.TryLock() {
		return nil, badProfile
	}
	var engine *core.Instance
	defer func() {
		if recover() != nil {
			session = nil
			err = badProfile
		}
		if session == nil {
			if engine != nil {
				engine.Close()
			}
			owner.Store(nil)
			foreignMu.Unlock()
		}
	}()
	s, e := parseExternal(raw, ip)
	if e != nil {
		return nil, badProfile
	}
	cfg, e := makeConfig(s, true)
	if e != nil {
		return nil, badProfile
	}
	if os.Setenv(platform.TunFdKey, strconv.Itoa(fd)) != nil {
		return nil, badProfile
	}
	defer os.Unsetenv(platform.TunFdKey)
	owner.Store(&guarded{guard})
	engine, e = core.New(cfg)
	if e != nil || engine.Start() != nil {
		return nil, badProfile
	}
	return &ExternalSession{instance: engine}, nil
}

// Check a real TLS handshake through the selected outbound before reporting
// that the connection is up. No page, user identifiers or credentials are sent.
func (s *ExternalSession) Check() error {
	ctx, cancel := context.WithTimeout(context.Background(), 9*time.Second)
	defer cancel()
	conn, err := core.Dial(ctx, s.instance, xnet.TCPDestination(xnet.IPAddress(net.ParseIP("1.1.1.1")), 443))
	if err != nil {
		return badProfile
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(8 * time.Second))
	c := tls.Client(conn, &tls.Config{ServerName: "one.one.one.one", MinVersion: tls.VersionTLS12})
	if c.HandshakeContext(ctx) != nil {
		return badProfile
	}
	return nil
}
func (s *ExternalSession) Close() {
	s.once.Do(func() { defer foreignMu.Unlock(); defer owner.Store(nil); s.instance.Close() })
}
