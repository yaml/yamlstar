(ns yamlstar.cli
  "Gloat-compatible YAMLStar command-line interface."
  (:require [clojure.string :as str]
            [clojure.tools.cli :refer [parse-opts]]
            [yamlstar.api :as yaml]
            [yamlstar.cli-options :as runtime]
            [yamlstar.cli-default :as cli-default]
            [yamlstar.composer :as composer]
            [yamlstar.contract :as contract]
            [yamlstar.emitter :as emitter]
            [yamlstar.parser :as parser]
            [yamlstar.plugin.shared-host :as shared-host]
            [yamlstar.plugin.parser.json-comments]
            [yamlstar.resolver :as resolver]
            [ys.json :as json]))

(def usage-text
  "yaml - YAMLStar CLI - YAML Loader

Usage: yaml [options] [file]

Options:
  -f, --from STAGE   Force input stage: token, event, node, or yaml
      --file FILE    Read YAML from FILE
      --eval YAML    Read YAML from the command line
      --tui          Open the interactive YAML explorer
  -e, --event        Event output
  -E, --EVENT        Event output with metadata
      --lex          Lossless reference lexer records
      --LEX          Lossless reference lexer records with offsets
      --sig          Source-consuming token signature
      --sig-long     Token signature with structural markers
      --signature    Short and long token signatures as YAML
  -t, --token        Reference scanner tokens
  -T, --TOKEN        Reference scanner tokens with line positions
      --token-productions  Reference scanner production chart
      --token-batch        Scan a JSON array of YAML inputs
  -n, --node         Node representation output
  -N, --NODE         Detailed node output
  -j, --json         Output compact JSON
  -J, --JSON         Output pretty JSON
  -y, --yaml         Normalized YAML output
  -Y, --YAML         YAML output preserving representation details
  -o, --output FILE  Write output to FILE
  -A, --first        Select the first YAML document
  -Z, --last         Select the last YAML document
      --config CONF  YAMLStar options file or inline YAML mapping
      --plugin SPEC  Plugin selector list
      --path[=PATH]  Print defaults or set the shared library path
      --no-install   Do not install missing shared plugins
  -d, --debug        Debug all stages
  -D, --debug-stage  Debug specific stage: parse, compose, resolve, construct
  -v, --version      Print version
  -h, --help         Print help")

(defmacro with-timing [stage-name & body]
  `(let [start# (time.Now)
         result# (do ~@body)
         elapsed# (/ (double (.Nanoseconds (time.Since start#))) 1000000.0)]
     (println (fmt.Sprintf "*** %-9s *** %.6f ms" ~stage-name elapsed#))
     (println)
     result#))

(defn die [message]
  #?(:glj
     (do
       (fmt.Fprintln os.Stderr (str "Error: " message))
       (os.Exit 1))
     :lg
     (do
       (binding [*out* *err*]
         (println (str "Error: " message)))
       (System/exit 1))))

(defn display-version
  []
  (str "yaml v" (str/replace (yaml/version) #"-SNAPSHOT$" "")))

(def cli-options
  [["-f" "--from STAGE"]
   [nil "--file FILE"]
   [nil "--eval YAML"]
   [nil "--tui"]
   ["-e" "--event"]
   ["-E" "--EVENT"]
   [nil "--lex"]
   [nil "--LEX"]
   [nil "--sig"]
   [nil "--sig-long"]
   [nil "--signature"]
   ["-t" "--token"]
   ["-T" "--TOKEN"]
   [nil "--token-productions"]
   [nil "--token-batch"]
   ["-n" "--node"]
   ["-N" "--NODE"]
   ["-j" "--json"]
   ["-J" "--JSON"]
   ["-y" "--yaml"]
   ["-Y" "--YAML"]
   ["-o" "--output FILE"]
   ["-A" "--first"]
   ["-Z" "--last"]
   [nil "--config CONFIG"]
   [nil "--no-install"]
   ["-d" "--debug"]
   ["-D" "--debug-stage STAGE"]
   ["-v" "--version"]
   ["-h" "--help"]])

(defn extract-special-options [argv]
  (loop [args argv
         options {}
         remaining []]
    (if (empty? args)
      [remaining options]
      (let [arg (first args)]
        (cond
          (= arg "--")
          [(into remaining args) options]

          (= arg "--path")
          (recur (rest args) (assoc options :print-path true) remaining)

          (str/starts-with? arg "--path=")
          (recur (rest args)
                 (assoc options :library-path
                        (subs arg (count "--path=")))
                 remaining)

          (= arg "--plugin")
          (if-let [selector (first (rest args))]
            (if (str/blank? selector)
              (die "--plugin requires a plugin selector")
              (recur (rest (rest args))
                     (update options :plugin (fnil conj []) selector)
                     remaining))
            (die "Missing required argument for --plugin"))

          (str/starts-with? arg "--plugin=")
          (let [selector (subs arg (count "--plugin="))]
            (if (str/blank? selector)
              (die "--plugin requires a plugin selector")
              (recur (rest args)
                     (update options :plugin (fnil conj []) selector)
                     remaining)))

          :else
          (recur (rest args) options (conj remaining arg)))))))

(defn parse-args [argv]
  (let [[argv special-options] (extract-special-options argv)
        {:keys [options arguments errors]} (parse-opts argv cli-options)]
    (when (seq errors)
      (die (first errors)))
    (when (and (:debug-stage options)
               (not (#{"parse" "compose" "resolve" "construct"}
                     (:debug-stage options))))
      (die (str "--debug-stage stage must be one of: "
                "parse, compose, resolve, construct")))
    (assoc (merge options special-options) :arguments arguments)))

(defn- nil-key? [x]
  (cond
    (map? x) (boolean (some (fn [[k v]]
                              (or (nil? k) (nil-key? k) (nil-key? v)))
                            x))
    (sequential? x) (boolean (some nil-key? x))
    :else false))

(defn- nil-keys->string* [x]
  (cond
    (map? x) (apply array-map
                    (mapcat (fn [[k v]]
                              [(if (nil? k) "null" (nil-keys->string* k))
                               (nil-keys->string* v)])
                            x))
    (vector? x) (mapv nil-keys->string* x)
    (sequential? x) (map nil-keys->string* x)
    :else x))

(defn nil-keys->string [x]
  (if (nil-key? x)
    (nil-keys->string* x)
    x))

(defn document-selection [opts]
  (when (and (:first opts) (:last opts))
    (throw (ex-info "--first and --last cannot be used together" {})))
  (cond
    (:first opts) :first
    (:last opts) :last
    :else :all))

(defn do-debug-parse [yaml-str runtime-opts selection]
  (let [events (with-timing "parse"
                 (contract/select-events
                  (parser/parse yaml-str runtime-opts) selection))]
    (doseq [event events]
      (prn event))))

(defn do-debug-compose [yaml-str runtime-opts selection]
  (let [events (parser/parse yaml-str runtime-opts)
        nodes (with-timing "compose"
                (contract/select-documents
                 (composer/compose-all events) selection))]
    (prn (contract/selected-value nodes selection))))

(defn do-debug-resolve [yaml-str runtime-opts selection]
  (let [events (parser/parse yaml-str runtime-opts)
        nodes (contract/select-documents
               (composer/compose-all events) selection)
        resolved (with-timing "resolve"
                   (mapv resolver/resolve nodes))]
    (prn (contract/selected-value resolved selection))))

(defn do-debug-construct [yaml-str runtime-opts selection]
  (let [data (with-timing "construct"
               (contract/yaml-value yaml-str selection runtime-opts))]
    (prn data)))

(defn do-debug-all [yaml-str runtime-opts selection]
  (do-debug-parse yaml-str runtime-opts selection)
  (println)
  (do-debug-compose yaml-str runtime-opts selection)
  (println)
  (do-debug-resolve yaml-str runtime-opts selection)
  (println)
  (do-debug-construct yaml-str runtime-opts selection))

(declare pretty-json)

(defn indent [level]
  (apply str (repeat (* level 2) " ")))

(defn pretty-json-map [value level]
  (if (empty? value)
    "{}"
    (let [rows (map (fn [[key item]]
                      (str (indent (inc level))
                           (json/dump (str key))
                           ": "
                           (pretty-json item (inc level))))
                    value)]
      (str "{\n" (str/join ",\n" rows) "\n" (indent level) "}"))))

(defn pretty-json-seq [value level]
  (if (empty? value)
    "[]"
    (let [rows (map (fn [item]
                      (str (indent (inc level))
                           (pretty-json item (inc level))))
                    value)]
      (str "[\n" (str/join ",\n" rows) "\n" (indent level) "]"))))

(defn pretty-json
  ([value] (pretty-json value 0))
  ([value level]
   (cond
     (map? value) (pretty-json-map value level)
     (sequential? value) (pretty-json-seq value level)
     :else (json/dump value))))

(defn read-stdin []
  #?(:glj
     (let [[content error] (io.ReadAll os.Stdin)]
       (if (nil? error)
         (fmt.Sprintf "%s" content)
         (throw error)))
     :lg
     (slurp *in*)))

(defn read-input [opts]
  (cond
    (:eval opts) (:eval opts)
    (:file opts) (slurp (:file opts))
    (first (:arguments opts))
    (let [filename (first (:arguments opts))]
      (if (= filename "-") (read-stdin) (slurp filename)))
    :else (read-stdin)))

(defn format-json-output [data opts]
  (let [data (nil-keys->string data)]
    (if (:JSON opts)
      (pretty-json data)
      (json/dump data))))

(defn write-output [output opts]
  (if (:output opts)
    #?(:glj
       (when-let [error
                  (os.WriteFile (:output opts)
                                ((go/slice-of go/byte) output)
                                0644)]
         (throw error))
       :lg
       (spit (:output opts) output))
    (if (str/ends-with? output "\n")
      (do (print output) (flush))
      (println output))))

(defn token-output? [opts]
  (or (contract/reference-token-mode opts) (:token-batch opts)
      (:token-productions opts)))

(defn- reference-scan [input lexical?]
  (let [[result error]
        (github.com:yaml:yamlstar:internal:goyamlparser.ScanReference
         (or input "") lexical?)]
    (if error (throw error) result)))

(defn scan-tokens [input opts]
  (when (or (:first opts) (:last opts)
            (and (:from opts) (not= "yaml" (:from opts))))
    (throw (ex-info "Token output expects a complete YAML stream" {})))
  (cond
    (:token-productions opts)
    (let [[chart error]
          (github.com:yaml:yamlstar:internal:goyamlparser.ReferenceProductionChart)]
      (if error (throw error) {:output (yaml/dump chart)}))

    (:token-batch opts)
    (let [inputs (json/load input)]
      (when-not (and (vector? inputs) (every? string? inputs))
        (throw (ex-info "--token-batch expects a JSON array of strings" {})))
      {:output (json/dump
                (mapv #(dissoc (reference-scan % false) :events) inputs))})

    :else
    (let [{:keys [lex error]} (reference-scan input true)]
      (contract/reference-token-output (contract/reference-token-mode opts)
                                       lex error json/dump))))

(defn output-stage [opts]
  (cond
    (or (:event opts) (:EVENT opts)) :event
    (or (:node opts) (:NODE opts)) :node
    (or (:yaml opts) (:YAML opts)) :yaml
    :else :json))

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
          :event (contract/format-events events json/dump)
          :node (yaml/dump (contract/node-contract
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
          :event (contract/format-events events json/dump)
          :node (yaml/dump (contract/node-contract
                            (contract/events-nodes events) (:NODE opts)))
          :yaml (contract/events-yaml events runtime-opts)
          :json (throw (ex-info "JSON output is only supported for YAML text input" {}))))

      :node
      (let [nodes (contract/select-documents
                   (contract/contract-nodes value) selection)]
        (case target
          :node (yaml/dump (contract/node-contract nodes (:NODE opts)))
          :yaml (contract/nodes-yaml nodes runtime-opts)
          :json (throw (ex-info "JSON output is only supported for YAML text input" {})))))))

(defn run [opts runtime-opts]
  (if (token-output? opts)
    (let [{:keys [output error]}
          (scan-tokens (when-not (:token-productions opts) (read-input opts)) opts)]
      (when (some? output)
        (write-output (if (:output opts) (str output "\n") output) opts))
      (when error (die error)))
    (write-output (convert-input (read-input opts) opts runtime-opts) opts)))

(defn default-library-path []
  #?(:glj
     (github.com:yaml:yamlstar:internal:goyamlparser:pluginloader.DefaultPath)
     :lg ""))

(defn set-library-path! [path]
  #?(:glj
     (when-let [error (os.Setenv "YAMLSTAR_LIBRARY_PATH" path)]
       (throw error))
     :lg nil))

(defn -main [& argv]
  (parser/register-parsers!
   "reference" "json-comments" cli-default/default-parser)
  (emitter/register-yaml-emitters!
   "reference" cli-default/default-yaml-emitter)
  (parser/set-default-parser! cli-default/default-parser)
  (emitter/set-default-yaml-emitter! cli-default/default-yaml-emitter)
  (shared-host/install!)
  (let [opts (parse-args argv)]
    (cond
      (:help opts) (println usage-text)
      (:version opts) (println (display-version))
      (:print-path opts) (println (default-library-path))
      (or (:tui opts)
          (and (or (empty? argv) (= ["-"] argv))
               #?(:glj (github.com:yaml:yamlstar:internal:goyamlparser.InteractiveTUI)
                  :lg false)))
      #?(:glj (let [err (github.com:yaml:yamlstar:internal:goyamlparser.StartTUI
                          (or (:file opts) (first (:arguments opts)) "")
                          (or (:eval opts) "") (contains? opts :eval))]
                (when-not (str/blank? err) (die err)))
         :lg (die "--tui requires the Glojure CLI"))
      :else
      (try
        (when (contains? opts :library-path)
          (set-library-path! (:library-path opts)))
        (let [runtime-opts (runtime/runtime-options opts)
              selection (document-selection opts)]
          (cond
            (:debug opts)
            (do-debug-all (read-input opts) runtime-opts selection)

            (:debug-stage opts)
            (case (:debug-stage opts)
              "parse" (do-debug-parse (read-input opts) runtime-opts selection)
              "compose" (do-debug-compose (read-input opts) runtime-opts selection)
              "resolve" (do-debug-resolve (read-input opts) runtime-opts selection)
              "construct" (do-debug-construct (read-input opts) runtime-opts selection))

            :else
            (run opts runtime-opts)))
        (catch #?(:glj go/any :lg Exception) error
          (die (or (ex-message error) (str error))))))))
