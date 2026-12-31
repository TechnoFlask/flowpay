package main

import (
	"context"
	"fmt"
	"net/url"
	"runtime"
	"strings"
	"time"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
)

// panel is where he lives: every part, how it is doing, and ways to break it.
type panel struct {
	*tools
	at     int
	states map[string]state
	idea   int
	// doing is the one thing going on, such as "Stopping kafka".
	doing   string
	lines   []string
	message string
	// menu asks before everything is stopped or deleted.
	question string
	menu     menu
}

const (
	stopAll   = "Stop everything"
	deleteAll = "Delete everything"
	sure      = "Yes, delete it all"
	never     = "Never mind"
)

var ideas = []string{
	"Stop kafka, then send money.\nThe sender is done at once.\nStart kafka again: does the\nother person get their notice?",
	"Kill payment while a card\npayment is on its way.\nStart it again: is the money\nadded once, twice or never?",
	"Kill wallet just as you\npress Send. The page says\nProcessing. Start wallet:\ndid you pay once?",
	"Stop temporal and add money.\nThen start it again.",
	"Send from the same wallet in\ntwo browsers at once, more\nthan it holds together.",
	"Stop postgres. What does\nevery page say? Does all of\nit come back by itself?",
	"Kill gateway while the other\nperson watches their wallet,\nstart it, and send them money.",
	"Hand in a form with a PAN\nwhose digits are 9999: the\nregistry never answers.",
}

func newPanel(t *tools) screen { return &panel{tools: t} }

func (s *panel) Init() tea.Cmd { return s.askStates }

func (s *panel) Update(msg tea.Msg) (screen, tea.Cmd) {
	switch msg := msg.(type) {
	case statesMsg:
		if msg.err == nil {
			s.states = msg.states
		} else {
			s.message = "Docker doesn't answer: is it running?"
		}
		return s, tick(time.Second)
	case tickMsg:
		return s, s.askStates
	case saidMsg:
		s.lines = append(s.lines, msg.line)
		return s, msg.work.next
	case finishedMsg:
		if s.message = s.doing + ": done"; msg.err != nil {
			s.message = s.doing + ": " + msg.err.Error()
		} else {
			s.lines = nil
		}
		wasDeleting := s.doing == "Deleting everything"
		if s.doing = ""; wasDeleting && msg.err == nil {
			return newChecking(s.tools), nil
		}
		return s, nil
	case logsClosedMsg:
		return s, nil
	case tea.KeyPressMsg:
		if s.question != "" {
			return s.answer(msg)
		}
		return s.press(msg.String())
	}
	return s, nil
}

func (s *panel) press(key string) (screen, tea.Cmd) {
	selected := parts[s.at]
	switch key {
	case "up":
		s.at = (s.at + len(parts) - 1) % len(parts)
	case "down":
		s.at = (s.at + 1) % len(parts)
	case "s":
		if s.states[selected.service].isUp() {
			return s, s.composeWith("Stopping "+selected.name(), "stop", selected.service)
		}
		// `compose start` would also start whatever it depends on, which he may have stopped on purpose.
		return s, s.composeWith("Starting "+selected.name(), "up", "-d", "--no-deps", selected.service)
	case "k":
		if s.states[selected.service].isUp() {
			return s, s.composeWith("Killing "+selected.name(), "kill", selected.service)
		}
	case "a":
		return s, s.do("Starting everything", s.stack.up)
	case "b":
		if !selected.isOurs() && selected.service != "web-app" {
			s.message = selected.name() + " isn't ours: there is no code to change"
			return s, nil
		}
		return s, s.do("Rebuilding "+selected.name(), func(ctx context.Context, say func(string)) error {
			return s.stack.rebuild(ctx, selected, say)
		})
	case "l":
		return s, showLogs(s.tools, selected)
	case "t":
		s.idea = (s.idea + 1) % len(ideas)
	case "o":
		s.show(appURL)
	case "g":
		s.show(fmt.Sprintf("http://localhost:%d", port{3000, "GRAFANA_PORT"}.current(s.stack.settings)))
	case "i":
		s.reportBug()
	case "p":
		if s.stack.settings.get(hogwarts) != "" {
			return newPeople(s.tools), nil
		}
		if s.doing == "" {
			return newMovingIn(s.tools), nil
		}
	case "x":
		s.question = "FlowPay keeps running when you quit this program."
		s.menu = menu{choices: []string{never, stopAll, deleteAll}}
	case "q":
		return s, tea.Quit
	}
	return s, nil
}

func (s *panel) answer(msg tea.Msg) (screen, tea.Cmd) {
	choice := s.menu.update(msg)
	if choice != "" {
		s.question = ""
	}
	switch choice {
	case stopAll:
		return s, s.composeWith("Stopping everything", "stop")
	case deleteAll:
		s.question = "Every account, wallet and payment on this computer is deleted for good. Sure?"
		s.menu = menu{choices: []string{never, sure}}
	case sure:
		return s, s.do("Deleting everything", s.stack.deleteAll)
	}
	return s, nil
}

func (s *panel) composeWith(doing string, args ...string) tea.Cmd {
	return s.do(doing, func(ctx context.Context, say func(string)) error {
		return follow(s.stack.compose(ctx, append([]string{"--progress=plain"}, args...)...), say)
	})
}

// do runs one thing at a time.
func (s *panel) do(doing string, what func(context.Context, func(string)) error) tea.Cmd {
	if s.doing != "" {
		s.message = "Wait for this first"
		return nil
	}
	s.doing, s.message, s.lines = doing, "", nil
	_, cmd := s.begin(what)
	return cmd
}

func (s *panel) show(address string) {
	s.message = "Opened " + address
	if open(address) != nil {
		s.message = "Open this in your browser: " + address
	}
}

// reportBug opens a new issue with what we need to know. He reads it before he sends it, and no
// key, log or name is in it.
func (s *panel) reportBug() {
	origin, err := s.stack.origin(s.ctx)
	if err != nil {
		s.message = err.Error()
		return
	}
	commit, _ := s.stack.command(s.ctx, "git", "rev-parse", "--short", "HEAD").Output()
	docker, _ := checkDocker(s.ctx)
	var b strings.Builder
	b.WriteString("**What I did**\n\n\n**What happened**\n\n\n**What I expected**\n\n\n---\n")
	fmt.Fprintf(&b, "FlowPay %s, Docker %s, %s %s\n\n", strings.TrimSpace(string(commit)), docker.detail, runtime.GOOS, runtime.GOARCH)
	for _, p := range parts {
		fmt.Fprintf(&b, "- %s: %s\n", p.name(), s.states[p.service])
	}
	s.show(webAddress(origin) + "/issues/new?body=" + url.QueryEscape(b.String()))
	s.message = "Opened a new issue in your browser"
}

// webAddress of git@github.com:owner/repo.git or https://github.com/owner/repo.git.
func webAddress(origin string) string {
	origin = strings.TrimSuffix(origin, ".git")
	if path, isSSH := strings.CutPrefix(origin, "git@github.com:"); isSSH {
		return "https://github.com/" + path
	}
	return origin
}

func (s *panel) View() string {
	up := 0
	for _, p := range parts {
		if s.states[p.service] == running {
			up++
		}
	}
	var b strings.Builder
	b.WriteString(sand.Render("FlowPay") + "  " + quiet.Render(fmt.Sprintf("%d of %d running", up, len(parts))) + "   " + sand.Render(appURL) + "\n\n")
	b.WriteString(lipgloss.JoinHorizontal(lipgloss.Top, s.partsView(), s.sideView()) + "\n")

	switch {
	case s.question != "":
		return b.String() + "  " + s.question + "\n\n  " + s.menu.view()
	case s.doing != "":
		b.WriteString("  " + yellow.Render("● "+s.doing+"…") + "\n" + last(s.lines, 2))
	case s.message == "" && s.states != nil && up < len(parts):
		b.WriteString("  " + yellow.Render("Not everything is running. Press a to start the rest.") + "\n")
	default:
		b.WriteString("  " + shorten(s.message, 110) + "\n" + last(s.lines, 6))
	}
	b.WriteString("\n" + help("s", "start or stop", "k", "kill", "l", "logs", "b", "rebuild after a code change"))
	b.WriteString(help("o", "open the app", "g", "Grafana", "p", "Hogwarts", "t", "another idea", "i", "report a bug"))
	return b.String() + help("a", "start everything", "x", "stop or delete everything", "q", "quit")
}

func (s *panel) partsView() string {
	var b strings.Builder
	b.WriteString("  " + sand.Render("Services") + "\n")
	for i, p := range parts {
		if p.service == "postgres" {
			b.WriteString("  " + sand.Render("Underneath") + "\n")
		}
		now := s.states[p.service]
		if i == s.at {
			b.WriteString("  " + picked.Render(cell("▸ "+p.name(), 20)+cell(string(now), 10)) + "\n")
			continue
		}
		b.WriteString("    " + cell(p.name(), 18) + coloured(now) + "\n")
	}
	return lipgloss.NewStyle().Width(36).Render(b.String())
}

func coloured(s state) string {
	switch s {
	case running:
		return green.Render(string(s))
	case starting:
		return yellow.Render(string(s))
	default:
		return red.Render(string(s))
	}
}

func (s *panel) sideView() string {
	admin, password := s.stack.adminLogin()
	return sand.Render("Try this") + "\n" + cell(ideas[s.idea], 30) + "\n\n" +
		sand.Render("Made-up details that work") + "\n" +
		"PAN    ABCPE1234F, once\n" +
		"Card   4242 4242 4242 4242\n" +
		"       any later date, any code\n" +
		"Admin  " + admin + "\n" +
		"       " + password
}

// help is a row of keys and what they do.
func help(pairs ...string) string {
	line := "  "
	for i := 0; i < len(pairs); i += 2 {
		line += sand.Render(pairs[i]) + " " + quiet.Render(pairs[i+1]) + "   "
	}
	return line + "\n"
}
