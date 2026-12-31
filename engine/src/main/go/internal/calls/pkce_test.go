package calls

import (
	"context"
	"net/http"
	"net/url"
	"testing"
	"time"

	"github.com/rclone/rclone/fs/rc"
)

// Runs a sign-in up to the point where the browser would open and looks at the address it is sent to.
func TestBrowserSignInIsBoundToThisProcess(t *testing.T) {
	run := func(path string, in rc.Params) (rc.Params, error) {
		return rc.Calls.Get(path).Fn(context.Background(), in)
	}
	for _, backend := range pkceBackends {
		t.Run(backend, func(t *testing.T) {
			name := "acc_pkce_" + backend
			done := make(chan struct{})
			go func() {
				defer close(done)
				state, result := "", ""
				for range 10 {
					out, err := run("config/create", rc.Params{
						"name": name, "type": backend, "parameters": rc.Params{"client_id": "id", "client_secret": "secret", "config_auth_no_browser": "true"},
						"opt": rc.Params{"nonInteractive": true, "continue": state != "", "state": state, "result": result},
					})
					if err != nil || out["State"] == "" {
						return
					}
					state, result = out["State"].(string), "true"
				}
			}()
			defer func() {
				_, _ = run("config/oauthstop", nil)
				<-done
				_, _ = run("config/delete", rc.Params{"name": name})
			}()

			var address string
			for range 100 {
				if out, err := run("config/oauthstatus", nil); err == nil && out["status"] == "running" {
					address = out["authUrl"].(string)
					break
				}
				time.Sleep(50 * time.Millisecond)
			}
			client := http.Client{Timeout: 5 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
			res, err := client.Get(address)
			if err != nil {
				t.Fatal(err)
			}
			_ = res.Body.Close()
			target, err := url.Parse(res.Header.Get("Location"))
			if err != nil {
				t.Fatal(err)
			}
			query := target.Query()
			if query.Get("code_challenge_method") != "S256" || len(query.Get("code_challenge")) != 43 || query.Get("state") == "" {
				t.Fatalf("%s sends the browser away without PKCE: %s", backend, target.Redacted())
			}
		})
	}
}
