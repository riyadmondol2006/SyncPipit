package calls

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path"
	"strings"
	"sync/atomic"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/accounting"
	"github.com/rclone/rclone/fs/hash"
	"github.com/rclone/rclone/fs/operations"
	"github.com/rclone/rclone/fs/rc"
	"github.com/rclone/rclone/fs/walk"
)

// entry is one file or folder. Keys are short because a photo library can
// easily have 100 000 of them.
type entry struct {
	Path   string            `json:"p"`
	Size   int64             `json:"s"`
	Time   int64             `json:"t"`
	Dir    bool              `json:"d,omitempty"`
	Hashes map[string]string `json:"h,omitempty"`
}

var (
	errVanished    = errors.New("a folder was removed while it was being listed")
	errUndecodable = errors.New("no name in this folder could be decrypted: wrong password, or the folder holds unencrypted files")
)

var listID atomic.Int64

func init() {
	add("list", "Stream a complete listing to a file, one JSON object per line.",
		`Parameters: fs, remote, out (file to write), recurse, hash (bool).
Paths are relative to remote. Fails as a whole if any directory cannot be read,
so callers never mistake a partial listing for deleted files.`, rcList)
	add("stat", "Return one file or folder, or null when it does not exist.",
		"Parameters: fs, remote, hash (bool).", rcStat)
}

func epochMillis(t time.Time) int64 {
	if t.Year() < 1970 { // unset, or a server that sends zero dates
		return 0
	}
	return t.UnixMilli()
}

// freeHashes returns the hash types f reports without reading the file or running a command.
func freeHashes(f fs.Fs) []hash.Type {
	if f.Features().SlowHash {
		return nil
	}
	return f.Hashes().Array()
}

func toEntry(ctx context.Context, item fs.DirEntry, name string, types []hash.Type) entry {
	o, ok := item.(fs.Object)
	if !ok {
		return entry{Path: name, Dir: true}
	}
	e := entry{Path: name, Size: o.Size(), Time: epochMillis(o.ModTime(ctx))}
	for _, t := range types {
		if sum, err := o.Hash(ctx, t); err == nil && sum != "" {
			if e.Hashes == nil {
				e.Hashes = map[string]string{}
			}
			e.Hashes[t.String()] = sum
		}
	}
	return e
}

func backendName(f fs.Fs) string {
	if info := fs.FindFromFs(f); info != nil {
		return info.Name
	}
	return ""
}

// walkAll passes everything below dir to fn and stops at the first folder it cannot read.
func walkAll(ctx context.Context, f fs.Fs, dir string, recurse bool, fn func(fs.DirEntries) error) error {
	if flush := f.Features().DirCacheFlush; flush != nil {
		flush() // folder ids may be stale if the folder was replaced since the last run
	}
	// Google Drive's one-call listing can drop errors and return a partial result:
	// https://github.com/rclone/rclone/issues/10791
	if recurse && f.Features().ListR != nil && backendName(fs.UnWrapFs(f)) != "drive" {
		return walk.ListR(ctx, f, dir, true, -1, walk.ListAll, fn)
	}
	depth := 1
	if recurse {
		depth = -1
	}
	return walk.Walk(ctx, f, dir, true, depth, func(_ string, entries fs.DirEntries, err error) error {
		if err != nil {
			return err
		}
		return fn(entries)
	})
}

func rcList(ctx context.Context, in rc.Params) (rc.Params, error) {
	f, dir, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	outPath, err := in.GetString("out")
	if err != nil {
		return nil, err
	}
	recurse, _ := in.GetBool("recurse")
	var types []hash.Type
	if wantHash, _ := in.GetBool("hash"); wantHash {
		types = freeHashes(f)
	}

	file, err := os.Create(outPath)
	if err != nil {
		return nil, err
	}
	defer func() { _ = file.Close() }()
	w := bufio.NewWriterSize(file, 256<<10)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)

	prefix := ""
	if dir != "" {
		prefix = dir + "/"
	}
	count := 0
	// Some backends log an unreadable folder, count it and carry on without it.
	group := fmt.Sprintf("list/%d", listID.Add(1))
	ctx = accounting.WithStatsGroup(ctx, group)
	defer func() { _, _ = rc.Calls.Get("core/stats-delete").Fn(ctx, rc.Params{"group": group}) }()
	err = walkAll(ctx, f, dir, recurse, func(entries fs.DirEntries) error {
		for _, item := range entries {
			if err := ctx.Err(); err != nil {
				return err
			}
			count++
			e := toEntry(ctx, item, deviceName(strings.TrimPrefix(item.Remote(), prefix)), types)
			if err := enc.Encode(&e); err != nil {
				return err
			}
		}
		return nil
	})
	if errors.Is(err, fs.ErrorDirNotFound) {
		// Only a missing root may be reported as "not found"; anything else is a moving target.
		if _, rootErr := f.List(ctx, dir); rootErr == nil {
			err = errVanished
		}
	}
	if err == nil {
		err = accounting.Stats(ctx).GetLastError()
	}
	if err != nil {
		return nil, err
	}
	if count == 0 && dir == "" {
		if err = checkDecryptable(ctx, f); err != nil {
			return nil, err
		}
	}
	if err = w.Flush(); err != nil {
		return nil, err
	}
	return rc.Params{"count": count}, nil
}

// checkDecryptable tells an empty encrypted folder from one where every name was
// skipped because the password is wrong. The second must never look like "all files deleted".
func checkDecryptable(ctx context.Context, f fs.Fs) error {
	unwrap := f.Features().UnWrap
	if unwrap == nil {
		return nil
	}
	raw, err := unwrap().List(ctx, "")
	if err != nil {
		return err
	}
	if len(raw) > 0 {
		return errUndecodable
	}
	return nil
}

func rcStat(ctx context.Context, in rc.Params) (rc.Params, error) {
	f, remote, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	var types []hash.Type
	if wantHash, _ := in.GetBool("hash"); wantHash {
		types = freeHashes(f)
	}
	o, err := f.NewObject(ctx, remote)
	if err == nil {
		return rc.Params{"item": toEntry(ctx, o, path.Base(remote), types)}, nil
	}
	if !errors.Is(err, fs.ErrorObjectNotFound) && !errors.Is(err, fs.ErrorIsDir) && !errors.Is(err, fs.ErrorNotAFile) {
		return nil, err
	}
	item, err := operations.StatJSON(ctx, f, remote, &operations.ListJSONOpt{DirsOnly: true, NoMimeType: true})
	if errors.Is(err, fs.ErrorDirNotFound) || (err == nil && item == nil) {
		return rc.Params{"item": nil}, nil
	}
	if err != nil {
		return nil, fmt.Errorf("couldn't look up folder: %w", err)
	}
	return rc.Params{"item": entry{Path: path.Base(remote), Dir: true}}, nil
}
