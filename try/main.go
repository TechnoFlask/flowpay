// Sets FlowPay up on this computer, runs it, and helps to break it. See README.md.
package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"

	tea "charm.land/bubbletea/v2"
)

func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run() error {
	folder, err := findTryFolder()
	if err != nil {
		return err
	}
	settings, err := readSettings(filepath.Join(folder, ".env"))
	if err != nil {
		return err
	}
	ctx, stop := context.WithCancel(context.Background())
	tools := &tools{ctx: ctx, stack: stack{folder, settings}}

	_, err = tea.NewProgram(&app{tools: tools, screen: firstScreen(tools)}).Run()

	// A command that is still going is stopped, and waited for: a compile left behind would be in
	// the way of the next one.
	stop()
	tools.working.Wait()
	return err
}

// findTryFolder looks next to the program and in the folder it was started from, and upwards.
func findTryFolder() (string, error) {
	program, _ := os.Executable()
	here, _ := os.Getwd()
	for _, folder := range []string{here, filepath.Dir(program)} {
		for ; folder != filepath.Dir(folder); folder = filepath.Dir(folder) {
			for _, candidate := range []string{folder, filepath.Join(folder, "try")} {
				if _, err := os.Stat(filepath.Join(candidate, "hogwarts.go")); err == nil {
					return candidate, nil
				}
			}
		}
	}
	return "", errors.New("start this from inside FlowPay's folder:\n  git clone https://github.com/TechnoFlask/flowpay.git && cd flowpay")
}

// firstScreen is the control panel once FlowPay has been set up.
func firstScreen(t *tools) screen {
	if out, _ := t.stack.compose(t.ctx, "ps", "--all", "--quiet").Output(); len(out) > 0 {
		return newPanel(t)
	}
	return newChecking(t)
}

// screen is what fills the terminal. Its Update answers with the screen to show next, mostly itself.
type screen interface {
	Init() tea.Cmd
	Update(tea.Msg) (screen, tea.Cmd)
	View() string
}

// app shows one screen at a time.
type app struct {
	tools  *tools
	screen screen
}

func (a *app) Init() tea.Cmd { return a.screen.Init() }

func (a *app) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyPressMsg:
		if msg.String() == "ctrl+c" {
			return a, tea.Quit
		}
	case tea.WindowSizeMsg:
		a.tools.height = msg.Height
	}
	next, cmd := a.screen.Update(msg)
	if next != a.screen {
		a.screen = next
		cmd = tea.Batch(cmd, next.Init())
	}
	return a, cmd
}

func (a *app) View() tea.View {
	view := tea.NewView(page.Render(a.screen.View()))
	view.AltScreen = true
	view.WindowTitle = "FlowPay"
	view.BackgroundColor, view.ForegroundColor = navy, paper
	return view
}

// tools is what every screen works with.
type tools struct {
	ctx     context.Context
	stack   stack
	height  int
	working sync.WaitGroup
}

// work is something slow that goes on in the background and reports to the screen that began it.
type work struct{ reports chan tea.Msg }

type (
	// saidMsg is a line of what the work is printing.
	saidMsg struct {
		work *work
		line string
	}
	finishedMsg struct {
		work *work
		err  error
	}
)

func (t *tools) begin(do func(ctx context.Context, say func(string)) error) (*work, tea.Cmd) {
	w := &work{reports: make(chan tea.Msg, 100)}
	report := func(msg tea.Msg) {
		select {
		case w.reports <- msg:
		case <-t.ctx.Done():
		}
	}
	t.working.Go(func() {
		err := do(t.ctx, func(line string) { report(saidMsg{w, line}) })
		report(finishedMsg{w, err})
	})
	return w, w.next
}

// next waits for the following report. The screen asks for it again after each line.
func (w *work) next() tea.Msg { return <-w.reports }
