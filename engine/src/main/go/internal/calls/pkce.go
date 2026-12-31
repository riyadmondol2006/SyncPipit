package calls

import (
	"context"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config/configmap"
	"github.com/rclone/rclone/lib/oauthutil"
)

// Services that document PKCE (RFC 7636) for apps like ours but for which rclone does not use it.
var pkceBackends = []string{"drive", "onedrive"}

// installPKCE binds the browser sign-in to this process. The answer of the service arrives on a local port that any app
// on the phone could try to take over, and the client secret is public, so without PKCE a stolen code would be enough
// to open the account.
func installPKCE() {
	for _, name := range pkceBackends {
		info, err := fs.Find(name)
		if err != nil || info.Config == nil {
			fs.Errorf(nil, "no sign-in protection for %s: %v", name, err)
			continue
		}
		ask := info.Config
		info.Config = func(ctx context.Context, name string, m configmap.Mapper, in fs.ConfigIn) (*fs.ConfigOut, error) {
			out, err := ask(ctx, name, m, in)
			if err != nil || out == nil {
				return out, err
			}
			if opt, ok := out.OAuth.(*oauthutil.Options); ok && opt.OAuth2Config != nil {
				// Copies, because rclone shares one configuration between all remotes of a service.
				config, options := *opt.OAuth2Config, *opt
				config.UsePKCE = true
				options.OAuth2Config = &config
				out.OAuth = &options
			}
			return out, nil
		}
	}
}
