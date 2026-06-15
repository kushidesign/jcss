(ns kushi.css.schemas
  (:require [clojure.string :as str]
            [fireworks.core :refer [!? ?]]
            [kushi.css.defs :as defs]
            [lasertag.core :as lasertag]
            [kushi.css.util :as util :refer [when-> when->>]]
            [malli.core :as m]
            [malli.registry :as mr]))


;; -----------------------------------------------------------------------------
;; # Regular Expressions
;; -----------------------------------------------------------------------------



;; ## Utility regexps ----------------------------------------------------------

(defn bookend [s]
  (str "^" s "$"))

(defn re-pattern-be
  "re-pattern bookend"
  [s]
  (re-pattern (bookend s)))

(defn alts-zero-or-more [s] (str "[" s "]*"))
(defn alts-one-or-more  [s] (str "[" s "]+"))
(defn alts-exactly-one  [s] (str "[" s "]"))

;; A-Z is not really first char, but is used in something like:
;; (rule {"@supports(color: color-mix(in oklch, currentcolor, transparent))"
;;       {:--bordercolor :blue}}])
(def css-prop-stack-first-char-allowables
  " 0-9a-zA-Z_\\-\\+\\>\\~\\*\\.\\#\\$\\@\\%")

(def css-selector-first-char-allowables
  "\\.\\[\\*\\#a-z\\:")

(def css-prop-stack-allowables
  (str ":" css-prop-stack-first-char-allowables))


;; ## Tokenized string regexps -------------------------------------------------

(def css-prop-stack-re-base
  (alts-zero-or-more (str css-prop-stack-allowables
                          "\\(\\[\\'\"\\=\\~\\^\\]\\)\\,"
                          " \\&")))

(def unstacked-css-property-re-base
  "(?:-[a-zA-Z]+-)?[a-zA-Z_][a-zA-Z0-9_-]*")

(def css-var-prop-re-base
  "--[a-zA-Z0-9_-]+")

(def css-prop-for-style-attribute-re-base
  (str (bookend unstacked-css-property-re-base)
       "|"
       (bookend css-var-prop-re-base)))

(def css-prop-stack-re
  (re-pattern-be css-prop-stack-re-base))


;; ## Helper regexps -----------------------------------------------------------

(def css-selector-re-base
  (str (alts-one-or-more css-selector-first-char-allowables) ".*"))

(def css-selector-re
  (re-pattern-be css-selector-re-base))

(def css-identifier-name-re-base
  "(?![\\d-])(?:[\\w-]|[^\\x00-\\x7F])+")

(def css-identifier-name-re
  (re-pattern-be css-identifier-name-re-base))

(def css-identifier-name-for-at-layer-re
  (re-pattern-be (str css-identifier-name-re-base "(?!\\." css-identifier-name-re-base ")*")))

(def at-rule-re
  #"^at-.+$")

(def classname-with-dot-re
  #"^\.\D[^\:\s]*$")

(def id-with-hash-re
  #"^\#\D[^\:\s]*$")

(def attribute-selector-re
  #"^\[\D[a-zA-Z0-1_-]*(?:=(?:\"[^\"]+\"|\'[^\']+\'))?\]$")

(def attribute-selector-re-with-capturing
  #"^\[(\D[a-zA-Z0-1_-]*)(?:=(\"[^\"]+\"|\'[^\']+\'))?\]$")

(def var-re-base
  "([a-zA-Z_-]+[a-zA-Z0-9_-\\|]*)")

(def runtime-var-re
  (re-pattern (str "`" var-re-base "`")))

(def css-custom-property-re
  (re-pattern (str "`\\$" var-re-base "`")))

(def css-double-quoted-string-value-re "\"[^\"]*\"")


;; -----------------------------------------------------------------------------
;; # Schema Registry
;; -----------------------------------------------------------------------------

;; ## Registry helpers ---------------------------------------------------------
(defn named-enum [opts & xs]
  (->> xs
       (reduce 
        (fn [acc x]
          (cond (string? x) 
                (conj acc x (keyword x))
                (qualified-keyword? x)
                (conj acc x (str x))
                (keyword? x)
                (conj acc x (name x))))
        [])
       distinct
       (into [:enum opts])))

(defn split-pair-on-space [s]
  (some-> s
          (when-> string?)
          (str/split #" ")
          (when-> (fn [coll] (= 2 (count coll))))))

;; Forward declaration so :fn lambdas below can close over the var and
;; dereference it at validation time (after the def completes).
(declare registry)

(defn valid-style-map? [m]
  (every? (fn [entry]
            (m/validate ::style-map2-entry (vec entry)
                        {:registry registry}))
          m))

(defn keyframe-percentage-re-find [x]
  (re-find #"^100%$|^[0-9][0-9]?(?:\.[0-9]+)?%$" (name x)))

(defn timeline-range-name+percentage [s]
            (when-let [[nm pct] (split-pair-on-space s)]
              (and (m/validate ::timeline-range-name nm)
                   (m/validate ::keyframe-percentage pct))))

(defn valid-at-rule [s]
  (let [s (name s)]
    (when (str/starts-with? s "at-")
      (let [end (or (str/index-of s " ")
                    (count s))]
        (when-> (subs s 3 end) 
                defs/at-rules)))))

(defn valid-css-selector? [x] (re-find css-selector-re (name x)))

(def registry
  (mr/set-default-registry!
   (merge
    (m/default-schemas)
    {

     ;; ## Schemas for shared use ------------------------------------------------
     
     ::css-file-path
     [:and :string [:fn #(re-find #"\.css$" %)]]

     ::nameable
     [:or :keyword :string :symbol]

     ::s|kw
     [:or :keyword :string]

     ::s|kw|num
     [:or :keyword :string number?]

     ::css-double-quoted-string-value
     [:and
      :string 
      [:fn #(re-find (re-pattern-be css-double-quoted-string-value-re) %)]]


     ;; ## Schemas for css-selectors --------------------------------------------
     
     ::css-selector
     [:and
      {:desc     (str
                  "A string, keyword, or symbol."
                  "\n"
                  "- Represents a valid CSS selector"
                  "\n"
                  "- Satisfies: " css-selector-re
                  "\n"
                  "- A string is idiomatic")
       :examples ["#foo" ".foo" :.foo ".foo.bar > li.baz:hover" "h1" ]}
      [:or string? symbol? keyword?]
      [:fn valid-css-selector?]]

     ::css-indentifier-name
     [:re {:desc     (str "A valid CSS identifier name is:
                       - A string with no spaces."
                          "\n"
                          "- Satisfies: " css-identifier-name-re)
           :examples #{"foo" "foo-bar" "fooBar" "bar2"}}
      css-identifier-name-re]

     ;; ## Schemas for at-rules ----------------------------------------
     
     ::at-rule-name
     [:and symbol? [:fn #(re-find at-rule-re (name %))]]

     ::at-rule-name-strict
     [:and
      symbol?
      [:fn {:desc            "A string that starts with a valid CSS at-rule name"
            :must-start-with (mapv #(str "at-" %) defs/at-rules)}
       valid-at-rule]]

     ::at-keyframes-name
     [:re {:desc     "A string consisting of @keyframes + a valid CSS identifer name"
           :examples ["@keyframes foo" "@keyframes foo-bar"  "@keyframes fooBar"]}
      css-identifier-name-re]

     ::at-layer-name
     [:re {:examples ["@layer foo" "@layer foo.bar"]}
      css-identifier-name-for-at-layer-re]


     ;; ## Schemas for css-values -----------------------------------------------
     
     ::cssfn-list
     [:fn #(and (list? %) (symbol? (first %)))]

     ::quoted-cssfn-list
     [:fn #(and (seq? %)
                (= 2 (count %))
                (= 'quote (first %))
                (and (list? (second %)) (symbol? (first (second %)))))]

     ::cssfn
     [:or ::quoted-cssfn-list ::cssfn-list]

     ::vector-of-cssfns
     [:and [:vector ::cssfn] [:fn #(>= (count %) 1)]]

     ::vector-of-scalars
     [:and [:vector ::s|kw|num] [:fn #(>= (count %) 1)]]

     ::vector-of-scalars-and-cssfns
     [:and [:vector [:or ::s|kw|num ::cssfn]] [:fn #(>= (count %) 1)]]

     ::css-value-vector
     [:or ::vector-of-cssfns ::vector-of-scalars ::vector-of-scalars-and-cssfns]

     ::css-value-base
     [:or ::s|kw|num ::cssfn ::css-value-vector]

     ::vector-containing-css-value-vectors
     [:and [:fn vector?]
      [:fn #(some (fn [v] (m/validate ::css-value-vector v {:registry registry})) %)]
      [:fn #(every? (fn [v] (m/validate ::css-value-base v {:registry registry})) %)]]

     ::css-value
     [:or
      ::s|kw|num
      ::cssfn
      ::vector-of-cssfns
      ::vector-of-scalars
      ::vector-of-scalars-and-cssfns
      ::vector-containing-css-value-vectors]


     ;; ## Schemas for css-props ------------------------------------------------
     
     ::css-prop-standard-potential
     [:and ::s|kw [:fn #(and (not (qualified-keyword? %))
                             (re-find #"^-?[a-z-]+$" (name %)))]]

     ::css-custom-prop
     [:and ::s|kw [:fn #(str/starts-with? (name %) "--")]]

     ::bare-pseudo-class
     [:fn #(let [nm (name %)]
             (when-not (str/starts-with? nm ":")
               (when-let [[_ x] (re-find #"^([a-z]+)" nm)]
                 (contains? defs/pseudo-classes-set (keyword x)))))]

     ::namespaced-kw
     [:fn #(re-find #"^:[a-z0-9-_\.]+/[a-z]+$" (str %))]

     ::breakpoint
     [:fn #(re-find #"^:?media/[a-zA-Z0-9-_\.\?\+\*]+$" (str %))]

     ;; Nesting property — always takes a map.
     ;; e.g. "&p", "&li>p:hover", "@supports..."
     ::css-prop-stack
     [:and ::s|kw
      [:fn #(if (m/validate ::breakpoint % {:registry registry})
              true
              (not (qualified-keyword? %)))]
      [:fn #(and (or (str/starts-with? (name %) "&")
                     (str/starts-with? (name %) "@"))
                 (re-find css-prop-stack-re (name %)))]
      [:fn #(not (m/validate ::bare-pseudo-class % {:registry registry}))]]

     ::css-prop-for-style-attribute
     [:and ::s|kw
      [:fn #(re-find (re-pattern css-prop-for-style-attribute-re-base) (name %))]]


     ;; ## Schemas for classes --------------------------------------------------
     
     ::supplied-selector
     [:and :string
      [:orn
       [:classname-with-dot  [:fn #(re-find classname-with-dot-re (name %))]]
       [:attribute-selector  [:fn #(re-find attribute-selector-re (name %))]]
       [:id-selector         [:fn #(re-find id-with-hash-re (name %))]]]]


     ;; ## Schemas for keyframes ------------------------------------------------
     
     ;; "https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Values/timeline-range-name"
     ::timeline-range-name
     (named-enum
      {}
      :cover         
      :contain       
      :entry         
      :exit          
      :entry-crossing
      :exit-crossing 
      :scroll)
     

     ::keyframe-ident
     (named-enum {:desc     "Either `from` or `to`.
                             `from` is 0%, `to` is 100%"
                  :examples [:from "from" :to "to"]}
                 :from :to )

     ::keyframe-percentage
     [:and 
      ::s|kw
      [:fn {:desc     "A percentage value"
            :examples [:69%  "42%"]} keyframe-percentage-re-find ]]

     ::timeline-range-name+percentage
     [:fn
      {:desc     "A percentage through the animation-range
                  at which the keyframe should occur."
       :examples #{"cover 0%" "contain 69%"}}
      timeline-range-name+percentage]

     ::keyframe-name
     [:or
      ::keyframe-ident
      ::keyframe-percentage
      ::timeline-range-name+percentage]

     ::keyframe-map
     [:map-of ::keyframe-name ::style-map2]

     ::keyframe-entry
     [:map-of ::keyframe-name ::style-map2]

     ;; ## Schemas for style-maps -----------------------------------------------
     
     ;; ::style-map2 and ::style-map2-entry are mutually recursive.
     ;; Malli resolves registry keyword refs lazily, so this is safe.
     
     ::css-prop+css-value
     [:tuple
      {:desc     "CSS property + value"
       :examples '[[:color :red]
                   [:line-height 2.5]
                   [:border [[:1px :solid :black]]]]}
      ::css-prop-standard-potential
      ::css-value]

     ::maybe-css-prop-stack+style-map
     [:tuple ::css-prop-stack :map]

     ::css-prop-stack+style-map
     [:tuple
      {:desc     "Nested CSS selector + style map"
       :examples [[:&p {:color :red}]
                  [:.foo {:color :red}]
                  ["& li:not(.bar)" {:color :blue}]]}
      ::css-prop-stack 
      ::style-map2]
     
     ::maybe-breakpoint+style-map
     [:tuple ::breakpoint :map]

     ::breakpoint+style-map
     [:tuple
      {:desc     "Breakpoint keyword + style map"
       :examples [[:media/xsm  {:font-size :14px}]
                  [:media/xxl  {:font-size :36px}]]}
      ::breakpoint
      ::style-map2]

     ::css-rule-tuple
     [:and
      {:desc "Represents a nested css ruleset"}
      vector?
      [:tuple ::css-selector ::style-map2]]

     ::style-map2-entry
     [:or
      ::css-prop+css-value
      ::css-prop-stack+style-map
      ::breakpoint+style-map]

     ::style-map2-entry-narrower
     [:orn
      [::css-prop+css-value ::css-prop+css-value]
      [::css-prop-stack+style-map ::css-prop-stack+style-map]
      [::breakpoint+style-map ::breakpoint+style-map]]

     ::style-map2-key
     [:or
      ::breakpoint
      ::css-prop-stack
      ::css-prop-standard-potential]

     ;; TODO - How to show / isolate bad kv or key or just value?
     ;; Maybe not use every? fn, instead use `:map-of`?
     ;; Look at kushi.css.schemas in OG kushi
     ::style-map2
     #_[:map-of
        [:or
         ::css-prop-stack 
         ::css-prop-standard-potential
         ::breakpoint]
        [:or ::css-value [:ref ::style-map2]]]
     [:and 
      :map
      [:fn valid-style-map?]]


     ::style-map-for-style-attribute
     [:map-of ::css-prop-for-style-attribute [:or ::css-value [:fn list?]]]


     ;; ## Schemas for prop reordering ------------------------------------------
     
     ::vectorized-style-map-with-reorderables
     [:sequential
      [:orn
       [:media    [:fn #(and (vector? %) (= 2 (count %))
                             (str/starts-with? (first %) "@media"))]]
       [:supports [:fn #(and (vector? %) (= 2 (count %))
                             (str/starts-with? (first %) "@supports"))]]
       [:lvfha    [:fn #(and (vector? %) (= 2 (count %))
                             (re-find #"^&:(?:link|visited|focus|hover|active)" (first %)))]]
       [:nested   [:fn #(and (vector? %) (= 2 (count %))
                             (re-find #"^&" (first %)))]]
       [:other    [:fn vector?]]]]


     ;; ## Schemas for css-rule-call -------------------------------------------
     
     ::css-rule-call
     [:fn #(and (list? %) (= 'rule (nth % 0 nil)))]

     ;; ## Schemas for args to public functions --------------------------------
     
     ::rule-like
     [:cat [:= 'rule] :string :map]

     ;; ruleset
     ::maybe-ruleset
     [:cat [:= 'rule] :any :any]

     ::ruleset
     [:cat [:= 'rule] ::css-selector ::style-map2]

     ;; css-block (just the block with no selector)
     ::maybe-css-block
     [:cat [:= 'rule] :map]

     ::css-block
     [:cat [:= 'rule] ::style-map2]

     ;; at-rules
     ::maybe-at-rule
     [:cat ::at-rule-name [:+ [:or :map :string]]]

     ::at-rule
     [:cat ::at-rule-name-strict [:or :map :string]]

     ::maybe-at-keyframes
     [:cat [:= 'at-keyframes] [:* :any]]
     
     ::at-keyframes
     [:cat [:= 'at-keyframes] ::at-keyframes-name ::keyframe-map]

     ::maybe-block-at-rule
     [:cat
      [:enum 'at-layer 'at-media 'at-container 'at-scope]
      :string
      [:+ any?]]

     ::block-at-rule
     [:cat
      [:enum 'at-layer 'at-media 'at-container 'at-scope]
      ::css-indentifier-name
      [:* [:or
           string? 
           ::css-rule-tuple]]]

     ;; ## Schemas for arg to signatures to macros -------------------------
     ;; Keep these synced (count and order)
     
     ;; This is where you add more specific validators
     ::css-args-schema
     [:or 
      ::ruleset
      ::at-keyframes              
      ::at-rule              
      ::block-at-rule
      ::css-block]

     ::css-args-schema-loose
     [:orn ;; order matters - :at-rules need to come before ruleset
      {:examples ['(rule ".foo" {:color :red})
                  '(rule {:comment "my ruleset"}
                         ".foo"
                         {:&p {:color :black}})
                  '(at-layer "foo"
                             (rule ".bar" {:color :black})
                             (rule ".baz" {:margin :2px}))
                  '(at-keyframes "fade"
                                 {:from {:opacity 0} 
                                  :to   {:opacity 0}})]}
      [::ruleset                ::maybe-ruleset]
      [::at-keyframes           ::maybe-at-keyframes]
      [::block-at-rule          ::maybe-block-at-rule]
      [::at-rule                ::maybe-at-rule]
      [::css-block              ::maybe-css-block]]

     ;; This is where you add more specific at-rules
     ::css-args-at-rule-narrower
     [:orn ;; order matters - :at-rules need to come last
      [::at-keyframes              ::maybe-at-keyframes]
      [::block-at-rule             ::maybe-block-at-rule]
      [::at-rule                   ::maybe-at-rule]]

     
     ::maybe-entry-with-style-map-value
     [:or
      ::maybe-css-prop-stack+style-map
      ::maybe-breakpoint+style-map]


     ;; ## Schemas for args to `sx`, `css`, and `defcss` macros ----------------
     
     ::valid-sx-arg
     [:orn
      [:supplied-selector ::supplied-selector]
      [:style-map         ::style-map2]
      [:css-rule-call     ::css-rule-call]]

     ::sx-args
     [:sequential ::valid-sx-arg]

     ::css-rule-args
     [:cat ::supplied-selector ::valid-sx-arg]})))


(def css-args-schema-loose-parser
  (m/parser ::css-args-schema-loose {:registry registry}))

(def css-args-at-rule-narrower-parser
  (m/parser ::css-args-at-rule-narrower {:registry registry}))
     
(def maybe-entry-with-style-map-value-validator
  (m/validator ::maybe-entry-with-style-map-value {:registry registry}))

(def keyframe-name-validator
  (m/validator ::keyframe-name {:registry registry}))

(defn orn-ks [registry k]
  (->> (m/schema k {:registry registry})
       m/deref-all
       m/form
       rest))

#_(def css-sig-validator-key-by-loose-parser-key
  (->> ::css-args-schema-loose
       (orn-ks registry)
       (reduce (fn [m k] 
                 (assoc m
                        k
                        (-> k str (subs 1) (str/replace #"/maybe-" "/") keyword)))
               {}))
  )


(def css-sig-validator
  (->> ::css-args-schema
       (orn-ks registry)
       (reduce (fn [m k] 
                 (assoc m
                        k
                        (m/validator k {:registry registry})))
               {})))



;; -----------------------------------------------------------------------------
;; # Validation Helpers
;; -----------------------------------------------------------------------------

(defn valid?
  "Returns true if value satisfies schema (looked up in registry)."
  [schema value]
  (m/validate schema value {:registry registry}))

(defn explain
  "Returns explanation map for why value fails schema, or nil if valid."
  [schema value]
  (m/explain schema value {:registry registry}))


;; -----------------------------------------------------------------------------
;; # conformed-args
;; -----------------------------------------------------------------------------

(defn tuple? [v] (and (vector? v) (= 2 (count v))))

(defn tags->vecs
  [x]
  (cond
    (instance? malli.core.Tag x)
    [(.-key x) (tags->vecs (.-value x))]

    (sequential? x)
    (mapv tags->vecs x)

    :else
    x))

(defn parse
  [schema value]
  (tags->vecs (m/parse schema value {:registry registry})))

(defn conformed-args
  "Returns a map of {:conformed-args parsed-args :invalid-args invalid-args}.
  Partitions args into valid/invalid, then parses the valid portion.
  Mirrors the interface of kushi.css.specs/conformed-args."
  [args]
  (let [all-valid?   (m/validate ::sx-args args {:registry registry})
        valid-args   (if all-valid? args
                         (filter #(m/validate ::valid-sx-arg % {:registry registry}) args))
        invalid-args (when-not all-valid?
                       (seq (remove #(m/validate ::valid-sx-arg % {:registry registry}) args)))
        parsed       (m/parse ::sx-args valid-args {:registry registry})]
    {:conformed-args (tags->vecs parsed)
     :invalid-args   invalid-args}))

;; (declare myreg)

;; (def myreg
;;   (mr/set-default-registry!
;;    (merge
;;     (m/default-schemas)
;;     {::kf-selector
;;      [:and :string [:fn #(re-find #"^@keyframes [a-zA-Z0-1_-]+.*$" %)]]

;;      ::kf
;;      [:tuple :string :map]

;;      ::kfs
;;      [:cat [:= 'rule] ::kf-selector [:+ ::kf]]
;;      })))

(defn expand-form
  ([registry form]
   (expand-form registry form #{}))
  ([registry form seen]
   (cond
     (qualified-keyword? form)
     (if (contains? seen form)
       [:ref form]
       (if-let [s (mr/schema registry form)]
         (expand-form registry (m/form (m/schema s {:registry registry})) (conj seen form))
         form))

     (and (sequential? form) (= :ref (first form)))
     form  ;; don't touch :ref forms at all

     (sequential? form)
     (mapv #(expand-form registry % seen) form)

     :else form)))


;; ;; We want to validate a map like:
;; {12  "hello"
;;  :z  42
;;  "a" 1}

;; ;; Schemas at the level of map-entry
;; (def map-entry-schema
;;   [:orn
;;    [:foo [:tuple keyword? int?]]
;;    [:bar [:tuple number? string?]]
;;    [:baz [:tuple string? map?]]])

;; ;; Works fine
;; (m/validate map-entry-schema [12 "hello"]) ;=> true
;; (m/validate map-entry-schema [:z 42])      ;=> true
;; (m/validate map-entry-schema ["a" 1])      ;=> false


;; ;; The problem: how to lift this to map level with explain support?

;; ;; Option A:
;; ;; :fn + every? — enforces pairing but explain gives no path
;; ;; to bad entry - the path is to the whole map
;; (def map-schema-a
;;   [:and
;;    :map
;;    [:fn #(every? (fn [entry] (m/validate map-entry-schema (vec entry))) %)]])


;; ;; Option B:
;; ;; :map-of with :or — gives explain paths but loses pairing
;; ;; enforcement, so would result in false positives
;; (def map-schema-b
;;   [:map-of
;;    [:or :int :keyword :string]
;;    [:or :string :int :map]])

;; (m/validate map-schema-b {:12 "hello" :bar-key 42})     ;=> true
;; (m/validate map-schema-b {:foo-key 42 :bar-key "oops"}) ;=> true ;; not actually true, pairing not enforced

