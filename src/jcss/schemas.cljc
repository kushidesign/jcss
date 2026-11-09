(ns jcss.schemas
  (:require [clojure.string :as str]
            [fireworks.core :refer [!? ?]]
            [jcss.data]
            [lasertag.core :as lasertag]
            [jcss.util :as util :refer [when-> when->>]]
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

;; Non-ASCII chars and backslash escapes are valid in CSS identifiers, e.g.
;; CodeMirror's generated `.ͼ1` class, or `.\37C 1` for the same class.
(def css-prop-stack-re-base
  (alts-zero-or-more (str css-prop-stack-allowables
                          "\\(\\[\\'\"\\=\\~\\^\\]\\)\\,"
                          " \\&"
                          ;; a selector list can span lines
                          "\\n\\r\\t"
                          "\\\\"
                          "\\u0080-\\uFFFF")))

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

(def lvfha-selector-re
  "Matches a nested selector that starts with :link, :visited, :focus, :hover
   or :active, and captures the pseudo-class name. :focus-visible and
   :focus-within do not match."
  #"^&:(link|visited|focus|hover|active)(?![\w-])")

(def nesting-selector-glued-to-ident-re
  "Matches `&` immediately followed by an identifier-start char, e.g. `&p`,
   `&_p` or `&-foo`. Invalid in CSS nesting, because a type selector must
   come first in a compound selector."
  #"&[a-zA-Z_\-\u0080-\uFFFF]")


;; ## Helper regexps -----------------------------------------------------------

(def css-selector-re-base
  ;; [\\s\\S] rather than ., so a selector list can span lines
  (str (alts-one-or-more css-selector-first-char-allowables) "[\\s\\S]*"))

(def css-selector-re
  (re-pattern-be css-selector-re-base))

(def css-identifier-name-re-base
  "(?![\\d-])(?:[\\w-]|[^\\x00-\\x7F])+")

(def css-identifier-name-re
  (re-pattern-be css-identifier-name-re-base))

(def css-identifier-name-for-at-layer-re
  (re-pattern-be (str css-identifier-name-re-base
                      "(?:\\." css-identifier-name-re-base ")*")))

(def at-rule-re
  #"^at-.+$")

;; Captures the at-rule name and the (trimmed) prelude, e.g.
;; "@keyframes  fade" -> ["@keyframes  fade" "keyframes" "fade"]
(def at-rule-selector-re
  #"^@([a-zA-Z-]+)(?:\s+(\S.*?))?\s*$")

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
(declare registry valid?)

(defn valid-style-map? [m]
  (every? (fn [entry]
            (valid? ::style-map2-entry (vec entry)))
          m))

(defn keyframe-percentage-re-find [x]
  (re-find #"^100%$|^[0-9][0-9]?(?:\.[0-9]+)?%$" (name x)))

(defn timeline-range-name+percentage [s]
            (when-let [[nm pct] (split-pair-on-space s)]
              (and (valid? ::timeline-range-name nm)
                   (valid? ::keyframe-percentage pct))))

(defn valid-at-rule [s]
  (let [s (name s)]
    (when (str/starts-with? s "at-")
      (let [end (or (str/index-of s " ")
                    (count s))]
        (when-> (subs s 3 end) 
                jcss.data/at-rules)))))

(defn- balanced-parens? [s]
  (loop [[c & more] s
         depth      0]
    (cond
      (neg? depth) false
      (nil? c)     (zero? depth)
      (= c \()     (recur more (inc depth))
      (= c \))     (recur more (dec depth))
      :else        (recur more depth))))

(defn loose-prelude?
  "Loose check for an at-rule prelude, e.g. a media query or a container
   query. Does not parse the prelude, only catches common mistakes: blank, a
   leading @, a {, or unbalanced parentheses."
  [s]
  (and (string? s)
       (not (str/blank? s))
       (not (str/starts-with? (str/trim s) "@"))
       (not (str/includes? s "{"))
       (balanced-parens? s)))

(defn media-query?
  "Loose check for a media query list, e.g. \"screen and (min-width: 768px)\"."
  [s]
  (loose-prelude? s))

(defn supports-condition?
  "Loose check for a @supports condition, e.g. \"not (display: grid)\".
   Every supports condition has at least one set of parentheses."
  [s]
  (and (loose-prelude? s)
       (str/includes? s "(")))

(defn scope-prelude?
  "Loose check for a @scope prelude, e.g. \"(.card) to (.content)\". Starts
   with a scope root in parentheses, or with `to` and a scope limit."
  [s]
  (and (loose-prelude? s)
       (boolean (re-find #"^\s*(\(|to\s*\()" s))))

(defn page-selector-list?
  "A @page selector list, e.g. \":first\", \"wide\", \"wide:left\", or
   \":left, :right\". Each selector is an optional page name followed by any
   of the :left, :right, :first, or :blank pseudo-classes."
  [s]
  (and (string? s)
       (not (str/blank? s))
       (every? #(re-find (re-pattern
                          (str "^(?:" css-identifier-name-re-base ")?"
                               "(?::(?:left|right|first|blank))*$"))
                         %)
               (map str/trim (str/split s #",")))
       ;; Not just a comma
       (not (re-find #"^\s*,|,\s*$" s))))

(defn custom-property-name?
  "A custom property name, e.g. \"--my-color\"."
  [s]
  (and (string? s)
       (boolean (re-find (re-pattern-be css-var-prop-re-base) s))))

(defn font-family-name-list?
  "Loose check for one or more font family names, e.g. \"\\\"Font One\\\", serif\"."
  [s]
  (and (string? s)
       (not (str/blank? s))
       (not (str/starts-with? (str/trim s) "@"))
       (not (re-find #"[{};]" s))))

(def font-feature-value-block-names
  #{"@stylistic" "@historical-forms" "@styleset" "@character-variant"
    "@swash" "@ornaments" "@annotation"})

(defn font-feature-value-name?
  "The name of a feature value, e.g. :fancy in {\"@swash\" {:fancy 1}}."
  [k]
  (and (or (string? k) (keyword? k))
       (not (qualified-keyword? k))
       (boolean (re-find css-identifier-name-re (name k)))))

(defn font-feature-value?
  "A non-negative integer, or a vector of them."
  [v]
  (or (nat-int? v)
      (and (vector? v) (seq v) (every? nat-int? v))))

(defn font-feature-value-block-entry?
  "A [block-name m] entry, e.g. [\"@swash\" {:fancy 1}]. Does not check the
   entries of `m`."
  [[k v]]
  (and (string? k)
       (contains? font-feature-value-block-names k)
       (map? v)))

(def ^:private quoted-string-or-url-re-base
  "A double or single quoted string, or a url() call."
  "(?:\"[^\"]*\"|'[^']*'|url\\([^)]*\\))")

(defn import-prelude?
  "Loose check for an @import prelude, e.g. \"\\\"theme.css\\\" layer(base)\".
   Starts with a quoted string or a url() call, which may be followed by a
   layer, a supports condition, or a media query."
  [s]
  (and (loose-prelude? s)
       (not (str/includes? s ";"))
       (boolean (re-find (re-pattern (str "^\\s*" quoted-string-or-url-re-base))
                         s))))

(defn namespace-prelude?
  "An @namespace prelude, e.g. \"svg url(http://www.w3.org/2000/svg)\". An
   optional prefix, then a quoted string or a url() call."
  [s]
  (and (string? s)
       (boolean (re-find (re-pattern (str "^\\s*(?:" css-identifier-name-re-base "\\s+)?"
                                          quoted-string-or-url-re-base
                                          "\\s*$"))
                         s))))

(defn charset-name?
  "A character encoding name, e.g. \"utf-8\", with or without double
   quotes."
  [s]
  (and (string? s)
       (boolean (re-find #"^\"?[A-Za-z0-9._:-]+\"?$" s))
       (= (str/starts-with? s "\"") (str/ends-with? s "\""))))

(def ^:private reserved-counter-style-names
  #{"none" "decimal" "disc" "square" "circle" "disclosure-open"
    "disclosure-closed" "inherit" "initial" "unset" "revert" "revert-layer"
    "default"})

(defn counter-style-name?
  "A CSS identifier that is not reserved, e.g. \"thumbs\". CSS does not allow
   \"none\", the CSS-wide keywords, or the predefined styles that cannot be
   overridden, such as \"decimal\" and \"disc\"."
  [s]
  (and (string? s)
       (boolean (re-find css-identifier-name-re s))
       (not (contains? reserved-counter-style-names (str/lower-case s)))))

(defn container-query?
  "Loose check for a @container prelude, e.g. \"sidebar (width > 400px)\"."
  [s]
  (loose-prelude? s))

(defn valid-css-selector? [x] (re-find css-selector-re (name x)))

(def registry
  (mr/set-default-registry!
   (merge
    (m/default-schemas)
    {     ;; ## Schemas for shared use ------------------------------------------------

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
       :examples ["#foo" ".foo" :.foo ".foo.bar > li.baz:hover" "h1"]}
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
            :must-start-with (mapv #(str "at-" %) jcss.data/at-rules)}
       valid-at-rule]]

     ::at-rule-selector
     [:re {:desc     "A string that starts with @ and a CSS at-rule name,
                       optionally followed by a space and the rest of the
                       at-rule, e.g. a name or condition."
           :examples ["@keyframes fade" "@layer base" "@media (min-width: 768px)"]}
      at-rule-selector-re]

     ::at-keyframes-name
     [:re {:desc     "A valid CSS identifier name, used as the @keyframes name"
           :examples ["foo" "foo-bar" "fooBar"]}
      css-identifier-name-re]

     ::at-layer-name
     [:re {:desc     (str "A valid CSS identifier name, or several joined with"
                          " dots for a nested layer."
                          "\n"
                          "- Satisfies: " css-identifier-name-for-at-layer-re)
           :examples ["base" "framework.layout"]}
      css-identifier-name-for-at-layer-re]

;; ## Schemas for css-values -----------------------------------------------

     ;; seq? rather than list?, so a css fn built with cons, concat or
     ;; syntax-quote works like a quoted literal.
     ::cssfn-list
     [:fn #(and (seq? %) (symbol? (first %)))]

     ::quoted-cssfn-list
     [:fn #(and (seq? %)
                (= 2 (count %))
                (= 'quote (first %))
                (and (seq? (second %)) (symbol? (first (second %)))))]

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
      [:fn #(some (fn [v] (valid? ::css-value-vector v)) %)]
      [:fn #(every? (fn [v] (valid? ::css-value-base v)) %)]]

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
                             (or (re-find #"^-?[a-z-]+$" (name %))
                                 ;; custom properties, e.g. --c1 or --gap_2X
                                 (re-find (re-pattern-be css-var-prop-re-base)
                                          (name %))))]]

     ::css-custom-prop
     [:and ::s|kw [:fn #(str/starts-with? (name %) "--")]]

     ::bare-pseudo-class
     [:fn #(let [nm (name %)]
             (when-not (str/starts-with? nm ":")
               (when-let [[_ x] (re-find #"^([a-z]+)" nm)]
                 (contains? jcss.data/pseudo-classes-set (keyword x)))))]

     ::namespaced-kw
     [:fn #(re-find #"^:[a-z0-9-_\.]+/[a-z]+$" (str %))]

     ::breakpoint
     [:fn #(re-find #"^:?media/[a-zA-Z0-9-_\.\?\+\*]+$" (str %))]

     ;; Nesting property — always takes a map.
     ;; e.g. "&:hover", "& p", "&>p:hover", "@supports..."
     ;; Also ok: "p&", ".foo&" (`&` after a compound selector)
     ;; Not allowed: "&p" (type selector glued to `&`)
     ::css-prop-stack
     [:and ::s|kw
      [:fn #(if (valid? ::breakpoint %)
              true
              (not (qualified-keyword? %)))]
      [:fn #(and (or (str/includes? (name %) "&")
                     (str/starts-with? (name %) "@"))
                 (re-find css-prop-stack-re (name %)))]
      [:fn #(not (re-find nesting-selector-glued-to-ident-re
                          ;; ignore attribute selector contents
                          (str/replace (name %) #"\[[^\]]*\]" "[]")))]
      [:fn #(not (valid? ::bare-pseudo-class %))]]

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
                 :from :to)

     ::keyframe-percentage
     [:and
      ::s|kw
      [:fn {:desc     "A percentage value"
            :examples [:69%  "42%"]} keyframe-percentage-re-find]]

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
       :examples [[:&:hover {:color :red}]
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
     [:map-of ::css-prop-for-style-attribute [:or ::css-value [:fn seq?]]]

;; ## Schemas for prop reordering ------------------------------------------

     ::vectorized-style-map-with-reorderables
     [:sequential
      [:orn
       [:media    [:fn #(and (vector? %) (= 2 (count %))
                             (str/starts-with? (first %) "@media"))]]
       [:supports [:fn #(and (vector? %) (= 2 (count %))
                             (str/starts-with? (first %) "@supports"))]]
       [:lvfha    [:fn #(and (vector? %) (= 2 (count %))
                             (re-find lvfha-selector-re (first %)))]]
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
     [:cat [:= 'at-keyframes] :any :any]

     ::at-keyframes
     [:cat [:= 'at-keyframes] ::at-keyframes-name ::keyframe-map]

     ::maybe-block-at-rule
     [:cat
      [:enum 'at-layer 'at-media 'at-supports 'at-container 'at-scope]
      :string
      [:+ any?]]

     ::media-query
     [:fn {:desc     (str "A string with a media query list, without the"
                          " leading @media."
                          "\n"
                          "- Not blank"
                          "\n"
                          "- Parentheses must be balanced")
           :examples ["print"
                      "(min-width: 768px)"
                      "screen and (max-width: 600px)"
                      "(prefers-color-scheme: dark)"]}
      media-query?]

     ::supports-condition
     [:fn {:desc     (str "A string with a @supports condition, without the"
                          " leading @supports."
                          "\n"
                          "- Not blank"
                          "\n"
                          "- Contains at least one set of parentheses"
                          "\n"
                          "- Parentheses must be balanced")
           :examples ["(display: flex)"
                      "not (display: grid)"
                      "(display: grid) and (gap: 1rem)"
                      "selector(:has(a))"]}
      supports-condition?]

     ::scope-prelude
     [:fn {:desc     (str "A string with a scope root, and an optional scope"
                          " limit, without the leading @scope."
                          "\n"
                          "- Starts with ( or with to ("
                          "\n"
                          "- Parentheses must be balanced")
           :examples ["(.card)"
                      "(.article-body) to (figure)"
                      "to (.content)"]}
      scope-prelude?]

     ::page-selector-list
     [:fn {:desc     (str "A string with one or more page selectors,"
                          " separated by commas. Each is an optional page"
                          " name followed by any of :left, :right, :first,"
                          " or :blank.")
           :examples [":first" "wide" "wide:left" ":left, :right"]}
      page-selector-list?]

     ::custom-property-name
     [:fn {:desc     (str "A string with a custom property name, which starts"
                          " with two dashes."
                          "\n"
                          "- Satisfies: " (re-pattern-be css-var-prop-re-base))
           :examples ["--my-color" "--gap-size"]}
      custom-property-name?]

     ::position-try-name
     [:fn {:desc     (str "A string with a dashed identifier, which starts"
                          " with two dashes."
                          "\n"
                          "- Satisfies: " (re-pattern-be css-var-prop-re-base))
           :examples ["--custom-bottom" "--above-anchor"]}
      custom-property-name?]

     ::font-family-name-list
     [:fn {:desc     (str "A string with one or more font family names,"
                          " separated by commas. Quote names that have"
                          " spaces.")
           :examples ["\"Palatino Linotype\"" "Roboto" "\"Font One\", \"Font Two\""]}
      font-family-name-list?]

     ::font-feature-values-entry
     [:or
      [:fn {:desc     (str "A feature value block. A string such as \"@swash\""
                           " or \"@styleset\", and a map of names to"
                           " non-negative integers, or vectors of them.")
            :examples [["@swash" {:fancy 1}]
                       ["@styleset" {:nice-style 12 :alt-g [2 4]}]]}
       font-feature-value-block-entry?]
      [:fn {:desc     "The font-display descriptor"
            :examples [[:font-display :swap]]}
       #(contains? #{:font-display "font-display"} (first %))]]

     ::import-prelude
     [:fn {:desc     (str "A string that starts with a quoted url or a url()"
                          " call. It may be followed by a layer, a supports"
                          " condition, or a media query.")
           :examples ["\"theme.css\""
                      "url(\"theme.css\")"
                      "\"print.css\" print"
                      "\"theme.css\" layer(utilities)"]}
      import-prelude?]

     ::namespace-prelude
     [:fn {:desc     (str "A string with an optional prefix, then a quoted"
                          " url or a url() call.")
           :examples ["url(http://www.w3.org/1999/xhtml)"
                      "svg url(http://www.w3.org/2000/svg)"]}
      namespace-prelude?]

     ::charset-name
     [:fn {:desc     (str "A string with a character encoding name, with or"
                          " without double quotes.")
           :examples ["utf-8" "\"utf-8\"" "iso-8859-15"]}
      charset-name?]

     ::counter-style-name
     [:fn {:desc     (str "A string with a valid CSS identifier name."
                          "\n"
                          "- Satisfies: " css-identifier-name-re
                          "\n"
                          "- Not none, decimal, disc, square, circle,"
                          " disclosure-open, disclosure-closed, or a CSS-wide"
                          " keyword such as inherit")
           :examples ["thumbs" "circled-alpha" "my-list"]}
      counter-style-name?]

     ::container-query
     [:fn {:desc     (str "A string with an optional container name and a"
                          " container query, without the leading @container."
                          "\n"
                          "- Not blank"
                          "\n"
                          "- Parentheses must be balanced")
           :examples ["(width > 400px)"
                      "sidebar (min-width: 30rem)"
                      "card style(--responsive: true)"]}
      container-query?]

     ;; An arg to a block at-rule fn such as `at-layer`, after the prelude.
     ::block-at-rule-arg
     [:or
      [:fn {:desc     "A CSS selector and a style map, as a two-element vector"
            :examples [[".foo" {:color :red}]
                       ["h1" {:font-size :2rem}]]}
       #(valid? ::css-rule-tuple %)]
      [:fn {:desc     "A string of CSS, such as the return value of `css` or another at-rule fn"
            :examples ['(css ".foo" {:color :red})
                       '(at-media "print" (css "body" {:font-size :10pt}))]}
       string?]]

     ;; A [selector style-map] arg to a block at-rule fn.
     ::block-at-rule-ruleset
     [:fn {:desc     "A CSS selector and a style map"
           :examples [[".foo" {:color :red}]
                      ["#target" {:background-color :transparent}]]}
      #(valid? ::css-rule-tuple (vec %))]

     ::block-at-rule
     [:cat
      [:enum 'at-layer 'at-media 'at-supports 'at-container 'at-scope]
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
      {:examples ['(css ".foo" {:color :red})
                  '(css ".foo" {:&:hover {:color :black}})
                  '(at-layer "foo"
                             (css ".bar" {:color :black})
                             (css ".baz" {:margin :2px}))
                  '(css "@keyframes fade"
                        {:from {:opacity 0}
                         :to   {:opacity 1}})]}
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

;; m/validate and m/parse build the schema and compile a validator or parser
;; on every call. These are on the hot path of css, so each one is compiled
;; once per schema and reused.
(def ^:private validator
  (memoize (fn [schema] (m/validator schema {:registry registry}))))

(def ^:private parser
  (memoize (fn [schema] (m/parser schema {:registry registry}))))

(defn valid?
  "Returns true if value satisfies schema (looked up in registry)."
  [schema value]
  ((validator schema) value))

(defn explain
  "Returns explanation map for why value fails schema, or nil if valid."
  [schema value]
  (m/explain schema value {:registry registry}))


;; -----------------------------------------------------------------------------
;; # conformed-args
;; -----------------------------------------------------------------------------

(defn tuple? [v] (and (vector? v) (= 2 (count v))))

(defn tags->vecs
  "Turns each malli Tag in `x` into a [key value] vector, and each other
   sequential into a vector, at any depth. A vector, or a map entry, with
   nothing inside it to turn is returned as is rather than copied, so a map
   entry can stay a map entry."
  [x]
  (cond
    ;; Tag is a record. Keyword lookup avoids reflection on the JVM.
    (instance? malli.core.Tag x)
    [(:key x) (tags->vecs (:value x))]

    (vector? x)
    (loop [i 0 v x]
      (if (< i (count x))
        (let [item  (nth x i)
              item* (tags->vecs item)]
          (recur (inc i) (if (identical? item item*) v (assoc v i item*))))
        v))

    (sequential? x)
    (mapv tags->vecs x)

    :else
    x))

(defn parse
  [schema value]
  (tags->vecs ((parser schema) value)))

(defn conformed-args
  "Returns a map of {:conformed-args parsed-args :invalid-args invalid-args}.
  Partitions args into valid/invalid, then parses the valid portion.
  Mirrors the interface of jcss.specs/conformed-args."
  [args]
  (let [all-valid?   (valid? ::sx-args args)
        valid-args   (if all-valid? args
                         (filter #(valid? ::valid-sx-arg %) args))
        invalid-args (when-not all-valid?
                       (seq (remove #(valid? ::valid-sx-arg %) args)))
        parsed       ((parser ::sx-args) valid-args)]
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
