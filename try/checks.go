package main

import (
	"context"
	"fmt"
	"net"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"syscall"
)

type verdict int

const (
	good verdict = iota
	// tight may work, but he should know.
	tight
	bad
)

// check is one thing FlowPay needs from this computer.
type check struct {
	name    string
	verdict verdict
	detail  string
	// fix is what to do about it, commands included.
	fix []string
	// port is set when it is taken and FlowPay could use another one instead.
	port *port
}

// port is one FlowPay listens on. Those with a setting can move; the others are written down in
// more places than one, such as the addresses Keycloak sends logins back to.
type port struct {
	number  int
	setting string
}

var ports = []port{
	{number: 4200}, {number: 8080}, {number: 8081}, {number: 8082}, {number: 8083}, {number: 8084}, {number: 8085},
	{number: 9080},
	{5432, "POSTGRES_PORT"}, {9094, "KAFKA_PORT"}, {9083, "KAFKA_CONNECT_PORT"}, {7233, "TEMPORAL_PORT"},
	{9233, "TEMPORAL_UI_PORT"}, {3000, "GRAFANA_PORT"}, {4317, "OTLP_GRPC_PORT"}, {4318, "OTLP_HTTP_PORT"},
}

// current is the number in use: the one he moved it to, or the usual one.
func (p port) current(s *settings) int {
	if moved, err := strconv.Atoi(s.get(p.setting)); p.setting != "" && err == nil {
		return moved
	}
	return p.number
}

const gigabyte = 1 << 30

// checkComputer looks at everything the start would otherwise trip over, minutes later.
func checkComputer(ctx context.Context, s stack) []check {
	docker, memory := checkDocker(ctx)
	if docker.verdict == bad {
		return []check{docker}
	}
	checks := []check{docker, checkCompose(ctx), checkGit(), checkMemory(memory), checkDisk()}
	if out, _ := s.compose(ctx, "ps", "--quiet").Output(); len(out) > 0 {
		return append(checks, check{name: "Ports", detail: "FlowPay is running and has them"})
	}
	return append(checks, checkPorts(ctx, s.settings)...)
}

func checkDocker(ctx context.Context) (result check, memory int) {
	result = check{name: "Docker", verdict: bad}
	if _, err := exec.LookPath("docker"); err != nil {
		result.detail = "not installed"
		result.fix = []string{"Install it: https://docs.docker.com/engine/install"}
		return result, 0
	}
	out, err := exec.CommandContext(ctx, "docker", "info", "--format", "{{.ServerVersion}} {{.MemTotal}}").CombinedOutput()
	answer := string(out)
	switch {
	case strings.Contains(answer, "permission denied"):
		result.detail = "you may not use it yet"
		result.fix = []string{"sudo usermod -aG docker $USER", "Then log out of your computer and in again."}
	case err != nil && runtime.GOOS == "linux":
		result.detail = "not running"
		result.fix = []string{"sudo systemctl start docker"}
	case err != nil:
		result.detail = "not running"
		result.fix = []string{"Open Docker Desktop, and wait until it says it is running."}
	default:
		version, bytes, _ := strings.Cut(strings.TrimSpace(answer), " ")
		memory, _ = strconv.Atoi(bytes)
		result.detail = version
		if result.verdict = good; !atLeast(version, 25, 0) {
			result.verdict = bad
			result.fix = []string{"FlowPay needs Docker 25 or newer: https://docs.docker.com/engine/install"}
		}
	}
	return result, memory
}

func checkCompose(ctx context.Context) check {
	out, err := exec.CommandContext(ctx, "docker", "compose", "version", "--short").Output()
	version := strings.TrimSpace(string(out))
	if err != nil || !atLeast(version, 2, 24) {
		return check{
			name: "Docker Compose", verdict: bad, detail: "needs 2.24 or newer",
			fix: []string{"Install it: https://docs.docker.com/compose/install/linux"},
		}
	}
	return check{name: "Docker Compose", detail: version}
}

func checkGit() check {
	if _, err := exec.LookPath("git"); err != nil {
		return check{name: "Git", verdict: bad, detail: "not installed", fix: []string{"It fetches the web app's code."}}
	}
	return check{name: "Git", detail: "installed"}
}

func checkMemory(bytes int) check {
	result := check{name: "Memory", detail: fmt.Sprintf("%.0f GB", float64(bytes)/gigabyte)}
	switch {
	case bytes < 5*gigabyte:
		result.verdict = bad
		result.fix = []string{"FlowPay uses 4.5 GB. Give Docker more, or use a bigger computer."}
	case bytes < 10*gigabyte:
		result.verdict = tight
		result.fix = []string{"FlowPay uses 4.5 GB. Close what you don't need, such as browser tabs."}
	}
	return result
}

func checkDisk() check {
	var disk syscall.Statfs_t
	// Where Docker keeps its images on Linux. Elsewhere they are on the only disk there is.
	if syscall.Statfs("/var/lib/docker", &disk) != nil && syscall.Statfs("/", &disk) != nil {
		return check{name: "Disk", verdict: tight, detail: "couldn't look"}
	}
	free := int(disk.Bavail) * int(disk.Bsize)
	result := check{name: "Disk", detail: fmt.Sprintf("%d GB free", free/gigabyte)}
	if free < 15*gigabyte {
		result.verdict = tight
		result.fix = []string{"The images, the libraries and the data can need up to 15 GB."}
	}
	return result
}

func checkPorts(ctx context.Context, s *settings) []check {
	var taken []check
	for _, p := range ports {
		number := p.current(s)
		if isFree(number) {
			continue
		}
		result := check{
			name: fmt.Sprintf("Port %d", number), verdict: bad, detail: "taken by " + ownerOf(ctx, number),
			fix: []string{"Stop that program."},
		}
		if p.setting != "" {
			result.port = &p
			result.fix = []string{"Stop that program, or let FlowPay use another port."}
		}
		taken = append(taken, result)
	}
	if len(taken) == 0 {
		return []check{{name: "Ports", detail: fmt.Sprintf("all %d are free", len(ports))}}
	}
	return taken
}

// isFree tries both addresses: a database that listens on localhost only is in the way too.
func isFree(number int) bool {
	for _, host := range []string{"127.0.0.1", ""} {
		listener, err := net.Listen("tcp", net.JoinHostPort(host, strconv.Itoa(number)))
		if err != nil {
			return false
		}
		listener.Close()
	}
	return true
}

var (
	ssOwner   = regexp.MustCompile(`\("([^"]+)",pid=(\d+)`)
	lsofOwner = regexp.MustCompile(`(?m)^p(\d+)\nc(.+)$`)
)

func ownerOf(ctx context.Context, number int) string {
	if runtime.GOOS == "linux" {
		out, _ := exec.CommandContext(ctx, "ss", "-Hltnp", fmt.Sprintf("sport = :%d", number)).Output()
		if found := ssOwner.FindSubmatch(out); found != nil {
			return fmt.Sprintf("%s (process %s)", found[1], found[2])
		}
		// Only root sees other people's programs.
		return fmt.Sprintf("another user's program: sudo ss -ltnp 'sport = :%d'", number)
	}
	out, _ := exec.CommandContext(ctx, "lsof", "-nP", fmt.Sprintf("-iTCP:%d", number), "-sTCP:LISTEN", "-Fpc").Output()
	if found := lsofOwner.FindSubmatch(out); found != nil {
		return fmt.Sprintf("%s (process %s)", found[2], found[1])
	}
	return "another program"
}

// moveTaken gives every movable port that is taken the first free number from 10000 above it.
func moveTaken(checks []check, s *settings) error {
	moved := make(map[string]string)
	for _, c := range checks {
		if c.port == nil {
			continue
		}
		number := c.port.number + 10000
		for !isFree(number) {
			number++
		}
		moved[c.port.setting] = strconv.Itoa(number)
	}
	return s.set(moved)
}

// atLeast compares versions such as 29.4.1 or v2.24.0-desktop.1.
func atLeast(version string, major, minor int) bool {
	var gotMajor, gotMinor int
	fmt.Sscanf(strings.TrimPrefix(version, "v"), "%d.%d", &gotMajor, &gotMinor)
	return gotMajor > major || gotMajor == major && gotMinor >= minor
}

// open shows an address in his browser.
func open(address string) error {
	name := "xdg-open"
	if runtime.GOOS == "darwin" {
		name = "open"
	}
	cmd := exec.Command(name, address)
	cmd.Env = os.Environ()
	return cmd.Start()
}
