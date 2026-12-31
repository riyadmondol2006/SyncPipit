package calls

import (
	"context"
	"fmt"
	"os"
	"slices"
	"strings"

	"github.com/rclone/rclone/fs/cache"
	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/fs/config/obscure"
	"github.com/rclone/rclone/fs/rc"
)

func init() {
	add("config-put", "Write settings of one remote without starting its setup questions.",
		`Parameters: name, values (map), secrets (names of values to obscure), remove
(keys to drop), replace (bool: drop everything else first).`, rcConfigPut)
	add("config-rename", "Move the settings of one remote to another name, replacing it.",
		"Parameters: from, to.", rcConfigRename)
	add("reveal", "Undo rclone's obscuring of a stored password.", "Parameters: value.", rcReveal)
	add("config-delete", "Delete remotes.", "Parameters: names.", rcConfigDelete)
}

// save reports failure, which config.SaveConfig only logs, and drops
// connections made with the old settings.
func save() error {
	if err := config.LoadedData().Save(); err != nil {
		return fmt.Errorf("couldn't save engine config: %w", err)
	}
	cache.Clear()
	return nil
}

func rcConfigPut(_ context.Context, in rc.Params) (rc.Params, error) {
	name, err := in.GetString("name")
	if err != nil {
		return nil, err
	}
	var values map[string]string
	if err = in.GetStructMissingOK("values", &values); err != nil {
		return nil, err
	}
	var secrets, remove []string
	if err = in.GetStructMissingOK("secrets", &secrets); err != nil {
		return nil, err
	}
	if err = in.GetStructMissingOK("remove", &remove); err != nil {
		return nil, err
	}
	data := config.LoadedData()
	if replace, _ := in.GetBool("replace"); replace {
		data.DeleteSection(name)
	}
	for _, key := range remove {
		data.DeleteKey(name, key)
	}
	for key, value := range values {
		if strings.ContainsAny(key+value, "\r\n") {
			return nil, fmt.Errorf("%s: line breaks are not allowed", key)
		}
		if slices.Contains(secrets, key) {
			if value, err = obscure.Obscure(value); err != nil {
				return nil, err
			}
		}
		data.SetValue(name, key, value)
	}
	return nil, save()
}

func rcReveal(_ context.Context, in rc.Params) (rc.Params, error) {
	value, err := in.GetString("value")
	if err != nil {
		return nil, err
	}
	clear, err := obscure.Reveal(value)
	return rc.Params{"value": clear}, err
}

func rcConfigRename(_ context.Context, in rc.Params) (rc.Params, error) {
	from, err := in.GetString("from")
	if err != nil {
		return nil, err
	}
	to, err := in.GetString("to")
	if err != nil {
		return nil, err
	}
	data := config.LoadedData()
	if !data.HasSection(from) {
		return nil, fmt.Errorf("no remote called %q", from)
	}
	data.DeleteSection(to)
	for _, key := range data.GetKeyList(from) {
		value, _ := data.GetValue(from, key)
		data.SetValue(to, key, value)
	}
	data.DeleteSection(from)
	return nil, save()
}

func rcConfigDelete(_ context.Context, in rc.Params) (rc.Params, error) {
	var names []string
	if err := in.GetStruct("names", &names); err != nil {
		return nil, err
	}
	data := config.LoadedData()
	for _, name := range names {
		data.DeleteSection(name)
	}
	return nil, save()
}

// OpenConfig selects the encrypted config file. A file that this password cannot
// open (the Android Keystore lost its key, or the file is damaged) is set aside,
// because rclone would abort the process on it; its accounts then need a new sign-in.
func OpenConfig(path, password string) error {
	if err := config.SetConfigPath(path); err != nil {
		return err
	}
	if err := config.SetConfigPassword(password); err != nil {
		return err
	}
	file, err := os.Open(path)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	_, err = config.Decrypt(file)
	_ = file.Close()
	if err == nil {
		return nil
	}
	if renameErr := os.Rename(path, path+".unreadable"); renameErr != nil {
		return fmt.Errorf("engine config can't be read (%w) or set aside: %v", err, renameErr)
	}
	return config.SetConfigPassword(password) // a failed attempt clears it
}
