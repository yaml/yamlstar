//go:build !wasip1 && !js

package goyamlparser

import (
	"io"
	"os"

	"github.com/charmbracelet/x/term"
	"github.com/climit-cc/climit"
	"github.com/climit-cc/climit/profile"
)

func InteractiveTUI() bool {
	return term.IsTerminal(os.Stdout.Fd())
}

func StartTUI(file, value string, literal bool) string {
	p, err := NewProfile()
	if err != nil {
		return err.Error()
	}
	if !InteractiveTUI() {
		return "yaml --tui requires a terminal for output"
	}
	input := climit.StartInput{File: file}
	if literal {
		input = climit.StartInput{Literal: &value}
	} else if file == "-" || (file == "" && !term.IsTerminal(os.Stdin.Fd())) {
		data, err := io.ReadAll(os.Stdin)
		if err != nil {
			return err.Error()
		}
		value = string(data)
		input = climit.StartInput{Literal: &value}
	}
	if err := p.Start(nil, profile.Options{Input: input}); err != nil {
		return err.Error()
	}
	return ""
}
