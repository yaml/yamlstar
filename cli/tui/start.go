//go:build !wasip1 && !js

package goyamlparser

import (
	"os"

	"github.com/charmbracelet/x/term"
	"github.com/climit-cc/climit/profile"
)

func InteractiveTUI() bool {
	return term.IsTerminal(os.Stdin.Fd()) && term.IsTerminal(os.Stdout.Fd())
}

func StartTUI(file, value string, literal bool) string {
	p, err := NewProfile()
	if err != nil {
		return err.Error()
	}
	if !term.IsTerminal(os.Stdout.Fd()) {
		return "yaml --tui requires a terminal for output"
	}
	if literal {
		f, err := os.CreateTemp("", "yamlstar-input-*")
		if err != nil {
			return err.Error()
		}
		file = f.Name()
		defer os.Remove(file)
		_, err = f.WriteString(value)
		closeErr := f.Close()
		if err != nil {
			return err.Error()
		}
		if closeErr != nil {
			return closeErr.Error()
		}
	}
	var args []string
	if file != "" {
		args = []string{"--", file}
	}
	if err := p.Start(args, profile.Options{ShareBaseURL: "https://yamlstar.org/yaml/"}); err != nil {
		return err.Error()
	}
	return ""
}
