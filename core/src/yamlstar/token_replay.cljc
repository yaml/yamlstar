(ns yamlstar.token-replay
  "Replay the canonical CLI lexer contract as YAML events."
  (:require [clojure.string :as str]))

(def ^:private scopes
  #{"STR" "DOC" "NODE" "MAP" "SEQ" "PAIR" "VAL" "ESC" "CMNT" "DIR"
    "PROP" "ANCH" "TAG" "ALI" "TAGH" "TAGX"})

(def ^:private spelling
  {"^BANG" "!" "^DQUOT" "\"" "^HASH" "#" "^PCT" "%" "^AMPER" "&"
   "^SQUOT" "'" "^STAR" "*" "^PLUS" "+" "^COMMA" "," "^DASH" "-"
   "^HEX2" "x" "^HEX4" "u" "^HEX8" "U" "^COLON" ":" "^LT" "<" "^GT" ">"
   "^LSQAR" "[" "^RSQAR" "]" "^LCURL" "{" "^RCURL" "}" "^BACK" "\\"
   "^PIPE" "|" "^QMARK" "?" "^LF" "\n" "^CR" "\r" "^CRLF" "\r\n"
   "=HEAD" "---" "=FOOT" "..." "=BOM" "\ufeff"})

(def ^:private payloads #{"=TEXT" "=WS" "=IND" "=INUM" "=NL" "=FOLD"})
(def ^:private breaks #{"^LF" "^CR" "^CRLF" "=NL" "=FOLD"})
(def ^:private node-kinds #{"+NODE" "+MAP" "+SEQ" "+VAL" "+ALI"})
(def ^:private properties #{"+PROP" "+ANCH" "+TAG"})

(defn- record-alias [record]
  (cond
    (map? record) (or (get record "token") (:token record))
    (sequential? record) (first record)))

(defn token-input? [value]
  (and (sequential? value)
       (contains? #{"+STR" "-STR"} (record-alias (first value)))))

(defn- invalid! [{:keys [row kind]} message]
  (throw (ex-info (str "invalid token input at record " row
                       (when kind (str " (" kind ")")) ": " message)
                  {:record row :token kind})))

(defn- record [index raw]
  (let [kind (record-alias raw)
        token {:row (inc index) :kind kind}
        prefix (when (and (string? kind) (< 1 (count kind))) (subs kind 0 1))]
    (cond
      (and (#{"+" "-"} prefix) (scopes (subs kind 1))) token
      (= kind "=REST") (invalid! token "unparsed input cannot be replayed")
      (contains? spelling kind) (assoc token :text (get spelling kind))
      (payloads kind)
      (let [value (cond
                    (map? raw) (if (contains? raw "value")
                                 (get raw "value") (:value raw))
                    (= 4 (count raw)) (nth raw 3)
                    (= 2 (count raw)) (second raw))]
        (when-not (string? value)
          (invalid! token "requires a string payload"))
        (assoc token :text value))
      :else (invalid! token "unknown token"))))

(defn- stream-tree [records]
  (let [first-token (record 0 (first records))]
    (when-not (= "+STR" (:kind first-token))
      (invalid! first-token "expected +STR"))
    (loop [remaining (next records) index 1 stack [first-token]]
      (let [parent (peek stack)]
        (if-not (seq remaining)
          (invalid! parent (str "missing -" (subs (:kind parent) 1)))
          (let [{:keys [kind] :as token} (record index (first remaining))]
            (cond
              (= kind "+STR") (invalid! token "unexpected nested stream")
              (str/starts-with? kind "+")
              (recur (next remaining) (inc index) (conj stack token))

              (str/starts-with? kind "-")
              (do
                (when-not (= (subs kind 1) (subs (:kind parent) 1))
                  (invalid! token (str "expected -" (subs (:kind parent) 1))))
                (if (= 1 (count stack))
                  (if (next remaining)
                    (invalid! {:row (+ index 2)} "unexpected record after -STR")
                    parent)
                  (let [stack (pop stack)]
                    (recur (next remaining) (inc index)
                           (conj (pop stack)
                                 (update (peek stack) :children (fnil conj [])
                                         parent))))))

              :else
              (recur (next remaining) (inc index)
                     (conj (pop stack)
                           (update parent :children (fnil conj []) token))))))))))

(defn- children-of [token kinds]
  (filter #(contains? kinds (:kind %)) (:children token)))

(defn- has-kind? [token kind]
  (some #(= kind (:kind %)) (:children token)))

(defn- text-of [token]
  (apply str (map :text (children-of token #{"=TEXT"}))))

(defn- tag-handle [token]
  (apply str (map :text (children-of token #{"^BANG" "=TEXT"}))))

(def ^:private hex-digits
  (zipmap (map str "0123456789abcdef") (range 16)))

(defn- hex-number [digits]
  (reduce #(+ (* 16 %1) (hex-digits (str %2))) 0 (str/lower-case digits)))

(defn- codepoint-text [token codepoint]
  (when (or (> codepoint 0x10ffff) (<= 0xd800 codepoint 0xdfff))
    (invalid! token "invalid Unicode code point"))
  #?(:clj (String. (Character/toChars (int codepoint)))
     :default (str (char codepoint))))

(defn- decode-tag-bytes [token escaped]
  (let [bytes (map hex-number (re-seq #"[0-9a-fA-F]{2}" escaped))]
    (loop [bytes (seq bytes) decoded []]
      (if-let [lead (first bytes)]
        (let [[width mask minimum]
              (cond
                (< lead 0x80) [1 0x7f 0]
                (<= 0xc2 lead 0xdf) [2 0x1f 0x80]
                (<= 0xe0 lead 0xef) [3 0x0f 0x800]
                (<= 0xf0 lead 0xf4) [4 0x07 0x10000]
                :else (invalid! token "invalid UTF-8 tag escape"))
              tail (take (dec width) (next bytes))
              codepoint (reduce #(+ (* 64 %1) (bit-and %2 0x3f))
                                (bit-and lead mask) tail)]
          (when (or (not= (count tail) (dec width))
                    (not-every? #(<= 0x80 % 0xbf) tail)
                    (< codepoint minimum))
            (invalid! token "invalid UTF-8 tag escape"))
          (recur (drop width bytes) (conj decoded (codepoint-text token codepoint))))
        (apply str decoded)))))

(defn- decode-tag [token value]
  (let [encoded #"(?:%[0-9a-fA-F]{2})+"]
    (when (str/includes? (str/replace value encoded "") "%")
      (invalid! token "invalid tag escape"))
    (str/replace value encoded (partial decode-tag-bytes token))))

(defn- resolve-tag [token handles]
  (let [handle (first (children-of token #{"+TAGH"}))
        suffix (text-of token)
        tag (cond
              (has-kind? token "^LT") suffix
              handle
              (let [name (tag-handle handle)]
                (if-let [prefix (get handles name)]
                  (str prefix suffix)
                  (invalid! token (str "undeclared tag handle " name))))
              (empty? suffix) "!"
              :else (str (get handles "!") suffix))]
    (decode-tag token tag)))

(def ^:private escapes
  {"0" "\u0000" "a" "\u0007" "b" "\b" "t" "\t" "\t" "\t" "n" "\n"
   "v" "\u000b" "f" "\f" "r" "\r" "e" "\u001b" " " " " "\"" "\""
   "/" "/" "\\" "\\" "N" "\u0085" "_" "\u00a0" "L" "\u2028" "P" "\u2029"})

(def ^:private hex-widths {"^HEX2" 2 "^HEX4" 4 "^HEX8" 8})

(defn- unicode-escape [token width digits]
  (when-not (and (= width (count digits)) (re-matches #"[0-9a-fA-F]+" digits))
    (invalid! token (str "expected " width " hexadecimal digits")))
  (codepoint-text token (hex-number digits)))

(defn- scalar-escape [token style]
  (let [syntax (mapv :kind (remove #(payloads (:kind %)) (:children token)))
        digits (text-of token)
        width (get hex-widths (second syntax))]
    (cond
      (and (= style "single") (= ["^SQUOT" "^SQUOT"] syntax)) "'"
      (and (= style "double") (= "^BACK" (first syntax)))
      (cond
        (and width (= 2 (count syntax))) (unicode-escape token width digits)
        (some breaks (rest syntax)) (apply str (repeat (count (children-of token #{"=NL"})) "\n"))
        :else (or (get escapes digits) (invalid! token "unknown escape")))
      :else (invalid! token "escape does not match scalar style"))))

(def ^:private scalar-styles
  {"^SQUOT" "single" "^DQUOT" "double" "^PIPE" "literal" "^GT" "folded"})

(defn- block-value [header body]
  (let [last-part (last body)
        blank-eof? (and (= "=TEXT" (:kind last-part))
                        (re-matches #" +" (:text last-part)))
        explicit-indent? (some #(= "=INUM" (:kind %)) header)
        value (loop [parts (seq body) value [] indented? false]
                (if-let [{:keys [kind text]} (first parts)]
                  (case kind
                    "=IND" (recur (next parts) value true)
                    "=TEXT" (recur (next parts)
                                   (cond-> value
                                     (or indented? (not (re-matches #" *" text)))
                                     (conj text))
                                   true)
                    "=NL" (recur (next parts) (conj value "\n") false)
                    "=FOLD" (recur (next parts) (conj value " ") false)
                    ("^LF" "^CR" "^CRLF") (recur (next parts) value false)
                    ("+CMNT" "=WS") (recur (next parts) value indented?)
                    (invalid! (first parts) "unexpected token in block scalar content"))
                  (apply str value)))
        value (if blank-eof?
                (if (or explicit-indent? (not (re-matches #"[ \n]*" value)))
                  (str value "\n")
                  (str (str/replace value #" +$" "") "\n"))
                value)]
    (cond
      (some #(= "^DASH" (:kind %)) header) (str/replace value #"\n+$" "")
      (some #(= "^PLUS" (:kind %)) header) value
      (re-matches #"\n*" value) ""
      :else (str/replace value #"\n+$" "\n"))))

(defn- flow-value [parts style]
  (loop [parts (seq parts) value [] pending "" leading? false]
    (if-let [{:keys [kind text] :as part} (first parts)]
      (case kind
        "=TEXT" (recur (next parts) (conj value pending text) "" false)
        "=WS" (recur (next parts) value
                     (if leading? "" (str pending text)) leading?)
        "=IND" (recur (next parts) value "" true)
        "=FOLD" (recur (next parts) (conj value " ") "" true)
        "=NL" (recur (next parts) (conj value "\n") "" true)
        ("^LF" "^CR" "^CRLF") (recur (next parts) value "" true)
        "+ESC" (recur (next parts) (conj value pending (scalar-escape part style))
                      "" false)
        (invalid! part "unexpected token in flow scalar content"))
      (apply str (conj value pending)))))

(defn- scalar-value [token style]
  (let [parts (:children token)]
    (case style
      ("literal" "folded")
      (let [[header body] (split-with #(not (breaks (:kind %))) parts)]
        (doseq [part header]
          (when-not (contains? #{"^PIPE" "^GT" "^PLUS" "^DASH" "=INUM" "=WS" "+CMNT"}
                               (:kind part))
            (invalid! part "unexpected token in block scalar header")))
        (block-value header (next body)))

      ("single" "double")
      (let [quote (if (= style "single") "^SQUOT" "^DQUOT")]
        (when-not (and (= quote (:kind (first parts)))
                       (= quote (:kind (last parts)))
                       (< 1 (count parts)))
          (invalid! token "unmatched scalar quotes"))
        (flow-value (butlast (rest parts)) style))

      "plain" (flow-value parts style))))

(defn- trivia [{:keys [kind] :as token}]
  (cond
    (= kind "+CMNT") [{:comment (str "#" (text-of token))}]
    (breaks kind) [{:break true}]
    (contains? #{"=WS" "=IND" "=BOM" "=HEAD" "=FOOT"
                 "^DASH" "^COLON" "^QMARK" "^COMMA"
                 "^LCURL" "^RCURL" "^LSQAR" "^RSQAR"} kind)
    []
    :else (invalid! token "unexpected token in this scope")))

(defn- node-properties [token handles]
  (reduce (fn [props prop]
            (case (:kind prop)
              "+PROP" (merge props (node-properties prop handles))
              "+ANCH" (assoc props :anchor (text-of prop))
              "+TAG" (assoc props :tag (resolve-tag prop handles))))
          {} (children-of token properties)))

(declare node-events)

(defn- items-events [token kinds handles flow-sequence?]
  (mapcat (fn [child]
            (if (kinds (:kind child))
              (node-events (cond-> child
                             (and flow-sequence? (= "+MAP" (:kind child)))
                             (assoc :implicit-flow true))
                           handles {})
              (trivia child)))
          (:children token)))

(defn- collection-events [token handles props mapping?]
  (let [open (if mapping? "^LCURL" "^LSQAR")
        close (if mapping? "^RCURL" "^RSQAR")
        flow? (boolean (has-kind? token open))
        kind (if mapping? "mapping" "sequence")]
    (when (or (not= flow? (boolean (has-kind? token close)))
              (some #(has-kind? token %)
                    (if mapping? ["^LSQAR" "^RSQAR"] ["^LCURL" "^RCURL"])))
      (invalid! token "collection delimiters do not match the scope"))
    (concat [(cond-> (assoc props :event (str kind "_start"))
               (or flow? (:implicit-flow token)) (assoc :flow true))]
            (items-events token (if mapping? #{"+PAIR"} node-kinds) handles
                          (and flow? (not mapping?)))
            [(cond-> {:event (str kind "_end")}
               flow? (assoc :flow-end true))])))

(defn- node-events [{:keys [kind] :as token} handles props]
  (case kind
    "+NODE"
    (let [nodes (children-of token node-kinds)
          props (merge props (node-properties token handles))]
      (when-not (= 1 (count nodes))
        (invalid! token "expected one node"))
      (mapcat (fn [child]
                (cond
                  (node-kinds (:kind child)) (node-events child handles props)
                  (properties (:kind child)) []
                  :else (trivia child)))
              (:children token)))

    "+MAP" (collection-events token handles props true)
    "+SEQ" (collection-events token handles props false)

    "+PAIR"
    (do
      (when-not (= 2 (count (children-of token node-kinds)))
        (invalid! token "expected a key and a value"))
      (items-events token node-kinds handles false))

    "+ALI" [{:event "alias" :name (text-of token)}]

    "+VAL"
    (let [style-token (first (children-of token (set (keys scalar-styles))))
          style (get scalar-styles (:kind style-token) "plain")
          event (cond-> (assoc props :event "scalar" :value (scalar-value token style))
                  (not= "plain" style) (assoc :style style))]
      (if (#{"literal" "folded"} style)
        (let [[header body] (split-with #(not (breaks (:kind %))) (:children token))
              inline (first (filter #(= "+CMNT" (:kind %)) header))]
          (cons (cond-> event inline
                  (assoc :line (:comment (first (trivia inline)))))
                (mapcat trivia (filter #(or (breaks (:kind %)) (= "+CMNT" (:kind %)))
                                       body))))
        [event]))))

(def ^:private default-handles {"!" "!" "!!" "tag:yaml.org,2002:"})

(defn- directive [context token]
  (let [[name value] (map :text (children-of token #{"=TEXT"}))]
    (case name
      "YAML" (if value
               (assoc context :version value)
               (invalid! token "missing YAML version"))
      "TAG" (let [handle (first (children-of token #{"+TAGH"}))
                  prefix (first (children-of token #{"+TAGX"}))]
              (when-not (and handle prefix)
                (invalid! token "expected a tag handle and prefix"))
              (assoc-in context [:handles (tag-handle handle)] (text-of prefix)))
      context)))

(defn- documents [stream]
  ;; Older lexers omitted the scope around later explicit documents.
  (loop [remaining (:children stream) entries [] document-index nil]
    (if-let [{:keys [kind] :as token} (first remaining)]
      (case kind
        "+DOC" (recur (next remaining) (conj entries token) (count entries))
        "=HEAD" (let [[leading rest] (split-with
                                      #(contains? #{"=WS" "=IND" "^LF" "^CR" "^CRLF" "+CMNT"}
                                                  (:kind %))
                                      (next remaining))
                      node (first rest)]
                  (when-not (node-kinds (:kind node))
                    (invalid! token "expected a node after document marker"))
                  (recur (next rest)
                         (conj entries (assoc token :kind "+DOC"
                                              :children (vec (concat [token] leading [node]))))
                         (count entries)))
        "=FOOT" (recur (next remaining)
                       (if document-index
                         (assoc-in entries [document-index :end-explicit] true)
                         entries)
                       document-index)
        (recur (next remaining) (conj entries token) document-index))
      entries)))

(defn- document-events [token]
  (let [nodes (children-of token node-kinds)
        {:keys [handles version]} (reduce directive {:handles default-handles}
                                         (children-of token #{"+DIR"}))]
    (when-not (= 1 (count nodes))
      (invalid! token "expected one document root"))
    (concat [(cond-> {:event "document_start"
                      :explicit (boolean (has-kind? token "=HEAD"))}
               version (assoc :version version))]
            (mapcat (fn [child]
                      (cond
                        (node-kinds (:kind child)) (node-events child handles {})
                        (= "+DIR" (:kind child))
                        (mapcat trivia (children-of child (conj breaks "+CMNT")))
                        :else (trivia child)))
                    (:children token))
            [{:event "document_end"
              :explicit (boolean (or (:end-explicit token)
                                     (has-kind? token "=FOOT")))}])))

(defn- add-comment [event field comment]
  (update event field #(if % (str % "\n" comment) comment)))

(defn- attach-comments [items]
  (loop [items (seq items) events [] inline nil pending nil]
    (if-let [{:keys [event break comment flow-end] :as item} (first items)]
      (cond
        break (recur (next items) events nil pending)
        comment
        (if inline
          (recur (next items) (update events inline add-comment :line comment)
                 nil pending)
          (recur (next items) events nil
                 (if pending (str pending "\n" comment) comment)))
        :else
        (let [start? (#{"scalar" "alias" "mapping_start" "sequence_start"} event)
              end? (#{"mapping_end" "sequence_end" "document_end" "stream_end"} event)
              field (if end? :foot :head)
              attach? (and pending (or start? end?))
              next-inline (cond
                            (#{"scalar" "alias"} event) (count events)
                            flow-end (count events)
                            (#{"mapping_end" "sequence_end"} event) inline
                            :else nil)]
          (recur (next items)
                 (conj events (cond-> (dissoc item :flow-end)
                                attach? (assoc field pending)))
                 next-inline (when-not attach? pending))))
      events)))

(defn events
  "Convert canonical token records into events using order and scope only."
  [records]
  (let [stream (stream-tree records)]
    (attach-comments
      (concat [{:event "stream_start"}]
              (mapcat #(if (= "+DOC" (:kind %)) (document-events %) (trivia %))
                      (documents stream))
              [{:event "stream_end"}]))))
