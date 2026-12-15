(ns yamlstar.contract-test
  (:require [clojure.test :refer :all]
            [yamlstar.api :as yaml]
            [yamlstar.contract :as contract]))

(def sample "a: &x [1, \"two\"]\nb: *x\n")

(deftest retired-node-key-is-rejected
  (doseq [source ["kind: Scalar\nvalue: old\n"
                  "node: Scalar\nkind: Scalar\nvalue: old\n"
                  "node: Document\ncontent:\n- kind: Scalar\n  value: old\n"
                  (str "node: Document\ncontent:\n- node: Scalar\n"
                       "  kind: Scalar\n  value: old\n")]]
    (is (thrown? clojure.lang.ExceptionInfo
                 (contract/contract-nodes
                  (:value (contract/read-contract source "node"))))))
  (is (= :yaml (:stage (contract/read-contract
                       "kind: Scalar\nvalue: old\n" nil)))))

(deftest event-and-node-contracts-chain
  (let [events (contract/yaml-events sample)
        external-events (contract/event-contract events)
        imported-events (contract/contract-events external-events)
        nodes (contract/events-nodes imported-events)
        detailed (contract/node-contract nodes true)
        imported-nodes (contract/contract-nodes detailed)]
    (is (= "STREAM-START" (get (first external-events) "event")))
    (is (= "STREAM-END" (get (last external-events) "event")))
    (is (= "Document" (get detailed "node")))
    (is (= sample (contract/events-yaml imported-events)))
    (is (= sample (contract/nodes-yaml imported-nodes)))))

(deftest event-contract-marks-explicit-document-boundaries
  (let [source "a: [true, \"true\", !!str \"true\"]\n...\n--- b\n"
        events (contract/event-contract (contract/yaml-events source))
        boundaries (filter #(#{"DOCUMENT-START" "DOCUMENT-END"} (get % "event"))
                           events)]
    (is (= [{"event" "DOCUMENT-START"}
            {"event" "DOCUMENT-END", "explicit" true}
            {"event" "DOCUMENT-START", "explicit" true}
            {"event" "DOCUMENT-END"}]
           boundaries))
    (is (every? #(not-any? (partial contains? %) ["implicit" "quoted-implicit"])
                events))
    (is (= [false true true false]
           (mapv :explicit (contract/contract-events boundaries))))))

(deftest event-contract-reads-legacy-document-boundaries
  (doseq [type ["DOCUMENT-START" "DOCUMENT-END"]]
    (is (true? (:explicit (contract/contract-event->internal
                           {"event" type, "implicit" false}))))
    (is (false? (:explicit (contract/contract-event->internal
                            {"event" type, "implicit" true}))))
    (is (false? (:explicit (contract/contract-event->internal
                            {"event" type, "implicit" false, "explicit" false}))))))

(deftest compact-nodes-chain
  (let [nodes (contract/events-nodes (contract/yaml-events sample))
        compact (contract/node-contract nodes false)
        output (contract/nodes-yaml (contract/contract-nodes compact))
        loaded (try (yaml/load output) (catch Exception _ ::invalid-yaml))]
    (is (= (yaml/load sample)
           loaded)
        output)))

(deftest input-stage-detection-and-direction
  (let [events (contract/event-contract (contract/yaml-events sample))]
    (is (= :event (:stage (contract/read-contract
                           (yaml/dump events) nil))))
    (is (= :yaml (:stage (contract/read-contract
                          (yaml/dump events) "yaml"))))
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo
         #"cannot convert event input backward to token output"
         (contract/check-forward! :event :token)))))

(deftest stream-node-wrappers-are-not-documents
  (let [stream {"node" "Stream" "encoding" "UTF-8"}
        document {"node" "Document"
                  "content" [{"node" "Scalar"
                              "style" "Plain"
                              "tag" "!!str"
                              "value" "value"}]}
        nodes (contract/contract-nodes [stream document stream])]
    (is (= 1 (count nodes)))
    (is (= "value" (yaml/load (contract/nodes-yaml nodes))))))

(deftest single-document-values
  (doseq [[source expected]
          [["a: 1\n" {"a" 1}]
           ["- one\n- two\n" ["one" "two"]]
           ["false\n" false]
           ["null\n" nil]
           ["42\n" 42]
           ["[]\n" []]]]
    (doseq [selection [:all :first :last]]
      (is (= expected (contract/yaml-value source selection))))
    (doseq [preserve? [false true]]
      (is (= expected
             (yaml/load (contract/yaml-output source preserve? :all))))))
  (is (= [] (contract/yaml-value "" :all)))
  (is (= [nil false] (contract/yaml-value "--- null\n--- false\n" :all)))
  (is (= [nil] (contract/select-documents [nil false] :first)))
  (is (= [false] (contract/select-documents [nil false] :last))))

(deftest document-selection
  (let [source "--- first\n--- second\n"
        events (contract/yaml-events source)]
    (is (= ["first" "second"]
           (contract/yaml-value source :all)))
    (is (= "first" (contract/yaml-value source :first)))
    (is (= "second" (contract/yaml-value source :last)))
    (is (= 2 (count (filter #(= "document_start" (:event %))
                            (contract/select-events events :all)))))
    (is (= 1 (count (filter #(= "document_start" (:event %))
                            (contract/select-events events :first)))))
    (is (= 1 (count (filter #(= "document_start" (:event %))
                            (contract/select-events events :last)))))
    (is (= "first" (yaml/load
                     (contract/yaml-output source false :first))))
    (is (= "second" (yaml/load
                      (contract/yaml-output source true :last))))))

(deftest token-scopes-control-document-boundaries
  (let [scalar (fn [value] [["+DOC" 0] ["+VAL" 0] ["=TEXT" 0 1 value]
                            ["-VAL" 1] ["-DOC" 1]])
        events (fn [documents]
                 (contract/token-events
                  (vec (concat [["+STR" 0]] (mapcat scalar documents) [["-STR" 1]]))))]
    (is (= ["ab"] (mapv :value (contract/events-nodes (events ["ab"])))))
    (is (= ["a" "b"] (mapv :value (contract/events-nodes (events ["a" "b"])))))))

(deftest token-replay-checks-records
  (doseq [[records error]
          [[[["+STR" 0] ["-DOC" 0] ["-STR" 0]] #"record 2.*expected -STR"]
           [[["+STR" 0] ["^OOPS" 0] ["-STR" 0]] #"record 2.*unknown token"]
           [[["+STR" 0] ["=REST" 0 1 "!"] ["-STR" 1]] #"record 2.*unparsed input"]
           [[["+STR" 0] ["=TEXT" 0 1] ["-STR" 1]] #"record 2.*string payload"]]]
    (is (thrown-with-msg? clojure.lang.ExceptionInfo error
                          (contract/token-events records)))))

(deftest token-replay-cooks-escapes-and-tags
  (let [records
        [["+STR"] ["+DOC"] ["+DIR"] ["^PCT"] ["=TEXT" "TAG"]
         ["+TAGH"] ["^BANG"] ["=TEXT" "e"] ["^BANG"] ["-TAGH"]
         ["+TAGX"] ["=TEXT" "tag:example.org,2026:"] ["-TAGX"] ["-DIR"]
         ["=HEAD"] ["+NODE"] ["+PROP"] ["+TAG"]
         ["+TAGH"] ["^BANG"] ["=TEXT" "e"] ["^BANG"] ["-TAGH"]
         ["=TEXT" "caf%C3%A9"] ["-TAG"] ["-PROP"]
         ["+VAL"] ["^DQUOT"] ["=TEXT" "one"] ["=FOLD" "\n"]
         ["=WS" "  "] ["+ESC"] ["^BACK"] ["^HEX8"] ["=TEXT" "0001f600"] ["-ESC"]
         ["^DQUOT"] ["-VAL"] ["-NODE"] ["-DOC"] ["-STR"]]
        token-maps (mapv (fn [[kind payload]]
                           (cond-> {"token" kind}
                             payload (assoc "value" payload)))
                         records)
        events (contract/token-events token-maps)]
    (is (= {:event "scalar" :style "double" :value "one 😀"
            :tag "tag:example.org,2026:café"}
           (nth events 2)))))
