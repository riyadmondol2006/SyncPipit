package calls

import (
	"encoding/json"
	"os"
	"strings"
	"testing"

	"github.com/rclone/rclone/fs"
)

// The Kotlin catalogue test checks its form fields against this file.
// Refresh it after an rclone update with: UPDATE_OPTIONS=1 go test ./internal/calls
const optionsFile = "../../../../test/resources/backend-options.json"

func TestBackendOptionsFileIsCurrent(t *testing.T) {
	type option struct {
		Name     string `json:"name"`
		Password bool   `json:"password,omitempty"`
		Required bool   `json:"required,omitempty"`
	}
	options := map[string][]option{}
	for _, info := range fs.Registry {
		seen := map[string]bool{}
		for _, o := range info.Options {
			if !seen[o.Name] {
				seen[o.Name] = true
				options[info.Name] = append(options[info.Name], option{o.Name, o.IsPassword, o.Required})
			}
		}
	}
	raw, err := json.MarshalIndent(options, "", " ")
	if err != nil {
		t.Fatal(err)
	}
	want := string(raw) + "\n"
	if os.Getenv("UPDATE_OPTIONS") != "" {
		if err = os.WriteFile(optionsFile, []byte(want), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	got, err := os.ReadFile(optionsFile)
	if err != nil || strings.TrimSpace(string(got)) != strings.TrimSpace(want) {
		t.Fatalf("%s is out of date (%v)", optionsFile, err)
	}
}
