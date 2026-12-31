package calls

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/cache"
	"github.com/rclone/rclone/fs/config/configmap"
	"github.com/rclone/rclone/fs/rc"
	"github.com/rclone/rclone/lib/oauthutil"
)

// Service addresses, replaced by tests.
var (
	driveAPI   = "https://www.googleapis.com/drive/v3"
	dropboxAPI = "https://api.dropboxapi.com/2"
	boxAPI     = "https://api.box.com/2.0"
	yandexAPI  = "https://cloud-api.yandex.net/v1"
	graphAPI   = map[string]string{
		"":       "https://graph.microsoft.com/v1.0",
		"global": "https://graph.microsoft.com/v1.0",
		"us":     "https://graph.microsoft.us/v1.0",
		"de":     "https://graph.microsoft.de/v1.0",
		"cn":     "https://microsoftgraph.chinacloudapi.cn/v1.0",
	}
)

func init() {
	add("user", "Return the name or e-mail address an account signs in with, if the service tells.",
		"Parameters: fs. Returns user, possibly empty.", rcUser)
}

// httpError is any answer other than 2xx.
type httpError struct {
	status int
	body   string
}

func (e *httpError) Error() string { return fmt.Sprintf("HTTP error %d: %s", e.status, e.body) }

// remoteConfig finds the settings of a remote given as "name:path".
func remoteConfig(remote string) (info *fs.RegInfo, name string, m *configmap.Map, err error) {
	info, name, _, m, err = fs.ConfigFs(remote)
	return info, name, m, err
}

// oauthClient returns an HTTP client signed in as the account. The backend's own
// client is private, but its setup code hands out the OAuth settings.
func oauthClient(ctx context.Context, info *fs.RegInfo, name string, m configmap.Mapper) (*http.Client, error) {
	if info.Config == nil {
		return nil, fmt.Errorf("%s does not use OAuth", info.Name)
	}
	state := ""
	if info.Name == "drive" {
		state = "oauth" // skips a question about the shared client id
	}
	out, err := info.Config(ctx, name, m, fs.ConfigIn{State: state})
	if err != nil {
		return nil, err
	}
	opt, ok := out.OAuth.(*oauthutil.Options)
	if !ok || opt.OAuth2Config == nil {
		return nil, fmt.Errorf("%s has no OAuth settings", info.Name)
	}
	client, _, err := oauthutil.NewClient(ctx, name, m, opt.OAuth2Config)
	return client, err
}

// callJSON sends one request and decodes the answer into out.
func callJSON(ctx context.Context, client *http.Client, method, url string, in, out any) error {
	var body io.Reader
	if in != nil {
		raw, err := json.Marshal(in)
		if err != nil {
			return err
		}
		body = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(ctx, method, url, body)
	if err != nil {
		return err
	}
	if in != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer func() { _ = resp.Body.Close() }()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode/100 != 2 {
		return &httpError{resp.StatusCode, strings.TrimSpace(string(raw[:min(len(raw), 500)]))}
	}
	return json.Unmarshal(raw, out)
}

func rcUser(ctx context.Context, in rc.Params) (rc.Params, error) {
	remote, err := in.GetString("fs")
	if err != nil {
		return nil, err
	}
	info, name, m, err := remoteConfig(remote)
	if err != nil {
		return nil, err
	}
	user, err := userName(ctx, remote, info, name, m)
	return rc.Params{"user": user}, err
}

func userName(ctx context.Context, remote string, info *fs.RegInfo, name string, m configmap.Mapper) (string, error) {
	type request struct{ method, url string }
	var req request
	switch info.Name {
	case "drive":
		req = request{"GET", driveAPI + "/about?fields=user(emailAddress)"}
	case "onedrive":
		region, _ := m.Get("region")
		req = request{"GET", graphAPI[region] + "/me?$select=mail,userPrincipalName"}
	case "dropbox":
		req = request{"POST", dropboxAPI + "/users/get_current_account"}
	case "box":
		req = request{"GET", boxAPI + "/users/me?fields=login"}
	case "yandex":
		req = request{"GET", yandexAPI + "/disk?fields=user.login"}
	default:
		return userInfoName(ctx, remote)
	}
	client, err := oauthClient(ctx, info, name, m)
	if err != nil {
		return "", err
	}
	var out struct {
		User struct {
			EmailAddress string `json:"emailAddress"`
			Login        string `json:"login"`
		} `json:"user"`
		Mail  string `json:"mail"`
		UPN   string `json:"userPrincipalName"`
		Email string `json:"email"`
		Login string `json:"login"`
	}
	if err = callJSON(ctx, client, req.method, req.url, nil, &out); err != nil {
		return "", err
	}
	for _, value := range []string{out.User.EmailAddress, out.User.Login, out.Mail, out.UPN, out.Email, out.Login} {
		if value != "" {
			return value, nil
		}
	}
	return "", nil
}

func userInfoName(ctx context.Context, remote string) (string, error) {
	f, err := cache.Get(ctx, remote)
	if err != nil {
		return "", err
	}
	userInfo := f.Features().UserInfo
	if userInfo == nil {
		return "", nil
	}
	fields, err := userInfo(ctx)
	if err != nil {
		return "", err
	}
	for _, key := range []string{"Email", "Username", "Name"} {
		if fields[key] != "" {
			return fields[key], nil
		}
	}
	return "", nil
}
