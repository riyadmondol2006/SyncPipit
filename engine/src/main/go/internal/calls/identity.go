package calls

import (
	"bufio"
	"context"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/http"
	"slices"
	"strings"
	"sync/atomic"
	"time"

	"github.com/cloudsoda/go-smb2"
	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/fs/config/obscure"
	"github.com/rclone/rclone/fs/fshttp"
	"github.com/rclone/rclone/fs/rc"
	"golang.org/x/crypto/ssh"
)

// Settings that hold the certificate a user chose to trust for a server that has
// no publicly valid one. rclone itself can only add certificate authorities, which
// is not enough: the certificate of a typical NAS does not even name its address.
const (
	keyTLSHost = "syncpipit_tls_host" // host:port
	keyTLSPin  = "syncpipit_tls_pin"  // SHA-256 of the certificate, hex
)

func init() {
	add("probe-tls", "Look at the certificate of a server.",
		`Parameters: address (host:port), starttls ("ftp" for explicit FTPS).
Returns trusted, reason, sha256, subject, notAfter (ms).`, rcProbeTLS)
	add("probe-ssh", "Look at the host key of an SSH server.",
		`Parameters: address (host:port), known (host_keys value, optional).
Returns key (in host_keys format), fingerprint, matches.`, rcProbeSSH)
	add("probe-smb", "Tell whether an SMB server encrypts the connection.",
		"Parameters: name (remote), share. Returns encrypted.", rcProbeSMB)
}

// installIdentityChecks makes every HTTPS and FTPS connection accept either a publicly
// valid certificate or the exact one pinned for that server.
//
// rclone copies http.DefaultTransport for each connection pool it makes. HTTP/1.1 is
// offered alone because some backends switch HTTP/2 off, which a dialer cannot see.
func installIdentityChecks(ctx context.Context) {
	http.DefaultTransport.(*http.Transport).DialTLSContext = func(reqCtx context.Context, network, addr string) (net.Conn, error) {
		return dialTLS(reqCtx, fshttp.NewDialer(ctx), network, addr)
	}
	// The FTP backend clones this one config and sets ServerName to its host.
	fshttp.NewTransport(ctx).TLSClientConfig = &tls.Config{
		InsecureSkipVerify: true, // replaced by VerifyConnection
		VerifyConnection:   func(cs tls.ConnectionState) error { return verifyPeer(cs.ServerName, "", cs.PeerCertificates) },
	}
}

func dialTLS(ctx context.Context, dialer *fshttp.Dialer, network, addr string) (net.Conn, error) {
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, err
	}
	raw, err := dialer.DialContext(ctx, network, addr)
	if err != nil {
		return nil, err
	}
	conn := tls.Client(raw, &tls.Config{
		ServerName:         host,
		NextProtos:         []string{"http/1.1"},
		InsecureSkipVerify: true, // replaced by VerifyConnection
		VerifyConnection:   func(cs tls.ConnectionState) error { return verifyPeer(host, addr, cs.PeerCertificates) },
	})
	ctx, cancel := context.WithTimeout(ctx, dialer.Timeout)
	defer cancel()
	if err = conn.HandshakeContext(ctx); err != nil {
		_ = raw.Close()
		return nil, err
	}
	return conn, nil
}

func fingerprint(cert *x509.Certificate) string {
	sum := sha256.Sum256(cert.Raw)
	return hex.EncodeToString(sum[:])
}

// pinsFor returns the certificates trusted for a server. addr is empty for FTP, where
// only the host name is known, and that only when it is not an IP address.
func pinsFor(host, addr string) (pins []string) {
	data := config.LoadedData()
	for _, section := range data.GetSectionList() {
		pin, ok := data.GetValue(section, keyTLSPin)
		if !ok || pin == "" {
			continue
		}
		pinnedAddr, _ := data.GetValue(section, keyTLSHost)
		pinnedHost, _, err := net.SplitHostPort(pinnedAddr)
		if err != nil {
			continue
		}
		var match bool
		switch {
		case addr != "":
			match = strings.EqualFold(pinnedAddr, addr)
		case host != "":
			match = strings.EqualFold(pinnedHost, host)
		default:
			match = net.ParseIP(pinnedHost) != nil
		}
		if match {
			pins = append(pins, pin)
		}
	}
	return pins
}

func verifyPublic(host string, chain []*x509.Certificate) error {
	if len(chain) == 0 {
		return errors.New("tls: server sent no certificate")
	}
	if host == "" {
		return errors.New("tls: failed to verify certificate: x509: the server is addressed by IP and its certificate is not one you trusted")
	}
	opts := x509.VerifyOptions{DNSName: host, Intermediates: x509.NewCertPool()}
	for _, cert := range chain[1:] {
		opts.Intermediates.AddCert(cert)
	}
	if _, err := chain[0].Verify(opts); err != nil {
		return fmt.Errorf("tls: failed to verify certificate: %w", err)
	}
	return nil
}

func verifyPeer(host, addr string, chain []*x509.Certificate) error {
	err := verifyPublic(host, chain)
	if err == nil || len(chain) == 0 {
		return err
	}
	pins := pinsFor(host, addr)
	if slices.Contains(pins, fingerprint(chain[0])) {
		return nil
	}
	if len(pins) > 0 {
		return fmt.Errorf("tls: failed to verify certificate: x509: the server's certificate changed since you trusted it, now SHA-256 %s", fingerprint(chain[0]))
	}
	return err
}

func rcProbeTLS(ctx context.Context, in rc.Params) (rc.Params, error) {
	addr, err := in.GetString("address")
	if err != nil {
		return nil, err
	}
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, err
	}
	startTLS, _ := in.GetString("starttls")
	dialer := fshttp.NewDialer(ctx)
	raw, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return nil, err
	}
	defer func() { _ = raw.Close() }()
	if startTLS == "ftp" {
		// A server that expects TLS from the start waits for us as we wait for its greeting.
		_ = raw.SetDeadline(time.Now().Add(15 * time.Second))
		if err = ftpAuthTLS(raw); err != nil {
			return nil, err
		}
		_ = raw.SetDeadline(time.Time{})
	}
	var chain []*x509.Certificate
	conn := tls.Client(raw, &tls.Config{
		ServerName:         host,
		InsecureSkipVerify: true, // nothing is sent; the certificate is only looked at
		VerifyConnection: func(cs tls.ConnectionState) error {
			chain = cs.PeerCertificates
			return nil
		},
	})
	ctx, cancel := context.WithTimeout(ctx, dialer.Timeout)
	defer cancel()
	if err = conn.HandshakeContext(ctx); err != nil {
		return nil, err
	}
	if len(chain) == 0 {
		return nil, errors.New("tls: server sent no certificate")
	}
	out := rc.Params{
		"trusted":  true,
		"reason":   "",
		"sha256":   fingerprint(chain[0]),
		"subject":  chain[0].Subject.String(),
		"notAfter": chain[0].NotAfter.UnixMilli(),
	}
	if err = verifyPublic(host, chain); err != nil {
		out["trusted"], out["reason"] = false, err.Error()
	}
	return out, nil
}

// ftpAuthTLS asks a plain FTP connection to switch to TLS (RFC 4217).
func ftpAuthTLS(conn net.Conn) error {
	r := bufio.NewReader(conn)
	reply := func() (string, error) {
		for {
			line, err := r.ReadString('\n')
			if err != nil {
				return "", fmt.Errorf("ftp: no answer from server: %w", err)
			}
			if len(line) >= 4 && line[3] == ' ' {
				return strings.TrimSpace(line), nil
			}
		}
	}
	if _, err := reply(); err != nil {
		return err
	}
	if _, err := conn.Write([]byte("AUTH TLS\r\n")); err != nil {
		return err
	}
	line, err := reply()
	if err != nil {
		return err
	}
	if !strings.HasPrefix(line, "234") {
		return fmt.Errorf("ftp: server does not offer TLS: %s", line)
	}
	return nil
}

var hostKeyAlgorithms = []string{
	ssh.KeyAlgoED25519, ssh.KeyAlgoECDSA256, ssh.KeyAlgoECDSA384, ssh.KeyAlgoECDSA521,
	ssh.KeyAlgoRSASHA512, ssh.KeyAlgoRSASHA256, ssh.KeyAlgoRSA,
}

var errGotKey = errors.New("host key received")

func rcProbeSSH(ctx context.Context, in rc.Params) (rc.Params, error) {
	addr, err := in.GetString("address")
	if err != nil {
		return nil, err
	}
	known, _ := in.GetString("known")
	var pinned []string
	algorithms := []string{}
	for _, item := range strings.Split(known, ",") {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		pinned = append(pinned, item)
		algo, _, _ := strings.Cut(item, " ")
		if algo == ssh.KeyAlgoRSA {
			algorithms = append(algorithms, ssh.KeyAlgoRSASHA512, ssh.KeyAlgoRSASHA256)
		}
		algorithms = append(algorithms, algo)
	}
	var key ssh.PublicKey
	if len(algorithms) > 0 {
		// Ask for the kind of key we know first, so that a second key type is not taken for a change.
		if key, err = readHostKey(ctx, addr, algorithms); err != nil && !strings.Contains(err.Error(), "no common algorithm") {
			return nil, err
		}
	}
	if key == nil {
		if key, err = readHostKey(ctx, addr, hostKeyAlgorithms); err != nil {
			return nil, err
		}
	}
	line := key.Type() + " " + base64.StdEncoding.EncodeToString(key.Marshal())
	return rc.Params{
		"key":         line,
		"fingerprint": key.Type() + " " + ssh.FingerprintSHA256(key),
		"matches":     slices.Contains(pinned, line),
	}, nil
}

// readHostKey stops the handshake as soon as the server has shown its key; no credentials are sent.
func readHostKey(ctx context.Context, addr string, algorithms []string) (key ssh.PublicKey, err error) {
	dialer := fshttp.NewDialer(ctx)
	conn, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return nil, err
	}
	defer func() { _ = conn.Close() }()
	_ = conn.SetDeadline(time.Now().Add(dialer.Timeout))
	_, _, _, err = ssh.NewClientConn(conn, addr, &ssh.ClientConfig{
		User:              "syncpipit",
		HostKeyAlgorithms: algorithms,
		ClientVersion:     "SSH-2.0-" + fs.GetConfig(ctx).UserAgent,
		HostKeyCallback: func(_ string, _ net.Addr, offered ssh.PublicKey) error {
			key = offered
			return errGotKey
		},
	})
	if key != nil {
		return key, nil
	}
	return nil, err
}

// encryptionWatcher sees whether the last SMB message sent was encrypted: such
// messages start with a transform header instead of a plain one.
type encryptionWatcher struct {
	net.Conn
	encrypted atomic.Bool
}

func (c *encryptionWatcher) Write(p []byte) (int, error) {
	if len(p) > 4 && string(p[1:4]) == "SMB" {
		c.encrypted.Store(p[0] == 0xfd)
	}
	return c.Conn.Write(p)
}

func rcProbeSMB(ctx context.Context, in rc.Params) (rc.Params, error) {
	name, err := in.GetString("name")
	if err != nil {
		return nil, err
	}
	share, _ := in.GetString("share")
	get := func(key, fallback string) string {
		if value, ok := config.FileGetValue(name, key); ok && value != "" {
			return value
		}
		return fallback
	}
	pass := get("pass", "")
	if pass != "" {
		if pass, err = obscure.Reveal(pass); err != nil {
			return nil, err
		}
	}
	addr := get("host", "") + ":" + get("port", "445") // IPv6 hosts are stored with brackets
	dialer := fshttp.NewDialer(ctx)
	raw, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return nil, err
	}
	conn := &encryptionWatcher{Conn: raw}
	defer func() { _ = conn.Close() }()
	ctx, cancel := context.WithTimeout(ctx, dialer.Timeout)
	defer cancel()
	d := &smb2.Dialer{Initiator: &smb2.NTLMInitiator{User: get("user", ""), Password: pass, Domain: get("domain", "WORKGROUP")}}
	session, err := d.DialConn(ctx, conn, addr)
	if err != nil {
		return nil, err
	}
	defer func() { _ = session.Logoff() }()
	if share == "" {
		// Any request after signing in shows whether the whole session is encrypted.
		if _, err = session.ListSharenames(); err != nil {
			return nil, err
		}
		return rc.Params{"encrypted": conn.encrypted.Load()}, nil
	}
	mounted, err := session.Mount(share)
	if err != nil {
		return nil, err
	}
	defer func() { _ = mounted.Umount() }()
	if _, err = mounted.Stat("."); err != nil {
		return nil, err
	}
	return rc.Params{"encrypted": conn.encrypted.Load()}, nil
}
