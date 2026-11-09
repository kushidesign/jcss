
(ns jcss.api
  (:require
   [bling.core :refer [bling callout point-of-interest]]
   [bling.hifi :refer [hifi]]
   [bling.explain :refer [explain-malli*]]
   [clojure.string :as str]
   [clojure.walk :as walk :refer [postwalk prewalk]]
   [fireworks.core :refer [!? ? pprint]]
   [fireworks.messaging]
   [fireworks.sample]
   [jcss.data]
   [jcss.report :as report]
   [jcss.schemas :as schemas]
   [jcss.util :as util :refer [collect
                               spaces
                               more-than-one?
                               vec-of-vecs?
                               nameable?
                               unquoted
                               when->>
                               when->]]
   [jcss.terse :as terse]
   [lasertag.core :as lasertag]
   [malli.core :as m]))


;; -----------------------------------------------------------------------------
;; STATE
;; -----------------------------------------------------------------------------

(def validate? true)
(def display-examples-for-invalid-values? true)
(def display-emojis? false)

(def config {:convert-symbols-to-css-vars true})

(def ^:dynamic *hydration*
  "Which pipeline hydrates the values in a style map.
   :fast       `pre-hydrated-perf`, 2 walks.
   :reference  `pre-hydrated`, then `hydrate-css-prop+val`, 6 walks. Easier
               to read and change. A change made here has to be made in the
               fast pipeline too, see test/hydration_diff_test.cljc.
   Both give the same output."
  :fast)
(def callout-config
  {:type                :warning
   :label               "Malli Schema Error"
   :label-theme         :tab
   :padding-top         2
   :border-weight       :normal
   :border-shape        :round
   :border-style        :double
   :margin-inline-start (if display-emojis? 3 3)
   :padding-left        (if display-emojis? nil nil)})


;; -----------------------------------------------------------------------------
;; CSS Media
;; -----------------------------------------------------------------------------


(def default-breakpoints
  [:xsm {:min-width :480px}
   :sm {:min-width :640px}
   :md {:min-width :768px}
   :lg {:min-width :1024px}
   :xl {:min-width :1280px}
   :xxl {:min-width :1536px}])

(defn media* [vc] (apply array-map vc))

(def media (media* default-breakpoints))

(def media-nsqkw
  (apply array-map
         (reduce-kv (fn [acc k v]
                      (conj acc
                            (->> k
                                 name
                                 (str "at-media/")
                                 keyword)
                            v))
                    []
                    media)))

(def media+ (merge media media-nsqkw))

(def index-by-media-query
  (into {}
        (map-indexed (fn [i [k _]]
                       [k i])
                     media)))

(def breakpoints (atom media))

(defn m->hydrated-mq [m]
  (let [[k v] (first m)
        s (when (and (nameable? k) (nameable? v))
            (str (name k) ": " (name v)))]
    (str "@media(" s ")")))

(defn hydrated-breakpoints* [m]
  (->> media
       (mapv (fn [[_ m]]
               (m->hydrated-mq m)))))

(def hydrated-breakpoints
  (atom (hydrated-breakpoints* media)))


;; This is how the user resets the breakpoints
(defn reset-breakpoints! [vc]
  (let [m (media* vc)]
    (reset! breakpoints m)
    (reset! hydrated-breakpoints (hydrated-breakpoints* m))))




;; VVVVVVVV           VVVVVVVVLLLLLLLLLLL             DDDDDDDDDDDDD        
;; V::::::V           V::::::VL:::::::::L             D::::::::::::DDD     
;; V::::::V           V::::::VL:::::::::L             D:::::::::::::::DD   
;; V::::::V           V::::::VLL:::::::LL             DDD:::::DDDDD:::::D  
;;  V:::::V           V:::::V   L:::::L                 D:::::D    D:::::D 
;;   V:::::V         V:::::V    L:::::L                 D:::::D     D:::::D
;;    V:::::V       V:::::V     L:::::L                 D:::::D     D:::::D
;;     V:::::V     V:::::V      L:::::L                 D:::::D     D:::::D
;;      V:::::V   V:::::V       L:::::L                 D:::::D     D:::::D
;;       V:::::V V:::::V        L:::::L                 D:::::D     D:::::D
;;        V:::::V:::::V         L:::::L                 D:::::D     D:::::D
;;         V:::::::::V          L:::::L         LLLLLL  D:::::D    D:::::D 
;;          V:::::::V         LL:::::::LLLLLLLLL:::::LDDD:::::DDDDD:::::D  
;;           V:::::V          L::::::::::::::::::::::LD:::::::::::::::DD   
;;            V:::V           L::::::::::::::::::::::LD::::::::::::DDD     
;;             VVV            LLLLLLLLLLLLLLLLLLLLLLLLDDDDDDDDDDDDD        

;;
;; -----------------------------------------------------------------------------
;; Warnings and Errors
;; -----------------------------------------------------------------------------

(defn- at-rule-schema-key [&form k]
  (when (contains? #{::schemas/at-rule-with-options
                     ::schemas/at-rule}
                   k)
    (or (some-> &form
                schemas/css-args-at-rule-narrower-parser
                :key)
        k)))

#_(defn walk-validate
    "Walk `m` recursively, validating every map entry against `schema`.
   Returns {:new-style-map <cleaned-map> :bad-entries* <vector-of-[k v]-pairs>}.

   For every map entry [k v]:
   - passes validation           → keep;          descend if v is a map
   - fails validation, v is map  → collect entry; descend (don't strip)
   - fails validation, v is leaf → collect entry; strip from result"
    [schema m]
    (let [validate (m/validator schema)
          evicted  (volatile! [])]
      (letfn [(walk [node]
                (if-not (map? node)
                  node
                  (reduce-kv
                   (fn [acc k v]
                     (if (validate [k v])
                       (assoc acc k (if (map? v) (walk v) v))
                       (do (vswap! evicted conj [k v])
                           (if (map? v)
                             (assoc acc k (walk v))
                             acc))))
                   {}
                   node)))]
        {:new-style-map (walk m)
         :bad-entries*  @evicted})))

;; Use this to clean stylemaps,
;; Also the keyframes map, but that needs to be handled differently
;; Maybe before passed to css-block* ?
(defn walk-validate
  "Walk `m` recursively, validating every map entry with `entry-valid?`.
   Returns {:result <cleaned-map> :evicted <vector-of-[k v]-pairs>}.

   For every map entry [k v]:
   - entry-valid? passes        → keep; descend if strip-valid? passes
   - entry-valid? fails         → collect entry; descend if strip-valid? passes, else strip"
  [entry-valid? strip-valid? m]
  (let [evicted (volatile! [])]
    (letfn [(walk [node]
              (if-not (map? node)
                node
                (reduce-kv
                 (fn [acc k v]
                   (if (entry-valid? [k v])
                     (assoc acc k (if (strip-valid? [k v]) (walk v) v))
                     (do (vswap! evicted conj [k v])
                         (if (strip-valid? [k v])
                           (assoc acc k (walk v))
                           acc))))
                 {}
                 node)))]
      {:new-style-map (walk m)
       :bad-entries*  @evicted})))

(defn- humanized-invalid-entries
  ([coll]
   (humanized-invalid-entries coll nil))
  ([coll opts]
   (some->> coll
            seq
            (when->> #(every? (fn [x] (and (vector? x) (= 2 (count x)))) %))
            (reduce
             (fn [acc vc]
               (if (or (:skip-validation? opts)
                       (schemas/maybe-entry-with-style-map-value-validator vc))
                 (conj acc
                       (hifi (let [[k v] vc]
                               [k (if (map? v)
                                    (if (-> v str count (< 10))
                                      v
                                      {(symbol "") (symbol "... ")})
                                    v)])
                             (merge (:hifi-opts opts)
                                    {:display-metadata? false
                                     :find              {:path  []
                                                         :class :highlight-error}})))
                 acc))
             []))))

(defn- humanized-invalid-values
  ([coll]
   (humanized-invalid-values coll nil))
  ([coll {:keys [hifi-opts validator skip-validation?] :as opts}]
   (some->> coll
            seq
            (reduce
             (fn [acc x]
               (if (or skip-validation? (validator x))
                 (conj acc
                       (hifi x
                             (merge hifi-opts
                                    {:display-metadata? false
                                     :find              {:path  []
                                                         :class :highlight-error}})))
                 acc))
             []))))


(defn- bad-entries
  "Finds the style map in `&form` that failed schema `k2`. Returns its invalid
   entries as [k v] pairs, plus the style map with those entries removed.
   Returns nil when there are no invalid entries."
  [k2 &form]
  (let [bad-style-map
        (->> &form
             (m/explain (m/schema k2))
             :errors
             (some #(when
                     (and (-> % :value map?)
                          (-> %
                              :schema
                              m/form
                              (= [:fn jcss.schemas/valid-style-map?])))
                      (->> % :in vec (get-in (vec &form))))))

        {:keys [new-style-map bad-entries*]}
        (walk-validate (m/validator ::schemas/style-map2-entry)
                       schemas/maybe-entry-with-style-map-value-validator
                       bad-style-map)]
    (when (seq bad-entries*)
      {:bad-entries   bad-entries*
       :new-style-map new-style-map})))


(def desc+examples-collector-validator
  (m/validator [:map
                [:desc :string]
                [:examples
                 [:or
                  [:vector any?]
                  [:set any?]]]]))

(defn- humanized-schema-properties-collection
  "Collects and formats all the relevant subforms within the keyframe-map-entry
   schema, for display via explain-malli."
  [schema]
  (str/join
   "\n\n"
   (mapv (fn [%]
           (hifi
            %
            {:truncate? false
             :find      {:pred  #(contains? bling.explain/malli-schema-kw-tags %)
                         :style {:font-weight :bold}}}))
         (collect
          desc+examples-collector-validator
          (schemas/expand-form
           schemas/registry
           schema)))))



(def map-entry-specs
  "All the relevant subforms within the style-map2-entry schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/style-map2-entry))

(def descriptor-specs
  "All the relevant subforms within the css-prop+css-value schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/css-prop+css-value))

(def keyframe-entry-specs
  "All the relevant subforms within the keyframe-map-entry schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/keyframe-name))

(def at-keyframes-name-specs
  "All the relevant subforms within the at-keyframes-name schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/at-keyframes-name))

(def at-layer-name-specs
  "All the relevant subforms within the at-layer-name schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/at-layer-name))

(def media-query-specs
  "All the relevant subforms within the media-query schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/media-query))

(def supports-condition-specs
  "All the relevant subforms within the supports-condition schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/supports-condition))

(def container-query-specs
  "All the relevant subforms within the container-query schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/container-query))

(def scope-prelude-specs
  "All the relevant subforms within the scope-prelude schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/scope-prelude))

(def counter-style-name-specs
  "All the relevant subforms within the counter-style-name schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/counter-style-name))

(def page-selector-specs
  "All the relevant subforms within the page-selector-list schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/page-selector-list))

(def custom-property-name-specs
  "All the relevant subforms within the custom-property-name schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/custom-property-name))

(def position-try-name-specs
  "All the relevant subforms within the position-try-name schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/position-try-name))

(def font-family-name-list-specs
  "All the relevant subforms within the font-family-name-list schema,
   humanized for display"
  (humanized-schema-properties-collection ::schemas/font-family-name-list))

(def font-feature-values-entry-specs
  "All the relevant subforms within the font-feature-values-entry schema,
   humanized for display"
  (humanized-schema-properties-collection ::schemas/font-feature-values-entry))

(def import-prelude-specs
  "All the relevant subforms within the import-prelude schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/import-prelude))

(def namespace-prelude-specs
  "All the relevant subforms within the namespace-prelude schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/namespace-prelude))

(def charset-name-specs
  "All the relevant subforms within the charset-name schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/charset-name))

(def block-at-rule-ruleset-specs
  "All the relevant subforms within the block-at-rule-ruleset schema, humanized
   for display"
  (humanized-schema-properties-collection ::schemas/block-at-rule-ruleset))

(def block-at-rule-arg-specs
  "All the relevant subforms within the block-at-rule-arg schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/block-at-rule-arg))

(def at-rule-selector-specs
  "All the relevant subforms within the at-rule-selector schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/at-rule-selector))

(def css-selector-specs
  "All the relevant subforms within the css-selector schema, humanized for
   display"
  (humanized-schema-properties-collection ::schemas/css-selector))

(defn- bad-style-map-entries-opts
  "Extra explain-malli* opts that list the bad style map entries of a
   :schema-mismatch report."
  [entries new-style-map]
  (let [bad-entries
        (humanized-invalid-entries entries)

        conclusion-section-body
        (bling [:p (str/join "\n\n" bad-entries)]
               [:br]
               (when (< 1 (count bad-entries))
                 [:p.italic
                  "Some of the bad entries above may be nested."])
               [:p.italic "All entries must satisfy one of:"]
               [:p map-entry-specs]
               [:br]
               [:p
                "The bad entries in the style map will be stripped,"
                [:br]
                "and the resulting map will be used instead:"]

               [:p (hifi new-style-map)])

        omit-sections
        [:problem-value]]
    {:conclusion-section-label "Bad style map entries:"
     :conclusion-section-body  conclusion-section-body
     :omit-sections            omit-sections
     :new-map                  new-style-map}))


(defn- resolve-form-meta [&form opts]
  (if-let [m (when-not (meta &form)
               (some-> opts (when-> map?) :at))]
    (with-meta &form m)
    &form))

(defn- with-location
  "Adds the file, line, and column from the metadata of `form` to `report`,
   when present."
  [report form]
  (if-let [location (not-empty (select-keys (meta form) [:file :line :column]))]
    (assoc report :jcss.report/location location)
    report))

(defn- form-fn-sym
  "Fully qualified jcss.api symbol for the head of `form`, e.g. at-layer ->
   jcss.api/at-layer."
  [form]
  (symbol "jcss.api" (name (first form))))

(defn- report-schema-mismatch!
  "Reports a call that matched a known args profile but failed its strict
   schema `k2`. `bad` is the return value of `bad-entries`, if any."
  [{:keys [k2 form fq-fn-sym bad outcome]}]
  (report/report!
   (with-location
    (cond-> {:jcss.report/type  :schema-mismatch
             :jcss.report/level :warning
             :fn                (or fq-fn-sym (form-fn-sym form))
             :form              form
             :schema            k2
             :outcome           outcome}
      bad
      (assoc :invalid       {:style-map-entries (:bad-entries bad)}
             :new-style-map (:new-style-map bad)))
    form)))

(defn- report-unrecognized-args!
  "Reports a call whose args did not pass the loose args parser, so there is no
   way to tell what was intended."
  [form fq-fn-sym]
  (report/report!
   (with-location
    {:jcss.report/type  :unrecognized-args
     :jcss.report/level :warning
     :fn                (or fq-fn-sym (form-fn-sym form))
     :form              form
     :schema            ::schemas/css-args-schema-loose}
    form)))




(defn with-invalid-entries-removed
  "Walk `m` recursively, validating every map entry with `entry-valid?`.
   Returns {:result <cleaned-map> :evicted <vector-of-[k v]-pairs>}.

   For every map entry [k v]:
   - entry-valid? passes        → keep; descend if strip-valid? passes
   - entry-valid? fails         → collect entry; descend if strip-valid? passes, else strip"
  [entry-valid? strip-valid? m]
  (let [evicted (volatile! [])]
    (letfn [(walk [node]
              (if-not (map? node)
                node
                (reduce-kv
                 (fn [acc k v]
                   (if (entry-valid? [k v])
                     (assoc acc k (if (strip-valid? [k v]) (walk v) v))
                     (do (vswap! evicted conj [k v])
                         (if (strip-valid? [k v])
                           (assoc acc k (walk v))
                           acc))))
                 {}
                 node)))]
      {:result (walk m)
       :evicted @evicted})))

(def ^:private style-map2-entry-validator
  (m/validator ::schemas/style-map2-entry))

(defn- with-invalid-style-map-entries-removed
  [m]
  (with-invalid-entries-removed
    style-map2-entry-validator
    schemas/maybe-entry-with-style-map-value-validator
    m))


(defn- invalid-map-keys [m validator]
  (->> m
       (when->> map?)
       keys
       (filter #(not (validator %)))))


(defn- indented-str [indent s]
  (let [indentation-str
        (or (some-> indent
                    (when-> string?)
                    (when-> str/blank?))
            (some-> indent
                    (when-> pos-int?)
                    (repeat " ")
                    str/join)
            "")]
    (or
     (some-> s
             str
             (str/split  #"\n")
             (->> (mapv #(str indentation-str %))
                  (str/join "\n")))
     s)))

(defn invalid-values-section
  [{:keys [coll
           label
           examples-values-label
           humanized-examples
           margin-inline-start
           additional-notes]}]
  (when (some-> coll seq)
    (let [coll (humanized-invalid-values
                coll
                {:hifi-opts        {:margin-inline-start margin-inline-start}
                 :skip-validation? true})]
      [:p
       [:br]
       [:br]
       [:italic (str (when display-emojis? "⚠️ ") label)]
       [:br]
       [:br]
       [:p (str/join "\n\n" coll)]
       additional-notes
       (when (and display-examples-for-invalid-values?
                  (seq humanized-examples))
         (bling [:br]
                [:br]
                [:p.italic (indented-str
                            margin-inline-start
                            examples-values-label)]
                [:p (indented-str
                     margin-inline-start
                     humanized-examples)]))])))


(defn invalid-name-section
  [m]
  (invalid-values-section
   (merge
    m
    {:label                 "Invalid @keyframes name:"
     :examples-values-label "A @keyframes name must satisfy:"
     :humanized-examples    keyframe-entry-specs})))

(defn invalid-top-level-keys-section
  [m]
  (invalid-values-section
   (merge
    m
    {:label                 "Invalid keyframe entries:"
     :examples-values-label "All keyframe names must satisfy one of:"
     :humanized-examples    keyframe-entry-specs})))


(defn invalid-style-map-entries-section
  [{:keys [margin-inline-start coll]
    :as   m}]
  (invalid-values-section
   (merge
    m
    {:label                 "Invalid style map entries:"
     :examples-values-label "All entries must satisfy one of:"
     :humanized-examples    map-entry-specs
     :additional-notes      (when (< 1 (count coll))
                              (bling [:p
                                      [:br]
                                      [:br]
                                      [:italic
                                       (indented-str margin-inline-start
                                                     "Some of the bad entries above may be nested.")]]))})))

(defn cleaned-map
  "Strips invalid entries from `m`, sends an :invalid-args report describing
   them to `jcss.report/report!`, and returns the cleaned map.

   `id-kind` is the key under `:invalid` for an invalid `id-name`, either
   `:selector` or `:keyframes-name`. `outcome` overrides the reported outcome,
   which defaults to `:stripped` when anything was removed, otherwise
   `:passed-through`."
  [{:keys [m
           id-name
           id-kind
           form
           fq-fn-sym
           name-validator
           top-level-map-key-validator
           outcome]}]
  (let [invalid-top-level-keys
        (some->> top-level-map-key-validator (invalid-map-keys m))

        m
        (->> invalid-top-level-keys (apply dissoc m))

        evicted-entries-from-nested-maps
        (volatile! [])

        m
        (if top-level-map-key-validator
          (reduce-kv
           (fn [m k v]
             (assoc
              m
              k
              (let [{:keys [result evicted]}
                    (with-invalid-style-map-entries-removed v)]
                (vswap! evicted-entries-from-nested-maps
                        into
                        evicted)
                result)))
           {}
           m)
          (let [{:keys [result evicted]}
                (with-invalid-style-map-entries-removed m)]
            (vswap! evicted-entries-from-nested-maps
                    into
                    evicted)
            result))

        invalid
        (cond-> {}
          (and name-validator
               (not (name-validator (str id-name))))
          (assoc id-kind [id-name])

          (seq invalid-top-level-keys)
          (assoc :top-level-keys (vec invalid-top-level-keys))

          (seq @evicted-entries-from-nested-maps)
          (assoc :style-map-entries @evicted-entries-from-nested-maps))]

    (report/report!
     (with-location
      {:jcss.report/type  :invalid-args
       :jcss.report/level :warning
       :fn                fq-fn-sym
       :form              form
       :invalid           invalid
       :outcome           (or outcome
                              (if (some invalid [:top-level-keys
                                                 :style-map-entries])
                                :stripped
                                :passed-through))}
      form))
    m))


;; -----------------------------------------------------------------------------
;; # Report rendering
;; -----------------------------------------------------------------------------
;; One `jcss.report/render` method per report type. Each method turns a report
;; map into a printed callout. Reports only reach these methods when no
;; `jcss.report/*reporter*` is bound.

(def ^:private invalid-name-section-opts
  {:selector       {:label                 "Invalid CSS selector:"
                    :examples-values-label "A CSS selector must satisfy:"
                    :humanized-examples    css-selector-specs}
   :keyframes-name {:label                 "Invalid @keyframes name:"
                    :examples-values-label "A @keyframes name must satisfy:"
                    :humanized-examples    at-keyframes-name-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @keyframes name.")]])}
   :media-query    {:label                 "Invalid @media query:"
                    :examples-values-label "A @media query must satisfy:"
                    :humanized-examples    media-query-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @media query.")]])}
   :supports-condition {:label                 "Invalid @supports condition:"
                        :examples-values-label "A @supports condition must satisfy:"
                        :humanized-examples    supports-condition-specs
                        :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @supports condition.")]])}
   :container-query {:label                 "Invalid @container query:"
                     :examples-values-label "A @container query must satisfy:"
                     :humanized-examples    container-query-specs
                     :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @container query.")]])}
   :scope-prelude  {:label                 "Invalid @scope prelude:"
                    :examples-values-label "A @scope prelude must satisfy:"
                    :humanized-examples    scope-prelude-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @scope prelude.")]])}
   :prelude        {:label                 "Unexpected prelude:"
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "This at-rule takes no prelude. No CSS will be returned.")]])}
   :counter-style-name {:label                 "Invalid @counter-style name:"
                        :examples-values-label "A @counter-style name must satisfy:"
                        :humanized-examples    counter-style-name-specs
                        :additional-notes      (bling [:p
                                                       [:br]
                                                       [:br]
                                                       [:italic
                                                        (indented-str (:margin-inline-start callout-config)
                                                                      "No CSS will be returned without a valid @counter-style name.")]])}
   :page-selector  {:label                 "Invalid @page selector:"
                    :examples-values-label "A @page selector must satisfy:"
                    :humanized-examples    page-selector-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @page selector.")]])}
   :property-name  {:label                 "Invalid @property name:"
                    :examples-values-label "A @property name must satisfy:"
                    :humanized-examples    custom-property-name-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid @property name.")]])}
   :position-try-name {:label                 "Invalid @position-try name:"
                       :examples-values-label "A @position-try name must satisfy:"
                       :humanized-examples    position-try-name-specs
                       :additional-notes      (bling [:p
                                                      [:br]
                                                      [:br]
                                                      [:italic
                                                       (indented-str (:margin-inline-start callout-config)
                                                                     "No CSS will be returned without a valid @position-try name.")]])}
   :font-family    {:label                 "Invalid font family:"
                    :examples-values-label "A font family must satisfy:"
                    :humanized-examples    font-family-name-list-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  "No CSS will be returned without a valid font family.")]])}
   :import-prelude {:label                 "Invalid @import prelude:"
    :examples-values-label "An @import prelude must satisfy:"
    :humanized-examples    import-prelude-specs
    :additional-notes      (bling [:p
                                   [:br]
                                   [:br]
                                   [:italic
                                    (indented-str (:margin-inline-start callout-config)
                                                  "No CSS will be returned without a valid @import prelude.")]])}
   :namespace-prelude {:label                 "Invalid @namespace prelude:"
    :examples-values-label "A @namespace prelude must satisfy:"
    :humanized-examples    namespace-prelude-specs
    :additional-notes      (bling [:p
                                   [:br]
                                   [:br]
                                   [:italic
                                    (indented-str (:margin-inline-start callout-config)
                                                  "No CSS will be returned without a valid @namespace prelude.")]])}
   :charset {:label                 "Invalid @charset encoding:"
    :examples-values-label "A @charset encoding must satisfy:"
    :humanized-examples    charset-name-specs
    :additional-notes      (bling [:p
                                   [:br]
                                   [:br]
                                   [:italic
                                    (indented-str (:margin-inline-start callout-config)
                                                  "No CSS will be returned without a valid @charset encoding.")]])}
   :layer-name     {:label                 "Invalid @layer name:"
                    :examples-values-label "Each @layer name must satisfy:"
                    :humanized-examples    at-layer-name-specs
                    :additional-notes      (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic
                                                    (indented-str (:margin-inline-start callout-config)
                                                                  (str "No CSS will be returned without a valid @layer name."
                                                                       "\n"
                                                                       "A @layer block takes a single name. A @layer statement"
                                                                       "\n"
                                                                       "with no rules takes one or more names, separated by commas."))]])}})

(def ^:private stripped-labels
  "`:invalid` key -> how the stripped values are named in the warning footer,
   in the order they are listed."
  [[:top-level-keys    "keyframe entries"]
   [:args              "args"]
   [:rulesets          "rulesets"]
   [:style-map-entries "style map entries"]
   [:descriptors       "descriptors"]
   [:feature-values    "@font-feature-values entries"]])

(defn- invalid-args-footer
  "The last line of an :invalid-args warning, or nil when there is nothing to
   add. Names what was stripped. When nil was returned, a name or prelude
   section already says why, so this only covers the case where there is no
   such section."
  [{:keys [invalid outcome]} name-k]
  (case outcome
    :stripped
    (when-let [labels (seq (keep (fn [[k label]] (when (seq (get invalid k)) label))
                                 stripped-labels))]
      (str "Invalid "
           (if (= 1 (count labels))
             (first labels)
             (str (str/join ", " (butlast labels)) " and " (last labels)))
           " will be stripped."))

    :nil-returned
    (when-not name-k
      "No CSS will be returned.")

    nil))

(defmethod report/render :invalid-args
  [{fq-fn-sym :fn
    :keys     [form invalid]
    :as       report}]
  (let [margin-inline-start (:margin-inline-start callout-config)
        name-k              (some #(when (contains? invalid %) %)
                                  (keys invalid-name-section-opts))]
    (callout
     callout-config
     (bling
      [:p.italic (str (when display-emojis? "💥 ")
                      "Invalid args to " (hifi fq-fn-sym))]
      [:p (hifi form {:margin-inline-start margin-inline-start})]

      (when name-k
        (invalid-values-section
         (assoc (get invalid-name-section-opts name-k)
                :coll                (get invalid name-k)
                :margin-inline-start margin-inline-start)))

      (invalid-top-level-keys-section
       {:coll                (:top-level-keys invalid)
        :margin-inline-start margin-inline-start})

      (invalid-values-section
       {:coll                  (:descriptors invalid)
        :label                 "Invalid descriptors:"
        :examples-values-label "Each descriptor must satisfy:"
        :humanized-examples    descriptor-specs
        :margin-inline-start   margin-inline-start})

      (invalid-values-section
       {:coll                  (:feature-values invalid)
        :label                 "Invalid @font-feature-values entries:"
        :examples-values-label "Each entry must satisfy one of:"
        :humanized-examples    font-feature-values-entry-specs
        :margin-inline-start   margin-inline-start})

      (invalid-values-section
       {:coll                  (:rulesets invalid)
        :label                 "Invalid rulesets:"
        :examples-values-label "Each ruleset must satisfy:"
        :humanized-examples    block-at-rule-ruleset-specs
        :margin-inline-start   margin-inline-start})

      (invalid-values-section
       {:coll                  (:args invalid)
        :label                 "Invalid args:"
        :examples-values-label "Each arg after the first must satisfy one of:"
        :humanized-examples    block-at-rule-arg-specs
        :margin-inline-start   margin-inline-start})

      (invalid-style-map-entries-section
       {:coll                (:style-map-entries invalid)
        :margin-inline-start margin-inline-start})
      [:br]
      (when-let [footer (invalid-args-footer report name-k)]
        [:p
         [:br]
         [:br]
         (str (when display-emojis? "👻 ") footer)])))))

(defmethod report/render :schema-mismatch
  [{:keys [schema form invalid new-style-map]
    :as   report}]
  (explain-malli*
   (schemas/expand-form schemas/registry schema)
   form
   (merge (:jcss.report/location report)
          {:registry               schemas/registry
           :preamble-section-label "Failed schema:"
           :preamble-section-body  (hifi (keyword (str schema)))
           :display-schema?        false
           :callout-opts           {}}
          (some-> invalid
                  :style-map-entries
                  (bad-style-map-entries-opts new-style-map)))))

(defmethod report/render :unrecognized-args
  [{:keys [schema form]
    :as   report}]
  (explain-malli*
   (schemas/expand-form schemas/registry schema)
   form
   (assoc (:jcss.report/location report)
          :display-schema? false
          :preamble-section-label "Failed schema:"
          :preamble-section-body  (hifi schema)
          ;; :usage-examples-label Usage examples
          :usage-examples-body (some->> schema
                                        m/schema
                                        m/deref-all
                                        m/properties
                                        :examples
                                        (mapv #(hifi %))
                                        (str/join "\n\n")))))

(defmethod report/render :invalid-at-rule-selector
  [{fq-fn-sym :fn
    :keys     [form invalid]}]
  (let [margin-inline-start (:margin-inline-start callout-config)]
    (callout
     callout-config
     (bling
      [:p.italic (str (when display-emojis? "💥 ")
                      "Invalid args to " (hifi fq-fn-sym))]
      [:p (hifi form {:margin-inline-start margin-inline-start})]
      (invalid-values-section
       {:coll                  (:selector invalid)
        :label                 "Invalid at-rule selector:"
        :examples-values-label "An at-rule selector must satisfy:"
        :humanized-examples    at-rule-selector-specs
        :margin-inline-start   margin-inline-start})))))

(defmethod report/render :invalid-args-shape
  [{fq-fn-sym :fn
    :keys     [form usage-forms]}]
  (let [margin-inline-start (:margin-inline-start callout-config)]
    (callout
     callout-config
     (bling
      [:p.italic (str (when display-emojis? "💥 ")
                      "Invalid args to " (hifi fq-fn-sym))]
      [:p (hifi form {:margin-inline-start margin-inline-start})]
      [:br]
      [:br]
      [:p.italic (indented-str margin-inline-start "Usage examples:")]
      [:p (str/join "\n\n"
                    (map #(hifi % {:margin-inline-start margin-inline-start})
                         usage-forms))]))))

(defmethod report/render :unknown-breakpoint
  [{:keys [breakpoint known]}]
  (callout {:type          :warning
            :label-theme   :marquee
            :border-weight :bold
            :padding-top   1}
           (bling [:p
                   [:italic "Unknown breakpoint:"]
                   [:br]
                   (bling.core/with-ascii-underline
                     (bling [:bold.red breakpoint])
                     {:line-index            0
                      :text-decoration-color :red})]
                  [:italic "Must be one of:"]
                  [:br]
                  (hifi (into #{} known)))))

(defmethod report/render :unsupported-at-rule
  [{:keys [schema form]}]
  (println (str "At-rule not yet supported via jcss.api/css: " schema))
  (println form))

(defmethod report/render :missing-validator
  [{:keys [schema form]}]
  (println (str "No CSS args validator found for profile key: " schema))
  (println form))




;; -----------------------------------------------------------------------------
;; Utilities
;; -----------------------------------------------------------------------------






;; VVVVVVVV           VVVVVVVV      CCCCCCCCCCCCCZZZZZZZZZZZZZZZZZZZ
;; V::::::V           V::::::V   CCC::::::::::::CZ:::::::::::::::::Z
;; V::::::V           V::::::V CC:::::::::::::::CZ:::::::::::::::::Z
;; V::::::V           V::::::VC:::::CCCCCCCC::::CZ:::ZZZZZZZZ:::::Z 
;;  V:::::V           V:::::VC:::::C       CCCCCCZZZZZ     Z:::::Z  
;;   V:::::V         V:::::VC:::::C                      Z:::::Z    
;;    V:::::V       V:::::V C:::::C                     Z:::::Z     
;;     V:::::V     V:::::V  C:::::C                    Z:::::Z      
;;      V:::::V   V:::::V   C:::::C                   Z:::::Z       
;;       V:::::V V:::::V    C:::::C                  Z:::::Z        
;;        V:::::V:::::V     C:::::C                 Z:::::Z         
;;         V:::::::::V       C:::::C       CCCCCCZZZ:::::Z     ZZZZZ
;;          V:::::::V         C:::::CCCCCCCC::::CZ::::::ZZZZZZZZ:::Z
;;           V:::::V           CC:::::::::::::::CZ:::::::::::::::::Z
;;            V:::V              CCC::::::::::::CZ:::::::::::::::::Z
;;             VVV                  CCCCCCCCCCCCCZZZZZZZZZZZZZZZZZZZ


;; -----------------------------------------------------------------------------
;; Flattening / Vectorizing
;; -----------------------------------------------------------------------------


;; TODO - would there ever be any quoted backticks in css val?
(defn str+ [s]
  (if (str/index-of s "`")
    (-> s
        (str/replace schemas/css-custom-property-re
                     "var(--$1)")
        (str/replace schemas/runtime-var-re
                     "var(--_$1)"))
    s))


(defn as-str [x]
  (str (if (or (keyword? x) (symbol? x)) (name x) x)))

(defn hydrated-css-var-fallback [s]
  (when s
    (str ", "
         (if (str/starts-with? s "$")
           (str "var(--" (subs s 1) ")")
           s))))

(defn hydrated-css-var-with-fallbacks [s]
  (let [[a b c]
        (take 3 (str/split s #"\|\|"))]
    (str "var(--"
         (subs a 1)
         (hydrated-css-var-fallback b)
         (hydrated-css-var-fallback c)
         ")")))

(defn- split-outside-strings+parens
  "Like `str/split` on the single char `c`, but leaves any `c` inside a quoted
   string or parens alone, so \"url('data:...')\" stays in one piece."
  [s c]
  (cond
    ;; most values have no `c` at all
    (not (str/index-of s c))
    [s]

    (not (re-find #"[\"'(]" s))
    (str/split s (re-pattern (str "\\" c)))

    :else
    (loop [chars (seq s) depth 0 q nil cur [] out []]
      (if-let [[ch & more] chars]
        (cond
          q                            (recur more depth (when-not (= ch q) q) (conj cur ch) out)
          (contains? #{\" \'} ch)      (recur more depth ch (conj cur ch) out)
          (= ch \()                    (recur more (inc depth) q (conj cur ch) out)
          (= ch \))                    (recur more (dec depth) q (conj cur ch) out)
          (and (zero? depth) (= ch c)) (recur more depth q [] (conj out (apply str cur)))
          :else                        (recur more depth q (conj cur ch) out))
        ;; drop trailing empty strings, as str/split does
        (->> (conj out (apply str cur))
             reverse
             (drop-while empty?)
             reverse
             vec)))))

(defn- hydrated-css-var* [s]
  (let [css-comma-separated-coll
        (-> s
            (str/replace #"\|\|" "____*DOUBLE-BAR*____")
            (split-outside-strings+parens \|)
            (->> (map #(str/replace % #"____\*DOUBLE-BAR\*____" "||"))))

        ret
        (->> css-comma-separated-coll
             (map
              (fn [s]
                (map #(if (str/starts-with? % "$")
                        (hydrated-css-var-with-fallbacks %)
                        %)
                     (split-outside-strings+parens s \:))))
             (map #(str/join " " %))
             (str/join ", "))]
    ret))

(defn hydrated-css-var [s]
  (if (and (not (str/index-of s "|"))
           (not (str/index-of s ":"))
           (not (str/index-of s "$"))
           (not (str/index-of s "____*DOUBLE-BAR*____")))
    ;; Most values have nothing to split or hydrate, and would come back
    ;; unchanged.
    s
    (hydrated-css-var* s)))

(defn runtime-vars-hydrated [v]
  (let [runtime-vars-hydrated (str+ v)
        ret                   (hydrated-css-var runtime-vars-hydrated)]
    ret))


;; Should this be multi-arity so we can do `(hydrated-val :1px:solid:red)` ?
(defn- shorthand-values-expanded
  "Replaces each token of `v` that is a shorthand value in `enums` with its
   full value. Tokens are separated by whitespace, `:`, `|` or `,`, so
   \"t:l\" becomes \"top:left\" for background-position."
  [enums v]
  (str/replace v #"[^\s:|,]+" #(get enums % %)))

(defn hydrated-val
  "For hydrating values that are potentially shorthand or cssvars."
  [p v]
  (let [v     (as-str v)
        enums (get-in terse/shorthand-syntax [:enums (as-str p)])]
    (runtime-vars-hydrated (if enums
                             (shorthand-values-expanded enums v)
                             v))))


(defn hydrated-prop
  [s]
  (let [m terse/shorthand-syntax]
    (if (and (not (str/index-of s "-"))
             (<= (count s) (:max-shorthand-len m)))
      (or (get-in m [1 s])
          (get-in m [2 s])
          (get-in m [3 s])
          s)
      s)))

(defn- unknown-breakpoint-warning [prop]
  (report/report!
   {:jcss.report/type  :unknown-breakpoint
    :jcss.report/level :warning
    :breakpoint        prop
    :known             (->> media
                            keys
                            (mapv #(->> %
                                        as-str
                                        (str "media/")
                                        keyword))
                            sort
                            vec)
    :outcome           :fallback}))

(defn hydrated-prop2 [prop]
  (if (schemas/valid? ::schemas/breakpoint prop)
    (if-let [m (get media
                    (keyword
                     (as-str (if (string? prop)
                               (keyword prop)
                               prop))))]
      (m->hydrated-mq m)
      (do (unknown-breakpoint-warning prop)
          "@media not all"))
    (or (some-> prop (when-> nameable?) name hydrated-prop)
        prop)))

(defn- hydrate-vector-values [prop v]
  (cond
    (schemas/valid? ::schemas/vector-of-scalars v)
    [prop (str/join ", " (map as-str v))]))

(defn hydrate-vectors-containing-css-value-vectors
  "For hydrating values represented as nested vectors.
   ```clojure
   [:box-shadow  [[:2px (calc '(+ :2px :3px)) 0 (oklch :30% 0.3 44 0.8)]
                  [:2px :4px 0 :blue]]]
   ; =>
   [:box-shadow
    [\"2px calc((2px + 3px)) 0 oklch(30% 0.3 44 / 0.8)\"
     \"2px 4px 0 blue\"]]
   ```"
  [x]
  (if-let [[prop v] (some-> x
                            (when-> vector?)
                            (when-> #(= (count %) 2)))]
    (if (and (or (string? prop) (keyword? prop))
             (schemas/valid? ::schemas/vector-containing-css-value-vectors v))
      (let [full-prop (hydrated-prop (as-str prop))]
        [prop
         (mapv #(if (vector? %)
                  (let [children->strs
                        (mapv (fn [x] (hydrated-val full-prop x)) %)]
                    (str/join " " children->strs))
                  %)
               v)])
      x)
    x))


(defn hydrate-layered-values [x]
  (if-let [[prop v] (some-> x
                            (when-> vector?)
                            (when-> #(= (count %) 2)))]
    (if (and (or (string? prop) (keyword? prop))
             (vector? v))
      (or (hydrate-vector-values prop v)
          x)
      x)
    x))

(defn- cssfn? [x]
  (schemas/valid? ::schemas/cssfn x))

(defn- wrapped-in-parens?
  "True if `s` is a single group in parens, such as \"(1px + 2px)\". False
   for \"(1px) + (2px)\", whose first paren closes before the end."
  [s]
  (and (str/starts-with? s "(")
       (loop [i 0 depth 0]
         (if (= i (count s))
           false
           (let [depth (case (nth s i) \( (inc depth) \) (dec depth) depth)]
             (if (zero? depth)
               (= i (dec (count s)))
               (recur (inc i) depth)))))))

(defn- cssfn-arg [x]
  (if (vector? x)
    (str/join " " (mapv cssfn-arg x))
    (-> x as-str symbol)))

(defn hydrated-cssfn
  "For hydrating values represented as nested vectors. Functions whose args do
   not follow the default comma-separated syntax are listed, with their
   syntax, in `jcss.data/cssfn-syntax`.

   ```clojure
   ;; arithmetic functions like calc, clamp, min, max convert to infix
   '(calc (+ :2px :3px))
   ; =>
   \"calc(2px + 3px)\"

   ;; Most css fns use comma-separated values, but some of those values are
   ;; space-separated
   '(linear-gradient :45deg [:red :15%] [:white :33% :66%] :green)
   =>
   \"linear-gradient-walk(45deg, red 15%, white 33%, green)\"

   ;; Filter functions don't use comma separated vals!
   '(drop-shadow [:4px :2px :3px :black])
   ; =>
   \"drop-shadow(4px 2px 3px black)\"
   ```"
  [x]
  (if (cssfn? x)
    (let [[cssfn-sym & args]        x
          {:keys [kind channels]} (get jcss.data/cssfn-syntax cssfn-sym)]
      (case kind
        ;; Built with str/join rather than pr-str, so that a bound
        ;; *print-length* cannot cut the result short.
        :infix
        (str "(" (str/join (str " " cssfn-sym " ") (map cssfn-arg args)) ")")

        ;; Takes a single arg. An arithmetic arg like '(+ 1 3) is already
        ;; wrapped in "()", anything else gets wrapped here.
        :expression
        (let [arg (str (cssfn-arg (first args)))]
          (if (wrapped-in-parens? arg)
            (str cssfn-sym arg)
            (str cssfn-sym "(" arg ")")))

        :space
        (let [args (mapv cssfn-arg args)
              args (if (and channels
                            (= (count args) (inc channels))
                            (not-any? #{'/ 'from} args))
                     (conj (pop args) '/ (peek args))
                     args)]
          (str cssfn-sym "(" (str/join " " args) ")"))

        (str cssfn-sym "(" (str/join ", " (mapv cssfn-arg args)) ")"))

      #_(if-let [f (resolve-css-fn cssfn-sym)]
          (apply f args)
          #_(cond
              ;; TODO - which other fn need this kind of walk?
              ;; box-shadow? text-shadow?
              (= f #'kushi.cssfn/css-linear-gradient)
              (apply f (walk/postwalk (partial linear-gradient-walk fallback) args))
              :else
              (apply f args))
          (apply kushi.cssfn/css-fn
                 (mapv (partial hydrated-val nil) x))))
    x))

(defn dequote-cssfn
  "Removes a quote, so '(max :1px '(calc ...)) and '(max :1px ':a) work as
   if the inner quote were not there."
  [x]
  (if (and (seq? x)
           (= 2 (count x))
           (= 'quote (first x)))
    (second x)
    x))

(defn kw->cssvar [x]
  (when (keyword? x)
    (let [s (name x)]
      ;; Most keywords are not css vars. Checking for the $ first skips the
      ;; regex for them.
      (when (str/starts-with? s "$")
        (re-find #"^\$\S+" s)))))

(defn hydrated-css-var2 [x]
  (or (some->> x kw->cssvar hydrated-css-var)
      x))

(defn- selector-sort-key
  "A nested selector with its whitespace collapsed, so its sort position does
   not depend on how a multi-line selector is indented."
  [k]
  (str/replace (as-str k) #"\s+" " "))

(defn- sort-by-key
  "Like `(sort-by keyfn coll)`, but calls `keyfn` once per item rather than
   twice per comparison. Gives the same order, since both sorts are stable
   and compare the same keys."
  [keyfn coll]
  (if (next coll)
    (->> coll
         (mapv (fn [x] [(keyfn x) x]))
         (sort-by first)
         (map second))
    (sort-by keyfn coll)))

(defn- lvfha-rank
  "The position of a selector's leading :link, :visited, :focus, :hover or
   :active pseudo-class in LVFHA order, e.g. 4 for \"&:hover:not(.a)\". For a
   selector list, the earliest one, so \"&:active, &:focus\" ranks as :focus
   and stays before :hover."
  [k]
  (some->> (split-outside-strings+parens (as-str k) \,)
           (keep #(some->> (re-find schemas/lvfha-selector-re (str/trim %))
                           second
                           (str "&:")
                           (get jcss.data/lvfha-pseudos-order-strs)))
           seq
           (apply min)))

(defn- sorted-lvfha [coll]
  (into []
        (sort-by-key (comp (juxt lvfha-rank selector-sort-key) first)
                     coll)))

(defn- keyframe-offset
  "Returns the timeline offset of a keyframe selector such as \"from\", \"to\",
   or \"50%\", or nil if `s` is not one."
  [s]
  (case s
    "from" 0
    "to"   100
    (some-> (re-find #"^(\d+(?:\.\d+)?)%$" s) second parse-double)))

(defn- sorted-other
  "Sorts keyframe selectors by timeline offset, and everything else by name.
   Keyframe selectors come first, though the two never mix in practice."
  [coll]
  (into []
        (sort-by-key #(let [k (as-str (first %))]
                        (if-let [offset (keyframe-offset k)]
                          [0 offset]
                          [1 k]))
                     coll)))

(defn- sorted-nested [coll]
  (into []
        (sort-by-key (comp selector-sort-key first)
                     coll)))

(defn- sorted-mqs [coll]
  (sort-by-key (fn [[k]]
                 (first
                  (keep-indexed (fn [i x] (when (= x k) i))
                                @hydrated-breakpoints)))
               coll))

(defn- with-ordered-bits [x]
  (or (and (vec-of-vecs? x)
           (more-than-one? x)
           (let [coll
                 (schemas/parse ::schemas/vectorized-style-map-with-reorderables x)

                 {:keys [other nested supports lvfha media]}
                 (reduce (fn [m [k x]]
                           (assoc m k (-> m k (conj x))))
                         {:other    []
                          :nested   []
                          :supports []
                          :lvfha    []
                          :media    []}
                         coll)

                 ret
                 (into []
                       (concat (some-> other seq sorted-other)
                               (some-> nested seq sorted-nested)
                               (some-> lvfha seq sorted-lvfha)
                               (some-> media seq sorted-mqs)
                               supports))]
             x
             ret))
      x))

(defn hydrated-stacks [flattened-to-vecs]
  (->> flattened-to-vecs
       ;;  (prewalk hydrated-stacks3)
       distinct
       vec
       (postwalk with-ordered-bits)))


(defn- pre-hydrated
  "This is for dealing with values that might be:
   - css vars like `$foo||10px`
   - css functions like `'(calc (+ 2px 3px))`
   - vectors (css comma separated values like `Arial, Helvetica, sans-serif`)
   - vectors of vectors (layered box-shadows)
   
   Each of the above needs to be handled in the order of the ->> macro."
  [coll]
  ;; TODO - maybe use cond-> and do index-of on each to save time - do perf test
  ;;      - Or maybe on initial postwalk you can collect instances and skip
  (->> coll
       ;; ":$"
       (postwalk hydrated-css-var2) ;; Could this one be done at later stage?
       ;; ":$"
       (prewalk dequote-cssfn)
       (postwalk hydrated-cssfn)
       (postwalk hydrate-vectors-containing-css-value-vectors)
       (postwalk hydrate-layered-values)))

(defn- hydrate-css-prop+val [x]
  (if (map-entry? x)
    (let [[prop val] x
          hp         (hydrated-prop2 prop)
          val        (if (map? val)
                       val
                       (hydrated-val hp val))]
      [hp val])
    x))

;; -----------------------------------------------------------------------------
;; ## Fast pipeline
;; -----------------------------------------------------------------------------

;; `pre-hydrated-perf` does what `pre-hydrated` and then
;; `(postwalk hydrate-css-prop+val)` do, in 2 walks instead of 6. It calls the
;; same fns in the same order, so a change to one of them reaches both
;; pipelines. A change to the order of the passes in `pre-hydrated` has to be
;; made here too. test/hydration_diff_test.cljc checks that the two agree.

(defn- walk-down-up
  "Does `(->> form (prewalk down) (postwalk up))` in one walk. `down` is
   applied to each node on the way down, before its children are walked, and
   `up` on the way back up."
  [down up form]
  (walk/walk (partial walk-down-up down up) up (down form)))

(defn- dequoted-cssfn
  "Pass 2 of `pre-hydrated`, for one node. Only a seq can be a quoted css
   fn, so the schema check is skipped for anything else."
  [x]
  (if (seq? x) (dequote-cssfn x) x))

(defn- hydrated-css-var+cssfn
  "Passes 1 and 3 of `pre-hydrated`, for one node. Pass 1 only changes
   keywords, and pass 3 only seqs, so each one's schema check is skipped for
   anything else."
  [x]
  (cond (keyword? x) (hydrated-css-var2 x)
        (seq? x)     (hydrated-cssfn x)
        :else        x))

(defn- hydrated-css-var+cssfn+vectors
  "Passes 1, 3 and 4 of `pre-hydrated`, for one node."
  [x]
  (hydrate-vectors-containing-css-value-vectors (hydrated-css-var+cssfn x)))

(defn- hydrated-walk-1
  "Passes 1 to 4 of `pre-hydrated`, in one walk. Pass 2 dequotes on the way
   down. Passes 1, 3 and 4 run on the way up.

   Pass 4 is skipped inside a css fn. In `pre-hydrated`, pass 3 has turned
   each css fn, with everything in it, into a string before pass 4 runs, so
   pass 4 never sees inside one. Running it there would change output, e.g.
   '(foo [:x [[:1px:2px :b]]]) would give foo(x 1px 2px b) instead of
   foo(x 1px:2px b)."
  [form]
  (let [x (dequoted-cssfn form)]
    (if (and (seq? x) (cssfn? x))
      (walk/walk (partial walk-down-up dequoted-cssfn hydrated-css-var+cssfn)
                 hydrated-css-var+cssfn
                 x)
      (walk/walk hydrated-walk-1 hydrated-css-var+cssfn+vectors x))))

(defn- hydrated-layered-values+css-prop+val
  "Pass 5 of `pre-hydrated`, then `hydrate-css-prop+val`, for one node.

   Pass 5 returns a plain vector for a map entry it changes. In
   `pre-hydrated` that vector goes back into its map, and is a map entry
   again by the time `hydrate-css-prop+val` walks the map. Here it is turned
   back into a map entry, since `hydrate-css-prop+val` only works on those."
  [x]
  (let [y (hydrate-layered-values x)]
    (hydrate-css-prop+val
     (if (and (map-entry? x) (not (identical? x y)))
       (first {(nth y 0) (nth y 1)})
       y))))

(defn- pre-hydrated-perf
  "Same output as
   `(->> coll pre-hydrated (postwalk hydrate-css-prop+val))`, in 2 walks.

   Walk 1 is passes 1 to 4, see `hydrated-walk-1`. Pass 2 dequotes top-down,
   so it runs on the way down. Passes 1, 3 and 4 run on the way up. Pass 1
   can run after pass 2 because it only changes keywords, which pass 2 never
   looks at.

   Walk 2 is pass 5, then `hydrate-css-prop+val`. Pass 5 cannot join walk 1,
   because it must not change a node before pass 4 has seen that node's
   parent. For example, in {:box-shadow [[:a [:b :c]] [:1px :2px]]} pass 4
   leaves the value alone, because [:a [:b :c]] is not a layer. Then pass 5
   turns [:a [:b :c]] into [:a \"b, c\"]. If pass 5 ran first, the value
   would look like a list of layers to pass 4."
  [coll]
  (->> coll
       hydrated-walk-1
       (postwalk hydrated-layered-values+css-prop+val)))

(defn- map->vec [v]
  (if (map? v) (into [] v) v))

(defn top-level-maps->vecs
  [vc]
  (some->> vc
           (map #(into [] %))
           (apply concat)
           (apply conj [])
           (postwalk map->vec)))


(defn- normalized-selector
  "Trims each line of a selector that spans lines, such as a selector list
   written one selector per line. Line breaks are kept, so the list prints one
   selector per line."
  [sel]
  (let [s (as-str sel)]
    (if (str/index-of s "\n")
      (-> s str/trim (str/replace #"[ \t]*\n[ \t]*" "\n"))
      s)))

(defn- css-block-str
  "Reduces nested vector representation of css-block into valid, potentially
   nested, serialized css rule block. Does not include outermost curly braces.
  
   Example:
    
   [[\"color\" \"blue\"]
    [\"&>p\" [[\"color\" \"red\"]
              [\"background-color\" \"blue\"]]]
   =>
   \"color: blue;
     &>p {
       color: red;
       background-color: blue;
     }\""
  ([coll]
   (css-block-str coll 2))
  ([coll indent]
   (reduce
    (fn [acc [k v]]
      (let [spc (spaces indent)]
        (str acc
             (if (vector? v)
               (str spc
                    (str/replace (normalized-selector k) "\n" (str "\n" spc))
                    " {\n" (css-block-str v (+ indent 2)) spc "}\n")
               (str spc k ": " v ";\n")))))
    ""
    coll)))


(defn cleaned [coll]
  coll)

(defn- hydrated
  "Hydrates the values in `coll` with the pipeline `*hydration*` names."
  [coll]
  (case *hydration*
    :fast      (pre-hydrated-perf coll)
    :reference (->> coll
                    pre-hydrated
                    (postwalk hydrate-css-prop+val))))

(defn css-block* [x]
  (if (string? x)
    x
    (let [grouped-css-declarations
          (->> x
               cleaned
               hydrated
               vector
               top-level-maps->vecs
               hydrated-stacks)]
      (str "{\n" (css-block-str grouped-css-declarations) "}"))))



;;                AAA               PPPPPPPPPPPPPPPPP   IIIIIIIIII
;;               A:::A              P::::::::::::::::P  I::::::::I
;;              A:::::A             P::::::PPPPPP:::::P I::::::::I
;;             A:::::::A            PP:::::P     P:::::PII::::::II
;;            A:::::::::A             P::::P     P:::::P  I::::I  
;;           A:::::A:::::A            P::::P     P:::::P  I::::I  
;;          A:::::A A:::::A           P::::PPPPPP:::::P   I::::I  
;;         A:::::A   A:::::A          P:::::::::::::PP    I::::I  
;;        A:::::A     A:::::A         P::::PPPPPPPPP      I::::I  
;;       A:::::AAAAAAAAA:::::A        P::::P              I::::I  
;;      A:::::::::::::::::::::A       P::::P              I::::I  
;;     A:::::AAAAAAAAAAAAA:::::A      P::::P              I::::I  
;;    A:::::A             A:::::A   PP::::::PP          II::::::II
;;   A:::::A               A:::::A  P::::::::P          I::::::::I
;;  A:::::A                 A:::::A P::::::::P          I::::::::I
;; AAAAAAA                   AAAAAAAPPPPPPPPPP          IIIIIIIIII
;; -----------------------------------------------------------------------------
;; Public API
;; -----------------------------------------------------------------------------




(defn- xml-escaped
  "Escapes `s` for use as XML text, or as an attribute value in single
   quotes."
  [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "'" "&#39;")))

(defn- svg-attr-value [v]
  (if (or (keyword? v) (symbol? v)) (name v) v))

(defn- hiccup->svg-str
  "Serializes a hiccup form, such as [:path {:d \"M0 0\"}], to an SVG string.
   Strings and numbers are text. nil is skipped, and a seq is spliced in, so
   `for` works for repeated children."
  [x]
  (cond
    (vector? x)
    (let [[tag & more] x
          [attrs children] (if (map? (first more))
                             [(first more) (rest more)]
                             [nil more])
          tag     (name tag)
          attrs   (str/join (for [[k v] attrs
                                  :when (and (some? v) (not (false? v)))]
                              (str " " (name k) "='"
                                   (xml-escaped (svg-attr-value v)) "'")))
          content (str/join (map hiccup->svg-str children))]
      (if (str/blank? content)
        (str "<" tag attrs "/>")
        (str "<" tag attrs ">" content "</" tag ">")))

    (seq? x)    (str/join (map hiccup->svg-str x))
    (nil? x)    ""
    :else       (xml-escaped x)))

(defn svg-data-url
  "Returns a CSS url() value, a data URL of the SVG described by `hiccup`.

   Adds xmlns to the root <svg> when it is missing, since a data URL SVG
   needs it. Attribute values are single-quoted. Only the chars a data URL
   requires are percent-encoded: `%`, `#` (which would start a fragment, e.g.
   in fill='#fff'), `\"` (the url() quote) and line breaks. `<` and `>` are
   left as is, so the output stays readable.

   Example:
   (svg-data-url [:svg {:viewBox \"0 0 10 6\"}
                  [:path {:d \"M0 0h10L5 6z\" :fill \"#161f27\"}]])
   => url(\"data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 6'><path d='M0 0h10L5 6z' fill='%23161f27'/></svg>\")"
  [hiccup]
  (let [[tag & more] hiccup
        [attrs children] (if (map? (first more))
                           [(first more) (rest more)]
                           [nil more])
        root  (if (and (= "svg" (name tag))
                       (not (contains? attrs :xmlns))
                       (not (contains? attrs "xmlns")))
                (into [tag (merge {:xmlns "http://www.w3.org/2000/svg"} attrs)]
                      children)
                hiccup)]
    (str "url(\"data:image/svg+xml,"
         (-> (hiccup->svg-str root)
             (str/replace "%" "%25")
             (str/replace "#" "%23")
             (str/replace "\"" "%22")
             (str/replace #"\r?\n" "%0A"))
         "\")")))

(defn css-comment [comment]
  (when-not (-> comment str str/blank?)
    (let [ml?     (util/multi-line-str? comment)
          pad     (if ml? "\n" " ")
          comment (if ml? (util/str-ml comment) comment)]
      (str "/*" pad comment pad "*/\n"))))

(defn- css-ruleset-str [sel css-block-str]
  (str (some-> sel normalized-selector (str " "))
       css-block-str))

(defn rule* [sel m &form opts]
  (try
    (let [&form (resolve-form-meta &form opts)
          k     (some-> &form schemas/css-args-schema-loose-parser :key)]
      (if-not k
        ;; Invalid args, did not even pass a loose args parser, so we have no idea
        ;; what the intention was. Report it as :unrecognized-args, rendered via
        ;; bling.explain/explain-malli. This report should give examples of various
        ;; args profiles.
        (report-unrecognized-args! &form nil)
        (let [k2        (!? 'final-validator-key
                            (or (at-rule-schema-key &form k) k))
              validator (get schemas/css-sig-validator k2)]
          (if-not validator

            ;; Warn if loose -> strict validation schemas or logic is broken.
            ;; This is more a development warning, should not ever surface to user.
            (report/report! {:jcss.report/type  :missing-validator
                             :jcss.report/level :internal
                             :form              &form
                             :schema            k2})

            ;; Validator was found, validate and clean args
            (let [valid? (validator &form)
                  {:keys [new-style-map]
                   :as   bad}
                  (when-not valid?
                    ;; TODO - Add entries for other bad types if necessary
                    (bad-entries k2 &form))]

              ;; If not valid, report it
              (when-not valid?
                (report-schema-mismatch! {:k2      k2
                                          :form    &form
                                          :bad     bad
                                          :outcome :stripped}))

              ;; Normalize existing valid args, or new (cleaned) args into
              ;; a map based on the profile, dispatch to implementation.
              (let [{:keys [css-body]
                     :as   m}
                    (assoc {:sel      sel
                            :css-body (or new-style-map (? m))}
                           :&form
                           &form)]
                (css-ruleset-str sel (css-block* css-body))))))))
    (catch
     #?(:cljs js/Object :clj Throwable)
     err
      (do
        (print err)
        (fireworks.messaging/caught-exception
         err
         {:value  &form
          :type   :error
          :form   &form
          ;; :form   (:quoted-fw-form err-opts)
          ;; :header (or (some-> err-opts :header)
          ;;             (some-> err-opts :fw-fnsym))
          :line   (-> &form meta :line)
          :column (-> &form meta :column)
          :file   (str *ns*)
          :regex  #"^jcss\."})))))



(defn- ruleset*
  "Returns a serialized css ruleset, with selector and potentially nested css
   block. Invalid style map entries are reported and stripped.

   `opts` controls how the call is labeled in the validation report, see
   `at-keyframes`. Defaults to labeling the call as `jcss.api/rule`."
  [sel m {:keys [form fq-fn-sym]}]
  (let [sel             (as-str sel)
        validation-form (list 'rule sel m)
        m               (if (or (not validate?)
                                (schemas/valid? ::schemas/ruleset validation-form))
                          m
                          (cleaned-map
                           {:m              m
                            :id-name        sel
                            :id-kind        :selector
                            :form           (or form validation-form)
                            :fq-fn-sym      (or fq-fn-sym 'jcss.api/rule)
                            :name-validator (m/validator ::schemas/css-selector)}))]
    (css-ruleset-str sel (css-block* m))))

(defn rule
  "Deprecated. Use `css` instead, e.g. (css \".foo\" {:color :red}).

   Accepts a selector and a style-map. Returns a serialized css ruleset."
  {:deprecated true}
  ([sel m]
   (ruleset* sel m nil))
  ([sel m opts]
   (ruleset* sel m opts)))


#_(defn ^:public rule
    {:examples []}
    [s m]
    (let [form
          (list 'rule s m)

          m
          (if (or (not validate?)
                  (m/validate ::schemas/ruleset form))
            m
            (let [bad-keys
                  (invalid-map-keys m schemas/keyframe-name-validator)

                  m
                  (->> bad-keys (apply dissoc m))

                  evicted-entries-from-nested-maps
                  (volatile! [])

                  m
                  (reduce-kv
                   (fn [m k v]
                     (assoc
                      m
                      k
                      (let [{:keys [result evicted]}
                            (with-invalid-style-map-entries-removed v)]
                        (vswap! evicted-entries-from-nested-maps
                                into
                                evicted)
                        result)))
                   {}
                   m)

                  padding-left
                  (if display-emojis? nil nil)

                  margin-inline-start
                  (if display-emojis? 3 3)]
              (callout
               {:type          :warning
                :label         "Malli Schema Error"
                :label-theme   :tab
                :padding-top   2
                :border-weight :normal
                :border-shape  :round
                :border-style  :double
                :padding-left  padding-left}
               (bling
                [:p.italic (str (when display-emojis? "💥 ")
                                "Invalid args to " (hifi 'jcss.api/at-keyframes))]
                [:p (hifi form {:margin-inline-start margin-inline-start})]

                (invalid-values-section
                 {:coll                  @evicted-entries-from-nested-maps
                  :label                 "Invalid style map entries:"
                  :examples-values-label "All entries must satisfy one of:"
                  :humanized-examples    map-entry-specs
                  :margin-inline-start   margin-inline-start
                  :additional-notes      (when (< 1 (count @evicted-entries-from-nested-maps))
                                           (bling [:p
                                                   [:br]
                                                   [:br]
                                                   [:italic (indented-str margin-inline-start "Some of the bad entries above may be nested.")]]))})
                [:br]
                [:br]
                [:p
                 (str (when display-emojis? "👻 ")
                      "All invalid values will be stripped.")]))
              m))]
      (str "@keyframes " s " "
           (css-ruleset-str nil (css-block* m)))))



(defmacro ^:public ?css-rule
  "Returns a serialized css ruleset, with selector and potentially nested css
   block."
  [sel & args]

  ;; TODO - cannot use css-rule, go down to lower level
  ;; (print-css (css-rule sel args &form &env))
  )

(defmacro ^:public at [] (meta &form))

(declare layer-arg css)

(defn- write-stylesheet! [path s]
  #?(:cljs    (js/console.warn
               (str "jcss.api/stylesheet: :out is not supported in ClojureScript, "
                    "so " path " was not written."))
     :default (spit path (str s "\n"))))

(defn stylesheet
  "Returns a serialized stylesheet, built from `args`, in order.

   Each arg is a string, such as the return value of `css` or `css-comment`,
   or a vector of args to `css`, such as [sel m]. Rulesets are separated by a
   blank line. A comment sits directly above the arg that follows it. nil args,
   such as a `css` call that was reported and returned nil, are skipped.

   The first arg may be a map of options:
   :out  A file path. The stylesheet is also written to this file. Not
         supported in ClojureScript.

   Example:
   (stylesheet {:out \"public/css/main.css\"}
               (css-comment \"Base styles\")
               [\"body\" {:margin 0}]
               [\".foo\" {:color :red}]
               [\"@keyframes fade\" {:from {:opacity 0}}])"
  [& args]
  (let [[opts args] (if (map? (first args))
                      [(first args) (rest args)]
                      [nil args])
        parts       (vec (keep layer-arg args))
        ;; One `apply str` builds the result in a single buffer on every
        ;; platform. Concatenating in a reduce would copy the stylesheet so far
        ;; once per item, which grows with the square of its size.
        s           (apply str
                           (first parts)
                           (mapcat (fn [prev x]
                                     [(if (str/ends-with? prev "*/\n") "" "\n\n") x])
                                   parts
                                   (rest parts)))]
    (some-> opts :out (write-stylesheet! s))
    s))

(defn- layer-arg
  "A string as is, or a vector applied to `css`, e.g. [sel m] => (css sel m)."
  [x]
  (cond
    (string? x) x
    (vector? x) (apply css x)))

(defn- join+indent-strings [indent coll]
  (str/join (str "\n" indent)
            (str/split
             (str/join "\n" coll)
             #"\n")))

(defn double-quoted-string [x]
  (and (string? x)
       (str/starts-with? x "\"")
       (str/ends-with? x "\"")))

(defn maybe-wrap-in-double-quotes [s]
  (when (and (string? s)
             (not (double-quoted-string s)))
    (str "\"" s "\"")))

(defn- wrap-strings-in-cssfns [x]
  (if-let [css-fn (some-> x
                          (when-> seq?)
                          first
                          (when-> #(contains? #{'local 'url 'format} %)))]
    (if-let [s (some-> x
                       second
                       (when-> #(not (double-quoted-string %))))]
      (list css-fn (str "\"" s "\""))
      x)
    x))

(defn- wrap-font-face-string-values [k v]
  (cond (and (contains? #{"font-family" :font-family "content" :content} k)
             (string? v)
             (not (double-quoted-string v)))
        (str "\"" v "\"")

        :else
        (postwalk wrap-strings-in-cssfns v)))



;;;                AAA         TTTTTTTTTTTTTTTTTTTTTTT                 
;;;               A:::A        T:::::::::::::::::::::T                 
;;;              A:::::A       T:::::::::::::::::::::T                 
;;;             A:::::::A      T:::::TT:::::::TT:::::T                 
;;;            A:::::::::A     TTTTTT  T:::::T  TTTTTT                 
;;;           A:::::A:::::A            T:::::T                         
;;;          A:::::A A:::::A           T:::::T                         
;;;         A:::::A   A:::::A          T:::::T         --------------- 
;;;        A:::::A     A:::::A         T:::::T         -:::::::::::::- 
;;;       A:::::AAAAAAAAA:::::A        T:::::T         --------------- 
;;;      A:::::::::::::::::::::A       T:::::T                         
;;;     A:::::AAAAAAAAAAAAA:::::A      T:::::T                         
;;;    A:::::A             A:::::A   TT:::::::TT                       
;;;   A:::::A               A:::::A  T:::::::::T                       
;;;  A:::::A                 A:::::A T:::::::::T                       
;;; AAAAAAA                   AAAAAAATTTTTTTTTTT                       


;; -----------------------------------------------------------------------------
;; Statement at-rules
;; -----------------------------------------------------------------------------


(defn- statement-at-rule*
  "Shared implementation of the statement at-rule fns, such as `at-import`,
   which take a single prelude and no block. See `at-keyframes` for `opts`.

   An invalid prelude is reported and nil is returned.

   Config:
   - `:sym`            The public fn symbol, e.g. 'at-import.
   - `:prelude-kind`   The key under `:invalid` for an invalid prelude.
   - `:prelude-valid?` Fn of the prelude.
   - `:prelude-fn`     Optional fn of a valid prelude, returns the prelude to
                       serialize, e.g. to add double quotes."
  [{:keys [sym prelude-kind prelude-valid? prelude-fn]}
   prelude
   {:keys [form fq-fn-sym]}]
  (let [form (or form (list sym prelude))]
    (if (prelude-valid? prelude)
      (str "@" (subs (name sym) 3) " "
           (cond-> prelude prelude-fn prelude-fn)
           ";")
      (when validate?
        (report/report!
         (with-location
          {:jcss.report/type  :invalid-args
           :jcss.report/level :warning
           :fn                (or fq-fn-sym (symbol "jcss.api" (name sym)))
           :form              form
           :invalid           {prelude-kind [prelude]}
           :outcome           :nil-returned}
          form))))))

(def ^:private at-import-config
  {:sym            'at-import
   :prelude-kind   :import-prelude
   :prelude-valid? (m/validator ::schemas/import-prelude)})

(defn- at-import*
  "Implementation of `at-import`. See `statement-at-rule*`."
  [prelude opts]
  (statement-at-rule* at-import-config prelude opts))

(defn ^:public at-import
  "Returns a serialized @import at-rule.

   [s]
   `s` starts with a quoted url or a url() call. It may be followed by a
   layer, a supports condition, or a media query.

   Returns nil, and reports, if `s` is invalid."
  {:examples [{:desc  "Import a stylesheet"
               :forms '[[(at-import "\"custom.css\"")
                         "@import \"custom.css\";"]]}
              {:desc  "With a media query"
               :forms '[[(at-import "\"fine-print.css\" print")
                         "@import \"fine-print.css\" print;"]]}
              {:desc  "With a cascade layer"
               :forms '[[(at-import "\"theme.css\" layer(utilities)")
                         "@import \"theme.css\" layer(utilities);"]]}
              {:desc  "Import a stylesheet, dispatch from jcss.api/css"
               :forms '[[(css "@import url(\"custom.css\")")
                         "@import url(\"custom.css\");"]]}]}
  [s]
  (at-import* s nil))


(def ^:private at-namespace-config
  {:sym            'at-namespace
   :prelude-kind   :namespace-prelude
   :prelude-valid? (m/validator ::schemas/namespace-prelude)})

(defn- at-namespace*
  "Implementation of `at-namespace`. See `statement-at-rule*`."
  [prelude opts]
  (statement-at-rule* at-namespace-config prelude opts))

(defn ^:public at-namespace
  "Returns a serialized @namespace at-rule.

   [s]
   `s` is an optional prefix, then a quoted url or a url() call.

   Returns nil, and reports, if `s` is invalid."
  {:examples [{:desc  "Default namespace"
               :forms '[[(at-namespace "url(http://www.w3.org/1999/xhtml)")
                         "@namespace url(http://www.w3.org/1999/xhtml);"]]}
              {:desc  "Prefixed namespace"
               :forms '[[(at-namespace "svg url(http://www.w3.org/2000/svg)")
                         "@namespace svg url(http://www.w3.org/2000/svg);"]]}
              {:desc  "Prefixed namespace, dispatch from jcss.api/css"
               :forms '[[(css "@namespace svg url(http://www.w3.org/2000/svg)")
                         "@namespace svg url(http://www.w3.org/2000/svg);"]]}]}
  [s]
  (at-namespace* s nil))


(def ^:private at-charset-config
  {:sym            'at-charset
   :prelude-kind   :charset
   :prelude-valid? (m/validator ::schemas/charset-name)
   :prelude-fn     #(if (double-quoted-string %) % (str "\"" % "\""))})

(defn- at-charset*
  "Implementation of `at-charset`. See `statement-at-rule*`."
  [prelude opts]
  (statement-at-rule* at-charset-config prelude opts))

(defn ^:public at-charset
  "Returns a serialized @charset at-rule.

   [s]
   `s` is a character encoding name, such as \"utf-8\". It is wrapped in
   double quotes if it is not already.

   Returns nil, and reports, if `s` is invalid."
  {:examples [{:desc  "Declare character encoding"
               :forms '[[(at-charset "utf-8")
                         "@charset \"utf-8\";"]]}
              {:desc  "Declare character encoding, dispatch from jcss.api/css"
               :forms '[[(css "@charset utf-8")
                         "@charset \"utf-8\";"]]}]}
  [s]
  (at-charset* s nil))


;; -----------------------------------------------------------------------------
;; Conditional block at-rules (nestable, wrap other rules)
;; -----------------------------------------------------------------------------

(def ^:private at-layer-name-validator
  (m/validator ::schemas/at-layer-name))

(def ^:private css-selector-validator
  (m/validator ::schemas/css-selector))

(defn- cleaned-ruleset
  "[sel m] with the invalid style map entries of `m` removed, plus the removed
   entries, or nil if `sel` is not a selector or `m` is not a map."
  [[sel m]]
  (when (and (css-selector-validator sel) (map? m))
    (let [{:keys [result evicted]} (with-invalid-style-map-entries-removed m)]
      {:ruleset [(as-str sel) result]
       :evicted evicted})))

(defn- cleaned-block-at-rule-args
  "Sorts the args of a block at-rule into valid and invalid ones.

   A string arg is kept as is. A two-element vector is a [selector style-map]
   ruleset, kept with its invalid style map entries removed. Any other arg,
   such as a map, is invalid.

   Returns {:args <valid args> :invalid-args <invalid args> :rulesets <invalid
   rulesets> :evicted <removed style map entries as [k v] pairs>}."
  [args]
  (reduce
   (fn [acc arg]
     (cond
       (string? arg)
       (update acc :args conj arg)

       (and (vector? arg) (= 2 (count arg)))
       (if-let [{:keys [ruleset evicted]} (cleaned-ruleset arg)]
         (-> acc
             (update :args conj ruleset)
             (update :evicted into evicted))
         (update acc :rulesets conj arg))

       :else
       (update acc :invalid-args conj arg)))
   {:args [] :invalid-args [] :rulesets [] :evicted []}
   args))

(defn- block-at-rule-str
  "Serializes a block at-rule from its prelude and its valid args, which are
   strings and cleaned [sel m] rulesets."
  [at-rule-id prelude args]
  (str at-rule-id
       (some->> prelude (str " "))
       (if (seq args)
         (str " {\n  "
              (->> args
                   (mapv #(if (vector? %)
                            (let [[sel m] %] (css-ruleset-str sel (css-block* m)))
                            %))
                   (join+indent-strings "  "))
              "\n}")
         " {\n}")))


(defn- block-at-rule*
  "Shared implementation of the block at-rule fns, such as `at-layer` and
   `at-media`. See `at-keyframes` for `opts`.

   `s` is the prelude, e.g. a layer name or a media query. Invalid args and
   invalid style map entries are reported and stripped. An invalid prelude is
   reported and nil is returned.

   Config:
   - `:sym`            The public fn symbol, e.g. 'at-layer.
   - `:no-prelude?`    True for an at-rule with no prelude, e.g.
                       @starting-style. `s` is then ignored.
   - `:prelude-kind`   The key under `:invalid` for an invalid prelude.
   - `:prelude-valid?` Fn of the prelude and `statement?`.
   - `:statement-str`  Optional fn of the prelude. When present, a call with no
                       args returns this statement, e.g. \"@layer a, b;\"."
  [{:keys [sym no-prelude? prelude-kind prelude-valid? statement-str]}
   s
   args
   {:keys [form fq-fn-sym]}]
  (let [form           (or form
                           (if no-prelude?
                             (apply list sym args)
                             (apply list sym s args)))
        s              (when-not no-prelude? s)
        statement?     (and statement-str (empty? args))
        prelude-valid? (or no-prelude?
                           (boolean (prelude-valid? s statement?)))

        {:keys [invalid-args rulesets evicted]
         valid-args :args}
        (cleaned-block-at-rule-args args)

        invalid        (cond-> {}
                         (not prelude-valid?) (assoc prelude-kind [s])
                         (seq invalid-args)   (assoc :args invalid-args)
                         (seq rulesets)       (assoc :rulesets rulesets)
                         (seq evicted)        (assoc :style-map-entries evicted))]
    (when (and validate? (seq invalid))
      (report/report!
       (with-location
        {:jcss.report/type  :invalid-args
         :jcss.report/level :warning
         :fn                (or fq-fn-sym (symbol "jcss.api" (name sym)))
         :form              form
         :invalid           invalid
         :outcome           (if prelude-valid? :stripped :nil-returned)}
        form)))
    (when prelude-valid?
      (if statement?
        (statement-str s)
        (block-at-rule-str (str "@" (subs (name sym) 3)) s valid-args)))))

(defn- at-layer-names [s]
  (when (string? s)
    (map str/trim (str/split s #","))))

(def ^:private at-layer-config
  {:sym            'at-layer
   :prelude-kind   :layer-name
   :prelude-valid? (fn [s statement?]
                     (let [names (at-layer-names s)]
                       (and (seq names)
                            (or statement? (= 1 (count names)))
                            (every? at-layer-name-validator names))))
   :statement-str  (fn [s]
                     (str "@layer " (str/join ", " (at-layer-names s)) ";"))})

(defn- at-layer*
  "Implementation of `at-layer`. See `at-keyframes` for `opts`."
  [s args opts]
  (block-at-rule* at-layer-config s args opts))

(defn ^:public at-layer
  "Returns a serialized @layer at-rule.

   [s]
   A @layer statement, which declares one or more layers without rules. `s` is
   a layer name, or several separated by commas.

   [s & args]
   A @layer block. `s` is a single layer name.
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped.

   Returns nil, and reports, if the name is invalid."
  {:examples [{:desc  "Named layer with a rule"
               :forms '[[(at-layer "utilities"
                                   [".padding-sm" {:padding "0.5rem"}])
                         "@layer utilities {
                           .padding-sm {
                             padding: 0.5rem;
                           }
                         }"]]}
              {:desc  "Named layer with multiple rules"
               :forms '[[(at-layer "base"
                                   ["h1" {:font-size "2rem"}]
                                   ["p" {:line-height "1.5"}])
                         "@layer base {
                           h1 {
                             font-size: 2rem;
                           }
                           p {
                             line-height: 1.5;
                           }
                         }"]]}
              {:desc  "Nested layer name"
               :forms '[[(at-layer "framework.layout"
                                   [".grid" {:display :grid}])
                         "@layer framework.layout {
                           .grid {
                             display: grid;
                           }
                         }"]]}
              {:desc  "Statement that declares the layer order"
               :forms '[[(at-layer "reset, base, utilities")
                         "@layer reset, base, utilities;"]]}
              {:desc  "Named layer with a rule, dispatch from jcss.api/css"
               :forms '[[(css "@layer utilities"
                              [".padding-sm" {:padding "0.5rem"}])
                         "@layer utilities {
                           .padding-sm {
                             padding: 0.5rem;
                           }
                         }"]]}]}
  [s & args]
  (at-layer* s args nil))

(def ^:private media-query-validator
  (m/validator ::schemas/media-query))

(def ^:private at-media-config
  {:sym            'at-media
   :prelude-kind   :media-query
   :prelude-valid? (fn [s _] (media-query-validator s))})

(defn- at-media*
  "Implementation of `at-media`. See `at-keyframes` for `opts`."
  [s args opts]
  (block-at-rule* at-media-config s args opts))

(defn ^:public at-media
  "Returns a serialized @media at-rule.

   [s & args]
   `s` is a media query, such as \"print\" or \"(min-width: 768px)\".
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped.

   Returns nil, and reports, if the media query is invalid."
  {:examples [{:desc  "With a min-width media query"
               :forms '[[(at-media "(min-width: 768px)"
                                   [".container" {:max-width "720px"}])
                         "@media (min-width: 768px) {
                           .container {
                             max-width: 720px;
                           }
                         }"]]}
              {:desc  "With a print media type"
               :forms '[[(at-media "print"
                                   ["body" {:font-size "10pt"}])
                         "@media print {
                           body {
                             font-size: 10pt;
                           }
                         }"]]}
              {:desc  "With prefers-color-scheme"
               :forms '[[(at-media "(prefers-color-scheme: dark)"
                                   [":root" {:--bg "#1a1a1a" :--text "white"}])
                         "@media (prefers-color-scheme: dark) {
                           :root {
                             --bg: #1a1a1a;
                             --text: white;
                           }
                         }"]]}
              {:desc  "With multiple rules"
               :forms '[[(at-media "screen and (max-width: 600px)"
                                   ["h1" {:font-size "1.5rem"}]
                                   ["p" {:margin 0}])
                         "@media screen and (max-width: 600px) {
                           h1 {
                             font-size: 1.5rem;
                           }
                           p {
                             margin: 0;
                           }
                         }"]]}
              {:desc  "With a min-width media query, dispatch from jcss.api/css"
               :forms '[[(css "@media (min-width: 768px)"
                              [".container" {:max-width "720px"}])
                         "@media (min-width: 768px) {
                           .container {
                             max-width: 720px;
                           }
                         }"]]}]}
  [s & args]
  (at-media* s args nil))


(def ^:private supports-condition-validator
  (m/validator ::schemas/supports-condition))

(def ^:private at-supports-config
  {:sym            'at-supports
   :prelude-kind   :supports-condition
   :prelude-valid? (fn [s _] (supports-condition-validator s))})

(defn- at-supports*
  "Implementation of `at-supports`. See `at-keyframes` for `opts`."
  [s args opts]
  (block-at-rule* at-supports-config s args opts))

(defn ^:public at-supports
  "Returns a serialized @supports at-rule.

   [s & args]
   `s` is a supports condition, such as \"(display: flex)\".
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped.

   Returns nil, and reports, if the condition is invalid."
  {:examples [{:desc  "Basic property support check"
               :forms '[[(at-supports "(display: flex)"
                                      [".flex-container" {:display "flex"}])
                         "@supports (display: flex) {
                           .flex-container {
                             display: flex;
                           }
                         }"]]}
              {:desc  "With the not operator"
               :forms '[[(at-supports "not (display: grid)"
                                      [".layout" {:display "flex"}])
                         "@supports not (display: grid) {
                           .layout {
                             display: flex;
                           }
                         }"]]}
              {:desc  "With combined conditions"
               :forms '[[(at-supports "(display: table-cell) and (display: list-item)"
                                      [".cell" {:display "table-cell"}])
                         "@supports (display: table-cell) and (display: list-item) {
                           .cell {
                             display: table-cell;
                           }
                         }"]]}
              {:desc  "With a selector() function"
               :forms '[[(at-supports "selector(:has(a))"
                                      [".card" {:display "grid"}])
                         "@supports selector(:has(a)) {
                           .card {
                             display: grid;
                           }
                         }"]]}
              {:desc  "Basic property support check, dispatch from jcss.api/css"
               :forms '[[(css "@supports (display: flex)"
                              [".flex-container" {:display "flex"}])
                         "@supports (display: flex) {
                           .flex-container {
                             display: flex;
                           }
                         }"]]}]}
  [s & args]
  (at-supports* s args nil))


(def ^:private container-query-validator
  (m/validator ::schemas/container-query))

(def ^:private at-container-config
  {:sym            'at-container
   :prelude-kind   :container-query
   :prelude-valid? (fn [s _] (container-query-validator s))})

(defn- at-container*
  "Implementation of `at-container`. See `at-keyframes` for `opts`."
  [s args opts]
  (block-at-rule* at-container-config s args opts))

(defn ^:public at-container
  "Returns a serialized @container at-rule.

   [s & args]
   `s` is a container query, with an optional container name before it, such
   as \"(width > 400px)\" or \"sidebar (width > 400px)\".
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped.

   Returns nil, and reports, if the container query is invalid."
  {:examples [{:desc  "With a <size-query>"
               :forms '[[(at-container "(width > 400px)"
                                       ["h2" {:font-size "1.5em"}])
                         "@container (width > 400px) {
                           h2 {
                             font-size: 1.5em;
                           }
                         }"]]}
              {:desc  "With an optional <container-name>"
               :forms '[[(at-container "tall (height > 30rem)"
                                       ["p" {:line-height 1.6}])
                         "@container tall (height > 30rem) {
                           p {
                             line-height: 1.6;
                           }
                         }"]]}
              {:desc  "With a style query"
               :forms '[[(at-container "card style(--responsive: true)"
                                       [".title" {:font-size "2rem"}])
                         "@container card style(--responsive: true) {
                           .title {
                             font-size: 2rem;
                           }
                         }"]]}
              {:desc  "With a <size-query>, dispatch from jcss.api/css"
               :forms '[[(css "@container (width > 400px)"
                              ["h2" {:font-size "1.5em"}])
                         "@container (width > 400px) {
                           h2 {
                             font-size: 1.5em;
                           }
                         }"]]}]}
  [s & args]
  (at-container* s args nil))

;; -----------------------------------------------------------------------------
;; Descriptor block at-rules (name + declaration map)
;; -----------------------------------------------------------------------------

(defn ^:public at-keyframes
  "Returns a serialized @keyframes at-rule.

   [s m]
   `s` is the @keyframes name. `m` is a map of keyframe names (`:from`, `:to`,
   or percentages) to style maps. Invalid entries are reported and stripped.

   [s m opts]
   Same as above. `opts` controls how the call is labeled in the validation
   report. Used by `jcss.api/css` so the report shows the user's call instead
   of the rebuilt `at-keyframes` form.
   - `:form`      The form to display in the report.
   - `:fq-fn-sym` The fully qualified fn symbol to name in the report."
  {:examples [{:desc  "Simple from/to animation"
               :forms '[[(at-keyframes "slide-in"
                                       {:from {:transform "translateX(0%)"}
                                        :to   {:transform "translateX(100%)"}})
                         "@keyframes slide-in {
                           from {
                             transform: translateX(0%);
                           }
                           to {
                             transform: translateX(100%);
                           }
                         }"]]}
              {:desc  "Simple from/to animation, dispatch from jcss.api/css"
               :forms '[[(css "@keyframes slide-in"
                              {:from {:transform "translateX(0%)"}
                               :to   {:transform "translateX(100%)"}})
                         "@keyframes slide-in {
                           from {
                             transform: translateX(0%);
                           }
                           to {
                             transform: translateX(100%);
                           }
                         }"]]}
              {:desc  "Multi-step percentage animation"
               :forms '[[(at-keyframes "fade-move"
                                       {"0%"   {:opacity 0
                                                :top     "0"}
                                        "50%"  {:opacity 1
                                                :top     "50px"}
                                        "100%" {:opacity 0
                                                :top     "100px"}})
                         "@keyframes fade-move {
                           0% {
                             opacity: 0;
                             top: 0;
                           }
                           50% {
                             opacity: 1;
                             top: 50px;
                           }
                           100% {
                             opacity: 0;
                             top: 100px;
                           }
                         }"]]}]}
  ([s m]
   (at-keyframes s m nil))
  ([s m {:keys [form fq-fn-sym]}]
   (let [validation-form (list 'at-keyframes s m)
         valid?          (or (not validate?)
                             (schemas/valid? ::schemas/at-keyframes validation-form))
         name-valid?     (or valid?
                             (schemas/valid? ::schemas/at-keyframes-name s))
         m               (if valid?
                           m
                           (cleaned-map
                            {:m                           m
                             :id-name                     s
                             :id-kind                     :keyframes-name
                             :form                        (or form validation-form)
                             :fq-fn-sym                   (or fq-fn-sym 'jcss.api/at-keyframes)
                             :name-validator              (m/validator ::schemas/at-keyframes-name)
                             :top-level-map-key-validator schemas/keyframe-name-validator
                             :outcome                     (when-not name-valid?
                                                            :nil-returned)}))]
     ;; @keyframes requires a valid name, so return nil if it is invalid.
     (when name-valid?
       (str "@keyframes " s " "
            (css-ruleset-str nil (css-block* m)))))))


(def ^:private descriptor-validator
  (m/validator ::schemas/css-prop+css-value))

(defn- descriptor-at-rule*
  "Shared implementation of the descriptor at-rule fns, such as
   `at-font-face`, which take an optional prelude and a single map of
   descriptors. See `at-keyframes` for the `:form` and `:fq-fn-sym` opts.

   `prelude` is the text after the at-rule name, e.g. a counter style name.
   `args` must be a single map. Invalid descriptors are reported and stripped.
   An invalid prelude, or args that are not a single map, are reported and nil
   is returned.

   Config:
   - `:sym`            The public fn symbol, e.g. 'at-font-face.
   - `:no-prelude?`    True for an at-rule with no prelude, e.g. @font-face. A
                       prelude is then reported under `:prelude`.
   - `:optional-prelude?` True for an at-rule whose prelude may be nil, e.g.
                       @page.
   - `:prelude-kind`   The key under `:invalid` for an invalid prelude.
   - `:prelude-valid?` Fn of the prelude.
   - `:value-fn`       Optional fn of a descriptor key and value, returns the
                       value to serialize, e.g. to add double quotes."
  [{:keys [sym no-prelude? optional-prelude? prelude-kind prelude-valid? value-fn]}
   prelude
   args
   {:keys [form fq-fn-sym]}]
  (let [form           (or form
                           (apply list sym (if (or no-prelude?
                                                   (and optional-prelude?
                                                        (nil? prelude)))
                                             args
                                             (cons prelude args))))
        prelude-valid? (cond
                         no-prelude?
                         (nil? prelude)

                         (and optional-prelude? (nil? prelude))
                         true

                         :else
                         (boolean (prelude-valid? prelude)))
        m              (first args)
        args-valid?    (and (= 1 (count args)) (map? m))
        ;; Values are validated after `value-fn`, so it can turn a value
        ;; into valid css, e.g. `false` -> "false". Evicted entries keep the
        ;; value the user passed.
        {:keys [prepared evicted]}
        (when args-valid?
          (reduce-kv (fn [acc k v]
                       (let [v2 (cond->> v value-fn (value-fn k))]
                         (if (descriptor-validator [k v2])
                           (update acc :prepared assoc k v2)
                           (update acc :evicted conj [k v]))))
                     {:prepared {} :evicted []}
                     m))
        invalid        (cond-> {}
                         (not prelude-valid?) (assoc (if no-prelude?
                                                       :prelude
                                                       prelude-kind)
                                                     [prelude])
                         (not args-valid?)    (assoc :args (vec args))
                         (seq evicted)        (assoc :descriptors evicted))
        ok?            (and prelude-valid? args-valid?)]
    (when (and validate? (seq invalid))
      (report/report!
       (with-location
        {:jcss.report/type  :invalid-args
         :jcss.report/level :warning
         :fn                (or fq-fn-sym (symbol "jcss.api" (name sym)))
         :form              form
         :invalid           invalid
         :outcome           (if ok? :stripped :nil-returned)}
        form)))
    (when ok?
      (str "@" (subs (name sym) 3)
           (some->> prelude (str " "))
           " "
           (css-block* prepared)))))

(def ^:private at-font-face-config
  {:sym         'at-font-face
   :no-prelude? true
   :value-fn    wrap-font-face-string-values})

(defn- at-font-face*
  "Implementation of `at-font-face`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-font-face-config prelude args opts))

(defn ^:public at-font-face
  "Returns a serialized @font-face at-rule.

   [m]
   `m` is a map of font descriptors. Strings for `:font-family`, and inside
   `url`, `local`, and `format` calls, are wrapped in double quotes. Invalid
   descriptors are reported and stripped.

   Returns nil, and reports, if `m` is not a map."
  {:examples [{:desc  "Web font with woff2 and woff sources"
               :forms '[[(at-font-face
                          {:font-family  "Open Sans"
                           :src          [[(url "/fonts/OpenSans.woff2") (format "woff2")]
                                          [(url "/fonts/OpenSans.woff") (format "woff")]]
                           :font-display :swap})
                         "@font-face {
                           font-display: swap;
                           font-family: \"Open Sans\";
                           src: url(\"/fonts/OpenSans.woff2\") format(\"woff2\"), url(\"/fonts/OpenSans.woff\") format(\"woff\");
                         }"]]}
              {:desc  "Local font with a fallback url"
               :forms '[[(at-font-face
                          {:font-family "Bang"
                           :src         [(local "Bang")
                                         [(url "bang.otf") (format "opentype")]]
                           :font-weight 700})
                         "@font-face {
                           font-family: \"Bang\";
                           font-weight: 700;
                           src: local(\"Bang\"), url(\"bang.otf\") format(\"opentype\");
                         }"]]}
              {:desc  "Local font, dispatch from jcss.api/css"
               :forms '[[(css "@font-face"
                              {:font-family "Bang"
                               :src         [(local "Bang")]})
                         "@font-face {
                           font-family: \"Bang\";
                           src: local(\"Bang\");
                         }"]]}]}
  [m]
  (at-font-face* nil [m] nil))

(def ^:private counter-style-name-validator
  (m/validator ::schemas/counter-style-name))

(def ^:private at-counter-style-config
  {:sym            'at-counter-style
   :prelude-kind   :counter-style-name
   :prelude-valid? counter-style-name-validator})

(defn- at-counter-style*
  "Implementation of `at-counter-style`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-counter-style-config prelude args opts))

(defn ^:public at-counter-style
  "Returns a serialized @counter-style at-rule.

   [s m]
   `s` is the counter style name. `m` is a map of descriptors, such as
   `:system`, `:symbols`, and `:suffix`. String values are used as is, so
   quote them yourself where CSS needs a string. Invalid descriptors are
   reported and stripped.

   Returns nil, and reports, if the name is invalid or `m` is not a map."
  {:examples [{:desc  "Cyclic counter with emoji symbol"
               :forms '[[(at-counter-style "thumbs"
                                           {:system  "cyclic"
                                            :symbols "\"\\1F44D\""
                                            :suffix  "\" \""})
                         "@counter-style thumbs {
                           suffix: \" \";
                           symbols: \"\\1F44D\";
                           system: cyclic;
                         }"]]}
              {:desc  "Fixed counter with circled letters"
               :forms '[[(at-counter-style "circled-alpha"
                                           {:system  "fixed"
                                            :symbols "Ⓐ Ⓑ Ⓒ Ⓓ Ⓔ"
                                            :suffix  "\" \""})
                         "@counter-style circled-alpha {
                           suffix: \" \";
                           symbols: Ⓐ Ⓑ Ⓒ Ⓓ Ⓔ;
                           system: fixed;
                         }"]]}
              {:desc  "Cyclic counter, dispatch from jcss.api/css"
               :forms '[[(css "@counter-style thumbs"
                              {:system  "cyclic"
                               :symbols "\"\\1F44D\""})
                         "@counter-style thumbs {
                           symbols: \"\\1F44D\";
                           system: cyclic;
                         }"]]}]}
  [s m]
  (at-counter-style* s [m] nil))


(def ^:private page-selector-list-validator
  (m/validator ::schemas/page-selector-list))

(def ^:private at-page-config
  {:sym               'at-page
   :optional-prelude? true
   :prelude-kind      :page-selector
   :prelude-valid?    page-selector-list-validator})

(defn- at-page*
  "Implementation of `at-page`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-page-config prelude args opts))

(defn ^:public at-page
  "Returns a serialized @page at-rule.

   [m]
   `m` is a map of page descriptors, such as `:size` and `:margin`.

   [s m]
   Same as above, for the pages that match `s`, a page selector such as
   \":first\" or \"wide:left\".

   Invalid descriptors are reported and stripped. Returns nil, and reports, if
   the selector is invalid or `m` is not a map."
  {:examples [{:desc  "Basic page with margins and size"
               :forms '[[(at-page {:size   "8.5in 9in"
                                   :margin "1cm"})
                         "@page {
                           margin: 1cm;
                           size: 8.5in 9in;
                         }"]]}
              {:desc  "With a :first pseudo-class"
               :forms '[[(at-page ":first"
                                  {:margin-top "2cm"})
                         "@page :first {
                           margin-top: 2cm;
                         }"]]}
              {:desc  "With a :left pseudo-class"
               :forms '[[(at-page ":left"
                                  {:margin-left  "4in"
                                   :margin-right "2in"})
                         "@page :left {
                           margin-left: 4in;
                           margin-right: 2in;
                         }"]]}
              {:desc  "With a :first pseudo-class, dispatch from jcss.api/css"
               :forms '[[(css "@page :first"
                              {:margin-top "2cm"})
                         "@page :first {
                           margin-top: 2cm;
                         }"]]}]}
  ([m]
   (at-page* nil [m] nil))
  ([s m]
   (at-page* s [m] nil)))


(defn- property-descriptor-value
  "Wraps a `:syntax` string in double quotes, and turns a boolean into a
   string, e.g. `:inherits false` -> \"false\"."
  [k v]
  (cond
    (and (contains? #{"syntax" :syntax} k)
         (string? v)
         (not (double-quoted-string v)))
    (str "\"" v "\"")

    (boolean? v)
    (str v)

    :else
    v))

(def ^:private custom-property-name-validator
  (m/validator ::schemas/custom-property-name))

(def ^:private at-property-config
  {:sym            'at-property
   :prelude-kind   :property-name
   :prelude-valid? custom-property-name-validator
   :value-fn       property-descriptor-value})

(defn- at-property*
  "Implementation of `at-property`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-property-config prelude args opts))

(defn ^:public at-property
  "Returns a serialized @property at-rule.

   [s m]
   `s` is a custom property name, such as \"--my-color\". `m` is a map of
   descriptors: `:syntax`, `:inherits`, and `:initial-value`. A `:syntax`
   string is wrapped in double quotes, and `:inherits` may be a boolean.
   Invalid descriptors are reported and stripped.

   Returns nil, and reports, if the name is invalid or `m` is not a map."
  {:examples [{:desc  "Custom color property"
               :forms '[[(at-property "--my-color"
                                      {:syntax        "<color>"
                                       :inherits      false
                                       :initial-value "rebeccapurple"})
                         "@property --my-color {
                           inherits: false;
                           initial-value: rebeccapurple;
                           syntax: \"<color>\";
                         }"]]}
              {:desc  "Custom length property"
               :forms '[[(at-property "--my-width"
                                      {:syntax        "<length>"
                                       :inherits      true
                                       :initial-value "0px"})
                         "@property --my-width {
                           inherits: true;
                           initial-value: 0px;
                           syntax: \"<length>\";
                         }"]]}
              {:desc  "Custom color property, dispatch from jcss.api/css"
               :forms '[[(css "@property --my-color"
                              {:syntax        "<color>"
                               :inherits      false
                               :initial-value "rebeccapurple"})
                         "@property --my-color {
                           inherits: false;
                           initial-value: rebeccapurple;
                           syntax: \"<color>\";
                         }"]]}]}
  [s m]
  (at-property* s [m] nil))


(def ^:private position-try-name-validator
  (m/validator ::schemas/position-try-name))

(def ^:private at-position-try-config
  {:sym            'at-position-try
   :prelude-kind   :position-try-name
   :prelude-valid? position-try-name-validator})

(defn- at-position-try*
  "Implementation of `at-position-try`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-position-try-config prelude args opts))

(defn ^:public at-position-try
  "Returns a serialized @position-try at-rule.

   [s m]
   `s` is a dashed identifier, such as \"--custom-bottom\". `m` is a map of
   position descriptors, such as `:top`, `:position-area`, and `:margin`.
   Invalid descriptors are reported and stripped.

   Returns nil, and reports, if the name is invalid or `m` is not a map."
  {:examples [{:desc  "Position fallback below the anchor"
               :forms '[[(at-position-try "--custom-bottom"
                                          {:top          "anchor(bottom)"
                                           :justify-self "anchor-center"})
                         "@position-try --custom-bottom {
                           justify-self: anchor-center;
                           top: anchor(bottom);
                         }"]]}
              {:desc  "Position fallback to the left of the anchor"
               :forms '[[(at-position-try "--custom-left"
                                          {:position-area "left"
                                           :width         "100px"
                                           :margin-right  "10px"})
                         "@position-try --custom-left {
                           margin-right: 10px;
                           position-area: left;
                           width: 100px;
                         }"]]}
              {:desc  "Position fallback below the anchor, dispatch from jcss.api/css"
               :forms '[[(css "@position-try --custom-bottom"
                              {:top          "anchor(bottom)"
                               :justify-self "anchor-center"})
                         "@position-try --custom-bottom {
                           justify-self: anchor-center;
                           top: anchor(bottom);
                         }"]]}]}
  [s m]
  (at-position-try* s [m] nil))


(def ^:private at-view-transition-config
  {:sym         'at-view-transition
   :no-prelude? true})

(defn- at-view-transition*
  "Implementation of `at-view-transition`. See `descriptor-at-rule*`."
  [prelude args opts]
  (descriptor-at-rule* at-view-transition-config prelude args opts))

(defn ^:public at-view-transition
  "Returns a serialized @view-transition at-rule.

   [m]
   `m` is a map of descriptors: `:navigation` and `:types`. Invalid descriptors
   are reported and stripped.

   Returns nil, and reports, if `m` is not a map."
  {:examples [{:desc  "Enable automatic cross-document view transitions"
               :forms '[[(at-view-transition {:navigation "auto"})
                         "@view-transition {
                           navigation: auto;
                         }"]]}
              {:desc  "With custom transition types"
               :forms '[[(at-view-transition {:navigation "auto"
                                              :types      "slide"})
                         "@view-transition {
                           navigation: auto;
                           types: slide;
                         }"]]}
              {:desc  "Enable view transitions, dispatch from jcss.api/css"
               :forms '[[(css "@view-transition" {:navigation "auto"})
                         "@view-transition {
                           navigation: auto;
                         }"]]}]}
  [m]
  (at-view-transition* nil [m] nil))


;; -----------------------------------------------------------------------------
;; @scope, @starting-style (wrap nested rules)
;; -----------------------------------------------------------------------------


(def ^:private scope-prelude-validator
  (m/validator ::schemas/scope-prelude))

(def ^:private at-scope-config
  {:sym            'at-scope
   :prelude-kind   :scope-prelude
   :prelude-valid? (fn [s _] (scope-prelude-validator s))})

(defn- at-scope*
  "Implementation of `at-scope`. See `at-keyframes` for `opts`."
  [s args opts]
  (block-at-rule* at-scope-config s args opts))

(defn ^:public at-scope
  "Returns a serialized @scope at-rule.

   [s & args]
   `s` is a scope root in parentheses, with an optional scope limit, such as
   \"(.card)\" or \"(.card) to (.content)\".
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped.

   Returns nil, and reports, if the prelude is invalid."
  {:examples [{:desc  "Basic scope with a root selector"
               :forms '[[(at-scope "(.article-body)"
                                   ["img" {:border           "5px solid black"
                                           :background-color "goldenrod"}])
                         "@scope (.article-body) {
                           img {
                             background-color: goldenrod;
                             border: 5px solid black;
                           }
                         }"]]}
              {:desc  "Donut scope with root and limit"
               :forms '[[(at-scope "(.article-body) to (figure)"
                                   ["img" {:border "5px solid black"}])
                         "@scope (.article-body) to (figure) {
                           img {
                             border: 5px solid black;
                           }
                         }"]]}
              {:desc  "Using the :scope pseudo-class"
               :forms '[[(at-scope "(.feature)"
                                   [":scope" {:background "rebeccapurple"
                                              :color      "antiquewhite"}])
                         "@scope (.feature) {
                           :scope {
                             background: rebeccapurple;
                             color: antiquewhite;
                           }
                         }"]]}
              {:desc  "Basic scope with a root selector, dispatch from jcss.api/css"
               :forms '[[(css "@scope (.card)"
                              ["img" {:border "1px solid black"}])
                         "@scope (.card) {
                           img {
                             border: 1px solid black;
                           }
                         }"]]}]}
  [s & args]
  (at-scope* s args nil))


(def ^:private at-starting-style-config
  {:sym         'at-starting-style
   :no-prelude? true})

(defn- at-starting-style*
  "Implementation of `at-starting-style`. See `at-keyframes` for `opts`.

   `:prelude` in `opts` is the text after @starting-style in a `css` call, if
   any. @starting-style takes no prelude, so it is reported and nil is
   returned."
  [args {:keys [prelude form fq-fn-sym] :as opts}]
  (if prelude
    (report/report!
     (with-location
      {:jcss.report/type  :invalid-args
       :jcss.report/level :warning
       :fn                fq-fn-sym
       :form              form
       :invalid           {:prelude [prelude]}
       :outcome           :nil-returned}
      form))
    (block-at-rule* at-starting-style-config nil args opts)))

(defn ^:public at-starting-style
  "Returns a serialized @starting-style at-rule.

   [& args]
   Each arg is a [selector style-map] vector, such as [\".foo\" {:color :red}],
   or a string of CSS, such as the return value of `css`. Rules are serialized
   in arg order. Invalid rulesets and style map entries are reported and
   stripped."
  {:examples [{:desc  "Set starting values for a transition on first render"
               :forms '[[(at-starting-style
                          ["#target" {:background-color "transparent"}])
                         "@starting-style {
                           #target {
                             background-color: transparent;
                           }
                         }"]]}
              {:desc  "Animate a popover on open"
               :forms '[[(at-starting-style
                          ["[popover]:popover-open" {:opacity   "0"
                                                     :transform "scaleX(0)"}])
                         "@starting-style {
                           [popover]:popover-open {
                             opacity: 0;
                             transform: scaleX(0);
                           }
                         }"]]}
              {:desc  "Set starting values, dispatch from jcss.api/css"
               :forms '[[(css "@starting-style"
                              ["#target" {:background-color "transparent"}])
                         "@starting-style {
                           #target {
                             background-color: transparent;
                           }
                         }"]]}]}
  [& args]
  (at-starting-style* args nil))


;; -----------------------------------------------------------------------------
;; @font-feature-values (feature value blocks)
;; -----------------------------------------------------------------------------

(def ^:private font-family-name-list-validator
  (m/validator ::schemas/font-family-name-list))

(defn- cleaned-font-feature-values
  "Splits `m` into valid entries, ready to serialize, and invalid [k v]
   entries. Invalid entries inside a feature value block are removed from the
   block. A vector value becomes a space-separated string, e.g. [2 4] ->
   \"2 4\"."
  [m]
  (reduce-kv
   (fn [acc k v]
     (cond
       (schemas/font-feature-value-block-entry? [k v])
       (let [{good true bad false}
             (group-by (fn [[k2 v2]]
                         (and (schemas/font-feature-value-name? k2)
                              (schemas/font-feature-value? v2)))
                       v)]
         (-> acc
             (assoc-in [:m k]
                       (into {}
                             (map (fn [[k2 v2]]
                                    [k2 (if (vector? v2) (str/join " " v2) v2)]))
                             good))
             (update :evicted into (map vec) bad)))

       (and (contains? #{:font-display "font-display"} k)
            (descriptor-validator [k v]))
       (assoc-in acc [:m k] v)

       :else
       (update acc :evicted conj [k v])))
   {:m {} :evicted []}
   m))

(defn- at-font-feature-values*
  "Implementation of `at-font-feature-values`. See `at-keyframes` for the
   `:form` and `:fq-fn-sym` opts."
  [font-family args {:keys [form fq-fn-sym]}]
  (let [form              (or form (apply list 'at-font-feature-values font-family args))
        font-family-valid? (boolean (font-family-name-list-validator font-family))
        m                 (first args)
        args-valid?       (and (= 1 (count args)) (map? m))
        {cleaned :m
         evicted :evicted} (when args-valid? (cleaned-font-feature-values m))
        invalid           (cond-> {}
                            (not font-family-valid?) (assoc :font-family [font-family])
                            (not args-valid?)        (assoc :args (vec args))
                            (seq evicted)            (assoc :feature-values evicted))
        ok?               (and font-family-valid? args-valid?)]
    (when (and validate? (seq invalid))
      (report/report!
       (with-location
        {:jcss.report/type  :invalid-args
         :jcss.report/level :warning
         :fn                (or fq-fn-sym 'jcss.api/at-font-feature-values)
         :form              form
         :invalid           invalid
         :outcome           (if ok? :stripped :nil-returned)}
        form)))
    (when ok?
      (str "@font-feature-values " font-family " " (css-block* cleaned)))))

(defn ^:public at-font-feature-values
  "Returns a serialized @font-feature-values at-rule.

   [font-family m]
   `font-family` is one or more font family names. It is used as is, so quote
   names that have spaces. `m` is a map of feature value blocks, such as
   {\"@swash\" {:fancy 1}}, and optionally `:font-display`. Each feature value
   is a non-negative integer, or a vector of them. Invalid entries are reported
   and stripped.

   Returns nil, and reports, if the font family is invalid or `m` is not a
   map."
  {:examples [{:desc  "Define a swash feature value"
               :forms '[[(at-font-feature-values "\"Palatino Linotype\""
                                                 {"@swash" {:fancy 2}})
                         "@font-feature-values \"Palatino Linotype\" {
                           @swash {
                             fancy: 2;
                           }
                         }"]]}
              {:desc  "Multiple feature value blocks"
               :forms '[[(at-font-feature-values "Roboto"
                                                 {"@styleset"  {:nice-style 12}
                                                  "@ornaments" {:fleurons 1}})
                         "@font-feature-values Roboto {
                           @ornaments {
                             fleurons: 1;
                           }
                           @styleset {
                             nice-style: 12;
                           }
                         }"]]}
              {:desc  "Several values for one feature"
               :forms '[[(at-font-feature-values "Roboto"
                                                 {"@styleset" {:alt-g [2 4]}})
                         "@font-feature-values Roboto {
                           @styleset {
                             alt-g: 2 4;
                           }
                         }"]]}
              {:desc  "Define a swash feature value, dispatch from jcss.api/css"
               :forms '[[(css "@font-feature-values Roboto"
                              {"@swash" {:fancy 2}})
                         "@font-feature-values Roboto {
                           @swash {
                             fancy: 2;
                           }
                         }"]]}]}
  [font-family m]
  (at-font-feature-values* font-family [m] nil))



;; -----------------------------------------------------------------------------
;; # Public API
;; -----------------------------------------------------------------------------

;; ## css dispatch -------------------------------------------------------------

(def ^:private at-rule-impls
  "At-rule fn symbol -> implementation info. Each implementation does its own
   strict validation and reporting. At-rules not listed here are not yet
   supported via `css`.

   - `:schemas` The strict signature schema keys the args must match. Args
                that match none of them get an :invalid-args-shape report.
                `:any` skips schema matching.
   - `:arity`   Optional. With `:schemas :any`, the number of args after the
                prelude. Other counts get an :invalid-args-shape report.
   - `:impl`    Fn of the at-rule form and opts (see `at-keyframes`). With
                `:schemas :any`, a fn of the prelude, the args, and opts.
   - `:var`     The public fn, whose :examples are used as usage forms."
  {'at-keyframes {:schemas #{::schemas/at-keyframes}
                  :impl    (fn [[_ s m] opts] (at-keyframes s m opts))
                  :var     #'at-keyframes}
   'at-layer     {:schemas #{::schemas/block-at-rule ::schemas/at-rule}
                  :impl    (fn [[_ s & args] opts] (at-layer* s args opts))
                  :var     #'at-layer}
   'at-media     {:schemas #{::schemas/block-at-rule ::schemas/at-rule}
                  :impl    (fn [[_ s & args] opts] (at-media* s args opts))
                  :var     #'at-media}
   'at-supports  {:schemas #{::schemas/block-at-rule ::schemas/at-rule}
                  :impl    (fn [[_ s & args] opts] (at-supports* s args opts))
                  :var     #'at-supports}
   'at-container {:schemas #{::schemas/block-at-rule ::schemas/at-rule}
                  :impl    (fn [[_ s & args] opts] (at-container* s args opts))
                  :var     #'at-container}
   'at-scope     {:schemas #{::schemas/block-at-rule ::schemas/at-rule}
                  :impl    (fn [[_ s & args] opts] (at-scope* s args opts))
                  :var     #'at-scope}

   ;; No prelude, and any args. Skips the loose and strict schemas, and gets
   ;; the prelude and args of the `css` call directly.
   'at-font-face {:schemas :any
                  :arity   1
                  :impl    at-font-face*
                  :var     #'at-font-face}
   'at-counter-style {:schemas :any
                      :arity   1
                      :impl    at-counter-style*
                      :var     #'at-counter-style}
   'at-page      {:schemas :any
                  :arity   1
                  :impl    at-page*
                  :var     #'at-page}
   'at-property  {:schemas :any
                  :arity   1
                  :impl    at-property*
                  :var     #'at-property}
   'at-position-try {:schemas :any
                     :arity   1
                     :impl    at-position-try*
                     :var     #'at-position-try}
   'at-view-transition {:schemas :any
                        :arity   1
                        :impl    at-view-transition*
                        :var     #'at-view-transition}
   'at-font-feature-values {:schemas :any
                            :arity   1
                            :impl    at-font-feature-values*
                            :var     #'at-font-feature-values}
   'at-import    {:schemas :any
                  :arity   0
                  :impl    (fn [prelude _ opts] (at-import* prelude opts))
                  :var     #'at-import}
   'at-namespace {:schemas :any
                  :arity   0
                  :impl    (fn [prelude _ opts] (at-namespace* prelude opts))
                  :var     #'at-namespace}
   'at-charset   {:schemas :any
                  :arity   0
                  :impl    (fn [prelude _ opts] (at-charset* prelude opts))
                  :var     #'at-charset}
   'at-starting-style {:schemas :any
                       :impl    (fn [prelude args opts]
                                  (at-starting-style* args
                                                      (assoc opts :prelude prelude)))
                       :var     #'at-starting-style}})

(defn- at-rule-selector? [sel]
  (and (nameable? sel)
       (str/starts-with? (as-str sel) "@")))

(defn- at-rule-form
  "Converts an at-rule selector plus args into the equivalent at-rule fn call
   form, e.g. \"@keyframes fade\" + [m] -> (at-keyframes \"fade\" m).
   Expects a selector that satisfies ::schemas/at-rule-selector."
  [sel args]
  (let [[_ at-rule-name prelude] (re-find schemas/at-rule-selector-re (as-str sel))
        sym                      (or (get jcss.data/at-rules-syms-by-id
                                          (str "@" at-rule-name))
                                     (symbol (str "at-" at-rule-name)))]
    (apply list sym (if prelude (cons prelude args) args))))

(defn- invalid-at-rule-selector-report [user-form sel]
  (report/report!
   {:jcss.report/type  :invalid-at-rule-selector
    :jcss.report/level :warning
    :fn                'jcss.api/css
    :form              user-form
    :invalid           {:selector [sel]}
    :outcome           :nil-returned}))

(defn- invalid-args-report
  "Reports a call whose args have the wrong shape, with `usage-forms` as
   examples."
  [user-form fq-fn-sym usage-forms]
  (report/report!
   {:jcss.report/type  :invalid-args-shape
    :jcss.report/level :warning
    :fn                fq-fn-sym
    :form              user-form
    :usage-forms       (vec usage-forms)
    :outcome           :nil-returned}))

(defn- invalid-args-shape-report
  "Reports a call to a supported at-rule whose args have the wrong shape, with
   usage examples from the implementation's :examples metadata."
  [user-form fq-fn-sym impl-var]
  (invalid-args-report user-form
                       fq-fn-sym
                       (->> impl-var
                            meta
                            :examples
                            (mapcat (comp unquoted :forms))
                            (map first)
                            (filter #(= 'css (first %))))))

(defn- dispatch-at-rule [sel args]
  (let [user-form (apply list 'css sel args)
        form      (when (schemas/valid? ::schemas/at-rule-selector (as-str sel))
                    (at-rule-form sel args))
        k         (some-> form schemas/css-args-schema-loose-parser :key)]
    (cond
      (nil? form)
      (invalid-at-rule-selector-report user-form sel)

      (= :any (get-in at-rule-impls [(first form) :schemas]))
      (let [{:keys [arity impl] impl-var :var} (get at-rule-impls (first form))]
        (if (and arity (not= arity (count args)))
          (invalid-args-shape-report user-form 'jcss.api/css impl-var)
          (impl (nth (re-find schemas/at-rule-selector-re (as-str sel)) 2)
                args
                {:form      user-form
                 :fq-fn-sym 'jcss.api/css})))

      (not k)
      ;; Did not pass the loose args parser, so we have no idea what the
      ;; intention was. Report gives examples of various args profiles.
      (report-unrecognized-args! form 'jcss.api/css)

      :else
      (let [k2                       (or (at-rule-schema-key form k) k)
            {impl-schemas :schemas
             impl         :impl
             impl-var     :var
             :as          supported} (get at-rule-impls (first form))]
        (cond
          (contains? impl-schemas k2)
          (impl form {:form      user-form
                      :fq-fn-sym 'jcss.api/css})

          ;; Supported at-rule name, but args have the wrong shape.
          supported
          (invalid-args-shape-report user-form
                                     'jcss.api/css
                                     impl-var)

          ;; Generic at-rule with an unknown or unsupported name.
          (not ((get schemas/css-sig-validator k2 (constantly true)) form))
          (report-schema-mismatch! {:k2        k2
                                    :form      form
                                    :fq-fn-sym 'jcss.api/css
                                    :outcome   :nil-returned})

          :else
          (report/report! {:jcss.report/type  :unsupported-at-rule
                           :jcss.report/level :warning
                           :fn                'jcss.api/css
                           :form              form
                           :schema            k2
                           :outcome           :nil-returned}))))))

(defn- css-block-from-map
  "Validates style map `m`, reporting and stripping invalid entries, and
   returns a serialized css block with no selector."
  [m]
  (css-block*
   (if (or (not validate?) (schemas/valid? ::schemas/style-map2 m))
     m
     (cleaned-map {:m         m
                   :form      (list 'css m)
                   :fq-fn-sym 'jcss.api/css}))))

(def ^:private css-usage-forms
  '[(css {:color :red})
    (css ".foo" {:color :red})
    (css "@keyframes fade" {:from {:opacity 0} :to {:opacity 1}})
    (css "@import url(foo.css)")])

(defn ^:public css
  "Accepts a selector and args, or a single style map.

   With a single style map, returns a serialized css block with no selector.

   If the selector starts with `@`, dispatches to the matching at-rule
   implementation. Statement at-rules such as `@import` take no args beyond
   the selector. Otherwise returns a serialized css ruleset.

   Examples:
   (css {:color :red})
   (css \".foo\" {:color :red})
   (css \"@keyframes fade\" {:from {:opacity 0} :to {:opacity 1}})
   (css \"@import url(foo.css)\")"
  ([x]
   (cond
     (map? x)              (css-block-from-map x)
     (at-rule-selector? x) (dispatch-at-rule x nil)
     :else                 (invalid-args-report (list 'css x)
                                                'jcss.api/css
                                                css-usage-forms)))
  ([sel & args]
   (cond
     (at-rule-selector? sel)
     (dispatch-at-rule sel args)

     (and (= 1 (count args)) (map? (first args)))
     (ruleset* sel (first args) {:form      (apply list 'css sel args)
                                 :fq-fn-sym 'jcss.api/css})

     :else
     (invalid-args-report (apply list 'css sel args)
                          'jcss.api/css
                          css-usage-forms))))



;; ---- crit testing cruft --------

;; #?(:clj
;;    (do 
;;      (System/getProperty "jdk.attach.allowAttachSelf")))


;; (defn- plan [args]
;;   (let [x (last args)]
;;     (if (coll? x) (into [] x) x)))

;; (defn- truncate [x]
;;   (if (coll? x) (into [] (take 10 x)) x))

;; (defn- profile-fn [x]                ; renamed to avoid colliding with prof/profile
;;   (if (coll? x)
;;     (with-meta x {:a 1})
;;     (-> x str symbol (with-meta {:a 1}))))

;; (defn- serialize [x]
;;   (if (coll? x) (str/join " " x) x))

;; (defn run-once [args]
;;   (-> args plan truncate profile-fn serialize))

;; (defn -main [& _args]
;;   (let [args [1 2 3 (range 1000)]]
;;     (dotimes [_ 50000000]            ; crank this until the loop runs a few seconds
;;       (run-once args))))

;; ---- crit testing cruft --------


;; TODO
;; keyframes?
;; Test validation logic with `_` in `[data=\"foo_bar\"]`
;; Renames to jcss
;; perf tests vs garden


;; -- instrumentation --
;; Explore working with new Malli humanize stuff
;; Instrumentation via mx (malli-experimental)
;; Bake-off and decide how to go about instrumentation for entire lib
;; Try agent assistance to do rest of validation / instrumentation
;; Options from block-at-rule passed down (explain...)
;; POI zoom into certain area (explain...)

;; -- wtf --
;; rename stylesheet `css` ?
;; options to `css`
;; memoization?
;; Remove specs.cljc. (only after you get stuff working in regular kushi)
;; Lift remainder out of css dir so just jcss.api, jcss.schemas, jcss.terse, maybe jcss.util


;; Do some perf tests vs garden.
;; Identify places for performance gains.


;; Create separate project for multiplatform testing thing, run as some kind of task?


;; Make workflow thing that watches project, scans project for use of stylesheet
;; or defcss and writes to specified folder based on metadata in namespace, overriden by config on local call
;; - Should you do a "bundler?"
;; - Does this require the analyzer thing to be working?


;; API:

;; stylesheet     (takes optional config map & and css/defcss calls)
'(stylesheet
  {:out "file.css"}
  (rule ".foo" {:color :green})

  (rule "#other-selector"
        (array-map
         :.foo    :10px
         :.height :200px)))

'(stylesheet
  {:out "file.css"}
  [".foo" {:color :green}]

  ["#other-selector"
   (array-map
    :foo    :10px
    :height :200px)]

  (at-layer "sub-layer"
            [".foo" {:color :red}]))

;; defcss       macro  (takes sel and & args, returns nil)
;; css          fn     (takes sel and & args, returns string)
;; css-block    fn     (takes & args, returns string) <- Not needed (cos single-arity css)
;; style          (for inline-styles that need a map, returns array map)
;; inline-style   (for inline-styles that need a string, returns string)





;; Road map phase two

;; Analyzer
;; Get "graph" and store as state, incorporate with watcher, so only changed
;; files get analyzed. 
;; - could allow simple css bundling

;; Maybe just write files, not default to lightning


;; Notes on changes to Kushi 

;; Selectively write only 3 or 4 includes:

;; (1) global file
;; - reset + user reset,
;; - :root (tokens) + user tokens,
;; - body stuff + user body stuff
;; - font-face
;; - keyframes
;; - utility functions + user utility functions

;; (2) kushi-components

;; (3) user-styles
;; - user-components styles
;; - local-styling (styles to merge onto components)

;; (4) overrides (necessary?, try leaving out)


;; Project Structure
;; JCSS 
;;   - functions
;;   - macros
;;   - analyzer

;; kushi
;;   - ui
;;   - design-tokens
;;   - playground
;;   - wizards (tooling)


;; Other considerations:
;; `convert-symbols-to-css-vars` config option?  maybe not?  Only relevant in use-case world, or if so, use separate fn css-data.
;; Return AST from lightning?
;; Example with array-map - how to guarantee insertion order and bypass sorting - pass-through state to hydrate?
;; You can pass a :registry option to m/validate, maybe `kushi.schemas/registry`
