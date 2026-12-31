package calls

import (
	"context"
	"errors"
	"fmt"
	"hash/crc32"
	"os"
	"path"
	"strings"
	"sync"
	"time"

	"github.com/rclone/rclone/backend/local"
	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config/configmap"
	"github.com/rclone/rclone/fs/hash"
	"github.com/rclone/rclone/fs/operations"
	"github.com/rclone/rclone/fs/rc"
	"github.com/rclone/rclone/lib/encoder"
)

// The Kotlin side recognises these texts, see ErrorClassifier.kt.
var (
	errChanged = errors.New("source file changed during the transfer")
	errVerify  = errors.New("verification failed")
	errExists  = errors.New("another file appeared under this name")
)

func init() {
	add("upload", "Copy a local file to a remote and verify it.",
		`Parameters: local (absolute path), fs, remote, lenient (bool: accept a different
size and hash, for services that rewrite documents), new (bool: fail when the remote
has a file of this name). Returns the stored item.`, rcUpload)
	add("download", "Copy a remote file to a local path and verify it.",
		`Parameters: fs, remote, local (absolute path, overwritten). Does not set the
modification time. Returns the remote item.`, rcDownload)
	add("same", "Compare a local and a remote file by a common hash.",
		"Parameters: local, fs, remote. Returns same: true, false, or null when there is no common hash.", rcSame)
	add("movedir", "Move or rename a folder.", "Parameters: fs, from, to.", rcMoveDir)
}

// localFs addresses device files by absolute path.
var localFs = sync.OnceValues(func() (fs.Fs, error) {
	return local.NewFs(context.Background(), "local", "/", configmap.Simple{"encoding": "Raw"})
})

// Android decides whether times can be set on shared storage, so Kotlin does it and reads the result back.
var localFsNoTimes = sync.OnceValues(func() (fs.Fs, error) {
	return local.NewFs(context.Background(), "local", "/", configmap.Simple{"encoding": "Raw", "no_set_modtime": "true"})
})

// localName turns an absolute device path into a name for localFs. rclone gives characters
// such as "／" a special meaning, so they have to be quoted to reach the disk unchanged.
func localName(file string) string {
	return encoder.MultiEncoder(encoder.EncodeRaw).ToStandardPath(strings.TrimPrefix(file, "/"))
}

// deviceName undoes a difference between names as rclone lists them and as the app passes them in.
// rclone doubles its quote character "‛" in listings, but accepts it single.
func deviceName(name string) string {
	if !strings.ContainsRune(name, encoder.QuoteRune) {
		return name
	}
	parts := strings.Split(name, "/")
	for i, part := range parts {
		single := strings.ReplaceAll(part, "‛‛", "‛")
		if encoder.Standard.Decode(single) == encoder.Standard.Decode(part) {
			parts[i] = single
		}
	}
	return strings.Join(parts, "/")
}

// checkName refuses the few names that would come back from the service as another
// name, for example with a line break in it. The next sync would take the file for deleted.
func checkName(remote string) error {
	for _, part := range strings.Split(remote, "/") {
		if deviceName(encoder.Standard.Encode(encoder.Standard.Decode(part))) != part {
			return fmt.Errorf("invalid name: %q can't be stored unchanged", part)
		}
	}
	return nil
}

func localObject(ctx context.Context, file string) (fs.Object, error) {
	f, err := localFs()
	if err != nil {
		return nil, err
	}
	o, err := f.NewObject(ctx, localName(file))
	if err != nil {
		return nil, fmt.Errorf("local file: %w", err)
	}
	return o, nil
}

func rcUpload(ctx context.Context, in rc.Params) (rc.Params, error) {
	file, err := in.GetString("local")
	if err != nil {
		return nil, err
	}
	f, remote, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	if err = checkName(remote); err != nil {
		return nil, err
	}
	lenient, _ := in.GetBool("lenient")
	src, err := localObject(ctx, file)
	if err != nil {
		return nil, err
	}
	dst, err := f.NewObject(ctx, remote)
	if errors.Is(err, fs.ErrorObjectNotFound) {
		dst = nil
	} else if err != nil {
		return nil, err
	}
	if isNew, _ := in.GetBool("new"); isNew && dst != nil {
		return nil, errExists
	}

	ctx, ci := fs.AddConfig(ctx)
	ci.IgnoreSize, ci.IgnoreChecksum = lenient, lenient

	// Copy never skips "equal" files, unlike operations/copyfile, and checks size and hash itself.
	size, modTime := src.Size(), src.ModTime(ctx)
	changed := func() bool {
		now, err := os.Stat(file)
		return err != nil || now.Size() != size || !now.ModTime().Equal(modTime)
	}
	_, err = operations.Copy(ctx, f, dst, remote, src)
	if err != nil {
		if ctx.Err() != nil {
			removePartial(f, remote, src)
		} else if changed() {
			// Backends report this in many ways, most often as a broken connection.
			return nil, fmt.Errorf("%w: %v", errChanged, err)
		}
		return nil, err
	}

	// Asked for before the next request: rclone hashes the file again once it has changed.
	hashType, sent := hash.None, ""
	if !lenient {
		if hashType, sent, err = sentHash(ctx, src, f); err != nil {
			return nil, err
		}
	}
	stored, err := freshObject(ctx, f, remote)
	if err != nil {
		return nil, fmt.Errorf("%w: uploaded file can't be read back: %v", errVerify, err)
	}
	if !lenient {
		if stored.Size() >= 0 && stored.Size() != size {
			return nil, fmt.Errorf("%w: sent %d bytes but the remote has %d", errVerify, size, stored.Size())
		}
		if hashType != hash.None {
			got, err := stored.Hash(ctx, hashType)
			if err != nil {
				return nil, err
			}
			if got != "" && !hash.Equals(sent, got) {
				return nil, fmt.Errorf("%w: %v hashes differ", errVerify, hashType)
			}
		}
	}
	// If the file has changed since it was read, the caller sees that by its time and sends it again.
	return rc.Params{"item": toEntry(ctx, stored, path.Base(remote), freeHashes(f))}, nil
}

// freshObject asks the service again instead of trusting what the upload returned.
// Some object stores need a moment before a new file is visible.
func freshObject(ctx context.Context, f fs.Fs, remote string) (o fs.Object, err error) {
	for _, wait := range []time.Duration{0, 500 * time.Millisecond, 2 * time.Second} {
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(wait):
		}
		if o, err = f.NewObject(ctx, remote); !errors.Is(err, fs.ErrorObjectNotFound) {
			return o, err
		}
	}
	return nil, err
}

// sentHash returns the hash rclone picks for this pair of services, computed while the
// file was read for the upload. hash.None when f has none it can tell cheaply.
func sentHash(ctx context.Context, src fs.Object, f fs.Fs) (hash.Type, string, error) {
	if f.Features().SlowHash {
		return hash.None, "", nil
	}
	t := src.Fs().Hashes().Overlap(f.Hashes()).GetOne()
	if t == hash.None {
		return t, "", nil
	}
	sum, err := src.Hash(ctx, t)
	return t, sum, err
}

// partialName is the temporary name rclone uploads to before renaming, see checkPartial in fs/operations/copy.go.
func partialName(ctx context.Context, remote string, src fs.Object) string {
	sum := crc32.ChecksumIEEE([]byte(remote + fs.Fingerprint(ctx, src, true)))
	suffix := fmt.Sprintf(".%08x%s", sum, fs.GetConfig(ctx).PartialSuffix)
	if len(path.Base(remote)) > 100 {
		return operations.TruncateString(remote, len(remote)-len(suffix)) + suffix
	}
	return remote + suffix
}

// removePartial cleans up after a cancelled upload: rclone tries too, but with the cancelled context.
func removePartial(f fs.Fs, remote string, src fs.Object) {
	if !f.Features().PartialUploads {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	name := partialName(ctx, remote, src)
	o, err := f.NewObject(ctx, name)
	if err == nil {
		err = o.Remove(ctx)
	}
	if err != nil && !errors.Is(err, fs.ErrorObjectNotFound) {
		fs.Logf(f, "Couldn't remove unfinished upload %q: %v", name, err)
	}
}

func rcDownload(ctx context.Context, in rc.Params) (rc.Params, error) {
	file, err := in.GetString("local")
	if err != nil {
		return nil, err
	}
	f, remote, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	device, err := localFsNoTimes()
	if err != nil {
		return nil, err
	}
	src, err := f.NewObject(ctx, remote)
	if err != nil {
		return nil, err
	}
	if err = os.Remove(file); err != nil && !os.IsNotExist(err) {
		return nil, err
	}

	ctx, ci := fs.AddConfig(ctx)
	ci.Inplace = true         // the caller already passes a temporary name
	ci.MultiThreadStreams = 1 // FAT and exFAT cards fill the gaps with zeros first

	before := toEntry(ctx, src, path.Base(remote), freeHashes(f))
	if _, err = operations.Copy(ctx, device, nil, localName(file), src); err != nil {
		return nil, err
	}
	if len(before.Hashes) == 0 {
		// Without a hash only a second look can tell that the file was replaced halfway through.
		after, err := f.NewObject(ctx, remote)
		if err != nil {
			return nil, err
		}
		if after.Size() != src.Size() || epochMillis(after.ModTime(ctx)) != before.Time {
			return nil, errChanged
		}
	}
	return rc.Params{"item": before}, nil
}

func rcSame(ctx context.Context, in rc.Params) (rc.Params, error) {
	file, err := in.GetString("local")
	if err != nil {
		return nil, err
	}
	f, remote, err := rc.GetFsAndRemote(ctx, in)
	if err != nil {
		return nil, err
	}
	src, err := localObject(ctx, file)
	if err != nil {
		return nil, err
	}
	dst, err := f.NewObject(ctx, remote)
	if err != nil {
		return nil, err
	}
	if dst.Size() >= 0 && dst.Size() != src.Size() {
		return rc.Params{"same": false}, nil
	}
	equal, used, err := operations.CheckHashes(ctx, src, dst)
	if err != nil {
		return nil, err
	}
	if used == hash.None {
		return rc.Params{"same": nil}, nil
	}
	return rc.Params{"same": equal}, nil
}

func rcMoveDir(ctx context.Context, in rc.Params) (rc.Params, error) {
	f, err := rc.GetFs(ctx, in)
	if err != nil {
		return nil, err
	}
	from, err := in.GetString("from")
	if err != nil {
		return nil, err
	}
	to, err := in.GetString("to")
	if err != nil {
		return nil, err
	}
	return nil, operations.DirMove(ctx, f, from, to)
}
