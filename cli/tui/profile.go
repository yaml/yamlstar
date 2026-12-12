package goyamlparser

import (
	_ "embed"

	tui "github.com/climit-cc/climit"
	"github.com/climit-cc/climit/profile"
)

//go:embed definition.yaml
var Definition []byte

func NewProfile() (*profile.Profile, error) {
	return profile.New(Definition, profile.Services{Registry: func() []tui.PluginInfo {
		return []tui.PluginInfo{
			{API: "yaml-parser", Name: "go-yaml", Default: true},
			{API: "yaml-parser", Name: "reference"},
			{API: "yaml-parser", Name: "json-comments"},
			{API: "yaml-emitter", Name: "go-yaml", Default: true},
			{API: "yaml-emitter", Name: "reference"},
			{API: "alias-data", Name: "alias-data", Default: true},
			{API: "tab-indent", Name: "tab-indent", Default: true},
		}
	}})
}
