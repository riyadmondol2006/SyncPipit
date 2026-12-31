package calls

import (
	"context"
	"log/slog"
	"sync"
	"time"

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

// Log receives every line rclone logs.
func Log(level slog.Level, text string) { logs.write(level, text) }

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

func init() {
	add("logs", "Return and clear buffered log lines.", "", func(context.Context, rc.Params) (rc.Params, error) {
		return rc.Params{"lines": logs.drain()}, nil
	})
}
