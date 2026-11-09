(ns hydration-diff-test
  "Differential tests for value hydration. The reference pipeline,
   `pre-hydrated`, and the fast one, `pre-hydrated-perf`, must give the same
   output for the same style map, down to collection types and map order.

   Three sources of input:
   - every style map the rest of the suite renders, via `check-css-block*`,
     a fixture registered in core-test
   - `quirk-corpus`, inputs whose current output is odd but must not change
   - generated style maps (test.check)

   Run the generated test with another seed or more trials (JVM and bb):
   JCSS_TC_SEED=123 JCSS_TC_TRIALS=2000 bb test"
  (:require #?(:clj  [clojure.test :refer [deftest is]]
               :cljs [cljs.test :refer-macros [deftest is]])
            [clojure.string :as str]
            [clojure.walk :refer [postwalk]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [jcss.api :as api :refer [css]]
            [jcss.report :as report]
            [jcss.schemas :as schemas]
            [malli.core :as m]))

;; -----------------------------------------------------------------------------
;; # Pipelines
;; -----------------------------------------------------------------------------

;; Both pipelines are rebuilt here from the private fns that css-block* uses,
;; so the comparison does not depend on which one css-block* calls.

(defn- reference-hydrated
  "The reference pipeline, as css-block* runs it."
  [coll]
  (->> coll
       (#'api/pre-hydrated)
       (postwalk #'api/hydrate-css-prop+val)))

(defn- tree
  "The hydrated tree for style map `m`, through `hydrate`."
  [hydrate m]
  (->> m
       api/cleaned
       hydrate))

(defn- tree->css [t]
  (str "{\n"
       (->> t
            vector
            api/top-level-maps->vecs
            api/hydrated-stacks
            (#'api/css-block-str))
       "}"))

(defn- attempt
  "Calls `f`, and returns the exception message instead of throwing, so that
   a pipeline that throws is compared like any other output."
  [f]
  (try (f)
       (catch #?(:clj Throwable :cljs :default) e
         [::threw (ex-message e)])))

(defn- run
  "Tree, css and reports for style map `m`. Reports, such as an unknown
   breakpoint warning, are collected rather than sent to the caller's
   reporter, so a test that captures reports does not see these runs."
  [hydrate m]
  (let [reports (atom [])]
    (binding [report/*reporter* #(swap! reports conj %)]
      (let [t (attempt #(tree hydrate m))]
        {:tree    t
         :css     (if (and (vector? t) (= ::threw (first t)))
                    t
                    (attempt #(tree->css t)))
         :reports @reports}))))

(defn reference [m] (run reference-hydrated m))

;; pre-hydrated-perf includes hydrate-css-prop+val
(defn fast [m] (run #'api/pre-hydrated-perf m))

;; -----------------------------------------------------------------------------
;; # Comparison
;; -----------------------------------------------------------------------------

(defn- kind [x]
  (cond (map-entry? x) :entry
        (map? x)       :map
        (vector? x)    :vector
        (seq? x)       :seq
        (coll? x)      :coll
        :else          :scalar))

(defn first-diff
  "The first place where `a` and `b` differ, as {:path :old :new}, or nil.
   Stricter than `=`: a list and a vector with the same items differ, and so
   do two maps with the same entries in a different order. Map entries add
   their key to the path, other collections add an index."
  ([a b] (first-diff a b []))
  ([a b path]
   (let [ka (kind a)]
     (cond
       (not= ka (kind b))
       {:path path :old a :new b}

       (= ka :scalar)
       (when (not= a b) {:path path :old a :new b})

       (= ka :entry)
       (or (first-diff (key a) (key b) (conj path :key))
           (first-diff (val a) (val b) (conj path (key a))))

       (not= (count a) (count b))
       {:path path :old a :new b}

       (= ka :map)
       (some (fn [[x y]] (first-diff x y path)) (map vector a b))

       :else
       (some (fn [[i x y]] (first-diff x y (conj path i)))
             (map vector (range) a b))))))

(defn difference
  "Nil when both pipelines give the same tree, css and reports for style map
   `m`, otherwise a map describing the first difference."
  [m]
  (let [old (reference m)
        new (fast m)]
    (when-let [d (or (first-diff (:tree old) (:tree new))
                     (first-diff (:css old) (:css new))
                     (first-diff (:reports old) (:reports new) [:reports]))]
      (assoc d :input m :css-old (:css old) :css-new (:css new)))))

(defn- indented [s]
  (str/replace (str s) #"(?m)^" "    "))

(defn report
  "Readable text for a `difference`, plus `extra` lines at the top."
  [{:keys [input path old new css-old css-new]} & extra]
  (str/join "\n"
            (concat ["pre-hydrated-perf differs from pre-hydrated"]
                    extra
                    ["input:"
                     (indented (pr-str input))
                     (str "first difference at " (pr-str path) ":")
                     (str "  old  " (pr-str old))
                     (str "  new  " (pr-str new))
                     "css old:"
                     (indented css-old)
                     "css new:"
                     (indented css-new)])))

;; -----------------------------------------------------------------------------
;; # The suite's own style maps
;; -----------------------------------------------------------------------------

(def css-block-calls
  "How many style maps `check-css-block*` has checked."
  (atom 0))

(defn check-css-block*
  "An :each fixture. While a test runs, every style map css-block* renders is
   also run through both pipelines, and a difference fails the test. Output
   is unchanged."
  [t]
  (let [css-block* api/css-block*]
    (with-redefs [api/css-block* (fn [x]
                                   (when-not (string? x)
                                     (swap! css-block-calls inc)
                                     (when-let [d (difference x)]
                                       (is false (report d))))
                                   (css-block* x))]
      (t))))

(deftest hydration-switch
  (let [m {:c :$a||red :box-shadow [[:1px '(calc (* 2 :2px)) :red]] "&:hover" {:ff [:a :b]}}]
    (is (= (binding [api/*hydration* :reference] (css ".a" m))
           (binding [api/*hydration* :fast] (css ".a" m))
           (css ".a" m)))))

(deftest check-css-block*-wraps-css-block*
  (let [before @css-block-calls]
    (check-css-block* #(css ".a" {:c :red "&:hover" {:c :blue}}))
    (is (> @css-block-calls before))))

;; -----------------------------------------------------------------------------
;; # Quirk corpus
;; -----------------------------------------------------------------------------

;; Inputs whose output was odd in the pre-hydrated-perf plan, or depends on
;; the order of the passes. The two pipelines only have to agree. The ones
;; that were bugs are fixed, and pinned in core-test/hydration-bug-fixes.

(def quirk-corpus
  [;; pass 5 rewrites the inner [kw [scalars]] pair after pass 4 has already
   ;; skipped the outer value
   {:box-shadow [[:a [:b :c]] [:1px :2px]]}
   ;; keywords in a vector (was: doubled spaces)
   {:font-family [:a :b]}
   {:transition [[:opacity :1s] :none]}
   ;; a :$ map key is hydrated
   {:$foo :red}
   ;; :expression fns with an arg that is not arithmetic (was: calc 10px)
   {:width '(calc :10px)}
   {:width '(calc (max :1px :2px))}
   ;; quote around a non-list (was: quote(a))
   {:width '(max :1px ':a)}
   ;; shorthand values under a shorthand prop in layers (was: t l)
   {:bgp [[:t :l]]}
   {:background-position [[:t :l]]}
   ;; two keys that hydrate to the same prop, in maps above and below the
   ;; 8-entry array map limit
   {:c :red :color :blue}
   (into {:c :red :color :blue} (map (fn [i] [(keyword (str "--v" i)) i])) (range 10))
   ;; css fns built as seqs rather than lists (was: rejected as invalid)
   {:width (cons 'max (list :1px :2px))}
   {:width (map identity '(max :1px :2px))}
   ;; pass 4 never sees inside a css fn
   {:w '(foo [:x [[:1px:2px :b]]])}
   {:w '(foo [:background-position [[:t :l]]])}
   ;; a doubly quoted fn is dequoted once at that node
   {:w ''(calc (+ :1px :2px))}
   ;; the same quirks one and two levels down
   {"&:hover" {:font-family [:a :b] :box-shadow [[:a [:b :c]] [:1px :2px]]}
    :media/sm {"& p" {:width '(calc :10px) :$foo :red}}}])

(deftest quirk-corpus-agrees
  (doseq [m quirk-corpus]
    (let [d (difference m)]
      (is (nil? (:path d)) (some-> d report)))))

;; -----------------------------------------------------------------------------
;; # Generated style maps
;; -----------------------------------------------------------------------------

(def ^:private gen-ident
  (gen/elements ["a" "b" "fg" "gap-x" "c1"]))

(def ^:private gen-number
  (gen/one-of [(gen/choose -5 500)
               (gen/elements [0 0.5 1.25 0.1])]))

(def ^:private gen-unit-kw
  (gen/elements [:10px :0 :50% :1.5em :-4px :100% :2rem :1fr]))

(def ^:private gen-plain-kw
  (gen/elements [:red :solid :auto :none :blue :center :inherit :currentColor]))

;; enum values for some prop, e.g. :t is "top" for :background-position
(def ^:private gen-enum-kw
  (gen/elements [:t :b :l :r :c :nr :rx]))

(def ^:private gen-token-kw
  (gen/elements [:1px:solid:red :0:auto :1px:solid:$c :$a:$b]))

(def ^:private gen-var
  (gen/fmap (fn [[a b c fallback pick]]
              (keyword
               (case pick
                 0 (str "$" a)
                 1 (str "$" a "||" fallback)
                 2 (str "$" a "||$" b)
                 3 (str "$" a "||$" b "||" fallback)
                 4 (str "$" a ":$" b)
                 5 (str "$" a "|$" b)
                 6 (str "$" a "||$" b "||$" c "||" fallback))))
            (gen/tuple gen-ident gen-ident gen-ident
                       (gen/elements ["10px" "red" "1px:2px"])
                       (gen/choose 0 6))))

(def ^:private gen-string
  (gen/elements ["Arial" "a b" "\"a:b|c\"" "url(x:y)" "url('a|b')" "a|b" "a|"
                 "`$w`" "`w`" "calc(`$w` + `x`)" "#fff" "0 0 1px"]))

(def ^:private gen-scalar
  (gen/frequency [[2 gen-number]
                  [3 gen-unit-kw]
                  [3 gen-plain-kw]
                  [1 gen-enum-kw]
                  [1 gen-token-kw]
                  [2 gen-var]
                  [2 gen-string]]))

(def ^:private fn-heads
  '[max min clamp light-dark color-mix linear-gradient minmax url var
    rgb rgba hsl oklch color drop-shadow])

(def ^:private infix-ops '[+ - * /])

(def ^:private gen-fn-arg-leaf
  (gen/frequency [[4 gen-scalar]
                  [1 (gen/vector gen-scalar 1 3)]
                  ;; [prop layers], which pass 4 would rewrite if it ran
                  ;; inside a css fn
                  [1 (gen/tuple (gen/elements [:x :background-position :bgp])
                                (gen/vector (gen/vector gen-scalar 1 3) 1 2))]]))

(defn- gen-cssfn*
  "A css fn list nested up to `depth` levels. Nested fns are sometimes
   quoted, which is what dequote-cssfn removes. Some fns are built with cons
   or concat rather than as lists, as code that builds a css fn would."
  [depth]
  (let [arg (if (zero? depth)
              gen-fn-arg-leaf
              (gen/frequency [[4 gen-fn-arg-leaf]
                              [1 (gen-cssfn* (dec depth))]
                              [1 (gen/fmap #(list 'quote %) (gen-cssfn* (dec depth)))]]))]
    (gen/frequency
     [[4 (gen/fmap (fn [[f args build]]
                     (case build
                       :list   (apply list f args)
                       :cons   (cons f args)
                       :concat (concat [f] args)))
                   (gen/tuple (gen/elements fn-heads)
                              (gen/vector arg 1 5)
                              (gen/elements [:list :list :cons :concat])))]
      [2 (gen/fmap (fn [[f op args]] (list f (apply list op args)))
                   (gen/tuple (gen/elements '[calc abs])
                              (gen/elements infix-ops)
                              (gen/vector arg 2 3)))]
      [1 (gen/elements ['(calc :10px)
                        '(calc (max :1px :2px))
                        '(max :1px (quote :a))])]])))

(def ^:private gen-cssfn (gen-cssfn* 2))

(def ^:private gen-scalar-or-fn
  (gen/frequency [[3 gen-scalar] [1 gen-cssfn]]))

(def ^:private gen-value
  (gen/frequency
   [[4 gen-scalar]
    [3 gen-cssfn]
    ;; comma-separated list
    [2 (gen/vector gen-scalar-or-fn 1 4)]
    ;; layers
    [2 (gen/vector (gen/vector gen-scalar-or-fn 1 4) 1 3)]
    ;; layers mixed with scalars
    [1 (gen/vector (gen/one-of [gen-scalar (gen/vector gen-scalar 1 3)]) 1 4)]
    ;; [kw [scalars]], the pair pass 5 rewrites wherever it is
    [1 (gen/tuple gen-plain-kw (gen/vector gen-scalar 1 3))]
    [1 (gen/fmap (fn [[pair layer]] [pair layer])
                 (gen/tuple (gen/tuple gen-plain-kw (gen/vector gen-scalar 1 3))
                            (gen/vector gen-scalar 1 3)))]]))

(def ^:private gen-prop
  (gen/frequency
   [[8 (gen/elements [:color :c :bgc :p :m :ta :bgp :background-position :ff
                      :font-family :bs :box-shadow :transition :w :border
                      :filter :width :background-image])]
    [1 (gen/elements [:--x "--y" :--gap_2X])]
    [1 (gen/fmap #(keyword (str "$" %)) gen-ident)]]))

(def ^:private nested-keys
  ["&:hover" "& p" "&:focus" :media/sm :media/xl "@supports (display: grid)"])

(defn- gen-style-map*
  "A style map with 0 to 12 declarations, so both array maps and hash maps
   occur, and up to `depth` levels of nested style maps."
  [depth]
  (gen/fmap (fn [[decls nested]] (into {} (concat decls nested)))
            (gen/tuple (gen/vector (gen/tuple gen-prop gen-value) 0 12)
                       (if (zero? depth)
                         (gen/return [])
                         (gen/vector (gen/tuple (gen/elements nested-keys)
                                                (gen-style-map* (dec depth)))
                                     0 2)))))

(def gen-style-map (gen-style-map* 2))

(def ^:private gen-css-var-string
  "Strings made of the chars and pieces that hydrated-css-var treats
   specially, and some it doesn't."
  (gen/fmap str/join
            (gen/vector (gen/elements ["a" "1px" " " "-" "|" "||" ":" "$" "$a"
                                       "(" ")" "'" "\"" "," "*" "_"
                                       "____*DOUBLE-BAR*____" "var(--x)"])
                        0 8)))

(deftest hydrated-css-var-quick-check
  ;; hydrated-css-var returns its arg as is when there is nothing to split or
  ;; hydrate. It must give what the full hydrated-css-var* gives.
  (let [result (tc/quick-check 2000
                               (prop/for-all* [gen-css-var-string]
                                              #(= (api/hydrated-css-var %)
                                                  (#'api/hydrated-css-var* %)))
                               :seed 20261108)]
    (is (:pass? result)
        (str "hydrated-css-var differs from hydrated-css-var* for "
             (pr-str (first (get-in result [:shrunk :smallest])))))))

(defn- tags->vecs-copying
  "jcss.schemas/tags->vecs as it was before it learned to return unchanged
   vectors as is."
  [x]
  (cond
    (instance? malli.core.Tag x) [(:key x) (tags->vecs-copying (:value x))]
    (sequential? x)              (mapv tags->vecs-copying x)
    :else                        x))

(def ^:private gen-tagged-tree
  (gen/recursive-gen
   (fn [inner]
     (gen/one-of [(gen/vector inner 0 3)
                  (gen/fmap #(apply list %) (gen/vector inner 0 3))
                  (gen/fmap #(map identity %) (gen/vector inner 0 3))
                  (gen/fmap (fn [[k v]] (first {k v})) (gen/tuple gen/keyword inner))
                  (gen/fmap (fn [[k v]] (m/tag k v)) (gen/tuple gen/keyword inner))]))
   (gen/one-of [gen/small-integer gen/string-alphanumeric gen/keyword])))

(defn- no-seqs-or-tags? [x]
  (cond (instance? malli.core.Tag x) false
        (vector? x)                  (every? no-seqs-or-tags? x)
        (sequential? x)              false
        :else                        true))

(deftest tags->vecs-matches-copying-version
  (let [result (tc/quick-check 1000
                               (prop/for-all* [gen-tagged-tree]
                                              #(let [new (schemas/tags->vecs %)]
                                                 (and (= (tags->vecs-copying %) new)
                                                      (no-seqs-or-tags? new))))
                               :seed 20261108)]
    (is (:pass? result)
        (str "tags->vecs differs for "
             (pr-str (first (get-in result [:shrunk :smallest])))))))

(defn- env-long [#?(:clj k :cljs _k) default]
  (or #?(:clj (some-> (System/getenv k) parse-long) :cljs nil)
      default))

(deftest generated-style-maps-agree
  (let [seed   (env-long "JCSS_TC_SEED" 20261108)
        trials (env-long "JCSS_TC_TRIALS" 200)
        result (tc/quick-check trials
                               (prop/for-all* [gen-style-map] #(nil? (difference %)))
                               :seed seed)]
    (when-not (:pass? result)
      (let [[m] (get-in result [:shrunk :smallest])
            d   (or (difference m)
                    ;; the property threw rather than returning false
                    {:input m :path [] :old (:result result)})]
        (println
         (report d
                 (str "seed " seed ", failed after " (:num-tests result)
                      " trials, shrunk in " (get-in result [:shrunk :depth]) " steps")))
        (println (str "rerun: JCSS_TC_SEED=" seed " bb test"))))
    (is (:pass? result)
        (str "generated style maps differ, see the report above. seed " seed))))
