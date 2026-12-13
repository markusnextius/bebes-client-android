// Package hybrid runs standard TLS 1.3 inside an already-connected Android transport.
package hybrid

import (
	labtransport "bebes.local/labtransport"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"errors"
	"io"
	"net"
	"time"
)

// Stream is implemented by the owner of the already protected Android socket.
// Reads and writes may run on separate threads. Closing must unblock both.
type Stream interface {
	Receive(limit int) ([]byte, error)
	Send(data []byte) error
	Shutdown() error
}

type carrier struct{ stream Stream }

func (c carrier) Read(p []byte) (int, error) {
	if len(p) == 0 {
		return 0, nil
	}
	b, err := c.stream.Receive(len(p))
	if err != nil {
		return 0, err
	}
	if len(b) == 0 {
		return 0, io.EOF
	}
	if len(b) > len(p) {
		return 0, errors.New("oversized transport read")
	}
	return copy(p, b), nil
}
func (c carrier) Write(p []byte) (int, error) {
	if err := c.stream.Send(p); err != nil {
		return 0, err
	}
	return len(p), nil
}
func (c carrier) Close() error { return c.stream.Shutdown() }

type addr string

func (a addr) Network() string       { return "bebes" }
func (a addr) String() string        { return string(a) }
func (carrier) LocalAddr() net.Addr  { return addr("client") }
func (carrier) RemoteAddr() net.Addr { return addr("gateway") }

// The Java socket owns handshake, diagnostic and session timeouts.
func (carrier) SetDeadline(time.Time) error      { return errors.ErrUnsupported }
func (carrier) SetReadDeadline(time.Time) error  { return errors.ErrUnsupported }
func (carrier) SetWriteDeadline(time.Time) error { return errors.ErrUnsupported }

type Session struct{ conn *tls.Conn }

func open(c net.Conn, peer string, roots *x509.CertPool) (*Session, error) {
	if peer == "" {
		return nil, errors.New("missing gateway identity")
	}
	t := tls.Client(c, &tls.Config{ServerName: peer, RootCAs: roots, MinVersion: tls.VersionTLS13, MaxVersion: tls.VersionTLS13, CurvePreferences: []tls.CurveID{tls.X25519MLKEM768}})
	if err := t.Handshake(); err != nil {
		return nil, err
	}
	state := t.ConnectionState()
	if len(state.VerifiedChains) == 0 || state.Version != tls.VersionTLS13 || state.CurveID != tls.X25519MLKEM768 {
		return nil, errors.New("verified hybrid TLS required")
	}
	return &Session{t}, nil
}

// Open verifies the inner gateway using the Android trust anchors supplied by the caller.
func Open(stream Stream, peer string, rootsPEM []byte) (*Session, error) {
	return openStream(stream, peer, rootsPEM, false)
}

// OpenPadded runs the same verified inner TLS through a padding-capable HTTPS relay.
func OpenPadded(stream Stream, peer string, rootsPEM []byte) (*Session, error) {
	return openStream(stream, peer, rootsPEM, true)
}

func openStream(stream Stream, peer string, rootsPEM []byte, padded bool) (*Session, error) {
	if stream == nil {
		return nil, errors.New("missing transport")
	}
	roots := x509.NewCertPool()
	if !roots.AppendCertsFromPEM(rootsPEM) {
		return nil, errors.New("no Android trust anchors")
	}
	var conn net.Conn = carrier{stream}
	if padded {
		conn = labtransport.WithPadding(conn)
	}
	return open(conn, peer, roots)
}
func (s *Session) Receive(limit int) ([]byte, error) {
	if limit < 1 || limit > 65536 {
		return nil, errors.New("invalid read size")
	}
	b := make([]byte, limit)
	n, err := s.conn.Read(b)
	if n > 0 {
		return b[:n], nil
	}
	if errors.Is(err, io.EOF) {
		return nil, nil
	}
	return nil, err
}
func (s *Session) Send(data []byte) error { _, err := s.conn.Write(data); return err }
func (s *Session) PeerKey() string {
	hash := sha256.Sum256(s.conn.ConnectionState().PeerCertificates[0].RawSubjectPublicKeyInfo)
	return base64.RawStdEncoding.EncodeToString(hash[:])
}
func (s *Session) Group() string { return s.conn.ConnectionState().CurveID.String() }
