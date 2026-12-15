(ns yamlstar.cli-test
  (:require [clojure.test :refer :all]
            [clojure.tools.cli :as tools-cli]
            [yamlstar.api :as yaml]
            [yamlstar.cli :as cli]
            [yamlstar.cli-default :as cli-default]
            [yamlstar.contract :as contract]
            [yamlstar.plugin :as plugin]
            [yamlstar.plugin.shared :as shared]))

(def sample "a: &x [1, \"two\"]\nb: *x\n")

(deftest bundled-yaml-plugins
  (is (= #{"reference" "json-comments" cli-default/default-parser}
         (set (plugin/registered-parsers))))
  (is (= #{"reference" cli-default/default-yaml-emitter}
         (set (plugin/registered-yaml-emitters)))))

(deftest bundled-json-comments-plugin
  (is (= {"a" true}
         (yaml/load "a: true // comment\n"
                    {:plugin {:yaml-parser "json-comments@v0.1.1"}}))))

(deftest combined-plugin-selector
  (let [output
        (with-out-str
          (is (zero?
               (cli/main-status
                "--eval" "a: true // comment\n"
                "--plugin=yaml-parser=json-comments@v0.1.1,yaml-emitter=reference"))))]
    (is (= "{\"a\":true}\n" output))))

(deftest retired-parser-api
  (doseq [args [["--plugin=parser=reference"]
                ["--config={plugin: {parser: reference}}"]]]
    (let [errors (java.io.StringWriter.)
          status (binding [*err* errors]
                   (apply cli/main-status "--eval" "a: 1" args))]
      (is (= 1 status))
      (is (re-find #"parser was renamed to yaml-parser" (str errors))))))

(deftest version-output
  (is (= (str "yaml v"
              (clojure.string/replace cli/version #"-SNAPSHOT$" ""))
         (clojure.string/trim-newline
          (with-out-str (cli/print-version))))))

(deftest compact-command-line-options
  (let [{:keys [options arguments errors]}
        (tools-cli/parse-opts
         ["-YZofile"
          "--from=yaml"
          "--file=input.yaml"
          "--eval=x: 1"
          "--config={plugin: {alias-data: true}}"
          "--plugin=alias-data"
          "--plugin=yaml-parser=go-yaml"
          "--no-install"
          "--debug-stage=parse"]
         cli/cli-options)]
    (is (nil? errors))
    (is (empty? arguments))
    (is (= true (:YAML options)))
    (is (= true (:last options)))
    (is (= "file" (:output options)))
    (is (= "yaml" (:from options)))
    (is (= "input.yaml" (:file options)))
    (is (= "x: 1" (:eval options)))
    (is (= "{plugin: {alias-data: true}}" (:config options)))
    (is (= ["alias-data" "yaml-parser=go-yaml"] (:plugin options)))
    (is (= true (:no-install options)))
    (is (= "parse" (:debug-stage options)))))

(deftest lex-output-escapes-control-characters
  (let [source (str (char 0) (char 129) (char 65535))
        tokens [{:alias "=REST" :start 0 :end 3 :text source}]
        result (contract/reference-token-output
                :lex tokens "parse error" #(str "\"" % "\""))]
    (is (= "- [=REST, \"\\u0000\\u0081\\uFFFF\"]" (:output result)))
    (is (= "parse error" (:error result)))))

(deftest compact-lex-records
  (let [tokens [{:alias "+CMNT" :start 0 :end 0}
                {:alias "^HASH" :start 0 :end 1 :text "#"}
                {:alias "=TEXT" :start 1 :end 6 :text " it's"}
                {:alias "-CMNT" :start 6 :end 6}
                {:alias "^LF" :start 6 :end 7 :text "\n"}]]
    (doseq [[mode rows]
            [[:lex ["- [+CMNT]" "- [^HASH]" "- [=TEXT, ' it''s']"
                    "- [-CMNT]" "- [^LF]"]]
             [:LEX ["- [+CMNT, 0]" "- [^HASH, 0, 1]"
                    "- [=TEXT, 1, 6, ' it''s']" "- [-CMNT, 6]" "- [^LF, 6, 7]"]]]]
      (is (= (clojure.string/join "\n" rows)
             (:output (contract/reference-token-output mode tokens nil pr-str)))))))

(deftest positioned-tokens-use-canonical-aliases
  (let [tokens [{:alias "^PCT" :token "directive-indicator" :text "%"
                 :pos "1:1-2"}]]
    (is (= "- {token: '^PCT', value: '%', pos: '1:1-2'}"
           (:output (contract/reference-token-output :TOKEN tokens nil pr-str))))))

(deftest document-marker-tokens-omit-fixed-values
  (let [tokens [{:alias "=HEAD" :text "---" :pos "1:1-4"}
                {:alias "=FOOT" :text "..." :pos "3:1-4"}]]
    (is (= "- {token: '=HEAD'}\n- {token: '=FOOT'}"
           (:output (contract/reference-token-output :token tokens nil pr-str))))
    (is (= (str "- {token: '=HEAD', pos: '1:1-4'}\n"
                "- {token: '=FOOT', pos: '3:1-4'}")
           (:output (contract/reference-token-output :TOKEN tokens nil pr-str))))))

(deftest combined-token-signatures
  (let [tokens [{:code "Y"} {:code "'" :text "'"} {:code "y"}]
        output (fn [mode]
                 (:output (contract/reference-token-output mode tokens nil pr-str)))
        combined (output :signature)]
    (is (= "short: |-\n  '\n\nlong: |-\n  Y'y" combined))
    (is (= {"short" (output :sig), "long" (output :sig-long)}
           (yaml/load (str combined "\n"))))
    (is (= {"short" "", "long" "Yy"}
           (yaml/load (:output (contract/reference-token-output
                                 :signature [{:code "Y"} {:code "y"}] nil pr-str)))))
    (is (= {:output nil :error "parse error"}
           (contract/reference-token-output :signature tokens "parse error" pr-str)))))

(deftest lex-hex-payloads-use-plain-strings
  (let [tokens [{:alias "=TEXT" :start 3 :end 5 :text "7f"}
                {:alias "=TEXT" :start 5 :end 8 :text "1e3"}
                {:alias "=TEXT" :start 8 :end 12 :text "0b11"}]
        result (contract/reference-token-output :lex tokens nil pr-str)]
    (is (= (str "- [=TEXT, 7f]\n"
                "- [=TEXT, '1e3']\n"
                "- [=TEXT, '0b11']")
           (:output result)))))

(deftest reference-scanner-loads-shared-plugin
  (let [scan (shared/reference-scanner
              (fn [api name install?]
                (is (= ["yaml-parser" "parser-reference" false] [api name install?]))
                (pr-str {:abi 2 :api api :name "reference" :kind "token-source"}))
              (fn [api name input operation]
                (is (= ["yaml-parser" "parser-reference" "a" ":lex"]
                       [api name input operation]))
                [0 "{:lex [{:code \"T\" :text \"a\"}]}"])
              false)]
    (is (= {:lex [{:code "T" :text "a"}]} (scan :lex "a")))))

(deftest yaml-event-node-yaml-chain
  (let [events (cli/convert-input sample {:event true} {})
        nodes (cli/convert-input events {:NODE true} {})
        output (cli/convert-input nodes {:YAML true} {})]
    (is (= "Document" (get (yaml/load nodes) "node")))
    (is (= "Mapping" (get-in (yaml/load nodes) ["content" 0 "node"])))
    (is (= sample output))))

(deftest retired-node-key-is-rejected
  (is (thrown? clojure.lang.ExceptionInfo
               (cli/convert-input "kind: Scalar\nvalue: old\n"
                                  {:from "node" :YAML true} {}))))

(deftest forced-yaml-disambiguates-contract-shaped-data
  (let [source "- {event: STREAM-START}\n- {event: STREAM-END}\n"
        output (cli/convert-input source {:from "yaml" :node true} {})]
    (is (= [{"event" "STREAM-START"} {"event" "STREAM-END"}]
           (yaml/load (cli/convert-input output {:YAML true} {}))))))

(deftest event-output-uses-flow-mappings
  (let [source "[\"a: b, c\", \"0x20\", \"one\\ntwo\\nthree\", \"\\u0007\"]"
        expected (contract/event-contract (contract/yaml-events source))]
    (doseq [mode [:event :EVENT]]
      (let [output (cli/convert-input source {mode true} {})]
        (is (= (count expected) (count (re-seq #"(?m)^- \{" output))))
        (is (= expected (yaml/load output)))))))

(deftest canonical-token-input-chains
  (let [records [["+STR" 0] ["+DOC" 0] ["+NODE" 0] ["+VAL" 0]
                 ["=TEXT" 0 1 "longer"] ["-VAL" 1] ["-NODE" 1]
                 ["-DOC" 1] ["-STR" 1]]
        without-pos (mapv (fn [[kind _ _ payload]]
                            (cond-> {"token" kind}
                              payload (assoc "value" payload)))
                          records)
        with-pos (mapv #(assoc % "pos" "stale") without-pos)]
    (doseq [input [records
                   (mapv (fn [[kind _ _ payload]]
                           (cond-> [kind] payload (conj payload)))
                         records)
                   without-pos with-pos]]
      (let [source (yaml/dump input)
            events (yaml/load (cli/convert-input source {:event true} {}))
            nodes (yaml/load (cli/convert-input source {:NODE true} {}))
            output (cli/convert-input source {:YAML true :from "token"} {})]
        (is (= "longer" (get (nth events 2) "value")))
        (is (= "Document" (get nodes "node")))
        (is (= "longer" (yaml/load output)))
        (is (= :yaml (:stage (contract/read-contract source "yaml"))))))))

(deftest go-yaml-tokens-are-rejected
  (let [tokens "- token: STREAM-START\n- token: STREAM-END\n"]
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo
         #"token input requires YAMLStar canonical aliases"
         (cli/convert-input tokens {:YAML true} {})))))

(deftest backward-stage-conversion-is-rejected
  (let [nodes (cli/convert-input sample {:node true} {})]
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo
         #"cannot convert node input backward to event output"
         (cli/convert-input nodes {:event true} {})))))

(deftest single-document-output
  (doseq [[source expected]
          [["a: 1\n" "{\"a\":1}"]
           ["- one\n- two\n" "[\"one\",\"two\"]"]
           ["false\n" "false"]
           ["null\n" "null"]
           ["42\n" "42"]
           ["[]\n" "[]"]]]
    (doseq [options [{} {:json true} {:first true} {:last true}]]
      (is (= expected (cli/convert-input source options {})))))
  (is (= "{\n  \"a\": 1\n}"
         (cli/convert-input "a: 1\n" {:JSON true} {})))
  (doseq [options [{:yaml true} {:YAML true}]]
    (let [output (cli/convert-input "a: 1\n" options {})]
      (is (= {"a" 1} (yaml/load output)))
      (is (not (clojure.string/starts-with? output "---\n")))))
  (is (= "[]" (cli/convert-input "" {} {}))))

(deftest document-count-applies-to-output-formats
  (doseq [options [{:event true} {:EVENT true}]]
    (doseq [[source expected] [["a: 1\n" 1]
                               ["a: 1\n---\nb: 2\n" 2]]]
      (let [events (yaml/load (cli/convert-input source options {}))]
        (is (= expected
               (count (filter #(= "DOCUMENT-START" (get % "event"))
                              events)))))))
  (doseq [options [{:node true} {:NODE true}]]
    (is (map? (yaml/load (cli/convert-input "a: 1\n" options {}))))
    (let [nodes (yaml/load
                 (cli/convert-input "a: 1\n---\nb: 2\n" options {}))]
      (is (vector? nodes))
      (is (= 2 (count nodes)))))
  (doseq [options [{:yaml true} {:YAML true}]]
    (let [output (cli/convert-input "a: 1\n---\nb: 2\n" options {})]
      (is (= [{"a" 1} {"b" 2}] (yaml/load-all output)))))
  (doseq [debug [cli/do-debug-compose cli/do-debug-resolve
                 cli/do-debug-construct]]
    (doseq [[source expected] [["a: 1\n" "{"]
                               ["a: 1\n---\nb: 2\n" "["]]]
      (let [output (with-out-str (debug source {} :all))
            value (second (clojure.string/split output #"\n\n" 2))]
        (is (clojure.string/starts-with? value expected))))))

(deftest document-selection-applies-to-output-stages
  (let [source "--- first\n--- second\n"]
    (is (= "[\"first\",\"second\"]"
           (cli/convert-input source {} {})))
    (is (= "\"first\""
           (cli/convert-input source {:first true} {})))
    (is (= "\"second\""
           (cli/convert-input source {:last true} {})))
    (doseq [mode [:event :node :yaml :YAML]]
      (let [first-output (cli/convert-input source {mode true :first true} {})
            last-output (cli/convert-input source {mode true :last true} {})]
        (is (clojure.string/includes? first-output "first") (name mode))
        (is (not (clojure.string/includes? first-output "second"))
            (name mode))
        (is (clojure.string/includes? last-output "second") (name mode))
        (is (not (clojure.string/includes? last-output "first"))
            (name mode))))
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo
         #"cannot be used together"
         (cli/convert-input source {:first true :last true} {})))))
