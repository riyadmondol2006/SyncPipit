package calls

import (
	"bufio"
	"bytes"
	"context"
	"crypto/md5"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"testing"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/cache"
	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/fs/config/configfile"
	"github.com/rclone/rclone/fs/rc"
	"golang.org/x/net/webdav"

	_ "github.com/riyadmondol2006/SyncPipit/engine/backends"
)

func TestMain(m *testing.M) {
	dir, err := os.MkdirTemp("", "calls")
	if err != nil {
		panic(err)
	}
	Setup(context.Background())
	if err = OpenConfig(filepath.Join(dir, "rclone.conf"), "test password"); err != nil {
		panic(err)
	}
	configfile.Install()
	code := m.Run()
	_ = os.RemoveAll(dir)
	os.Exit(code)
}

// call runs a request the way the app does, JSON in and JSON out.
func call(t *testing.T, method string, in rc.Params) (rc.Params, error) {
	t.Helper()
	var params, out rc.Params
	raw, err := json.Marshal(in)
	if err != nil {
		t.Fatal(err)
	}
	if err = json.Unmarshal(raw, &params); err != nil {
		t.Fatal(err)
	}
	reply, err := rc.Calls.Get(method).Fn(context.Background(), params)
	if err != nil {
		return nil, err
	}
	if raw, err = json.Marshal(reply); err != nil {
		t.Fatal(err)
	}
	return out, json.Unmarshal(raw, &out)
}

func must(t *testing.T, method string, in rc.Params) rc.Params {
	t.Helper()
	out, err := call(t, method, in)
	if err != nil {
		t.Fatalf("%s: %v", method, err)
	}
	return out
}

func putRemote(t *testing.T, name string, values map[string]string, secrets ...string) {
	t.Helper()
	must(t, "syncpipit/config-put", rc.Params{"name": name, "values": values, "secrets": secrets, "replace": true})
	t.Cleanup(func() { must(t, "syncpipit/config-delete", rc.Params{"names": []string{name}}) })
}

func list(t *testing.T, remote, dir string, recurse bool) (names []string, err error) {
	t.Helper()
	out := filepath.Join(t.TempDir(), "list")
	if _, err = call(t, "syncpipit/list", rc.Params{"fs": remote, "remote": dir, "out": out, "recurse": recurse}); err != nil {
		return nil, err
	}
	file, err := os.Open(out)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = file.Close() }()
	for lines := bufio.NewScanner(file); lines.Scan(); {
		var e entry
		if err = json.Unmarshal(lines.Bytes(), &e); err != nil {
			t.Fatal(err)
		}
		names = append(names, e.Path)
	}
	sort.Strings(names)
	return names, nil
}

func write(t *testing.T, path, text string) string {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(text), 0o644); err != nil {
		t.Fatal(err)
	}
	return path
}

func davServer(t *testing.T, secure bool) *httptest.Server {
	t.Helper()
	handler := &webdav.Handler{FileSystem: webdav.Dir(t.TempDir()), LockSystem: webdav.NewMemLS()}
	server := httptest.NewUnstartedServer(handler)
	if secure {
		server.StartTLS()
	} else {
		server.Start()
	}
	t.Cleanup(server.Close)
	return server
}

func TestListPathsAreRelativeAndSafe(t *testing.T) {
	root := t.TempDir()
	write(t, filepath.Join(root, "base/a \"quoted\" <b>&.txt"), "1")
	write(t, filepath.Join(root, "base/sub/ü 🐦.jpg"), "22")
	write(t, filepath.Join(root, "other/x"), "3")
	putRemote(t, "acc_l", map[string]string{"type": "alias", "remote": root})

	names, err := list(t, "acc_l:", "base", true)
	if want := "a \"quoted\" <b>&.txt|sub|sub/ü 🐦.jpg"; err != nil || strings.Join(names, "|") != want {
		t.Fatalf("got %q, %v", names, err)
	}
	names, err = list(t, "acc_l:", "base", false)
	if err != nil || len(names) != 2 {
		t.Fatalf("got %q, %v", names, err)
	}
	if _, err = list(t, "acc_l:", "missing", true); err != fs.ErrorDirNotFound {
		t.Fatalf("missing folder: %v", err)
	}
}

func TestListFailsWhenOneFolderIsUnreadable(t *testing.T) {
	if os.Getuid() == 0 {
		t.Skip("root reads everything")
	}
	root := t.TempDir()
	write(t, filepath.Join(root, "ok/a"), "1")
	write(t, filepath.Join(root, "secret/b"), "2")
	if err := os.Chmod(filepath.Join(root, "secret"), 0); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = os.Chmod(filepath.Join(root, "secret"), 0o755) })
	if names, err := list(t, root, "", true); err == nil {
		t.Fatalf("partial listing returned: %q", names)
	}
}

func TestUploadDownloadRoundTrip(t *testing.T) {
	server := davServer(t, false)
	putRemote(t, "acc_t", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	dir := t.TempDir()
	for _, name := range []string{"plain.txt", "Ｆｕｌｌ／width：name.txt", "‛quoted 🐦.txt", strings.Repeat("ß", 110) + ".txt"} {
		file := write(t, filepath.Join(dir, name), "content of "+name)
		out := must(t, "syncpipit/upload", rc.Params{"local": file, "fs": "acc_t:", "remote": "in/" + name})
		item := out["item"].(map[string]any)
		if item["p"] != name || int(item["s"].(float64)) != len("content of "+name) {
			t.Fatalf("%q: stored as %v", name, item)
		}
		names, err := list(t, "acc_t:", "in", true)
		if err != nil || !strings.Contains("|"+strings.Join(names, "|")+"|", "|"+name+"|") {
			t.Fatalf("%q not in listing %q, %v", name, names, err)
		}
		back := filepath.Join(dir, "back", name)
		must(t, "syncpipit/download", rc.Params{"local": back, "fs": "acc_t:", "remote": "in/" + name})
		if got, err := os.ReadFile(back); err != nil || string(got) != "content of "+name {
			t.Fatalf("%q: read back %q, %v", name, got, err)
		}
	}
	// Same size and time must not stop an overwrite.
	file := filepath.Join(dir, "plain.txt")
	info, _ := os.Stat(file)
	write(t, file, "CONTENT OF plain.txt")
	_ = os.Chtimes(file, info.ModTime(), info.ModTime())
	must(t, "syncpipit/upload", rc.Params{"local": file, "fs": "acc_t:", "remote": "in/plain.txt"})
	must(t, "syncpipit/download", rc.Params{"local": file + ".new", "fs": "acc_t:", "remote": "in/plain.txt"})
	if got, _ := os.ReadFile(file + ".new"); string(got) != "CONTENT OF plain.txt" {
		t.Fatalf("overwrite was skipped: %q", got)
	}
}

func TestNamesThatWouldChangeAreRefused(t *testing.T) {
	for name, ok := range map[string]bool{
		"plain": true, "‛x": true, "a‛b": true, "／": true, "a‛／b": true, "␊": true, "a：b": true, "..．": true,
		"line\nbreak": false, "a‛‛b": false, "tab\t": false,
	} {
		if err := checkName("dir/" + name); (err == nil) != ok {
			t.Errorf("%q: %v", name, err)
		}
	}
}

func TestExplicitFTPSProbe(t *testing.T) {
	cert := httptest.NewUnstartedServer(nil)
	cert.StartTLS()
	defer cert.Close()
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = listener.Close() }()
	answer := make(chan string, 1)
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			_, _ = conn.Write([]byte("220-Hello\r\n220 ready\r\n"))
			line, _ := bufio.NewReader(conn).ReadString('\n')
			reply := <-answer
			_, _ = conn.Write([]byte(reply + "\r\n"))
			if line == "AUTH TLS\r\n" && strings.HasPrefix(reply, "234") {
				_ = tls.Server(conn, cert.TLS).Handshake()
			}
			_ = conn.Close()
		}
	}()
	probe := rc.Params{"address": listener.Addr().String(), "starttls": "ftp"}
	answer <- "234 go ahead"
	if out := must(t, "syncpipit/probe-tls", probe); out["sha256"] != fingerprint(cert.Certificate()) || out["trusted"] != false {
		t.Fatal(out)
	}
	answer <- "502 not implemented"
	if _, err = call(t, "syncpipit/probe-tls", probe); err == nil || !strings.Contains(err.Error(), "does not offer TLS") {
		t.Fatal(err)
	}
}

func TestUploadDetectsTruncatingServer(t *testing.T) {
	size := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case "PUT":
			var b bytes.Buffer
			_, _ = b.ReadFrom(r.Body)
			size = b.Len() - 1
			w.WriteHeader(http.StatusCreated)
		case "PROPFIND":
			if size == 0 {
				w.WriteHeader(http.StatusNotFound)
				return
			}
			w.WriteHeader(http.StatusMultiStatus)
			_, _ = fmt.Fprintf(w, `<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/f</d:href><d:propstat><d:status>HTTP/1.1 200 OK</d:status><d:prop><d:getcontentlength>%d</d:getcontentlength></d:prop></d:propstat></d:response></d:multistatus>`, size)
		}
	}))
	defer server.Close()
	putRemote(t, "acc_v", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	file := write(t, filepath.Join(t.TempDir(), "f"), "0123456789")
	if _, err := call(t, "syncpipit/upload", rc.Params{"local": file, "fs": "acc_v:", "remote": "f"}); err == nil || !strings.Contains(err.Error(), "sizes differ") {
		t.Fatalf("got %v", err)
	}
}

func TestUploadDetectsChangingFile(t *testing.T) {
	file := filepath.Join(t.TempDir(), "log")
	appendTo := func() {
		f, err := os.OpenFile(file, os.O_APPEND|os.O_WRONLY, 0)
		if err != nil {
			t.Error(err)
			return
		}
		_, _ = f.WriteString("more")
		_ = f.Close()
	}
	store := &webdav.Handler{FileSystem: webdav.NewMemFS(), LockSystem: webdav.NewMemLS()}
	early := true
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == "PUT" && early {
			_, _ = io.CopyN(io.Discard, r.Body, 1000)
			appendTo()
		}
		store.ServeHTTP(w, r)
		if r.Method == "PUT" && !early {
			appendTo()
		}
	}))
	defer server.Close()
	putRemote(t, "acc_g", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	for _, early = range []bool{true, false} {
		write(t, file, strings.Repeat("x", 40<<20))
		out, err := call(t, "syncpipit/upload", rc.Params{"local": file, "fs": "acc_g:", "remote": "log"})
		if early {
			if !errors.Is(err, errChanged) {
				t.Fatal(err)
			}
			continue
		}
		// What was read before the change arrived whole. An error now would leave a file on the server that nobody knows about.
		if err != nil {
			t.Fatal(err)
		}
		if size := out["item"].(map[string]any)["s"]; size != float64(40<<20) {
			t.Fatalf("stored %v bytes", size)
		}
	}
}

// A service with hashes: the file changes after rclone's own check, while the stored one is read back.
func TestUploadComparesHashOfWhatWasSent(t *testing.T) {
	file := write(t, filepath.Join(t.TempDir(), "note"), "first version")
	var stored []byte
	looks := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case "PUT":
			stored, _ = io.ReadAll(r.Body)
			w.WriteHeader(http.StatusCreated)
		case "PROPFIND":
			if stored == nil {
				w.WriteHeader(http.StatusNotFound)
				return
			}
			if looks++; looks == 2 {
				write(t, file, "second version")
			}
			w.WriteHeader(http.StatusMultiStatus)
			_, _ = fmt.Fprintf(w, `<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns"><d:response><d:href>/note</d:href><d:propstat><d:status>HTTP/1.1 200 OK</d:status><d:prop><d:getcontentlength>%d</d:getcontentlength><oc:checksums><oc:checksum>MD5:%x</oc:checksum></oc:checksums></d:prop></d:propstat></d:response></d:multistatus>`, len(stored), md5.Sum(stored))
		}
	}))
	defer server.Close()
	putRemote(t, "acc_h", map[string]string{"type": "webdav", "url": server.URL, "vendor": "owncloud"})
	out := must(t, "syncpipit/upload", rc.Params{"local": file, "fs": "acc_h:", "remote": "note"})
	if looks < 2 || string(stored) != "first version" || out["item"].(map[string]any)["s"] != float64(len(stored)) {
		t.Fatalf("%d looks, stored %q, reported %v", looks, stored, out)
	}
}

func TestUploadOfNewFileReplacesNothing(t *testing.T) {
	server := davServer(t, false)
	putRemote(t, "acc_n", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	file := write(t, filepath.Join(t.TempDir(), "f"), "from another phone")
	in := rc.Params{"local": file, "fs": "acc_n:", "remote": "notes.txt", "new": true}
	must(t, "syncpipit/upload", in)
	write(t, file, "from this phone")
	if _, err := call(t, "syncpipit/upload", in); !errors.Is(err, errExists) {
		t.Fatal(err)
	}
	back := filepath.Join(t.TempDir(), "back")
	must(t, "syncpipit/download", rc.Params{"local": back, "fs": "acc_n:", "remote": "notes.txt"})
	if text, _ := os.ReadFile(back); string(text) != "from another phone" {
		t.Fatalf("replaced by %q", text)
	}
	in["new"] = false
	must(t, "syncpipit/upload", in)
}

func TestSame(t *testing.T) {
	dir := t.TempDir()
	a, b, c := write(t, filepath.Join(dir, "a"), "one"), write(t, filepath.Join(dir, "b"), "one"), write(t, filepath.Join(dir, "c"), "two")
	if out := must(t, "syncpipit/same", rc.Params{"local": a, "fs": dir, "remote": filepath.Base(b)}); out["same"] != true {
		t.Fatal(out)
	}
	if out := must(t, "syncpipit/same", rc.Params{"local": a, "fs": dir, "remote": filepath.Base(c)}); out["same"] != false {
		t.Fatal(out)
	}
	server := davServer(t, false)
	putRemote(t, "acc_s", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	must(t, "syncpipit/upload", rc.Params{"local": a, "fs": "acc_s:", "remote": "a"})
	if out := must(t, "syncpipit/same", rc.Params{"local": c, "fs": "acc_s:", "remote": "a"}); out["same"] != nil {
		t.Fatal("no common hash must give null, got", out)
	}
}

func TestStat(t *testing.T) {
	root := t.TempDir()
	write(t, filepath.Join(root, "dir/file"), "123")
	for remote, want := range map[string]string{"dir/file": "file", "dir": "dir"} {
		if item, _ := must(t, "syncpipit/stat", rc.Params{"fs": root, "remote": remote})["item"].(map[string]any); item["p"] != want {
			t.Fatalf("%s: %v", remote, item)
		}
	}
	if out := must(t, "syncpipit/stat", rc.Params{"fs": root, "remote": "dir/none"}); out["item"] != nil {
		t.Fatal(out)
	}
}

func TestPartialNameMatchesRclone(t *testing.T) {
	root, dir := t.TempDir(), t.TempDir()
	src, err := localObject(context.Background(), write(t, filepath.Join(dir, "x.bin"), strings.Repeat("a", 4<<20)))
	if err != nil {
		t.Fatal(err)
	}
	dst, err := cache.Get(context.Background(), root)
	if err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"x.bin", strings.Repeat("n", 200)} {
		want := partialName(context.Background(), name, src)
		// A folder in the way of the temporary name makes the copy fail on exactly that name.
		if err = os.MkdirAll(filepath.Join(root, want, "sub"), 0o755); err != nil {
			t.Fatal(err)
		}
		if _, err = call(t, "syncpipit/upload", rc.Params{"local": filepath.Join(dir, "x.bin"), "fs": root, "remote": name}); err == nil || !strings.Contains(err.Error(), want) {
			t.Fatalf("rclone no longer uploads to %q: %v", want, err)
		}
	}
	_ = dst
}

func TestCryptWrongPasswordIsNotAnEmptyFolder(t *testing.T) {
	root := t.TempDir()
	settings := func(pass string) map[string]string {
		return map[string]string{"type": "crypt", "remote": root, "password": pass, "filename_encryption": "standard"}
	}
	putRemote(t, "pair_a", settings("right"), "password")
	putRemote(t, "pair_b", settings("wrong"), "password")
	if names, err := list(t, "pair_a:", "", true); err != nil || len(names) != 0 {
		t.Fatalf("empty folder: %q, %v", names, err)
	}
	file := write(t, filepath.Join(t.TempDir(), "f"), "secret")
	must(t, "syncpipit/upload", rc.Params{"local": file, "fs": "pair_a:", "remote": "sub/f"})
	if names, err := list(t, "pair_a:", "", true); err != nil || strings.Join(names, "|") != "sub|sub/f" {
		t.Fatalf("%q, %v", names, err)
	}
	if names, err := list(t, "pair_b:", "", true); err != errUndecodable {
		t.Fatalf("wrong password: %q, %v", names, err)
	}
}

func TestPinnedCertificate(t *testing.T) {
	server, other := davServer(t, true), davServer(t, true)
	address, _ := url.Parse(server.URL)
	putRemote(t, "acc_p", map[string]string{"type": "webdav", "url": server.URL, "vendor": "other"})
	expect := func(step, text string) {
		t.Helper()
		_, err := list(t, "acc_p:", "", false)
		if (text == "") != (err == nil) || (err != nil && !strings.Contains(err.Error(), text)) {
			t.Fatalf("%s: got %v", step, err)
		}
	}
	expect("unknown certificate", "x509")

	probe := must(t, "syncpipit/probe-tls", rc.Params{"address": address.Host})
	if probe["trusted"] != false || len(probe["sha256"].(string)) != 64 {
		t.Fatal(probe)
	}
	pin := func(host, sum string) {
		must(t, "syncpipit/config-put", rc.Params{"name": "acc_p", "values": map[string]string{keyTLSHost: host, keyTLSPin: sum}})
	}
	pin(address.Host, probe["sha256"].(string))
	expect("pinned", "")
	pin(address.Host, strings.Repeat("0", 64))
	expect("changed", "changed since you trusted it")
	otherAddress, _ := url.Parse(other.URL)
	pin(otherAddress.Host, probe["sha256"].(string))
	expect("pinned for another server", "x509")
}

func TestConfigSurvivesWrongPassword(t *testing.T) {
	path, before := filepath.Join(t.TempDir(), "rclone.conf"), config.GetConfigPath()
	putRemote(t, "acc_c", map[string]string{"type": "alias", "remote": "/"})
	raw, err := os.ReadFile(before)
	if err != nil || !bytes.Contains(raw, []byte("RCLONE_ENCRYPT_V0")) {
		t.Fatalf("config is not encrypted: %v", err)
	}
	if err = os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}
	if err = OpenConfig(path, "another password"); err != nil {
		t.Fatal(err)
	}
	if _, err = os.Stat(path + ".unreadable"); err != nil {
		t.Fatal(err)
	}
	if err = OpenConfig(before, "test password"); err != nil {
		t.Fatal(err)
	}
	if value, _ := config.LoadedData().GetValue("acc_c", "type"); value != "alias" {
		t.Fatal("original config lost")
	}
}

func TestConfigRename(t *testing.T) {
	putRemote(t, "tmp_x", map[string]string{"type": "alias", "remote": "/a"})
	putRemote(t, "acc_x", map[string]string{"type": "alias", "remote": "/b", "old": "1"})
	must(t, "syncpipit/config-rename", rc.Params{"from": "tmp_x", "to": "acc_x"})
	data := config.LoadedData()
	value, _ := data.GetValue("acc_x", "remote")
	if _, old := data.GetValue("acc_x", "old"); value != "/a" || old || data.HasSection("tmp_x") {
		t.Fatal(value, old)
	}
}

// oauthRemote adds a remote whose token is still valid, or expired when tokenURL is given.
func oauthRemote(t *testing.T, kind, tokenURL string, extra map[string]string) {
	t.Helper()
	expiry := time.Now().Add(time.Hour)
	if tokenURL != "" {
		expiry = time.Now().Add(-time.Hour)
	}
	values := map[string]string{
		"type": kind, "client_id": "id", "client_secret": "secret", "token_url": tokenURL,
		"token": fmt.Sprintf(`{"access_token":"old","token_type":"Bearer","refresh_token":"refresh","expiry":%q}`, expiry.Format(time.RFC3339)),
	}
	for k, v := range extra {
		values[k] = v
	}
	putRemote(t, "acc_o", values)
}

func newCursor(t *testing.T, path string) (string, bool) {
	t.Helper()
	value, ok := must(t, "syncpipit/cursor", rc.Params{"fs": "acc_o:", "path": path})["cursor"].(string)
	return value, ok
}

func changedSince(t *testing.T, path, cursor string) bool {
	t.Helper()
	return must(t, "syncpipit/changed", rc.Params{"fs": "acc_o:", "path": path, "cursor": cursor})["changed"].(bool)
}

// checkFeed drives one mock service: quiet, then changed, then failing.
func checkFeed(t *testing.T, answer *string) {
	t.Helper()
	value, ok := newCursor(t, "Photos")
	if !ok {
		t.Fatal("no cursor")
	}
	for _, step := range []struct {
		answer string
		want   bool
	}{{"quiet", false}, {"changed", true}, {"more", true}, {"broken", true}, {"error", true}, {"quiet", false}} {
		*answer = step.answer
		if got := changedSince(t, "Photos", value); got != step.want {
			t.Fatalf("%s: changed = %v", step.answer, got)
		}
	}
	if !changedSince(t, "Other", value) {
		t.Fatal("cursor accepted for another folder")
	}
	if !changedSince(t, "Photos", "garbage") {
		t.Fatal("garbage cursor accepted")
	}
	now = func() time.Time { return time.Now().Add(maxCursorAge + time.Minute) }
	defer func() { now = time.Now }()
	if !changedSince(t, "Photos", value) {
		t.Fatal("old cursor accepted")
	}
}

func reply(w http.ResponseWriter, answer string, bodies map[string]string) {
	switch body, ok := bodies[answer]; {
	case answer == "error":
		http.Error(w, `{"error":"reset"}`, http.StatusConflict)
	case ok:
		_, _ = w.Write([]byte(body))
	default:
		_, _ = w.Write([]byte("{}"))
	}
}

func TestDriveFeed(t *testing.T) {
	answer, refreshed := "quiet", false
	mux := http.NewServeMux()
	mux.HandleFunc("/token", func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		refreshed = r.Form.Get("refresh_token") == "refresh"
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"access_token":"new","token_type":"Bearer","expires_in":3600}`))
	})
	auth := func(w http.ResponseWriter, r *http.Request) bool {
		if r.Header.Get("Authorization") != "Bearer new" || r.URL.Query().Get("driveId") != "shared1" {
			http.Error(w, "bad request", http.StatusUnauthorized)
			return false
		}
		return true
	}
	mux.HandleFunc("/changes/startPageToken", func(w http.ResponseWriter, r *http.Request) {
		if auth(w, r) {
			_, _ = w.Write([]byte(`{"startPageToken":"42"}`))
		}
	})
	mux.HandleFunc("/changes", func(w http.ResponseWriter, r *http.Request) {
		if auth(w, r) && r.URL.Query().Get("pageToken") == "42" {
			reply(w, answer, map[string]string{
				"quiet":   `{"newStartPageToken":"42","changes":[]}`,
				"changed": `{"newStartPageToken":"43","changes":[{"changeType":"file"}]}`,
				"more":    `{"nextPageToken":"44","changes":[]}`,
			})
		}
	})
	mux.HandleFunc("/about", func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"user":{"emailAddress":"user@example.com"}}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()
	driveAPI = server.URL
	oauthRemote(t, "drive", server.URL+"/token", map[string]string{"team_drive": "shared1"})
	checkFeed(t, &answer)
	if !refreshed {
		t.Fatal("expired token was not refreshed")
	}
	if out := must(t, "syncpipit/user", rc.Params{"fs": "acc_o:"}); out["user"] != "user@example.com" {
		t.Fatal(out)
	}
}

func TestDropboxFeed(t *testing.T) {
	answer := "quiet"
	mux := http.NewServeMux()
	mux.HandleFunc("/files/list_folder/get_latest_cursor", func(w http.ResponseWriter, r *http.Request) {
		var in struct {
			Path      string `json:"path"`
			Recursive bool   `json:"recursive"`
		}
		if json.NewDecoder(r.Body).Decode(&in) != nil || in.Path != "/Photos" || !in.Recursive {
			http.Error(w, "bad request", http.StatusBadRequest)
			return
		}
		_, _ = w.Write([]byte(`{"cursor":"c1"}`))
	})
	mux.HandleFunc("/files/list_folder/continue", func(w http.ResponseWriter, r *http.Request) {
		reply(w, answer, map[string]string{
			"quiet":   `{"entries":[],"cursor":"c1","has_more":false}`,
			"changed": `{"entries":[{".tag":"deleted"}],"cursor":"c2","has_more":false}`,
			"more":    `{"entries":[],"cursor":"c2","has_more":true}`,
		})
	})
	server := httptest.NewServer(mux)
	defer server.Close()
	dropboxAPI = server.URL
	oauthRemote(t, "dropbox", "", nil)
	checkFeed(t, &answer)
}

func TestOneDriveFeed(t *testing.T) {
	answer := "quiet"
	mux := http.NewServeMux()
	server := httptest.NewServer(mux)
	defer server.Close()
	link := server.URL + "/drives/d!1/root/delta?token=t1"
	mux.HandleFunc("/drives/d!1/root/delta", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Query().Get("token") == "latest" {
			_, _ = fmt.Fprintf(w, `{"value":[],"@odata.deltaLink":%q}`, link)
			return
		}
		reply(w, answer, map[string]string{
			"quiet":   fmt.Sprintf(`{"value":[],"@odata.deltaLink":%q}`, link),
			"changed": fmt.Sprintf(`{"value":[{"id":"x"}],"@odata.deltaLink":%q}`, link),
			"more":    fmt.Sprintf(`{"value":[],"@odata.nextLink":%q}`, link),
		})
	})
	graphAPI["global"] = server.URL
	oauthRemote(t, "onedrive", "", map[string]string{"drive_id": "d!1", "drive_type": "business", "region": "global"})
	checkFeed(t, &answer)

	raw, _ := json.Marshal(cursor{"onedrive", "https://attacker.example/delta", "Photos", time.Now().UnixMilli()})
	if !changedSince(t, "Photos", string(raw)) {
		t.Fatal("cursor for a foreign server accepted")
	}
}

func TestETagFeed(t *testing.T) {
	etag, perms, status := `"e1"`, "RGDNVCK", http.StatusMultiStatus
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		user, pass, _ := r.BasicAuth()
		if r.Method != "PROPFIND" || r.Header.Get("Depth") != "0" || r.URL.Path != "/dav/files/me/Phötos" || user != "me" || pass != "pw" {
			http.Error(w, "unexpected request", http.StatusBadRequest)
			return
		}
		w.WriteHeader(status)
		_, _ = fmt.Fprintf(w, `<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns"><d:response><d:href>/x</d:href><d:propstat><d:prop><d:getetag>%s</d:getetag><oc:permissions>%s</oc:permissions></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>`, etag, perms)
	}))
	defer server.Close()
	putRemote(t, "acc_o", map[string]string{"type": "webdav", "vendor": "nextcloud", "url": server.URL + "/dav/files/me", "user": "me", "pass": "pw"}, "pass")
	value, ok := newCursor(t, "Phötos")
	if !ok || changedSince(t, "Phötos", value) {
		t.Fatal("quiet folder reported as changed", ok)
	}
	etag = `"e2"`
	if !changedSince(t, "Phötos", value) {
		t.Fatal("new ETag ignored")
	}
	etag, status = `"e1"`, http.StatusServiceUnavailable
	if !changedSince(t, "Phötos", value) {
		t.Fatal("server error ignored")
	}
	status, perms = http.StatusMultiStatus, "RGDNVCKM"
	if _, ok = newCursor(t, "Phötos"); ok {
		t.Fatal("cursor for external storage")
	}
	putRemote(t, "acc_o", map[string]string{"type": "webdav", "vendor": "other", "url": server.URL})
	if _, ok = newCursor(t, ""); ok {
		t.Fatal("cursor for a server without change feed")
	}
}
