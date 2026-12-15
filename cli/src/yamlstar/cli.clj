(ns yamlstar.cli
  "YAMLStar command-line interface"
  (:require [clojure.tools.cli :refer [parse-opts]]
            [clojure.data.json :as json]
            [clojure.pprint :as pp]
            [clojure.string :as str]
            [yamlstar.api :as yaml]
            [yamlstar.cli-options :as runtime]
            [yamlstar.cli-default :as cli-default]
            [yamlstar.contract :as contract]
            [yamlstar.emitter :as emitter]
            [yamlstar.parser :as parser]
            [yamlstar.plugin.shared-host-java :as shared-host]
            [yamlstar.composer :as composer]
            [yamlstar.resolver :as resolver])
  (:gen-class))

(def version "0.1.28-SNAPSHOT")

(defn display-version
  []
  (str "yaml v" (str/replace version #"-SNAPSHOT$" "")))

(defmacro with-timing [stage-name & body]
  `(let [start# (System/nanoTime)
         result# (do ~@body)
         elapsed# (/ (- (System/nanoTime) start#) 1000000.0)]
     (println (format "*** %-9s *** %.6f ms" ~stage-name elapsed#))
     (println)
     result#))

(defn reorder-node-keys
  "Reorder map keys to show :tag before :value for better readability"
  [node]
  (if (map? node)
    (let [reordered (cond-> {}
                      (:kind node) (assoc :kind (:kind node))
                      (:tag node) (assoc :tag (:tag node))
                      (:value node) (assoc :value (if (vector? (:value node))
                                                     (mapv reorder-node-keys (:value node))
                                                     (reorder-node-keys (:value node))))
                      (:style node) (assoc :style (:style node))
                      (:anchor node) (assoc :anchor (:anchor node))
                      (:flow node) (assoc :flow (:flow node)))]
      reordered)
    node))

(def cli-options
  [["-f" "--from STAGE" "Force input stage: token, event, node, or yaml"]
   [nil "--file FILE" "Input file (or use positional arg)"]
   [nil "--eval YAML" "Evaluate YAML string"]
   ["-e" "--event" "Event output"]
   ["-E" "--EVENT" "Event output with metadata"]
   [nil "--lex" "Lossless reference lexer records"]
   [nil "--LEX" "Lossless reference lexer records with offsets"]
   [nil "--sig" "Source-consuming token signature"]
   [nil "--sig-long" "Token signature with structural markers"]
   [nil "--signature" "Short and long token signatures as YAML"]
   ["-t" "--token" "Reference scanner tokens"]
   ["-T" "--TOKEN" "Reference scanner tokens with line positions"]
   [nil "--token-productions" "Reference scanner production chart"]
   [nil "--token-batch" "Read a JSON array of YAML inputs and write scan results"]
   ["-n" "--node" "Node representation output"]
   ["-N" "--NODE" "Detailed node output"]
   ["-j" "--json" "Output compact JSON"]
   ["-J" "--JSON" "Output pretty JSON"]
   ["-y" "--yaml" "Normalized YAML output"]
   ["-Y" "--YAML" "YAML output preserving representation details"]
   ["-o" "--output FILE" "Output file"]
   ["-A" "--first" "Select the first YAML document"]
   ["-Z" "--last" "Select the last YAML document"]
   [nil "--config CONFIG" "YAMLStar options file or inline YAML mapping"]
   [nil "--plugin SPEC" "Plugin selector list"
    :assoc-fn (fn [m k v] (update m k (fnil conj []) v))]
   [nil "--no-install" "Do not install missing shared plugins"]
   ["-d" "--debug" "Debug all stages"]
   ["-D" "--debug-stage STAGE" "Debug specific stage: parse, compose, resolve, construct"
    :validate [#{"parse" "compose" "resolve" "construct"} "Must be: parse, compose, resolve, construct"]]
   ["-S" "--stack-trace" "Show full stack traces"]
   ["-v" "--version" "Print version"]
   ["-h" "--help" "Print help"]])

(def usage-text
  "yaml - YAMLStar CLI - YAML Loader

Usage: yaml [options] [file]

Default: Read stdin as YAML, output compact JSON

Examples:
  yaml                       # stdin → compact JSON
  yaml config.yaml           # file → compact JSON
  yaml -J config.yaml        # file → pretty JSON
  yaml -e config.yaml        # YAML → events
  yaml -N config.yaml        # YAML → detailed nodes
  yaml -e file.yaml | yaml -Y # YAML → events → YAML
  go-yaml -N file.yaml | yaml -Y # go-yaml nodes → YAML
  cat f.yaml | yaml -J       # stdin → pretty JSON
  yaml -D parse config.yaml  # Debug parser stage
  yaml --plugin=yaml-parser=json-comments f.yaml
  yaml --config '{plugin: {yaml-parser: {name: reference}}}' f.yaml

Options:")

(defn print-help [options-summary]
  (println usage-text)
  (println options-summary))

(defn print-version []
  (println (display-version)))

;;; Debug functions

(defn document-selection [opts]
  (when (and (:first opts) (:last opts))
    (throw (ex-info "--first and --last cannot be used together" {})))
  (cond
    (:first opts) :first
    (:last opts) :last
    :else :all))

(defn do-debug-parse [yaml-str runtime-opts selection]
  (try
    (let [events (with-timing "parse"
                   (contract/select-events
                    (parser/parse yaml-str runtime-opts) selection))]
      (doseq [e events]
        (prn e)))
    (catch Exception e
      (println "Parser error:" (.getMessage e))
      (when (.getCause e)
        (println "Cause:" (.getMessage (.getCause e)))))))

(defn do-debug-compose [yaml-str runtime-opts selection]
  (try
    (let [events (parser/parse yaml-str runtime-opts)
          nodes (with-timing "compose"
                  (contract/select-documents
                   (composer/compose-all events) selection))]
      (binding [pp/*print-right-margin* 50]
        (pp/pprint (contract/selected-value nodes selection))))
    (catch Exception e
      (println "Composer error:" (.getMessage e))
      (when (.getCause e)
        (println "Cause:" (.getMessage (.getCause e)))))))

(defn do-debug-resolve [yaml-str runtime-opts selection]
  (try
    (let [events (parser/parse yaml-str runtime-opts)
          nodes (contract/select-documents
                 (composer/compose-all events) selection)
          resolved (with-timing "resolve"
                     (mapv resolver/resolve nodes))]
      (binding [pp/*print-right-margin* 50]
        (pp/pprint
         (reorder-node-keys
          (contract/selected-value resolved selection)))))
    (catch Exception e
      (println "Resolver error:" (.getMessage e))
      (when (.getCause e)
        (println "Cause:" (.getMessage (.getCause e)))))))

(defn do-debug-construct [yaml-str runtime-opts selection]
  (try
    (let [data (with-timing "construct"
                 (contract/yaml-value yaml-str selection runtime-opts))]
      (binding [pp/*print-right-margin* 50]
        (pp/pprint data)))
    (catch Exception e
      (println "Constructor error:" (.getMessage e))
      (when (.getCause e)
        (println "Cause:" (.getMessage (.getCause e)))))))

(defn do-debug-all [yaml-str runtime-opts selection]
  (do-debug-parse yaml-str runtime-opts selection)
  (println)
  (do-debug-compose yaml-str runtime-opts selection)
  (println)
  (do-debug-resolve yaml-str runtime-opts selection)
  (println)
  (do-debug-construct yaml-str runtime-opts selection))

;;; Input handling

(defn read-input [opts args]
  (cond
    ;; --eval takes precedence
    (:eval opts)
    (:eval opts)

    ;; --file or positional argument
    (or (:file opts) (first args))
    (let [filename (or (:file opts) (first args))]
      (if (= filename "-")
        ;; "-" means stdin
        (slurp *in*)
        ;; Otherwise read from file
        (try
          (slurp filename)
          (catch Exception e
            (binding [*out* *err*]
              (println "Error reading file:" (.getMessage e)))
            (System/exit 1)))))

    ;; Default: read stdin
    :else
    (slurp *in*)))

;;; Output handling

(defn nil-keys->string
  "Replace nil keys with string 'null' for JSON serialization.
  JSON allows null values but not null keys."
  [x]
  (cond
    (map? x) (apply array-map
                    (mapcat (fn [[k v]]
                              [(if (nil? k) "null" (nil-keys->string k))
                               (nil-keys->string v)])
                            x))
    (vector? x) (mapv nil-keys->string x)
    (seq? x) (map nil-keys->string x)
    :else x))

(defn format-json-output [data opts]
  (let [preprocessed (nil-keys->string data)]
    (if (:JSON opts)
      (json/write-str preprocessed :indent true)
      (json/write-str preprocessed))))

(defn write-output [output opts]
  (let [output (if (str/ends-with? output "\n") output (str output "\n"))]
    (if-let [out-file (:output opts)]
      (spit out-file output)
      (do
        (print output)
        (flush)))))

;;; Main logic

(defn token-function [name]
  (try
    (requiring-resolve name)
    (catch java.io.FileNotFoundException _
      (throw (ex-info "Build yaml with YAML-PARSER-DIR for token output" {})))))

(defn token-output? [opts]
  (or (contract/reference-token-mode opts) (:token-batch opts)
      (:token-productions opts)))

(defn- contract-json [value]
  (json/write-str value :escape-unicode false))

(defn scan-tokens [input opts]
  (when (or (:first opts) (:last opts)
            (and (:from opts) (not= "yaml" (:from opts))))
    (throw (ex-info "Token output expects a complete YAML stream" {})))
  (cond
    (:token-productions opts)
    {:output (yaml/dump ((token-function 'yaml-parser.tokens/production-chart)))}

    (:token-batch opts)
    (let [inputs (json/read-str input)]
      (when-not (and (vector? inputs) (every? string? inputs))
        (throw (ex-info "--token-batch expects a JSON array of strings" {})))
      {:output (json/write-str (mapv #(dissoc ((token-function 'yaml-parser.tokens/scan) %) :events) inputs))})

    :else
    (let [{:keys [lex error]} ((token-function 'yaml-parser.tokens/scan) input true)]
      (contract/reference-token-output (contract/reference-token-mode opts)
                                       lex error contract-json))))

(defn output-stage [opts]
  (cond
    (or (:event opts) (:EVENT opts)) :event
    (or (:node opts) (:NODE opts)) :node
    (or (:yaml opts) (:YAML opts)) :yaml
    :else :json))

(defn format-contract [value]
  (yaml/dump value))

(defn convert-input [input opts runtime-opts]
  (let [{:keys [stage value source]}
        (contract/read-contract input (:from opts) runtime-opts)
        target (output-stage opts)
        selection (document-selection opts)]
    (when (and (not= target :json) (not= stage :yaml))
      (contract/check-forward! stage target))
    (case stage
      :yaml
      (let [events (contract/select-events
                    (contract/yaml-events source runtime-opts) selection)]
        (case target
          :event (contract/format-events events contract-json)
          :node (format-contract
                 (contract/node-contract
                  (contract/events-nodes events) (:NODE opts)))
          :yaml (contract/yaml-output source (:YAML opts) selection
                                      runtime-opts)
          :json (format-json-output
                 (contract/yaml-value source selection runtime-opts) opts)))

      (:token :event)
      (let [events (if (= stage :token)
                     (contract/token-events value)
                     (contract/contract-events value))
            events (contract/select-events events selection)]
        (case target
          :event (contract/format-events events contract-json)
          :node (format-contract
                 (contract/node-contract (contract/events-nodes events)
                                         (:NODE opts)))
          :yaml (contract/events-yaml events runtime-opts)
          :json (throw (ex-info "JSON output is only supported for YAML text input" {}))))

      :node
      (let [nodes (contract/select-documents
                   (contract/contract-nodes value) selection)]
        (case target
          :node (format-contract (contract/node-contract nodes (:NODE opts)))
          :yaml (contract/nodes-yaml nodes runtime-opts)
          :json (throw (ex-info "JSON output is only supported for YAML text input" {})))))))

(defn do-load [yaml-str opts runtime-opts]
  (try
    (if (token-output? opts)
      (let [{:keys [output error]} (scan-tokens yaml-str opts)]
        (when (some? output) (write-output output opts))
        (if error
          (do (binding [*out* *err*] (println "Error:" error)) 1)
          0))
      (do
        (write-output (convert-input yaml-str opts runtime-opts) opts)
        0))
    (catch Exception e
      (binding [*out* *err*]
        (println "Error:" (.getMessage e))
        (when (:stack-trace opts)
          (.printStackTrace e)))
      1)))

(defn main-status [& args]
  (parser/set-default-parser! cli-default/default-parser)
  (emitter/set-default-yaml-emitter! cli-default/default-yaml-emitter)
  (shared-host/install!)
  (let [{:keys [options arguments errors summary]} (parse-opts args cli-options)]
    (cond
      ;; Help
      (:help options)
      (do (print-help summary) 0)

      ;; Version
      (:version options)
      (do (print-version) 0)

      ;; Errors in parsing
      errors
      (do
        (binding [*out* *err*]
          (doseq [error errors]
            (println error))
          (println)
          (print-help summary))
        1)

      ;; Debug modes
      :else
      (try
        (let [runtime-opts (runtime/runtime-options options)
              yaml-str (when-not (:token-productions options) (read-input options arguments))
              selection (document-selection options)]
          (cond
            ;; Debug all stages
            (:debug options)
            (do (do-debug-all yaml-str runtime-opts selection) 0)

            ;; Debug specific stage
            (:debug-stage options)
            (do
              (case (:debug-stage options)
                "parse"     (do-debug-parse yaml-str runtime-opts selection)
                "compose"   (do-debug-compose yaml-str runtime-opts selection)
                "resolve"   (do-debug-resolve yaml-str runtime-opts selection)
                "construct" (do-debug-construct yaml-str runtime-opts selection))
              0)

            ;; Normal load
            :else
            (do-load yaml-str options runtime-opts)))
        (catch Exception e
          (binding [*out* *err*]
            (println "Error:" (.getMessage e))
            (when (:stack-trace options)
              (.printStackTrace e)))
          1)))))

(defn -main [& args]
  (let [status (apply main-status args)]
    (when (System/getProperty "org.graalvm.nativeimage.imagecode")
      (System/exit status))
    status))
