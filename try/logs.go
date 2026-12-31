package main

import (
	"encoding/json"
	"fmt"
	"io"
	"os/exec"
	"time"

	tea "charm.land/bubbletea/v2"
)

type logsClosedMsg struct{}

// showLogs gives the whole terminal to a part's log until he presses Ctrl+C.
func showLogs(t *tools, p part) tea.Cmd {
	cmd := t.stack.compose(t.ctx, "logs", "--follow", "--no-log-prefix", "--tail", "100", p.service)
	return tea.Exec(&logs{cmd: cmd, name: p.name()}, func(error) tea.Msg { return logsClosedMsg{} })
}

type logs struct {
	cmd  *exec.Cmd
	name string
	out  io.Writer
}

func (l *logs) SetStdin(io.Reader)      {}
func (l *logs) SetStdout(out io.Writer) { l.out = out }
func (l *logs) SetStderr(io.Writer)     {}

func (l *logs) Run() error {
	fmt.Fprintf(l.out, "The log of %s. Ctrl+C goes back.\n\n", l.name)
	return follow(l.cmd, func(line string) { fmt.Fprintln(l.out, readable(line)) })
}

// readable makes a line of our services' JSON logs one for people. Others stay as they are.
func readable(line string) string {
	var entry struct {
		Timestamp time.Time `json:"@timestamp"`
		Log       struct{ Level string }
		Message   string
		Error     struct {
			StackTrace string `json:"stack_trace"`
		}
	}
	if json.Unmarshal([]byte(line), &entry) != nil || entry.Timestamp.IsZero() {
		return line
	}
	text := fmt.Sprintf("%s %-5s %s", entry.Timestamp.Local().Format(time.TimeOnly), entry.Log.Level, entry.Message)
	if entry.Error.StackTrace != "" {
		text += "\n" + entry.Error.StackTrace
	}
	return text
}
