(ns kushi.css.schemas
  (:require [clojure.string :as str]
            [fireworks.core :refer [!? ?]]
            [kushi.css.defs :as defs]
            [lasertag.core :as lasertag]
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
;; (css {"@supports(color: color-mix(in oklch, currentcolor, transparent))"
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

;; Forward declaration so :fn lambdas below can close over the var and
;; dereference it at validation time (after the def completes).
(declare registry)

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
     [:and :string [:fn #(re-find (re-pattern-be css-double-quoted-string-value-re) %)]]


     ;; ## Schemas for css-selectors --------------------------------------------
     
     ::css-selector
     [:and :string [:fn #(re-find css-selector-re %)]]


     ;; ## Schemas for at-rule-selectors ----------------------------------------
     
     ::at-selector
     [:and :string [:fn #(re-find #"^@.+$" %)]]

     ::keyframe-selector
     [:re {:examples ["@keyframes foo" "@keyframes foo-bar"]}
      #"^@keyframes [a-zA-Z0-1_-]+.*$"]
     #_[:and :string [:fn #(re-find #"^@keyframes [a-zA-Z0-1_-]+.*$" %)]]

     ::layer-selector
     [:and :string [:fn #(re-find #"^@layer [a-zA-Z0-1_-]+.*$" %)]]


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
     [:and ::s|kw [:fn #(re-find #"^-?[a-z-]+$" (name %))]]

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
              (not (m/validate ::namespaced-kw % {:registry registry})))]
      [:fn #(and (or (str/starts-with? (name %) "&")
                     (str/starts-with? (name %) "@"))
                 (re-find css-prop-stack-re (name %)))]
      [:fn #(not (m/validate ::bare-pseudo-class % {:registry registry}))]]

     ::at-rule
     [:and ::s|kw [:fn #(str/starts-with? (name %) "@")]]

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
     
     ::keyframe-ident
     [:enum :from :to "from" "to"]

     ::keyframe-percentage
     [:and ::s|kw
      [:fn #(re-find #"^100%$|^[0-9][0-9]?(?:\.[0-9]+)?%$" (name %))]]

     ::keyframe-name
     [:or ::keyframe-ident ::keyframe-percentage]

     ;; should be vector
     ::keyframe
     [:tuple ::keyframe-name ::style-map2]


     ;; ## Schemas for style-maps -----------------------------------------------
     
     ;; ::style-map2 and ::style-map2-entry are mutually recursive.
     ;; Malli resolves registry keyword refs lazily, so this is safe.
     
     ::css-prop+css-value
     [:tuple ::css-prop-standard-potential ::css-value]

     ::css-prop-stack+style-map
     [:tuple ::css-prop-stack ::style-map2]

     ::breakpoint+style-map
     [:tuple ::breakpoint ::style-map2]

     ::style-map2-entry
     [:or
      ::css-prop+css-value
      ::css-prop-stack+style-map
      ::breakpoint+style-map]

     ;; TODO - How to show / isolate bad kv or key or just value?
     ;; Maybe not use every? fn, instead use `:map-of`?
     ;; Look at kushi.css.schemas in OG kushi
     ::style-map2
     [:and :map
      [:fn #(every? (fn [entry]
                      (m/validate ::style-map2-entry (vec entry)
                                  {:registry registry}))
                    %)]]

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
     [:fn #(and (list? %) (= 'css-rule (nth % 0 nil)))]

     ;; ## Schemas for args to `css-rule` --------------------------------------
     
     ::maybe-ruleset-with-options
     [:cat [:= 'css-rule] :map :string :map]

     ::ruleset-with-options
     [:cat [:= 'css-rule] :map ::css-selector ::style-map2]

     ::maybe-keyframes-with-options
     [:cat [:= 'css-rule] :map :string [:+ vector?]]

     ::keyframes-with-options
     [:cat [:= 'css-rule] :map ::keyframe-selector [:+ ::keyframe]]

     ::maybe-css-block-with-options
     [:cat [:= 'css-rule] :map :map]

     ::css-block-with-options
     [:cat [:= 'css-rule] :map ::style-map2]

     ::maybe-css-block
     [:cat [:= 'css-rule] :map]

     ::css-block
     [:cat [:= 'css-rule] ::style-map2]

     ::maybe-ruleset
     [:cat [:= 'css-rule] :string :map]

     ::ruleset
     [:cat [:= 'css-rule] ::css-selector ::style-map2]

     ::maybe-keyframes
     [:cat [:= 'css-rule] :string [:+ vector?]]

     ::keyframes
     [:cat [:= 'css-rule] ::keyframe-selector [:+ ::keyframe]]


     ;; ## Schemas for arg to signatures to macros -------------------------
     ;; Keep these synced (count and order)

     ::css-args-schema
     [:or
      ::ruleset
      ::ruleset-with-options
      ::keyframes
      ::keyframes-with-options
      ::css-block
      ::css-block-with-options]

     ::css-args-schema-loose
     [:orn
      [::ruleset                 ::maybe-ruleset]
      [::ruleset-with-options    ::maybe-ruleset-with-options]
      [::keyframes               ::maybe-keyframes]
      [::keyframes-with-options  ::maybe-keyframes-with-options]
      [::css-block               ::maybe-css-block]
      [::css-block-with-options  ::maybe-css-block-with-options]]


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


(def css-sig-loose-parser
  (m/parser ::css-args-schema-loose {:registry registry}))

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
  (!? (->> ::css-args-schema
           (orn-ks registry)
           (reduce (fn [m k] 
                     (assoc m
                            k
                            (m/validator k {:registry registry})))
                   {}))
      ))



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
;;      [:cat [:= 'css-rule] ::kf-selector [:+ ::kf]]
;;      })))

(defn expand-form [registry form]
  (cond
    (qualified-keyword? form)
    (if-let [s (mr/schema registry form)]
      (expand-form registry (m/form (m/schema s {:registry registry})))
      form)

    (sequential? form)
    (mapv #(expand-form registry %) form)

    :else form))
