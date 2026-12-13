package hybrid

import (
	"context"
	"io"
	"net"
	"strconv"
	"testing"
	"time"

	xnet "github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/core"
)

type testSocketGuard struct{}

func (testSocketGuard) ProtectFD(fd int) bool { return fd >= 0 }

// The loopback server implements only an unauthenticated SOCKS5 handshake and
// an echo. It has no forwarding capability, DNS access or external upstream.
func TestLocalSocksRoundTrip(t *testing.T) {
	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		c, e := ln.Accept()
		if e != nil {
			return
		}
		defer c.Close()
		c.SetDeadline(time.Now().Add(4 * time.Second))
		b := make([]byte, 260)
		if _, e = io.ReadFull(c, b[:2]); e != nil || b[0] != 5 {
			return
		}
		n := int(b[1])
		if _, e = io.ReadFull(c, b[:n]); e != nil {
			return
		}
		if _, e = c.Write([]byte{5, 0}); e != nil {
			return
		}
		if _, e = io.ReadFull(c, b[:10]); e != nil || b[0] != 5 || b[1] != 1 || b[3] != 1 || !net.IP(b[4:8]).Equal(net.ParseIP("192.0.2.1")) {
			return
		}
		if _, e = c.Write([]byte{5, 0, 0, 1, 127, 0, 0, 1, 1, 1}); e != nil {
			return
		}
		if _, e = io.ReadFull(c, b[:5]); e == nil {
			c.Write(b[:5])
		}
	}()
	s, err := parseExternal("socks5://edge.example:"+strconv.Itoa(ln.Addr().(*net.TCPAddr).Port), "")
	if err != nil {
		t.Fatal(err)
	}
	// Substitute the in-process fixture only after the regular input validator.
	s.outbound["settings"].(jsonMap)["servers"].([]any)[0].(jsonMap)["address"] = "127.0.0.1"
	cfg, err := makeConfig(s, false)
	if err != nil {
		t.Fatal(err)
	}
	if !foreignMu.TryLock() {
		t.Fatal("busy")
	}
	defer foreignMu.Unlock()
	owner.Store(&guarded{testSocketGuard{}})
	defer owner.Store(nil)
	engine, err := core.New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	defer engine.Close()
	if err = engine.Start(); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	c, err := core.Dial(ctx, engine, xnet.TCPDestination(xnet.IPAddress(net.ParseIP("192.0.2.1")), 443))
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	if _, err = c.Write([]byte("Bebes")); err != nil {
		t.Fatal(err)
	}
	b := make([]byte, 5)
	if _, err = io.ReadFull(c, b); err != nil || string(b) != "Bebes" {
		t.Fatal("local round trip failed", err)
	}
}
