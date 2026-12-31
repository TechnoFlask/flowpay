package main

import (
	"strings"

	tea "charm.land/bubbletea/v2"
)

// movingIn shows the story of hogwarts.go while seed.go acts it out.
type movingIn struct {
	*tools
	lines []string
	err   error
	menu  menu
}

const toPanel = "To the control panel"

func newMovingIn(t *tools) screen { return &movingIn{tools: t} }

func (s *movingIn) Init() tea.Cmd {
	s.err, s.lines, s.menu = nil, nil, menu{}
	_, cmd := s.begin(s.stack.seed)
	return cmd
}

func (s *movingIn) Update(msg tea.Msg) (screen, tea.Cmd) {
	switch msg := msg.(type) {
	case saidMsg:
		s.lines = append(s.lines, msg.line)
		return s, msg.work.next
	case finishedMsg:
		if s.err = msg.err; s.err != nil {
			s.menu = menu{choices: []string{tryAgain, toPanel}}
			return s, nil
		}
		return newPeople(s.tools), nil
	}
	switch s.menu.update(msg) {
	case tryAgain:
		return s, s.Init()
	case toPanel:
		return newPanel(s.tools), nil
	}
	return s, nil
}

func (s *movingIn) View() string {
	var b strings.Builder
	b.WriteString(title("Hogwarts moves in"))
	for _, line := range s.lines[max(len(s.lines)-max(s.height-10, 8), 0):] {
		b.WriteString("  " + green.Render("✓") + " " + shorten(line, 100) + "\n")
	}
	if s.err == nil {
		return b.String() + "  " + yellow.Render("●")
	}
	b.WriteString("  " + red.Render("✗ "+shorten(s.err.Error(), 160)) + "\n\n")
	b.WriteString("  " + quiet.Render("Trying again goes on where it stopped: nobody pays twice.") + "\n\n")
	return b.String() + "  " + s.menu.view()
}

// peopleList is who can log in, once they have moved in.
type peopleList struct{ *tools }

func newPeople(t *tools) screen { return &peopleList{t} }

func (s *peopleList) Init() tea.Cmd { return nil }

func (s *peopleList) Update(msg tea.Msg) (screen, tea.Cmd) {
	if key, ok := msg.(tea.KeyPressMsg); ok {
		if key.String() == "o" {
			open(appURL)
			return s, nil
		}
		return newPanel(s.tools), nil
	}
	return s, nil
}

func (s *peopleList) View() string {
	var b strings.Builder
	b.WriteString(title("who lives here"))
	b.WriteString("  Everybody's password is " + sand.Render(everyonesPassword) + "\n\n")
	balances := endBalances()
	for _, p := range people {
		about := string(p.ending)
		if p.ending == verified {
			about = "moved in with ₹" + balances[p].String()
		}
		b.WriteString("  " + cell(p.name(), 20) + cell(p.email(), 34) + quiet.Render(about) + "\n")
	}
	b.WriteString("  " + cell(theHead.name(), 20) + cell(theHead.email(), 34) + quiet.Render("admin, sees the daybook") + "\n\n")
	return b.String() + "  " + quiet.Render("o  open FlowPay     any other key  to the control panel")
}
