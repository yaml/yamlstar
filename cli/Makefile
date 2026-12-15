include ../common/init.mk
include ../common/parser-plugins.mk
M := ../.cache/makes

MAKE-BASH := bash ../util/make.bash

RT ?= glj
PARSER ?= $(if $(filter glj,$(RT)),go,ref)
EMITTER ?= $(PARSER)

VALID-RT := graal glj go
VALID-PARSER := ref snake go
VALID-EMITTER := ref snake go

ifeq (,$(filter $(RT),$(VALID-RT)))
$(error Unknown RT '$(RT)'. Expected one of: $(VALID-RT))
endif

ifeq (,$(filter $(EMITTER),$(VALID-EMITTER)))
$(error Unknown EMITTER '$(EMITTER)'. Expected one of: $(VALID-EMITTER))
endif

ifeq (,$(filter $(PARSER),$(VALID-PARSER)))
$(error Unknown PARSER '$(PARSER)'. Expected one of: $(VALID-PARSER))
endif

PARSER-NAME := $(if $(filter ref,$(PARSER)),reference,$(if $(filter snake,$(PARSER)),snakeyaml,go-yaml))
EMITTER-NAME := $(strip \
  $(if $(filter ref,$(EMITTER)),reference, \
    $(if $(filter snake,$(EMITTER)),snakeyaml,go-yaml)))
YAMLSTAR_ENGINE ?= $(if $(filter graal,$(RT)),graalvm,glojure)
CLI-NAME ?= yaml-$(RT)-$(PARSER)
CLI-DEFAULT-REQUIRE := $(strip \
  $(if $(filter graal,$(RT)), \
    [yamlstar.plugin.parser.reference] \
    [yamlstar.plugin.parser.json-comments] \
    [yamlstar.plugin.parser.snakeyaml] \
    [yamlstar.plugin.yaml-emitter.reference] \
    [yamlstar.plugin.yaml-emitter.snakeyaml], \
    $(if $(filter glj,$(RT)), \
      [yamlstar.plugin.parser.go-yaml] \
      [yamlstar.plugin.yaml-emitter.go-yaml])))
CLI-GRAALVM-NAME := yaml-graalvm

ifeq ($(RT),graal)
ifneq (,$(filter go,$(PARSER)))
$(error Unsupported parser/runtime pair: RT=graal PARSER=go)
endif
ifneq (,$(filter go,$(EMITTER)))
$(error Unsupported emitter/runtime pair: RT=graal EMITTER=go)
endif
endif

ifeq ($(RT),glj)
ifneq (,$(filter snake,$(PARSER)))
$(error Unsupported parser/runtime pair: RT=glj PARSER=snake)
endif
ifneq (,$(filter snake,$(EMITTER)))
$(error Unsupported emitter/runtime pair: RT=glj EMITTER=snake)
endif
endif

ifeq ($(RT),go)
ifneq (,$(filter snake go,$(PARSER)))
$(error Unsupported parser/runtime pair: RT=go PARSER=$(PARSER))
endif
ifneq (,$(filter snake go,$(EMITTER)))
$(error Unsupported emitter/runtime pair: RT=go EMITTER=$(EMITTER))
endif
endif

ifeq ($(YAMLSTAR_ENGINE),glojure)
include $M/gloat.mk
include $M/go.mk
include $M/lein.mk
else ifeq ($(YAMLSTAR_ENGINE),graalvm)
include $M/graalvm.mk
include $M/lein.mk
else
$(error Unknown YAMLSTAR_ENGINE '$(YAMLSTAR_ENGINE)')
endif
include $M/node.mk
include $M/perl.mk

include $(COMMON)/common.mk

ifeq ($(YAMLSTAR_ENGINE),graalvm)
include $(COMMON)/native.mk
endif

MAKES-CLEAN := \
  target \
  .lein-* \
  bin \
  cache \
  lib \

ifeq ($(OS-NAME),windows)
CLI-BIN := bin/$(CLI-NAME).exe
else
CLI-BIN := bin/$(CLI-NAME)
PLUGIN-INSTALLER := bin/yamlstar-plugin
endif
CLI-OUT := bin/$(CLI-NAME)
CLI-UBERJAR := target/cli-$(LIBYAMLSTAR-VERSION)-SNAPSHOT-standalone.jar
CLI-JAR := target/$(CLI-NAME)-$(LIBYAMLSTAR-VERSION)-SNAPSHOT-standalone.jar
CLI-DEFAULT-DIR := \
  cache/cli-defaults/$(CLI-NAME)-$(PARSER-NAME)-$(EMITTER-NAME)
CLI-DEFAULT-SRC := $(CLI-DEFAULT-DIR)/yamlstar/cli_default.clj

GLOAT-ENGINE := $(or $(GLOAT_ENGINE),$(if $(filter go,$(RT)),lgvm,glj))
GLOAT-PLATFORM-OPT := \
  $(if $(GLOAT_PLATFORM),--platform=$(GLOAT_PLATFORM))
GLOAT-RUN := $(GLOAT-BIN)/gloat
GLOAT-RUN-DEPS :=
ifeq ($(OS-NAME),windows)
GLOAT-RUN := /usr/bin/bash $(GLOAT-BIN)/gloat
GLOAT-BASH-SHIM := $(GLOAT-BIN)/bash
GLOAT-RUN-DEPS := $(GLOAT-BASH-SHIM)

$(GLOAT-BASH-SHIM): | $(GLOAT-DIR)
	@printf '%s\n' '#!/usr/bin/bash' \
	  'exec /usr/bin/bash "$$@"' > $@
	chmod +x $@
endif
CLI-GLOAT-NAME ?= $(if $(filter windows,$(OS-NAME)),yaml.exe,yaml)
CLI-BIN-GLOAT := bin/$(CLI-GLOAT-NAME)
GLOAT-CACHE := ../libyamlstar/cache/gloat-srcs
GLOAT-CORE := ../core/src/yamlstar
GLOAT-GO-YAML-PARSER-SRC := \
  $(GLOAT-CACHE)/plugin/parser/go_yaml.clj
GLOAT-GO-YAML-EMITTER-SRC := \
  $(GLOAT-CACHE)/plugin/yaml_emitter/go_yaml.clj
GLOAT-REFERENCE-SRC := \
  $(GLOAT-CACHE)/plugin/parser/reference.clj
GLOAT-CLI-OPTIONS-SRC := $(GLOAT-CACHE)/cli_options.clj
GLOAT-TOKEN-REPLAY-SRC := $(GLOAT-CACHE)/token_replay.clj
GLOAT-SHARED-PLUGIN-SRC := $(GLOAT-CACHE)/plugin/shared.clj
GLOAT-SHARED-HOST-SRC := $(GLOAT-CACHE)/plugin/shared_host.clj
TOOLS-CLI-VERSION := 1.1.230
TOOLS-CLI-JAR := cache/tools.cli-$(TOOLS-CLI-VERSION).jar
TOOLS-CLI-BASE := https://repo1.maven.org/maven2/org/clojure/tools.cli
TOOLS-CLI-ARTIFACT := tools.cli-$(TOOLS-CLI-VERSION).jar
TOOLS-CLI-URL := \
  $(TOOLS-CLI-BASE)/$(TOOLS-CLI-VERSION)/$(TOOLS-CLI-ARTIFACT)
GLOAT-TOOLS-CLI-SRC := \
  cache/gloat-srcs/clojure/tools/cli.clj
PREPARE-TOOLS-CLI := gloat/prepare-tools-cli
CORE-SRCS := \
  $(wildcard $(GLOAT-CORE)/*.clj) \
  $(wildcard $(GLOAT-CORE)/*.cljc) \
  $(wildcard $(GLOAT-CORE)/plugin/*.clj) \
  $(wildcard $(GLOAT-CORE)/plugin/*.cljc) \
  $(wildcard $(GLOAT-CORE)/plugin/parser/*.clj) \
  $(wildcard $(GLOAT-CORE)/plugin/parser/*.cljc) \
  $(wildcard $(GLOAT-CORE)/plugin/yaml_emitter/*.clj) \
  $(wildcard $(GLOAT-CORE)/plugin/yaml_emitter/*.cljc)
GLOAT-CLI-SRCS := \
  $(GLOAT-TOOLS-CLI-SRC) \
  $(GLOAT-CACHE)/plugin/alias_data.clj \
  $(GLOAT-CORE)/plugin.clj \
  $(GLOAT-CORE)/options.clj \
  $(GLOAT-CORE)/plugin/parser.clj \
  $(GLOAT-CORE)/plugin/yaml_emitter.clj \
  $(GLOAT-REFERENCE-SRC) \
  $(GLOAT-CACHE)/plugin/parser/json_comments.clj \
  $(if $(filter glj,$(RT)),$(GLOAT-GO-YAML-PARSER-SRC)) \
  $(if $(filter glj,$(RT)),$(GLOAT-GO-YAML-EMITTER-SRC)) \
  $(GLOAT-SHARED-PLUGIN-SRC) \
  $(GLOAT-SHARED-HOST-SRC) \
  $(GLOAT-CORE)/parser.clj \
  $(GLOAT-CORE)/composer.clj \
  $(GLOAT-CORE)/resolver.clj \
  $(GLOAT-CACHE)/numbers.clj \
  $(GLOAT-CACHE)/constructor.clj \
  $(GLOAT-CACHE)/representer.clj \
  $(GLOAT-CACHE)/desolver.clj \
  $(GLOAT-CACHE)/serializer.clj \
  $(GLOAT-CACHE)/emitter.clj \
  $(GLOAT-CORE)/plugin/yaml_emitter/reference.clj \
  $(GLOAT-CORE)/api.clj \
  $(GLOAT-CLI-OPTIONS-SRC) \
  $(CLI-DEFAULT-SRC) \
  $(GLOAT-TOKEN-REPLAY-SRC) \
  $(GLOAT-CORE)/contract.clj \
  gloat/src/yamlstar/cli.clj \

_prepare-gloat-bin:
	@$(MAKE-BASH) $@ "$(GLOAT)" "$(GLOAT-DIR)" \
	  "$(LOCAL-CACHE)" $(MAKE)

ifdef TEST-WITH-GLOJURE
GLOAT-GLOJURE-ENV := \
  GLOJURE_DIR=$(abspath $(TEST-WITH-GLOJURE)) \
  GOCACHE=$(GLOAT-DIR)/.cache/local/cache/go-build \
  GOMODCACHE=$(GLOAT-DIR)/.cache/local/go/pkg/mod
LOCAL-GLJ-BUILD := ../util/build-local-glj

_prepare-glj: _prepare-gloat-bin $(GO) $(LOCAL-GLJ-BUILD)
	env -u GOROOT $(GLOAT-GLOJURE-ENV) \
	  bash $(LOCAL-GLJ-BUILD) $(abspath $(TEST-WITH-GLOJURE)) $(GO)

GLOAT-CLI-GLJ-DEP := _prepare-glj
endif

ifdef YAML-PARSER-DIR
CLI-PARSER-SOURCES := $(wildcard $(YAML-PARSER-DIR)/src/yaml_parser/*.clj*)
LEIN-PARSER-SOURCE := \
  update-in :source-paths conj '"$(abspath $(YAML-PARSER-DIR))/src"' --
endif

# Core dependency jar in local maven repository
CORE-JAR := $(MAVEN-REPOSITORY)/yamlstar/core/$(LIBYAMLSTAR-VERSION)-SNAPSHOT/core-$(LIBYAMLSTAR-VERSION)-SNAPSHOT.jar


test: $(CORE-JAR) $(LEIN) $(CLI-DEFAULT-SRC)
	$(LEIN) $(LEIN-PARSER-SOURCE) \
	  update-in :source-paths conj '"$(CLI-DEFAULT-DIR)"' -- test

ifeq ($(YAMLSTAR_ENGINE),glojure)
_build-selected: _build-gloat
else
_build-selected: $(CLI-BIN)
endif

build: $(if $(filter-out windows,$(OS-NAME)),$(PLUGIN-INSTALLER))
	rm -f bin/yaml-glojure bin/yaml-glojure.exe
	test ! -L $(CLI-BIN-GLOAT) || rm $(CLI-BIN-GLOAT)
	$(MAKE) _build-gloat \
	  RT=glj \
	  PARSER=go \
	  EMITTER=go \
	  YAMLSTAR_ENGINE=glojure \
	  GLOAT_ENGINE=$(GLOAT-ENGINE) \
	  CLI-GLOAT-NAME=$(CLI-GLOAT-NAME) \
	  $(if $(GLOAT-DIR),GLOAT-DIR=$(GLOAT-DIR)) \
	  $(if $(LET_GO_SRC),LET_GO_SRC=$(LET_GO_SRC)) \
	  $(if $(YAML-PARSER-DIR),YAML-PARSER-DIR=$(YAML-PARSER-DIR)) \
	  $(if $(TEST-WITH-GLOJURE),TEST-WITH-GLOJURE=$(TEST-WITH-GLOJURE))

jar: $(CLI-JAR)

install:

build-graalvm: $(if $(filter-out windows,$(OS-NAME)),$(PLUGIN-INSTALLER))
	$(MAKE) _build-selected \
	  RT=graal \
	  PARSER=snake \
	  EMITTER=snake \
	  YAMLSTAR_ENGINE=graalvm \
	  CLI-NAME=$(CLI-GRAALVM-NAME)

$(PLUGIN-INSTALLER): ../util/yamlstar-plugin
	mkdir -p $(dir $@)
	cp -p $< $@

_build-gloat: $(CLI-BIN-GLOAT)

_prepare-gloat:
	$(MAKE) -C ../libyamlstar prepare-gloat \
	  YAMLSTAR_ENGINE=glojure \
	  GLOAT-DIR=$(GLOAT-DIR) \
	  $(if $(YAML-PARSER-DIR),YAML-PARSER-DIR=$(YAML-PARSER-DIR))

TUI-PACKAGE := cache/tui/$(CLI-GLOAT-NAME)/goyamlparser
# A multi-repo checkout can develop CLImit and its consumers together.
CLIMIT-LOCAL-DIR ?= $(patsubst %/go.mod,%,$(firstword $(wildcard \
  $(ROOT)/repos/climit/go.mod \
  $(if $(filter repos,$(notdir $(abspath $(ROOT)/..))),$(ROOT)/../climit/go.mod))))
TUI-DEPS := ../gljdeps.edn
ifeq ($(filter wasip1/%,$(GLOAT_PLATFORM)),)
ifeq ($(RT),glj)
TUI-DEPS := cache/tui/gljdeps.edn
ifneq ($(CLIMIT-LOCAL-DIR),)
TUI-GO-REPLACE := github.com/climit-cc/climit => "$(abspath $(CLIMIT-LOCAL-DIR))"
endif
$(TUI-DEPS): ../gljdeps.edn tui/go.mod Makefile $(PERL)
	mkdir -p $(@D)
	version=$$($(PERL) -ne 'print $$1 if /^\s*(?:require\s+)?github\.com\/climit-cc\/climit\s+(\S+)/' tui/go.mod); \
	test -n "$$version" || { echo 'Missing CLImit version in tui/go.mod' >&2; exit 1; }; \
	CLIMIT_VERSION="$$version" $(PERL) -0777 -pe \
	  's/(:deps\s*\{)/$$1github.com:climit-cc:climit {:mvn\/version "$$ENV{CLIMIT_VERSION}"}\n  /' \
	  $< > $@.tmp
	mv $@.tmp $@
endif
endif
CLI-GO-REPLACE := $(strip $(PARSER-GO-REPLACE) \
  $(if $(TUI-GO-REPLACE),$(if $(strip $(PARSER-GO-REPLACE)),\nreplace )$(TUI-GO-REPLACE)))
CLI-GLOAT-REPLACE-ENV := $(if $(CLI-GO-REPLACE),GLOAT_GO_REPLACE=$$'$(CLI-GO-REPLACE)')

$(CLI-BIN-GLOAT): _prepare-gloat _prepare-gloat-bin \
  $(GLOAT-RUN-DEPS) \
  $(GLOAT-CLI-GLJ-DEP) \
  $(CLI-DEFAULT-SRC) \
  $(GLOAT-TOOLS-CLI-SRC) \
  $(GLOAT-CACHE)/plugin/alias_data.clj \
  $(GLOAT-CORE)/plugin.clj \
  $(GLOAT-CORE)/options.clj \
  $(GLOAT-CORE)/plugin/parser.clj \
  $(GLOAT-CORE)/plugin/yaml_emitter.clj \
  $(GLOAT-REFERENCE-SRC) \
  $(GLOAT-CACHE)/plugin/parser/json_comments.clj \
  $(if $(filter glj,$(RT)),$(GLOAT-GO-YAML-PARSER-SRC)) \
  $(if $(filter glj,$(RT)),$(GLOAT-GO-YAML-EMITTER-SRC)) \
  $(GLOAT-SHARED-PLUGIN-SRC) \
  $(GLOAT-SHARED-HOST-SRC) \
  $(GLOAT-CORE)/parser.clj \
  $(GLOAT-CORE)/composer.clj \
  $(GLOAT-CORE)/resolver.clj \
  $(GLOAT-CORE)/api.clj \
  $(GLOAT-CLI-OPTIONS-SRC) \
  $(GLOAT-TOKEN-REPLAY-SRC) \
  $(GLOAT-CORE)/contract.clj \
  tui/climit.yaml $(wildcard tui/*.go) $(TUI-DEPS) \
  gloat/src/yamlstar/cli.clj
	mkdir -p $(TUI-PACKAGE)
	cp -R ../internal/goyamlparser/. $(TUI-PACKAGE)/
	cp tui/start_wasip1.go $(TUI-PACKAGE)/
	$(if $(filter cache/tui/gljdeps.edn,$(TUI-DEPS)),cp tui/profile.go tui/start.go tui/climit.yaml $(TUI-PACKAGE)/)
	mkdir -p $(dir $@)
	</dev/null env -u GOROOT $(GLOAT-GO-ENV) $(GLOAT-GLOJURE-ENV) \
	  GLOAT_MODULE=github.com/yaml/yamlstar \
	  GLOAT_GO=$(GO) \
	  GLOAT_GLJDEPS=$(abspath $(TUI-DEPS)) \
	  $(CLI-GLOAT-REPLACE-ENV) \
	  GLOAT_EXTRA_GO_DIR=$(abspath $(TUI-PACKAGE)) \
	  GLOAT_ENGINE=$(GLOAT-ENGINE) \
	  $(if $(LET_GO_SRC),LET_GO_SRC=$(abspath $(LET_GO_SRC))) \
	  $(GLOAT-RUN) --force $(GLOAT-PLATFORM-OPT) \
	  $(GLOAT-CLI-SRCS) -o $@
	test -x $@
	@echo "Gloat ($(GLOAT-ENGINE)) CLI created at: $@"

$(TOOLS-CLI-JAR):
	@mkdir -p $(dir $@)
	curl --fail --location --silent --show-error '$(TOOLS-CLI-URL)' \
	  -o '$@.tmp'
	mv '$@.tmp' '$@'

# Gloat needs a .clj extension and does not support metadata on ns forms.
$(GLOAT-TOOLS-CLI-SRC): $(TOOLS-CLI-JAR) $(PREPARE-TOOLS-CLI) $(PERL)
	@mkdir -p $(dir $@)
	unzip -p $< clojure/tools/cli.cljc | \
	  $(PERL) $(PREPARE-TOOLS-CLI) > '$@.tmp'
	grep -q '^(ns clojure.tools.cli$$' '$@.tmp'
	mv '$@.tmp' '$@'

$(GLOAT-TOKEN-REPLAY-SRC): $(GLOAT-CORE)/token_replay.cljc
$(GLOAT-CLI-OPTIONS-SRC): $(GLOAT-CORE)/cli_options.cljc

$(GLOAT-TOKEN-REPLAY-SRC) $(GLOAT-CLI-OPTIONS-SRC):
	@mkdir -p $(dir $@)
	ln -sf $(abspath $<) $@

$(CLI-DEFAULT-SRC): Makefile ../util/make.bash
	@$(MAKE-BASH) CLI-DEFAULT-SRC "$@" \
	  '$(CLI-DEFAULT-REQUIRE)' "$(PARSER-NAME)" "$(EMITTER-NAME)"

ifeq ($(YAMLSTAR_ENGINE),graalvm)
PLUGIN-HOST-DIR := cache/plugin-host
PLUGIN-HOST-LIB := $(PLUGIN-HOST-DIR)/libyamlstar_plugin_host.a

$(PLUGIN-HOST-LIB): ../core/native/yamlstar_plugin_host.c \
  ../core/native/yamlstar_plugin_host.h
	mkdir -p $(PLUGIN-HOST-DIR)
	$(CC) -O2 -fPIC -c $< -o $(PLUGIN-HOST-DIR)/yamlstar_plugin_host.o
	$(AR) rcs $@ $(PLUGIN-HOST-DIR)/yamlstar_plugin_host.o

$(CLI-JAR): $(CORE-JAR) $(LEIN) $(CLI-DEFAULT-SRC) $(CLI-PARSER-SOURCES) \
  src/yamlstar/cli.clj \
  ../core/native/yamlstar/plugin/SharedPluginHost.java \
  ../core/native/yamlstar_plugin_host.h
	$(LEIN) $(LEIN-PARSER-SOURCE) \
	  update-in :source-paths conj '"$(CLI-DEFAULT-DIR)"' -- uberjar
	cp $(CLI-UBERJAR) $@
endif

$(CORE-JAR): $(CORE-SRCS)
	$(MAKE) -C ../core install

ifeq ($(YAMLSTAR_ENGINE),graalvm)
$(CLI-BIN): $(CLI-JAR) $(GRAALVM) $(PLUGIN-HOST-LIB)
	mkdir -p $(dir $@)
	$(NATIVE-IMAGE) \
	  $(NATIVE-OPTS) \
	  -J-Dyamlstar.plugin.include=$(abspath ../core/native) \
	  -J-Dyamlstar.plugin.library=$(abspath $(PLUGIN-HOST-DIR)) \
	  -jar $< \
	  -o $(CLI-OUT)
	test -f $@
	@echo "Native binary created at: $@"
endif

web-tui: $(GO) $(NODE)
	$(MAKE) _build-gloat GLOAT_PLATFORM=wasip1/wasm CLI-GLOAT-NAME=yaml.wasm
	set -e; workspace=$${CLIMIT_GOWORK:-off}; \
	if [ "$$workspace" = off ] && [ -n "$(CLIMIT-LOCAL-DIR)" ]; then \
	  workspace="$(abspath cache/tui/climit.go.work)"; \
	  mkdir -p cache/tui; \
	  printf 'go 1.26.0\n\nuse (\n  "%s"\n  "%s"\n)\n' \
	    "$(abspath tui)" "$(abspath $(CLIMIT-LOCAL-DIR))" > "$$workspace.tmp"; \
	  mv "$$workspace.tmp" "$$workspace"; \
	fi; \
	cd tui && CGO_ENABLED=0 GOWORK="$$workspace" \
	  npm_config_cache="$(LOCAL-CACHE)/npm" $(NODE) web/build.mjs
