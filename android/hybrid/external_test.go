package hybrid

import (
	"encoding/base64"
	"github.com/xtls/xray-core/core"
	"strings"
	"testing"
)

func TestExternalFormats(t *testing.T) {
	id := "9d893b6b-8112-4c8f-aad6-26798cb70653"
	enc := func(s string) string { return base64.RawURLEncoding.EncodeToString([]byte(s)) }
	p := enc(strings.Repeat("x", 32))
	u := enc(strings.Repeat("y", 32))
	cases := []string{
		"vless://" + id + "@edge.example:443?security=tls&encryption=none&type=ws&path=%2Fstream",
		"trojan://not-a-real-password@edge.example:443",
		"vmess://" + enc(`{"add":"edge.example","port":"443","id":"`+id+`","tls":"tls","net":"tcp"}`),
		"hysteria2://example@edge.example:443?sni=edge.example",
		"ss://" + enc("aes-256-gcm:example") + "@edge.example:3388",
		"socks5://example:not-a-real-password@edge.example:1080",
		"wg://" + p + "@edge.example:51820?address=10.10.0.2%2F32&publickey=" + u,
	}
	for _, raw := range cases {
		proto := strings.Split(raw, ":")[0]
		t.Run(proto, func(t *testing.T) {
			s, e := parseExternal(raw, "192.0.2.10")
			if e != nil {
				t.Fatal(e)
			}
			cfg, e := makeConfig(s, false)
			if e != nil {
				t.Fatal(e)
			}
			engine, e := core.New(cfg)
			if e != nil {
				t.Fatal(e)
			}
			if e = engine.Start(); e != nil {
				t.Fatal(e)
			}
			engine.Close()
			desc, e := DescribeExternal(raw)
			if e != nil || !strings.Contains(desc, "|edge.example|") || strings.Contains(desc, "password") {
				t.Fatalf("invalid public summary for %s", proto)
			}
		})
	}
	for _, raw := range []string{"file:///home/test", "trojan://foo@edge.example:443?allowInsecure=1", "ssh://user@example.com:22", "vless://bad@host.example:443", "socks://127.0.0.1:1080", "wg://a@host.test:123", "ss://hello@host.test:443", "hy2://abc@edge.example:443?obfs=unsupported", "trojan://pass@edge.example:443?sni=one&sni=two"} {
		if _, e := DescribeExternal(raw); e == nil {
			t.Error("accepted invalid option")
		}
	}
}
