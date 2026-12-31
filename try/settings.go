package main

import (
	"errors"
	"io/fs"
	"os"
	"slices"
	"strings"
)

// The names in try/.env that this program writes. Docker Compose reads the same file.
const (
	publishableKey = "STRIPE_PUBLISHABLE_KEY"
	secretKey      = "STRIPE_SECRET_KEY"
	webhookSecret  = "STRIPE_WEBHOOK_SECRET"
	webAppDir      = "WEB_APP_DIR"
	userID         = "USER_ID"
	groupID        = "GROUP_ID"
	dockerGroupID  = "DOCKER_GROUP_ID"
	hogwarts       = "HOGWARTS"
)

// settings is the file try/.env: one NAME=value on each line.
type settings struct {
	path  string
	lines []string
}

func readSettings(path string) (*settings, error) {
	content, err := os.ReadFile(path)
	if err != nil && !errors.Is(err, fs.ErrNotExist) {
		return nil, err
	}
	s := &settings{path: path}
	if text := strings.TrimSpace(string(content)); text != "" {
		s.lines = strings.Split(text, "\n")
	}
	return s, nil
}

func (s *settings) get(name string) string {
	if i := s.lineOf(name); i >= 0 {
		return strings.TrimSpace(strings.TrimPrefix(s.lines[i], name+"="))
	}
	return ""
}

// set changes the values given and leaves every other line alone. An empty value removes its line.
func (s *settings) set(values map[string]string) error {
	for name, value := range values {
		i := s.lineOf(name)
		switch line := name + "=" + value; {
		case value == "" && i >= 0:
			s.lines = slices.Delete(s.lines, i, i+1)
		case value == "":
		case i >= 0:
			s.lines[i] = line
		default:
			s.lines = append(s.lines, line)
		}
	}
	// It holds a key, so it is for its owner only.
	return os.WriteFile(s.path, []byte(strings.Join(s.lines, "\n")+"\n"), 0o600)
}

// environment is every setting, as a command wants it.
func (s *settings) environment() []string {
	return slices.DeleteFunc(slices.Clone(s.lines), func(line string) bool {
		return strings.HasPrefix(line, "#") || !strings.Contains(line, "=")
	})
}

func (s *settings) lineOf(name string) int {
	return slices.IndexFunc(s.lines, func(line string) bool { return strings.HasPrefix(line, name+"=") })
}
