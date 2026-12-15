//go:build js && wasm

package main

import (
	"github.com/climit-cc/climit/browser"
	tui "github.com/yaml/yamlstar/cli/tui"
)

func main() {
	app, err := tui.NewProfile()
	if err != nil {
		panic(err)
	}
	browser.RunProfile(app)
}
