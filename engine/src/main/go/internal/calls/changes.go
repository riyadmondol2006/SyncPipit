package calls

import (
	"context"
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config/configmap"
	"github.com/rclone/rclone/fs/config/obscure"
	"github.com/rclone/rclone/fs/fshttp"
	"github.com/rclone/rclone/fs/rc"
)

// A cursor answers one question: may the full listing be skipped? A wrong "nothing
// changed" would leave files unsynced, so every doubt counts as a change and
// cursors expire, which guarantees a full listing at least once a day.
const maxCursorAge = 24 * time.Hour

type cursor struct {
	Kind  string `json:"k"`
	Value string `json:"v"`
	Path  string `json:"p"`
	Time  int64  `json:"t"`
}

var now = time.Now

// errUnsupported means this account or folder has no usable change feed.
var errUnsupported = errors.New("no change feed")

func init() {
	add("cursor", "Return a cursor for the current state of a folder.",
		"Parameters: fs (name: only), path. Returns cursor, null when unsupported.", rcCursor)
	add("changed", "Tell whether anything may have changed since a cursor was made.",
		"Parameters: fs (name: only), path, cursor. Returns changed.", rcChanged)
}

// feed is one service's change feed. latest returns the current position for a
// folder; changed reports whether anything happened after it.
type feed struct {
	latest  func(ctx context.Context, a *account, path string) (string, error)
	changed func(ctx context.Context, a *account, path, value string) (bool, error)
}

type account struct {
	info   *fs.RegInfo
	m      configmap.Mapper
	client *http.Client
}

func (a *account) get(key string) string {
	value, _ := a.m.Get(key)
	return value
}

var feeds = map[string]feed{
	"drive":    {driveLatest, driveChanged},
	"dropbox":  {dropboxLatest, dropboxChanged},
	"onedrive": {oneDriveLatest, oneDriveChanged},
	"webdav":   {etagLatest, etagChanged},
}

func openAccount(ctx context.Context, in rc.Params) (a *account, path string, err error) {
	remote, err := in.GetString("fs")
	if err != nil {
		return nil, "", err
	}
	if path, err = in.GetString("path"); err != nil {
		return nil, "", err
	}
	info, name, m, err := remoteConfig(remote)
	if err != nil {
		return nil, "", err
	}
	a = &account{info: info, m: m}
	if _, ok := feeds[info.Name]; !ok {
		return a, path, errUnsupported
	}
	if info.Name == "webdav" {
		a.client = fshttp.NewClient(ctx)
	} else {
		a.client, err = oauthClient(ctx, info, name, m)
	}
	return a, strings.Trim(path, "/"), err
}

func rcCursor(ctx context.Context, in rc.Params) (rc.Params, error) {
	a, path, err := openAccount(ctx, in)
	var value string
	if err == nil {
		value, err = feeds[a.info.Name].latest(ctx, a, path)
	}
	if errors.Is(err, errUnsupported) {
		return rc.Params{"cursor": nil}, nil
	}
	if err != nil {
		return nil, err
	}
	raw, err := json.Marshal(cursor{a.info.Name, value, path, now().UnixMilli()})
	return rc.Params{"cursor": string(raw)}, err
}

func rcChanged(ctx context.Context, in rc.Params) (rc.Params, error) {
	raw, err := in.GetString("cursor")
	if err != nil {
		return nil, err
	}
	a, path, err := openAccount(ctx, in)
	if err != nil && !errors.Is(err, errUnsupported) {
		return nil, err
	}
	var c cursor
	age := func() time.Duration { return now().Sub(time.UnixMilli(c.Time)) }
	if err != nil || json.Unmarshal([]byte(raw), &c) != nil ||
		c.Kind != a.info.Name || c.Path != path || age() < 0 || age() > maxCursorAge {
		return rc.Params{"changed": true}, nil
	}
	changed, err := feeds[c.Kind].changed(ctx, a, path, c.Value)
	if err != nil {
		if ctx.Err() != nil {
			return nil, err
		}
		fs.Logf(nil, "Change check failed, assuming changes: %v", err)
		changed = true
	}
	return rc.Params{"changed": changed}, nil
}

// Google Drive reports changes for the whole drive, not per folder. A file moved
// out of a folder only shows its new parents, so narrowing the feed down to one
// folder could miss it.
func driveQuery(a *account, extra url.Values) string {
	extra.Set("supportsAllDrives", "true")
	if id := a.get("team_drive"); id != "" {
		extra.Set("driveId", id)
		extra.Set("includeItemsFromAllDrives", "true")
	}
	return extra.Encode()
}

func driveLatest(ctx context.Context, a *account, _ string) (string, error) {
	var out struct {
		Token string `json:"startPageToken"`
	}
	err := callJSON(ctx, a.client, "GET", driveAPI+"/changes/startPageToken?"+driveQuery(a, url.Values{}), nil, &out)
	if err == nil && out.Token == "" {
		err = errUnsupported
	}
	return out.Token, err
}

func driveChanged(ctx context.Context, a *account, _, token string) (bool, error) {
	var out struct {
		Next    string            `json:"nextPageToken"`
		New     string            `json:"newStartPageToken"`
		Changes []json.RawMessage `json:"changes"`
	}
	query := url.Values{
		"pageToken":      {token},
		"pageSize":       {"1"},
		"includeRemoved": {"true"},
		"fields":         {"nextPageToken,newStartPageToken,changes(changeType)"},
	}
	err := callJSON(ctx, a.client, "GET", driveAPI+"/changes?"+driveQuery(a, query), nil, &out)
	// An empty page with a next page is not the end yet, so it proves nothing.
	return err != nil || len(out.Changes) > 0 || out.Next != "" || out.New == "", err
}

func dropboxLatest(ctx context.Context, a *account, path string) (string, error) {
	if path != "" {
		path = "/" + path
	}
	var out struct {
		Cursor string `json:"cursor"`
	}
	err := callJSON(ctx, a.client, "POST", dropboxAPI+"/files/list_folder/get_latest_cursor",
		map[string]any{"path": path, "recursive": true, "include_deleted": true}, &out)
	if err == nil && out.Cursor == "" {
		err = errUnsupported
	}
	return out.Cursor, err
}

func dropboxChanged(ctx context.Context, a *account, _, value string) (bool, error) {
	var out struct {
		Entries []json.RawMessage `json:"entries"`
		Cursor  string            `json:"cursor"`
		HasMore bool              `json:"has_more"`
	}
	err := callJSON(ctx, a.client, "POST", dropboxAPI+"/files/list_folder/continue", map[string]any{"cursor": value}, &out)
	return err != nil || len(out.Entries) > 0 || out.HasMore || out.Cursor == "", err
}

// OneDrive for Business and SharePoint only offer the feed for a whole library.
func oneDriveLatest(ctx context.Context, a *account, _ string) (string, error) {
	base, drive := graphAPI[a.get("region")], a.get("drive_id")
	if base == "" || drive == "" {
		return "", errUnsupported
	}
	var out struct {
		Link string `json:"@odata.deltaLink"`
	}
	err := callJSON(ctx, a.client, "GET", base+"/drives/"+url.PathEscape(drive)+"/root/delta?token=latest", nil, &out)
	if err == nil && out.Link == "" {
		err = errUnsupported
	}
	return out.Link, err
}

func oneDriveChanged(ctx context.Context, a *account, _, link string) (bool, error) {
	if base := graphAPI[a.get("region")]; base == "" || !strings.HasPrefix(link, base+"/") {
		return true, fmt.Errorf("cursor belongs to another server") // never send the sign-in there
	}
	var out struct {
		Items []json.RawMessage `json:"value"`
		Next  string            `json:"@odata.nextLink"`
		Delta string            `json:"@odata.deltaLink"`
	}
	err := callJSON(ctx, a.client, "GET", link, nil, &out)
	return err != nil || len(out.Items) > 0 || out.Next != "" || out.Delta == "", err
}

const etagQuery = `<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns"><d:prop><d:getetag/><oc:permissions/></d:prop></d:propfind>`

// Nextcloud and ownCloud change a folder's ETag whenever anything below it changes.
func etagLatest(ctx context.Context, a *account, path string) (string, error) {
	if vendor := a.get("vendor"); vendor != "nextcloud" && vendor != "owncloud" && vendor != "infinitescale" {
		return "", errUnsupported
	}
	address, err := url.Parse(strings.TrimRight(a.get("url"), "/") + "/")
	if err != nil {
		return "", err
	}
	if path != "" {
		address = address.JoinPath(path)
	}
	req, err := http.NewRequestWithContext(ctx, "PROPFIND", address.String(), strings.NewReader(etagQuery))
	if err != nil {
		return "", err
	}
	req.Header.Set("Depth", "0")
	req.Header.Set("Content-Type", "application/xml")
	pass := a.get("pass")
	if pass != "" {
		if pass, err = obscure.Reveal(pass); err != nil {
			return "", err
		}
	}
	req.SetBasicAuth(a.get("user"), pass)
	resp, err := a.client.Do(req)
	if err != nil {
		return "", err
	}
	defer func() { _ = resp.Body.Close() }()
	if resp.StatusCode != http.StatusMultiStatus {
		return "", &httpError{resp.StatusCode, http.StatusText(resp.StatusCode)}
	}
	var out struct {
		Responses []struct {
			Stats []struct {
				Status string `xml:"status"`
				ETag   string `xml:"prop>getetag"`
				Perms  string `xml:"prop>permissions"`
			} `xml:"propstat"`
		} `xml:"response"`
	}
	if err = xml.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&out); err != nil {
		return "", err
	}
	if len(out.Responses) != 1 {
		return "", errUnsupported
	}
	for _, stat := range out.Responses[0].Stats {
		if !strings.Contains(stat.Status, "200") || stat.ETag == "" {
			continue
		}
		if strings.Contains(stat.Perms, "M") {
			return "", errUnsupported // external storage can change behind the server's back
		}
		return stat.ETag, nil
	}
	return "", errUnsupported
}

func etagChanged(ctx context.Context, a *account, path, value string) (bool, error) {
	current, err := etagLatest(ctx, a, path)
	return err != nil || current != value, err
}
