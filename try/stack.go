package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

const appURL = "http://localhost:4200"

// part is a container he can look at, stop and kill.
type part struct {
	service string
	// port is where one of our own services says whether it is ready.
	port int
}

func (p part) name() string { return strings.TrimSuffix(p.service, "-service") }

func (p part) isOurs() bool { return p.port != 0 }

func (p part) hasDatabase() bool { return p.isOurs() && p.service != "gateway-service" }

var parts = []part{
	{"gateway-service", 8080},
	{"kyc-service", 8081},
	{"wallet-service", 8082},
	{"payment-service", 8084},
	{"notification-service", 8083},
	{"reporting-service", 8085},
	{service: "web-app"},
	{service: "postgres"},
	{service: "kafka"},
	{service: "kafka-connect"},
	{service: "keycloak"},
	{service: "temporal"},
	{service: "stripe-payments"},
}

type state string

const (
	running  state = "running"
	starting state = "starting"
	stopped  state = "stopped"
	killed   state = "killed"
	crashed  state = "crashed"
	missing  state = "not there"
)

func (s state) isUp() bool { return s == running || s == starting }

// stack runs Docker Compose on try/compose.yaml.
type stack struct {
	dir      string
	settings *settings
}

// repo is the folder of the backend's repository.
func (s stack) repo() string { return filepath.Dir(s.dir) }

func (s stack) compose(ctx context.Context, args ...string) *exec.Cmd {
	return s.command(ctx, "docker", append([]string{"compose"}, args...)...)
}

func (s stack) command(ctx context.Context, name string, args ...string) *exec.Cmd {
	cmd := exec.CommandContext(ctx, name, args...)
	cmd.Dir = s.dir
	// The settings come last, so they win over a key left in the shell, which might be a live one.
	cmd.Env = append(os.Environ(), s.settings.environment()...)
	// Asked nicely first, so that Compose can end in good order.
	cmd.Cancel = func() error { return cmd.Process.Signal(syscall.SIGINT) }
	cmd.WaitDelay = 15 * time.Second
	return cmd
}

// follow runs a command and hands over each line it prints.
func follow(cmd *exec.Cmd, say func(string)) error {
	out, in := io.Pipe()
	cmd.Stdout, cmd.Stderr = in, in
	done := make(chan error, 1)
	go func() {
		err := cmd.Run()
		in.Close()
		done <- err
	}()
	lines := bufio.NewScanner(out)
	lines.Buffer(nil, 1<<20)
	for lines.Scan() {
		say(lines.Text())
	}
	// Only a line over the limit ends the loop early: the command must not wait for a reader.
	io.Copy(io.Discard, out)
	return <-done
}

func (s stack) fetchWebApp(ctx context.Context, say func(string)) error {
	// ../../flowpay-frontend is where compose.yaml looks when nothing else is set.
	folder := filepath.Join(filepath.Dir(s.repo()), "flowpay-frontend")
	if set := s.settings.get(webAppDir); set != "" {
		folder = set
	}
	if _, err := os.Stat(filepath.Join(folder, "Dockerfile")); err == nil {
		say("Already in " + folder)
		return nil
	}
	origin, err := s.origin(ctx)
	if err != nil {
		return err
	}
	cmd := s.command(ctx, "git", "clone", strings.TrimSuffix(origin, ".git")+"-frontend.git", folder)
	// Without a login it fails, and doesn't wait for a password nobody can see it ask for.
	cmd.Env = append(cmd.Env, "GIT_TERMINAL_PROMPT=0", "GIT_SSH_COMMAND=ssh -o BatchMode=yes")
	if err := follow(cmd, say); err != nil {
		return fmt.Errorf("couldn't fetch it: may you see that repository on GitHub? You can also clone it yourself, to %s", folder)
	}
	return nil
}

// origin is where this repository was cloned from.
func (s stack) origin(ctx context.Context) (string, error) {
	out, err := s.command(ctx, "git", "remote", "get-url", "origin").Output()
	if err != nil {
		return "", fmt.Errorf("this folder isn't a clone of FlowPay's repository: %w", err)
	}
	return strings.TrimSpace(string(out)), nil
}

// compile builds the services' jars in a container that runs as the person at the keyboard.
func (s stack) compile(ctx context.Context, say func(string)) error {
	err := s.settings.set(map[string]string{
		userID:        strconv.Itoa(os.Getuid()),
		groupID:       strconv.Itoa(os.Getgid()),
		dockerGroupID: dockerGroup(),
	})
	if err != nil {
		return err
	}
	// Two compiles at once are in each other's way, and one can outlive its command: when he quits,
	// or closes the terminal.
	const name = "flowpay-try-compile"
	remove := func() { exec.Command("docker", "rm", "--force", name).Run() }
	remove()
	defer remove()
	return follow(s.compose(ctx, "run", "--rm", "--name", name, "compile"), say)
}

// dockerGroup may use Docker's socket. Docker Desktop hands the socket to containers as root's.
func dockerGroup() string {
	if info, err := os.Stat("/var/run/docker.sock"); err == nil && runtime.GOOS == "linux" {
		return strconv.Itoa(int(info.Sys().(*syscall.Stat_t).Gid))
	}
	return "0"
}

func (s stack) buildImages(ctx context.Context, say func(string)) error {
	return follow(s.compose(ctx, "--progress=plain", "build"), say)
}

// up starts everything and returns once every part is ready.
func (s stack) up(ctx context.Context, say func(string)) error {
	if err := follow(s.compose(ctx, "--progress=plain", "up", "-d"), say); err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, 3*time.Minute)
	defer cancel()
	for {
		states, err := s.states(ctx)
		if waiting := notReady(states); err == nil && len(waiting) == 0 {
			return nil
		} else if ctx.Err() != nil {
			return fmt.Errorf("still not ready after 3 minutes: %s", strings.Join(waiting, ", "))
		}
		pause(ctx, time.Second)
	}
}

func notReady(states map[string]state) []string {
	var names []string
	for _, p := range parts {
		if states[p.service] != running {
			names = append(names, p.name())
		}
	}
	return names
}

// rebuild puts changed code into one of our services, or into the web app.
func (s stack) rebuild(ctx context.Context, p part, say func(string)) error {
	if p.isOurs() {
		if err := s.compile(ctx, say); err != nil {
			return err
		}
	}
	if p.hasDatabase() {
		// New code can bring changes to its tables.
		if err := follow(s.compose(ctx, "run", "--rm", "--no-deps", "migrate-"+p.name()), say); err != nil {
			return err
		}
	}
	return follow(s.compose(ctx, "--progress=plain", "up", "-d", "--build", "--no-deps", p.service), say)
}

func (s stack) deleteAll(ctx context.Context, say func(string)) error {
	if err := follow(s.compose(ctx, "--progress=plain", "down", "--volumes", "--remove-orphans"), say); err != nil {
		return err
	}
	return s.settings.set(map[string]string{hogwarts: ""})
}

// states is how every part is doing. A part Docker doesn't know is missing.
func (s stack) states(ctx context.Context) (map[string]state, error) {
	out, err := s.compose(ctx, "ps", "--all", "--format", "json").Output()
	if err != nil {
		return nil, err
	}
	states := make(map[string]state)
	for line := range bytes.Lines(out) {
		var c container
		if err := json.Unmarshal(line, &c); err != nil {
			return nil, fmt.Errorf("docker compose ps answered something else: %w", err)
		}
		states[c.Service] = c.state()
	}

	// Our own services' images have no health check, so each is asked directly.
	var asked sync.WaitGroup
	var lock sync.Mutex
	for _, p := range parts {
		if states[p.service] == "" {
			states[p.service] = missing
		}
		if p.isOurs() && states[p.service] == running {
			asked.Go(func() {
				if !isHealthy(ctx, p.port) {
					lock.Lock()
					defer lock.Unlock()
					states[p.service] = starting
				}
			})
		}
	}
	asked.Wait()
	return states, nil
}

// container is a line of `docker compose ps`.
type container struct {
	Service  string
	State    string
	Health   string
	ExitCode int
}

func (c container) state() state {
	switch {
	case c.State == "running" && (c.Health == "" || c.Health == "healthy"):
		return running
	case c.State == "running", c.State == "restarting":
		return starting
	case c.State == "created":
		return stopped
	// 143 and 130 are what a program ends with when it was asked to stop.
	case c.ExitCode == 0, c.ExitCode == 143, c.ExitCode == 130:
		return stopped
	case c.ExitCode == 137:
		return killed
	default:
		return crashed
	}
}

func isHealthy(ctx context.Context, port int) bool {
	ctx, cancel := context.WithTimeout(ctx, time.Second)
	defer cancel()
	url := fmt.Sprintf("http://localhost:%d/actuator/health", port)
	request, _ := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	response, err := http.DefaultClient.Do(request)
	if err != nil {
		return false
	}
	response.Body.Close()
	return response.StatusCode == http.StatusOK
}

// pause waits, unless everything is being called off.
func pause(ctx context.Context, d time.Duration) {
	select {
	case <-ctx.Done():
	case <-time.After(d):
	}
}

// adminLogin is the admin that every new Keycloak starts with.
func (s stack) adminLogin() (email, password string) {
	content, _ := os.ReadFile(filepath.Join(s.repo(), "infra/keycloak/flowpay-realm.json"))
	var realm struct {
		Users []struct {
			Email       string
			Credentials []struct{ Value string }
			RealmRoles  []string
		}
	}
	json.Unmarshal(content, &realm)
	for _, user := range realm.Users {
		if slices.Contains(user.RealmRoles, "admin") && len(user.Credentials) > 0 {
			return user.Email, user.Credentials[0].Value
		}
	}
	return "", ""
}
