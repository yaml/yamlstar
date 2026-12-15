# YAMLStar CLI

The `yaml` command loads YAML and prints JSON by default.
It can also read and write event and node streams.

## Interactive explorer

Run `yaml` in a terminal, open a file with `yaml --tui config.yaml`, or try
[the browser CLI](https://yamlstar.org/tui/).
Run `printf 'a: [b, 3]\n' | yaml` to load stdin into the explorer when stdout
is a terminal.
An explicit `yaml -` also reads stdin.
New sessions show preserved YAML, pretty JSON, events, and nodes.
Use each output's dropdown to select another representation or debug stage.
Open its Options to choose documents and plugins.
Ctrl-G moves the focused output to INPUT so you can inspect an event or node
representation in the next stage.
Ctrl-S shows the equivalent shell command.
Share copies a session link, and Web opens it in the browser.

The terminal saves sessions in `.yamlstar-tui.yaml`.
Browser sessions use local storage and the bundled plugins.
When stdout is redirected, bare `yaml` reads stdin and writes compact JSON.

## Examples

Read from standard input and print compact JSON:

```bash
printf 'name: YAMLStar\n' | yaml -j
```

Load a file:

```bash
yaml config.yaml
```

Pretty-print JSON:

```bash
yaml -J config.yaml
```

Emit normalized YAML:

```bash
yaml -y config.yaml
```

Inspect events or detailed nodes:

```bash
yaml -e config.yaml
yaml -N config.yaml
```

Chain representations forward through YAMLStar or between both CLIs:

```bash
yaml -e config.yaml | yaml -N | yaml -Y
go-yaml -e config.yaml | yaml -Y
yaml -N config.yaml | go-yaml -Y
```

The supported direction is YAML text to tokens to events to nodes to YAML text.
The contracts are YAML data, so `yq` transformations can be inserted between
commands:

```bash
yaml -e config.yaml |
  yq '(.[] | select(.event == "SCALAR" and .value == "old")).value = "new"' |
  yaml -Y
```

Input is detected from its schema.
Use `--from token`, `--from event`, `--from node`, or `--from yaml` to select a stage.
The short stage names `t`, `e`, `n`, and `y` are accepted.

The native CLI includes the YAML reference parser and scanner.
`--lex`, `--LEX`, `--sig`, `--sig-long`, `--signature`, `--token`, and `--TOKEN`
work offline.
`--signature` displays the short and long token signatures as YAML literal block
scalars.
Use `--plugin=yaml-parser=reference` to parse YAML with the linked reference parser.

YAMLStar accepts its own `--token`, `--TOKEN`, `--lex`, and `--LEX` output as
token input.
`--lex` emits compact records, and `--LEX` includes source offsets.
Token order and scopes determine the events, so edits do not require updating
positions.
Use `--from yaml` to treat token-shaped records as YAML data.

```bash
printf 'a: b # c\n' | yaml --TOKEN | yaml -Y
```

Every document in a YAML stream is loaded by default.
A single document is emitted directly.
Multiple documents produce a JSON array, a sequence of node representations,
or a YAML stream, depending on the output format.
Event output always contains the stream's sequence of events.
Document-start and document-end events carry `explicit: true` when the source
contains the corresponding `---` or `...` marker.
Scalar events include their tag and style when present.
YAMLStar also reads older events that mark document boundaries with
`implicit: false`.

For example:

```bash
yaml stream.yaml
```

Select only the first or last document:

```bash
yaml --first stream.yaml
yaml --last stream.yaml
```

Evaluate a YAML string directly:

```bash
yaml --eval 'a: 1'
```

Write output to a file:

```bash
yaml config.yaml -o config.json
```

Long options that take values accept both `--option value` and
`--option=value`.
Short options can be combined, and a value-taking short option consumes the
rest of the same argument.
For example, this selects preserved YAML output and the last document, then
writes it to `file`:

```bash
yaml -YZofile stream.yaml
```

## Options

```text
Usage: yaml [options] [file]

Default: Read stdin as YAML, output compact JSON

Options:
  -f, --from STAGE         Force input stage: token, event, node, or yaml
      --file FILE          Input file (or use positional arg)
      --eval YAML          Evaluate YAML string
  -e, --event              Event output
  -E, --EVENT              Event output with metadata
  -n, --node               Node representation output
  -N, --NODE               Detailed node output
  -j, --json               Output compact JSON
  -J, --JSON               Output pretty JSON
  -y, --yaml               Normalized YAML output
  -Y, --YAML               YAML output preserving representation details
  -o, --output FILE        Output file
  -A, --first              Select the first YAML document
  -Z, --last               Select the last YAML document
      --no-install         Do not install missing shared plugins
  -d, --debug              Debug all stages
  -D, --debug-stage STAGE  Debug specific stage: parse, compose, resolve,
                           construct
  -S, --stack-trace        Show full stack traces
  -v, --version            Print version
  -h, --help               Print help
```

`-y` emits normalized YAML using YAMLStar's dump stack:

```text
native value
  -> representer/represent
  -> desolver/desolve
  -> serializer/serialize
  -> emitter/emit
  -> YAML string
```

By default, it emits a single document directly and multiple documents as a
YAML stream with document separators.
Use `-A` or `-Z` to emit only the first or last document.

## Debugging

The CLI can show each loader stage. This is useful when developing the parser
or investigating how a YAML document is interpreted:

```bash
yaml -D parse config.yaml
yaml -D compose config.yaml
yaml -D resolve config.yaml
yaml -D construct config.yaml
```

Use `-d` to run every debug stage.
