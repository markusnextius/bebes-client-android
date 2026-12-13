package hybrid

import (
	lab "bebes.local/labtransport"
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"golang.org/x/net/quic"
	"io"
	"net"
	"os"
	"strconv"
	"syscall"
	"time"
)

// The caller supplies an already network-bound, VPN-protected UDP descriptor.
type LabSession struct {
	endpoint *lab.Endpoint
	conn     *lab.Conn
}

func OpenQUIC(fd int, ip string, port int, peer string, token, rootsPEM []byte) (*LabSession, error) {
	roots := x509.NewCertPool()
	if net.ParseIP(ip) == nil || port < 1 || port > 65535 || peer == "" || len(token) != 32 || !roots.AppendCertsFromPEM(rootsPEM) {
		return nil, errors.New("invalid UDP endpoint")
	}
	pc, err := androidPacketConn(fd)
	if err != nil {
		return nil, err
	}
	ep, err := lab.NewEndpoint(pc, nil)
	if err != nil {
		pc.Close()
		return nil, err
	}
	c, err := ep.DialMobile(context.Background(), net.JoinHostPort(ip, strconv.Itoa(port)), &tls.Config{RootCAs: roots, ServerName: peer}, token)
	if err != nil {
		ep.Close()
		return nil, err
	}
	return &LabSession{ep, c}, nil
}
func (s *LabSession) Close() { s.conn.Close(); s.endpoint.Close() }
func (s *LabSession) ReadTimeout(ms int) {
	var t time.Time
	if ms > 0 {
		t = time.Now().Add(time.Duration(ms) * time.Millisecond)
	}
	s.conn.SetReadDeadline(t)
}
func (s *LabSession) Receive(limit int) ([]byte, error) {
	if limit < 1 || limit > 65536 {
		return nil, errors.New("invalid read size")
	}
	b := make([]byte, limit)
	n, e := s.conn.Read(b)
	if n > 0 {
		return b[:n], nil
	}
	if errors.Is(e, io.EOF) {
		return nil, nil
	}
	return nil, e
}
func (s *LabSession) Send(data []byte) error { _, e := s.conn.Write(data); return e }

func androidPacketConn(fd int) (net.PacketConn, error) {
	dup, err := syscall.Dup(fd)
	if err != nil {
		return nil, err
	}
	f := os.NewFile(uintptr(dup), "protected-udp")
	pc, err := net.FilePacketConn(f)
	f.Close()
	if err != nil {
		return nil, err
	}

	return pc, nil
}
func CheckLocalSocket(fd int) error {
	pc, err := androidPacketConn(fd)
	if err != nil {
		return err
	}
	return lab.CheckSocket(pc)
}

// A certificate-verified reachability check. This never sends VPN credentials or application data.
func ProbeUDP(fd int, ip string, peer string, rootsPEM []byte) (string, error) {
	roots := x509.NewCertPool()
	if net.ParseIP(ip) == nil || peer == "" || !roots.AppendCertsFromPEM(rootsPEM) {
		return "", errors.New("invalid UDP probe")
	}
	pc, err := androidPacketConn(fd)
	if err != nil {
		return "", err
	}
	ep, err := quic.NewEndpoint(pc, nil)
	if err != nil {
		pc.Close()
		return "", err
	}
	defer func() { ctx, stop := context.WithCancel(context.Background()); stop(); ep.Close(ctx) }()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	t := &tls.Config{RootCAs: roots, ServerName: peer, MinVersion: tls.VersionTLS13, NextProtos: []string{"h3"}, CurvePreferences: []tls.CurveID{tls.X25519MLKEM768, tls.X25519}}
	start := time.Now()
	c, err := ep.Dial(ctx, "udp", net.JoinHostPort(ip, "443"), &quic.Config{TLSConfig: t})
	if err != nil {
		return "", err
	}
	defer c.Abort(nil)
	st := c.ConnectionState()
	if len(st.VerifiedChains) == 0 || st.NegotiatedProtocol != "h3" {
		return "", errors.New("unverified QUIC endpoint")
	}
	return fmt.Sprintf("QUIC/UDP · %s · %d мс", st.CurveID, time.Since(start).Milliseconds()), nil
}
