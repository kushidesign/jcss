(ns jcss.report
  "Validation reports as data.

   Every validation problem jcss finds is described as a plain map and passed
   to `report!`. By default `report!` renders the map as a printed callout.
   Bind `*reporter*` to a fn of one arg to send reports somewhere else, such as
   an atom in a test or a collector in a build tool.

   Example:
   (capture (jcss.api/rule \".foo\" {:c:p :red :color :blue}))
   => {:result  \".foo {\\n  color: blue;\\n}\"
       :reports [{:jcss.report/type :invalid-args ...}]}"
  #?(:cljs (:require-macros [jcss.report]))
  (:require [malli.core :as m]))


;; -----------------------------------------------------------------------------
;; # Reporting
;; -----------------------------------------------------------------------------

(def ^:dynamic *reporter*
  "Fn of one arg, called with each report map. When nil, reports are rendered
   and printed via `render`."
  nil)

(defmulti render
  "Renders and prints a report map. Methods are defined in `jcss.api`, one per
   `:jcss.report/type`."
  :jcss.report/type)

(defmethod render :default [report]
  (prn report))

(defn report!
  "Sends `report` to `*reporter*`, or renders it when no reporter is bound.
   Returns nil."
  [report]
  (if *reporter*
    (*reporter* report)
    (render report))
  nil)


;; -----------------------------------------------------------------------------
;; # Capturing
;; -----------------------------------------------------------------------------

(defn capture*
  "Calls `f` with `*reporter*` bound to a collector, so nothing is printed.
   Returns {:result <return value of f> :reports <vector of report maps>}.

   `:jcss.report/location` is removed from each report unless
   `:keep-location?` is true, so results are stable for snapshot tests."
  ([f]
   (capture* f nil))
  ([f {:keys [keep-location?]}]
   (let [acc (atom [])]
     {:result  (binding [*reporter* #(swap! acc
                                            conj
                                            (cond-> %
                                              (not keep-location?)
                                              (dissoc :jcss.report/location)))]
                 (f))
      :reports @acc})))

#?(:clj
   (defmacro capture
     "Evaluates `body` with reports collected instead of printed. See `capture*`."
     [& body]
     `(capture* (fn [] ~@body))))


;; -----------------------------------------------------------------------------
;; # Report shape
;; -----------------------------------------------------------------------------

;; ## Shared entries -----------------------------------------------------------

(def ^:private Outcome
  [:enum
   {:desc "What jcss returned after reporting"}
   :stripped        ; invalid parts removed, css returned
   :passed-through  ; css returned with the invalid parts left in
   :nil-returned    ; nothing could be built
   :fallback])      ; a substitute value was used

(def ^:private Invalid
  [:map
   {:closed true
    :desc   "Only the categories that had bad values are present"}
   [:selector {:optional true} [:vector any?]]
   [:keyframes-name {:optional true} [:vector any?]]
   [:layer-name {:optional true} [:vector any?]]
   [:media-query {:optional true} [:vector any?]]
   [:supports-condition {:optional true} [:vector any?]]
   [:container-query {:optional true} [:vector any?]]
   [:scope-prelude {:optional true} [:vector any?]]
   [:counter-style-name {:optional true} [:vector any?]]
   [:page-selector {:optional true} [:vector any?]]
   [:property-name {:optional true} [:vector any?]]
   [:position-try-name {:optional true} [:vector any?]]
   [:font-family {:optional true} [:vector any?]]
   [:import-prelude {:optional true} [:vector any?]]
   [:namespace-prelude {:optional true} [:vector any?]]
   [:charset {:optional true} [:vector any?]]
   [:feature-values {:optional true} [:vector [:tuple any? any?]]]
   [:args {:optional true} [:vector any?]]
   [:rulesets {:optional true} [:vector [:tuple any? any?]]]
   [:descriptors {:optional true} [:vector [:tuple any? any?]]]
   [:prelude {:optional true} [:vector any?]]
   [:top-level-keys {:optional true} [:vector any?]]
   [:style-map-entries {:optional true} [:vector [:tuple any? any?]]]])

(def ^:private Location
  [:map
   [:file {:optional true} any?]
   [:line {:optional true} any?]
   [:column {:optional true} any?]])

(defn- report-schema [level & entries]
  (into [:map
         [:jcss.report/type keyword?]
         [:jcss.report/level [:= level]]
         [:jcss.report/location {:optional true} Location]]
        entries))


;; ## Report schema ------------------------------------------------------------

(def Report
  "Malli schema for every report map passed to `report!`."
  [:multi {:dispatch :jcss.report/type}

   [:invalid-args
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:invalid Invalid]
                   [:outcome Outcome])]

   [:unrecognized-args
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:schema keyword?])]

   [:schema-mismatch
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:schema keyword?]
                   [:invalid {:optional true} Invalid]
                   [:new-style-map {:optional true} any?]
                   [:outcome Outcome])]

   [:invalid-at-rule-selector
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:invalid Invalid]
                   [:outcome Outcome])]

   [:invalid-args-shape
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:usage-forms [:vector any?]]
                   [:outcome Outcome])]

   [:unordered-map
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:count int?]
                   [:outcome Outcome])]

   [:unknown-breakpoint
    (report-schema :warning
                   [:breakpoint any?]
                   [:known [:vector keyword?]]
                   [:outcome Outcome])]

   [:unsupported-at-rule
    (report-schema :warning
                   [:fn symbol?]
                   [:form any?]
                   [:schema keyword?]
                   [:outcome Outcome])]

   [:missing-validator
    (report-schema :internal
                   [:form any?]
                   [:schema keyword?])]])

(def valid-report?
  (m/validator Report))
