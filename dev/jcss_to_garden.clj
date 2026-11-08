(ns jcss-to-garden
  "Dev only. Converts JCSS stylesheet args to Garden source, for benchmarking
   JCSS against Garden. Not a general converter.

   Covers what sample 1 uses: [sel m] rulesets, nested selectors, nested
   @media, and top-level @media, @supports and @keyframes. Values are taken
   from JCSS as finished CSS strings, so Garden does no value work.

   Skipped, since Garden has no equivalent: @property, @starting-style and
   comments. A nested selector with `&` anywhere but the start, such as
   \"#a:has(.b) &\", cannot be written in Garden. It is resolved to a full
   selector and emitted as its own top-level rule, right after the rule it
   was nested in."
  (:require [clojure.pprint :as pp]
            [clojure.string :as str]
            [clojure.walk :refer [postwalk]]
            [jcss.api :as api]))

;; -----------------------------------------------------------------------------
;; # JCSS tree
;; -----------------------------------------------------------------------------

(defn- tree
  "The hydrated, ordered tree JCSS serializes for style map `m`. Each entry
   is [prop value-string] or [nested-selector-or-at-rule subtree]."
  [m]
  (->> m
       api/cleaned
       (#'api/pre-hydrated)
       (postwalk #'api/hydrate-css-prop+val)
       vector
       api/top-level-maps->vecs
       api/hydrated-stacks))

(defn- split-list
  "Splits a selector list at commas outside parens, brackets and quotes."
  [s]
  (->> (#'api/split-outside-strings+parens s \,)
       (map str/trim)
       (remove str/blank?)
       vec))

;; -----------------------------------------------------------------------------
;; # Garden forms
;; -----------------------------------------------------------------------------

(defn- media-query->map
  "\"screen and (min-width: 768px)\" => {:screen true :min-width \"768px\"}.
   A part Garden cannot express as a feature, such as (width < 768px), becomes
   a key with a nil value, which Garden renders in parens."
  [q]
  (into (array-map)
        (for [part (str/split (str/trim q) #"\s+and\s+")]
          (if-let [[_ k v] (re-find #"^\(\s*([\w-]+)\s*:\s*(.+?)\s*\)$" part)]
            [(keyword k) v]
            (if-let [[_ inner] (re-find #"^\((.*)\)$" part)]
              [inner nil]
              [(keyword part) true])))))

(defn- supports-condition->map
  "\"(display: grid)\" => {:display \"grid\"}. Anything else becomes a single
   key with a nil value, which Garden wraps in parens, e.g.
   \"not selector(::x)\" => (not selector(::x))."
  [c]
  (let [c (str/trim c)]
    (if-let [[_ k v] (re-find #"^\(\s*([\w-]+)\s*:\s*([^()]+?)\s*\)$" c)]
      {(keyword k) v}
      {c nil})))

(defn- declaration-maps
  "Declarations as Garden maps of at most 8 entries, so each map is an array
   map and keeps JCSS's order."
  [decls]
  (mapv #(into (array-map) (map (fn [[k v]] [(keyword k) v])) %)
        (partition-all 8 decls)))

(defn- resolve-selector
  "Full selectors for nested selector `part` under `parents`."
  [parents part]
  (for [p parents]
    (if (str/includes? part "&")
      (str/replace part "&" p)
      (str p " " part))))

(declare body)

(defn- nested-rule
  "A Garden form for nested selector `k`, or nil after adding a top-level rule
   to `hoisted`."
  [k subtree parents hoisted in-at-rule?]
  (let [parts    (split-list k)
        abs      (vec (mapcat #(resolve-selector parents %) parts))
        children (body subtree abs hoisted in-at-rule?)]
    (if (every? #(str/starts-with? % "&") parts)
      (into parts children)
      (if in-at-rule?
        (throw (ex-info "Cannot hoist a nested rule out of an at-rule"
                        {:selector k}))
        (do (vswap! hoisted conj (into abs children))
            nil)))))

(defn- body
  "Garden children for a JCSS subtree: declaration maps, nested rules and
   nested @media."
  [subtree parents hoisted in-at-rule?]
  (let [decl?  #(string? (second %))
        groups (partition-by decl? subtree)]
    (into []
          (mapcat
           (fn [group]
             (if (decl? (first group))
               (declaration-maps group)
               (keep (fn [[k sub]]
                       (if-let [[_ q] (re-find #"^@media\s+(.*)$" k)]
                         (list 'at-media
                               (media-query->map q)
                               (into [:&] (body sub parents hoisted true)))
                         (nested-rule k sub parents hoisted in-at-rule?)))
                     group))))
          groups)))

(defn- ruleset
  "Garden forms for top-level ruleset [sel m]: the rule, then any hoisted
   rules."
  [sel m in-at-rule?]
  (let [parts   (split-list (api/as-str sel))
        hoisted (volatile! [])
        rule    (into parts (body (tree m) parts hoisted in-at-rule?))]
    (into [rule] @hoisted)))

(defn- at-rule
  "Garden forms for a top-level at-rule vector, or nil when it is skipped."
  [[sel & args]]
  (let [[_ at-name prelude] (re-find #"^@([\w-]+)\s*(.*)$" sel)]
    (case at-name
      "media"     [(apply list 'at-media (media-query->map prelude)
                          (mapcat (fn [[s m]] (ruleset s m true)) args))]
      "supports"  [(apply list 'at-supports (supports-condition->map prelude)
                          (mapcat (fn [[s m]] (ruleset s m true)) args))]
      "keyframes" [(apply list 'at-keyframes prelude
                          (for [[k m] (first args)]
                            (into [(keyword (api/as-str k))]
                                  (declaration-maps (tree m)))))]
      nil)))

(defn jcss->garden
  "Garden source forms for `args`, the args to `jcss.api/stylesheet`.
   Returns {:forms [...] :skipped [...]}."
  [args]
  (reduce (fn [acc x]
            (cond
              (string? x)
              (update acc :skipped conj [:comment])

              (str/starts-with? (api/as-str (first x)) "@")
              (if-let [forms (at-rule x)]
                (update acc :forms into forms)
                (update acc :skipped conj [(first x)]))

              :else
              (update acc :forms into (ruleset (first x) (second x) false))))
          {:forms [] :skipped []}
          (remove map? args)))

;; -----------------------------------------------------------------------------
;; # Source output
;; -----------------------------------------------------------------------------

(defn write-source!
  "Writes a Garden namespace `ns-sym` to `path`, with the converted `args`
   as `styles`. Returns the skipped items."
  [ns-sym path args]
  (let [{:keys [forms skipped]} (jcss->garden args)
        pprinted (binding [pp/*print-right-margin* 100]
                   (with-out-str
                     (pp/with-pprint-dispatch pp/code-dispatch
                       (pp/pprint (list 'def 'styles forms)))))]
    (spit path
          (str ";; Generated by jcss-to-garden/write-source!. Do not edit by hand.\n"
               "(ns " ns-sym "\n"
               "  (:require [garden.stylesheet :refer [at-keyframes at-media at-supports]]))\n\n"
               pprinted))
    skipped))
