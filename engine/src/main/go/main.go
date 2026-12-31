// Package main is SyncPipit's native transfer engine: a thin JNI-callable
// wrapper around rclone's remote-control API. All sync decisions are made in
// Kotlin; this library only lists, copies and deletes.
package main

/*
#include <stdlib.h>
*/
import "C"

import (
	"encoding/json"
	"fmt"
	"os"
	"runtime/debug"
	"sync"
	"unsafe"

	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/fs/log"
	_ "github.com/rclone/rclone/fs/operations"
	_ "github.com/rclone/rclone/fs/sync"
	"github.com/rclone/rclone/librclone/librclone"
)

type initOptions struct {
	ConfigPath     string            `json:"configPath"`
	ConfigPassword string            `json:"configPassword"`
	Env            map[string]string `json:"env"`
	MemoryLimitMB  int64             `json:"memoryLimitMb"`
}

var (
	initOnce sync.Once
	initErr  error
)

func initialise(raw string) error {
	initOnce.Do(func() {
		var opt initOptions
		if initErr = json.Unmarshal([]byte(raw), &opt); initErr != nil {
			return
		}
		for k, v := range opt.Env {
			if initErr = os.Setenv(k, v); initErr != nil {
				return
			}
		}
		if opt.MemoryLimitMB > 0 {
			debug.SetMemoryLimit(opt.MemoryLimitMB << 20)
		}
		log.Handler.SetOutput(logs.write)
		if initErr = config.SetConfigPath(opt.ConfigPath); initErr != nil {
			return
		}
		if opt.ConfigPassword != "" {
			if initErr = config.SetConfigPassword(opt.ConfigPassword); initErr != nil {
				return
			}
		}
		librclone.Initialize()
	})
	return initErr
}

//export spInit
func spInit(input *C.char) *C.char {
	if err := initialise(C.GoString(input)); err != nil {
		return C.CString(err.Error())
	}
	return nil
}

//export spRpc
func spRpc(method, input *C.char, status *C.int) (result *C.char) {
	defer func() {
		if r := recover(); r != nil {
			*status = 500
			out, _ := json.Marshal(map[string]any{"error": fmt.Sprintf("panic: %v", r), "status": 500})
			result = C.CString(string(out))
		}
	}()
	out, code := librclone.RPC(C.GoString(method), C.GoString(input))
	*status = C.int(code)
	return C.CString(out)
}

//export spFree
func spFree(p *C.char) { C.free(unsafe.Pointer(p)) }

func main() {}
