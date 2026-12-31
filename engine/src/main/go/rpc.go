package main

import (
	"bufio"
	"context"
	"encoding/json"
	"log/slog"
	"os"
	"sync"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/operations"
	"github.com/rclone/rclone/fs/rc"
)

// logRing keeps the most recent engine log lines so the app can show or export
// them without rclone ever writing a log file of its own.
type logRing struct {
	mu    sync.Mutex
	lines []logLine
}

type logLine struct {
	Time  int64  `json:"t"`
	Level string `json:"l"`
	Text  string `json:"m"`
}

const maxLogLines = 2000

var logs logRing

func (r *logRing) write(level slog.Level, text string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.lines) >= maxLogLines {
		r.lines = append(r.lines[:0], r.lines[maxLogLines/4:]...)
	}
	r.lines = append(r.lines, logLine{time.Now().UnixMilli(), level.String(), text})
}

func (r *logRing) drain() []logLine {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := r.lines
	r.lines = nil
	return out
}

// listEntry is one line of the listing file. Keys are short because a photo
// library can easily have 100 000 of them.
type listEntry struct {
	Path   string            `json:"p"`
	Size   int64             `json:"s"`
	Time   int64             `json:"t"`
	Dir    bool              `json:"d,omitempty"`
	Hashes map[string]string `json:"h,omitempty"`
	ID     string            `json:"i,omitempty"`
}

func init() {
	rc.Add(rc.Call{
		Path:  "syncpipit/list",
		Fn:    rcList,
		Title: "Stream a complete listing to a file, one JSON object per line.",
		Help: `Parameters: fs, remote, out (file to write), recurse, hash (bool).
Fails as a whole if any directory cannot be read, so callers never mistake a
partial listing for deleted files.`,
	})
	rc.Add(rc.Call{
		Path:  "syncpipit/logs",
		Fn:    func(context.Context, rc.Params) (rc.Params, error) { return rc.Params{"lines": logs.drain()}, nil },
		Title: "Return and clear buffered log lines.",
	})
}

func rcList(ctx context.Context, in rc.Params) (rc.Params, error) {
	f, remote, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	outPath, err := in.GetString("out")
	if err != nil {
		return nil, err
	}
	recurse, _ := in.GetBool("recurse")
	hash, _ := in.GetBool("hash")

	file, err := os.Create(outPath)
	if err != nil {
		return nil, err
	}
	defer func() { _ = file.Close() }()
	w := bufio.NewWriterSize(file, 256<<10)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)

	var files, dirs, bytes int64
	err = operations.ListJSON(ctx, f, remote, &operations.ListJSONOpt{Recurse: recurse, ShowHash: hash, NoMimeType: true},
		func(item *operations.ListJSONItem) error {
			e := listEntry{Path: item.Path, Size: item.Size, Time: item.ModTime.When.UnixMilli(), Dir: item.IsDir, Hashes: item.Hashes, ID: item.ID}
			if item.IsDir {
				dirs++
			} else {
				files++
				if item.Size > 0 {
					bytes += item.Size
				}
			}
			return enc.Encode(&e)
		})
	if err != nil {
		return nil, err
	}
	if err = w.Flush(); err != nil {
		return nil, err
	}
	fs.Debugf(f, "listed %d files and %d folders", files, dirs)
	return rc.Params{"files": files, "dirs": dirs, "bytes": bytes}, nil
}
