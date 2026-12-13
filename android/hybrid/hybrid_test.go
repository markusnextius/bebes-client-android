package hybrid

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/pem"
	"io"
	"math/big"
	"net"
	"testing"
	"time"
)

type testStream struct{ net.Conn }

func (s testStream) Receive(n int) ([]byte, error) {
	p := make([]byte, n)
	k, e := s.Read(p)
	return p[:k], e
}
func (s testStream) Send(p []byte) error { _, e := s.Write(p); return e }
func (s testStream) Shutdown() error     { return s.Close() }

func TestStrictNegotiation(t *testing.T) {
	key, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		t.Fatal(e)
	}
	now := time.Now()
	cert := &x509.Certificate{SerialNumber: big.NewInt(2), DNSNames: []string{"pilot.test"}, NotBefore: now.Add(-time.Hour), NotAfter: now.Add(time.Hour), KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	der, e := x509.CreateCertificate(rand.Reader, cert, cert, &key.PublicKey, key)
	if e != nil {
		t.Fatal(e)
	}
	roots := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	for _, c := range []struct {
		name, peer string
		curve      tls.CurveID
		ok         bool
	}{
		{"hybrid", "pilot.test", tls.X25519MLKEM768, true}, {"classical-only", "pilot.test", tls.X25519, false}, {"wrong-server", "other.test", tls.X25519MLKEM768, false},
	} {
		t.Run(c.name, func(t *testing.T) {
			a, b := net.Pipe()
			defer a.Close()
			defer b.Close()
			a.SetDeadline(time.Now().Add(4 * time.Second))
			b.SetDeadline(time.Now().Add(4 * time.Second))
			server := tls.Server(b, &tls.Config{Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}}, MinVersion: tls.VersionTLS13, CurvePreferences: []tls.CurveID{c.curve}})
			done := make(chan error, 1)
			go func() {
				err := server.Handshake()
				if err == nil {
					p := make([]byte, 4)
					_, err = io.ReadFull(server, p)
					if err == nil {
						_, err = server.Write(p)
					}
				}
				done <- err
			}()
			session, err := Open(testStream{a}, c.peer, roots)
			if !c.ok {
				if err == nil {
					t.Fatal("accepted invalid session")
				}
				a.Close()
				<-done
				return
			}
			if err != nil || session.Group() != "X25519MLKEM768" {
				t.Fatalf("handshake: %v", err)
			}
			packet := []byte{0, 255, 1, 8}
			if err = session.Send(packet); err != nil {
				t.Fatal(err)
			}
			p, err := session.Receive(512)
			if err != nil || !bytes.Equal(p, packet) {
				t.Fatalf("data: %v", err)
			}
			if err = <-done; err != nil {
				t.Fatal(err)
			}
		})
	}
}
