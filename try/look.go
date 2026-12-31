package main

import (
	"strings"
	"time"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
)

// The web app's navy and sand.
var (
	navy  = lipgloss.Color("#14213d")
	paper = lipgloss.Color("#f3ead7")

	page   = lipgloss.NewStyle().Padding(1, 2)
	sand   = lipgloss.NewStyle().Foreground(lipgloss.Color("#ecd9b0")).Bold(true)
	quiet  = lipgloss.NewStyle().Foreground(lipgloss.Color("#a3adc2"))
	green  = lipgloss.NewStyle().Foreground(lipgloss.Color("#7fd1a4"))
	yellow = lipgloss.NewStyle().Foreground(lipgloss.Color("#f0c674"))
	red    = lipgloss.NewStyle().Foreground(lipgloss.Color("#f2a08f"))
	picked = lipgloss.NewStyle().Background(lipgloss.Color("#ecd9b0")).Foreground(navy).Bold(true)
)

func title(rest string) string { return sand.Render("FlowPay") + "  " + quiet.Render(rest) + "\n\n" }

// cell makes text as wide as a column, colours not counted.
func cell(text string, width int) string {
	return text + strings.Repeat(" ", max(width-lipgloss.Width(text), 0))
}

func mark(v verdict) string {
	return [...]string{good: green.Render("✓"), tight: yellow.Render("!"), bad: red.Render("✗")}[v]
}

// menu is a row of choices: arrows to move, Enter to choose.
type menu struct {
	choices []string
	at      int
}

// update answers with the choice, once there is one.
func (m *menu) update(msg tea.Msg) string {
	key, ok := msg.(tea.KeyPressMsg)
	if !ok || len(m.choices) == 0 {
		return ""
	}
	switch key.String() {
	case "right", "tab", "down":
		m.at = (m.at + 1) % len(m.choices)
	case "left", "shift+tab", "up":
		m.at = (m.at + len(m.choices) - 1) % len(m.choices)
	case "enter":
		return m.choices[m.at]
	}
	return ""
}

func (m *menu) view() string {
	shown := make([]string, len(m.choices))
	for i, choice := range m.choices {
		if shown[i] = " " + choice + " "; i == m.at {
			shown[i] = picked.Render(shown[i])
		}
	}
	return strings.Join(shown, " ")
}

// last is the end of what a command printed.
func last(lines []string, count int) string {
	shown := lines[max(len(lines)-count, 0):]
	var b strings.Builder
	for _, line := range shown {
		b.WriteString("  " + quiet.Render(shorten(line, 100)) + "\n")
	}
	return b.String()
}

func shorten(line string, width int) string {
	letters := []rune(strings.ReplaceAll(line, "\t", " "))
	if len(letters) <= width {
		return string(letters)
	}
	return string(letters[:width-1]) + "…"
}

type tickMsg time.Time

func tick(every time.Duration) tea.Cmd {
	return tea.Tick(every, func(t time.Time) tea.Msg { return tickMsg(t) })
}
