package goyamlparser

import (
	"reflect"
	"testing"

	"github.com/glojurelang/glojure/pkg/lang"
)

func TestColonPrefixedFlowKeys(t *testing.T) {
	for _, test := range []struct {
		input string
		want  []string
	}{
		{"{:foo}", []string{":foo", ""}},
		{"{:foo: bar}", []string{":foo", "bar"}},
		{"{? :foo}", []string{":foo", ""}},
		{"{? :foo : bar}", []string{":foo", "bar"}},
		{"{? :foo: bar}", []string{":foo", "bar"}},
	} {
		t.Run(test.input, func(t *testing.T) {
			events, err := ParseYAMLStarEvents(test.input, "", "")
			if err != nil {
				t.Fatal(err)
			}
			var got []string
			for items := lang.Seq(events); items != nil; items = items.Next() {
				event := items.First()
				if lang.Get(event, kwEvent) == "scalar" {
					got = append(got, lang.Get(event, kwValue).(string))
				}
			}
			if !reflect.DeepEqual(got, test.want) {
				t.Fatalf("scalar values = %#v, want %#v", got, test.want)
			}
		})
	}
}

func TestEmitYAMLStarEventComments(t *testing.T) {
	tests := []struct {
		name   string
		events []any
		want   string
	}{
		{
			name: "inline",
			events: []any{
				streamStartEvent, documentStartEvent,
				lang.NewMap(kwEvent, "mapping_start"),
				lang.NewMap(kwEvent, "scalar", kwValue, "a"),
				lang.NewMap(kwEvent, "scalar", kwValue, "b", kwLine, "# c"),
				mappingEndEvent, documentEndEvent, streamEndEvent,
			},
			want: "a: b # c\n",
		},
		{
			name: "comment-only stream",
			events: []any{
				streamStartEvent,
				lang.NewMap(kwEvent, "stream_end", kwFoot, "# comment"),
			},
			want: "# comment\n",
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			got, err := EmitYAMLStarEvents(lang.NewVector(test.events...), false, "")
			if err != nil {
				t.Fatal(err)
			}
			if got != test.want {
				t.Fatalf("got %q, want %q", got, test.want)
			}
		})
	}
}
