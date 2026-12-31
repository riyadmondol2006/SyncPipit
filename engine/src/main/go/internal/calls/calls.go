// Package calls adds SyncPipit's own remote-control calls to rclone's: streamed
// listings, verified transfers, pinned server identities, raw config access and
// cheap "did anything change" checks.
package calls

import (
	"context"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/rc"
)

func add(path, title, help string, fn rc.Func) {
	rc.Add(rc.Call{Path: "syncpipit/" + path, Title: title, Help: help, Fn: fn})
}

// Setup applies process-wide defaults that suit a phone. Call it once, before the first request.
func Setup(ctx context.Context) {
	ci := fs.GetConfig(ctx)
	ci.AskPassword = false // there is no terminal to ask on
	ci.Transfers = 4
	ci.Checkers = 4
	ci.LowLevelRetries = 5
	ci.ConnectTimeout = fs.Duration(20 * time.Second)
	ci.Timeout = fs.Duration(90 * time.Second)
	ci.BufferSize = 4 << 20
	ci.UserAgent = "SyncPipit"
	// The app can be frozen between two polls; results must still be there when it wakes up.
	rc.Opt.JobExpireDuration = fs.Duration(time.Hour)
	installIdentityChecks(ctx)
	installPKCE()
}
