package goyamlparser

import (
	_ "embed"

	"github.com/climit-cc/climit/profile"
)

//go:embed climit.yaml
var Definition []byte

func NewProfile() (*profile.Profile, error) {
	return profile.New(Definition, profile.Services{})
}
