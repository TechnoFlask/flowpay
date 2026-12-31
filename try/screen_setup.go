package main

import (
	"context"
	"fmt"
	"slices"
	"strings"
	"time"

	"charm.land/bubbles/v2/textinput"
	tea "charm.land/bubbletea/v2"
)

// The three screens that get him from nothing to a running system.

// checking is step 1: is this computer ready?
type checking struct {
	*tools
	checks []check
	menu   menu
}

type checkedMsg []check

const (
	goOn       = "Continue"
	checkAgain = "Check again"
	otherPorts = "Use other ports"
	quit       = "Quit"
)

func newChecking(t *tools) screen { return &checking{tools: t} }

func (s *checking) Init() tea.Cmd {
	return func() tea.Msg { return checkedMsg(checkComputer(s.ctx, s.stack)) }
}

func (s *checking) Update(msg tea.Msg) (screen, tea.Cmd) {
	if checks, ok := msg.(checkedMsg); ok {
		s.checks, s.menu = checks, menu{choices: choicesAfter(checks)}
		return s, nil
	}
	switch s.menu.update(msg) {
	case goOn:
		return newKeys(s.tools), nil
	case otherPorts:
		moveTaken(s.checks, s.stack.settings)
		return newChecking(s.tools), nil
	case checkAgain:
		return newChecking(s.tools), nil
	case quit:
		return s, tea.Quit
	}
	return s, nil
}

func choicesAfter(checks []check) []string {
	switch {
	case slices.ContainsFunc(checks, func(c check) bool { return c.port != nil }):
		return []string{otherPorts, checkAgain, quit}
	case slices.ContainsFunc(checks, func(c check) bool { return c.verdict == bad }):
		return []string{checkAgain, quit}
	default:
		return []string{goOn, checkAgain, quit}
	}
}

func (s *checking) View() string {
	var b strings.Builder
	b.WriteString(title("step 1 of 3: is this computer ready?"))
	if s.checks == nil {
		return b.String() + "  Looking…"
	}
	for _, c := range s.checks {
		fmt.Fprintf(&b, "  %s %s%s\n", mark(c.verdict), cell(c.name, 18), quiet.Render(c.detail))
		for _, line := range c.fix {
			b.WriteString("      " + sand.Render(line) + "\n")
		}
	}
	return b.String() + "\n  " + s.menu.view()
}

// keys is step 2: his Stripe test keys.
type keys struct {
	*tools
	inputs   [2]textinput.Model
	at       int
	checking bool
	problem  string
}

type keysCheckedMsg struct{ err error }

func newKeys(t *tools) screen {
	s := &keys{tools: t}
	for i, name := range []string{publishableKey, secretKey} {
		s.inputs[i] = textinput.New()
		s.inputs[i].Prompt = ""
		s.inputs[i].SetWidth(50)
		s.inputs[i].SetValue(t.stack.settings.get(name))
	}
	s.inputs[0].Placeholder = "pk_test_…"
	s.inputs[1].Placeholder = "sk_test_…"
	s.inputs[1].EchoMode = textinput.EchoPassword
	return s
}

func (s *keys) Init() tea.Cmd { return s.inputs[0].Focus() }

func (s *keys) Update(msg tea.Msg) (screen, tea.Cmd) {
	switch msg := msg.(type) {
	case keysCheckedMsg:
		if s.checking = false; msg.err != nil {
			s.problem = msg.err.Error()
			return s, nil
		}
		return newStarting(s.tools), nil
	case tea.KeyPressMsg:
		if s.checking {
			return s, nil
		}
		switch msg.String() {
		case "esc":
			return newChecking(s.tools), nil
		case "ctrl+o":
			open(stripeKeysPage)
			return s, nil
		case "tab", "shift+tab", "up", "down":
			return s, s.focus(1 - s.at)
		case "enter":
			if s.at == 0 {
				return s, s.focus(1)
			}
			s.checking, s.problem = true, ""
			return s, s.check
		}
	}
	var cmd tea.Cmd
	s.inputs[s.at], cmd = s.inputs[s.at].Update(msg)
	return s, cmd
}

func (s *keys) focus(at int) tea.Cmd {
	s.inputs[s.at].Blur()
	s.at = at
	return s.inputs[at].Focus()
}

func (s *keys) check() tea.Msg {
	publishable, secret := strings.TrimSpace(s.inputs[0].Value()), strings.TrimSpace(s.inputs[1].Value())
	if err := checkKeys(s.ctx, publishable, secret); err != nil {
		return keysCheckedMsg{err}
	}
	signing, err := webhookSecretOf(s.ctx, secret)
	if err != nil {
		return keysCheckedMsg{err}
	}
	return keysCheckedMsg{s.stack.settings.set(map[string]string{
		publishableKey: publishable, secretKey: secret, webhookSecret: signing,
	})}
}

func (s *keys) View() string {
	var b strings.Builder
	b.WriteString(title("step 2 of 3: your Stripe test keys"))
	b.WriteString("  Adding money uses Stripe's test mode. No real card is ever charged.\n")
	b.WriteString("  Copy both keys from " + sand.Render(strings.TrimPrefix(stripeKeysPage, "https://")) + "\n\n")
	b.WriteString("  " + cell("Publishable key", 18) + s.inputs[0].View() + "\n")
	b.WriteString("  " + cell("Secret key", 18) + s.inputs[1].View() + "\n\n")
	b.WriteString("  " + quiet.Render("They stay in try/.env on this computer, and go to nobody but Stripe.") + "\n\n")
	switch {
	case s.checking:
		b.WriteString("  Asking Stripe…")
	case s.problem != "":
		b.WriteString("  " + red.Render("✗ "+s.problem))
	}
	return b.String() + "\n\n  " + quiet.Render("enter  next     ctrl+o  open that page     esc  back")
}

// startup is step 3: fetch, compile, build, start.
type startup struct {
	*tools
	steps  []step
	at     int
	work   *work
	since  time.Time
	now    time.Time
	lines  []string
	detail bool
	err    error
	states map[string]state
	menu   menu
}

type step struct {
	name, note string
	do         func(ctx context.Context, say func(string)) error
}

type statesMsg struct {
	states map[string]state
	err    error
}

const (
	tryAgain = "Try again"
	moveIn   = "Yes, let them in"
	empty    = "No, start empty"
)

func newStarting(t *tools) screen {
	return &startup{tools: t, since: time.Now(), now: time.Now(), steps: []step{
		{"Fetch the web app", "", t.stack.fetchWebApp},
		{"Compile the services", "only slow the first time", t.stack.compile},
		{"Build the images", "", t.stack.buildImages},
		{"Start everything", "", t.stack.up},
	}}
}

func (s *startup) Init() tea.Cmd { return tea.Batch(s.begin(), tick(time.Second)) }

func (s *startup) begin() tea.Cmd {
	s.err, s.lines, s.menu = nil, nil, menu{}
	var cmd tea.Cmd
	s.work, cmd = s.tools.begin(s.steps[s.at].do)
	return cmd
}

func (s *startup) isDone() bool { return s.at == len(s.steps) }

func (s *startup) Update(msg tea.Msg) (screen, tea.Cmd) {
	switch msg := msg.(type) {
	case saidMsg:
		s.lines = append(s.lines, msg.line)
		return s, msg.work.next
	case finishedMsg:
		if s.err = msg.err; s.err != nil {
			s.menu = menu{choices: []string{tryAgain, quit}}
			return s, nil
		}
		if s.at++; s.isDone() {
			s.menu = menu{choices: []string{moveIn, empty}}
			return s, nil
		}
		return s, s.begin()
	case statesMsg:
		s.states = msg.states
	case tickMsg:
		if s.isDone() {
			return s, nil
		}
		if s.err == nil {
			s.now = time.Time(msg)
		}
		if s.at < len(s.steps)-1 {
			return s, tick(time.Second)
		}
		return s, tea.Batch(tick(time.Second), s.askStates)
	case tea.KeyPressMsg:
		if msg.String() == "l" {
			s.detail = !s.detail
		}
	}
	switch s.menu.update(msg) {
	case tryAgain:
		return s, s.begin()
	case moveIn:
		return newMovingIn(s.tools), nil
	case empty:
		return newPanel(s.tools), nil
	case quit:
		return s, tea.Quit
	}
	return s, nil
}

func (t *tools) askStates() tea.Msg {
	states, err := t.stack.states(t.ctx)
	return statesMsg{states, err}
}

func (s *startup) View() string {
	var b strings.Builder
	b.WriteString(title("step 3 of 3: starting   " + s.now.Sub(s.since).Truncate(time.Second).String()))
	for i, step := range s.steps {
		sign := " "
		switch {
		case i < s.at:
			sign = green.Render("✓")
		case i == s.at && s.err != nil:
			sign = red.Render("✗")
		case i == s.at:
			sign = yellow.Render("●")
		}
		fmt.Fprintf(&b, "  %s %s%s\n", sign, cell(step.name, 28), quiet.Render(step.note))
	}
	b.WriteString("\n")
	switch {
	case s.isDone():
		b.WriteString("  " + green.Render("FlowPay is running") + " at " + sand.Render(appURL) + "\n\n")
		b.WriteString("  It is empty. Shall Harry Potter and ten others from Hogwarts move in? They sign up,\n")
		b.WriteString("  pay with test cards and send each other money, which takes about a minute.\n\n")
	case s.err != nil:
		b.WriteString(last(withoutStackTraces(s.lines), 12) + "\n  " + red.Render(shorten(s.err.Error(), 100)) + "\n\n")
	case s.detail:
		b.WriteString(last(s.lines, 14) + "\n")
	case s.at == len(s.steps)-1:
		b.WriteString(grid(s.states) + "\n")
	}
	if len(s.menu.choices) > 0 {
		return b.String() + "  " + s.menu.view()
	}
	return b.String() + "  " + quiet.Render("l  show what Docker says     ctrl+c  stop, and go on another time")
}

// withoutStackTraces leaves what went wrong, and not where in Java's own code.
func withoutStackTraces(lines []string) []string {
	return slices.DeleteFunc(slices.Clone(lines), func(line string) bool {
		line = strings.TrimSpace(line)
		return strings.HasPrefix(line, "at ") || strings.HasPrefix(line, "... ")
	})
}

func grid(states map[string]state) string {
	var b strings.Builder
	for i, p := range parts {
		sign := quiet.Render("·")
		if states[p.service] == running {
			sign = green.Render("✓")
		} else if states[p.service].isUp() {
			sign = yellow.Render("●")
		}
		b.WriteString("    " + cell(sign+" "+p.name(), 20))
		if i%4 == 3 {
			b.WriteString("\n")
		}
	}
	return b.String() + "\n"
}
