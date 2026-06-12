;; TODO

;; lift out impl to shared function for both macro and runtime version

;; Test validation logic with `_` in `[data=\"foo_bar\"]`


;; Questions for just straight validation (without "loose" gating):
;; - Why is "Must satisfy" nil?
;; - Why is Schema only a keyword? (related to registry?)
;; - How to put custom error message in that schema (args profile) branch


;; Create separate project for multiplatform testing thing, run as some kind of task?


;; Refactor warnings.
;; Refactor util namespace, don't need alot of that stuff.
;; Refactor hydrate and remove extras
;; Fold defs, cssfn, media, and hydrated into main api namespace. Maybe util?
;; Remove specs.cljc.
;; Lift remainder out of css so just jcss.api, jcss.schemas, jcss.terse, maybe jcss.util


;; Do some perf tests vs garden.
;; Identify places for performance gains.


;; Make workflow thing that watches project, scans project for use of stylesheet
;; or defcss and writes to specified folder based on metadata in namespace, overriden by config on local call
;; - Should you do a "bundler?"
;; - Does this require the analyzer thing to be working?



;; API:

;; stylesheet     (takes optional config map & and css/defcss calls)
'(stylesheet
  ".foo"
  {:color :green}

  "#other-selector"
  (array-map
   :.foo    :10px
   :.height :200px))

;; defcss         (takes sel and & args, returns nil)
;; css            (takes sel and & args, returns string)
;; css-block    ? (takes & args, returns string)

;; maybe just `css` takes `& args` and analyzes
;; (css {:format false :output-to "foo.css"} ".bang" {...}) => writes file, returns nil 
;; (css {:format false} ".bang" {...}) => returns string, full ruleset, no formatting 
;; (css {:comment "blah blah"} ".bang" {...}) => returns string, full ruleset, with comment 
;; (css ".bang" {...}) => returns string, full ruleset
;; (css {...}) => returns string, no selector (just css block)
;; (css "@keyframes foo" [...] [...]) => returns string, keyframes ruleset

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
;; Consider changing registry to NOT use namespaced keywords
;; You can pass a :registry option to m/validate, maybe `kushi.schemas/registry`

;; What happens when you do:
;; (css "@rule wtf"
;;  (css "@rule wtf2"
;;       {:color :blue})
;;  (css "@rule wtf3"
;;       {:color :orange}) )


;; Add more granularity for css-rule:
;; @charset
;; @keyframes
;; @font-face
;; @layer, @supports, @container
;; normal
;; reference: https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/At-rules

;; @custom-media <extension-name> [<media-query-list> | true | false ];
;; @custom-media --media-query-name (width < 1200px);
;; @custom-media --media-query-name (width < 1200px), (orientation: portrait);

;; TODO - support a str? function in name with layer() and supports() ?
;; @import url;
;; @import url layer;
;; @import url layer(layer-name);
;; @import url layer(layer-name) supports(supports-condition);
;; @import url layer(layer-name) supports(supports-condition) list-of-media-queries;
;; @import url layer(layer-name) list-of-media-queries;
;; @import url supports(supports-condition);
;; @import url supports(supports-condition) list-of-media-queries;
;; @import url list-of-media-queries;


;; Then use explain malli


(ns kushi.css
  (:require ;; for testing
   ;;  [taoensso.tufte :as tufte]
   [bling.core :refer [bling callout point-of-interest]]
   [bling.hifi :refer [hifi]]
   [bling.explain :refer [explain-malli explain-malli*]]
   [clojure.string :as str]
   [clojure.walk :as walk :refer [postwalk prewalk]]
   [fireworks.core :refer [!? ? pprint]]
   [fireworks.messaging]
   [fireworks.sample]
   [kushi.css.defs :as defs]
   [kushi.css.hydrated :as hydrated]
   [kushi.css.schemas :as schemas]
   [kushi.css.util :as util :refer [beautify-css
                                    collect
                                    keyed
                                    partition-by-pred
                                    printcss
                                    spaces
                                    when->]]
   [lasertag.core :as lasertag]
   [malli.core]
   [clojure.spec.alpha :as s]
   [malli.core :as m]))



;; -----------------------------------------------------------------------------
;; STATE
;; -----------------------------------------------------------------------------
;; Manually flip this to true to hide the warnings that will be printed when
;; running `core-test/invalid-args`, which test validations that should NOT
;; pass (and hence print warnings)
(def suppress-warnings-during-dev-for-testing-warnings? false)
(def config {:convert-symbols-to-css-vars true})



;; EEEEEEEEEEEEEEEEEEEEEE RRRRRRRRRRRRRRRRR    RRRRRRRRRRRRRRRRR   
;; E::::::::::::::::::::E R::::::::::::::::R   R::::::::::::::::R  
;; E::::::::::::::::::::E R::::::RRRRRR:::::R  R::::::RRRRRR:::::R 
;; EE::::::EEEEEEEEE::::E RR:::::R     R:::::R RR:::::R     R:::::R
;;   E:::::E       EEEEEE   R::::R     R:::::R   R::::R     R:::::R
;;   E:::::E                R::::R     R:::::R   R::::R     R:::::R
;;   E::::::EEEEEEEEEE      R::::RRRRRR:::::R    R::::RRRRRR:::::R 
;;   E:::::::::::::::E      R:::::::::::::RR     R:::::::::::::RR  
;;   E:::::::::::::::E      R::::RRRRRR:::::R    R::::RRRRRR:::::R 
;;   E::::::EEEEEEEEEE      R::::R     R:::::R   R::::R     R:::::R
;;   E:::::E                R::::R     R:::::R   R::::R     R:::::R
;;   E:::::E       EEEEEE   R::::R     R:::::R   R::::R     R:::::R
;; EE::::::EEEEEEEE:::::E RR:::::R     R:::::R RR:::::R     R:::::R
;; E::::::::::::::::::::E R::::::R     R:::::R R::::::R     R:::::R
;; E::::::::::::::::::::E R::::::R     R:::::R R::::::R     R:::::R
;; EEEEEEEEEEEEEEEEEEEEEE RRRRRRRR     RRRRRRR RRRRRRRR     RRRRRRR
;;
;; -----------------------------------------------------------------------------
;; Warnings and Errors
;; -----------------------------------------------------------------------------

;; (declare ansi-colorized-css-block)

(defn- unwrap-quoted-symbol [x]
  (if (and (list? x)
           (= 2 (count x))
           (symbol? (second x)))
    (->> x second name (str "'") symbol)
    x))

(def use-at-keyframes-body
  (bling "You can use " [:bold 'kushi.core/at-keyframes] " to \n"
         "create CSS @keyframes animations.\n"
         "\n"
         "Example:\n"
         "(" [:bold 'at-keyframes] " \"slider\"\n"
         "              [:from {:transform \"translateX(0%)\"\n"
         "                      :opacity   0}]\n"
         "              [:to {:transform \"translateX(100%)\"\n"
         "                    :opacity   1}])"
         "\n\n\n"
         "No css ruleset will be created."))

(defn generic-warning
  [{:keys [form header body unwrap-quoted-symbols?]}]
  (when-not suppress-warnings-during-dev-for-testing-warnings?
    (callout {:type          :warning
              :label-theme   :marquee
              :border-weight :bold
              :padding-top   1}
             header
             (point-of-interest
              (merge {:file ""
                      :type :warning
                      ;; :header header
                      ;; :body   body
                      }
                     (meta form)
                     {:form (if unwrap-quoted-symbols?
                              (apply list (map unwrap-quoted-symbol form))
                              form)}))
             body)))

(defn bad-at-rule-name-warning [sel &form]
  (generic-warning
   {:form   &form
    :header (bling "It seems you are trying to construct an\n"
                   [:bold (str "@" sel)]
                   " rule and you forget a leading "
                   [:bold "\"@\"."])}))

(defn bad-at-keyframes-name-warning [sel &form]
  (generic-warning
   {:form   &form
    :header (bling
             "Bad @keyframes name:\n"
             [:bold (str "\"" sel "\"")])
    :body   (bling "When constructing an @keyframes rule with\n"
                   [:bold 'kushi.core/defcss] ", the first argument should be:\n"
                   "\"@keyframes <your-animation-name>\"\n"
                   (str ::schemas/keyframe-selector))}))

(defn bad-at-layer-name-warning [sel &form]
  (generic-warning
   {:form   &form
    :header (bling
             "Bad @layer name:\n"
             [:bold (str "\"" sel "\"")])
    :body   (bling "When constructing an @layer rule with\n"
                   [:bold 'kushi.core/defcss] ", the first argument should be:\n"
                   "\"@layer <your-layer-name> <your-selector>\"\n\n"
                   (str ::schemas/layer-selector))}))

(defn rule-selector-warning
  "Prints warning"
  [sel form]
  (let [[sym] form]
    (generic-warning
     {:form   form
      :header (bling "Bad"
                     (some->> sym (str " "))
                     " selector:\n"
                     [:bold sel])
      :body   (if (and (string? sel)
                       (str/starts-with? sel "@keyframes"))
                use-at-keyframes-body
                (let [reqs (case sym
                             at-rule
                             "- a string starting with \"@\""
                             (str "- a string"
                                  "\n"
                                  "- valid css selector"))]
                  (bling "The first argument to "
                         [:bold sym]
                         " must be:"
                         "\n"
                         reqs
                         "\n\n"
                         "No css ruleset will be created.")))})))

(defn bad-keyframe-warning-body []
  (bling "\n"
         [:italic "A CSS keyframe must be represented as a "]
         [:italic "two-element vector."]
         "\n"
         [:italic "The first element must be: "]
         "\n\n"
         [:italic "  One of "] (hifi #{:to :from "to" "from"})
         "\n" [:italic "  ~OR~"] "\n"
         "  A percentage value e.g. "
         (hifi :50%) " or " (hifi "50%")
         "\n\n\n"
         [:italic "The second element must be a valid style map such as:"]
         "\n\n"
         (hifi {:transform "translateX(100%)"
                :color "red"}
               {:margin-inline-start 2})
         ;;  [:neutral "{:transform \"translateX(100%)\""]
         ;;  "\n"
         ;;  [:neutral " :color     \"red\""]
         ;;  "\n"
         ;;  [:neutral " :red       \"red\""]
         "\n\n\n"
         [:italic "No keyframe animation will be created."]))

(defn bad-at-rule-arg-warning-body []
  (bling [:bold 'at-rule] " can be called 2 ways:\n\n"
         "1) With a selector and a "
         "single map:\n"
         "(" [:bold "at-rule"] " \"@font-face\"\n"
         "         {:font-family \"Trickster\"\n"
         "          :src         \"local(Trickster)\"})"
         "\n\n"
         "2) With a selector and one or more vectors:\n"
         "(" [:bold "at-rule"]
         " \"@supports not (color: oklch(50% .37 200))\"\n"
         "         [\".element\" {:color :red}]\n"
         "         [\".element2\" {:color :blue}]\"})"))

(defn- trimmed-pprint [x]
  (-> x
      fireworks.core/pprint
      with-out-str
      (str/replace #"\n$" "")))

(defn bad-at-rule-arg-warning
  "Prints warning for bad at-rule arg."
  [at-rule-args form]
  (let [keyframes? (-> form
                       second
                       (str/starts-with? "@keyframes"))]
    (generic-warning
     {:form   form
      :header (let [multiple? (< 1 (count at-rule-args))]
                (bling [:italic (str (if keyframes?
                                       "Bad CSS keyframe"
                                       "Bad at-rule arg")
                                     (when multiple? "s")
                                     ":")]
                       "\n\n"
                       (if multiple?
                         [:bold (str "  " (trimmed-pprint at-rule-args))]
                         [:bold (str "  " (trimmed-pprint
                                           (first at-rule-args)))])
                       "\n"))
      :body (if keyframes?
              (bad-keyframe-warning-body)
              (bad-at-rule-arg-warning-body))})))


(defn bad-args-spec-details [spec-data]
  [[:italic (-> (? :data
                   {:theme "Neutral Light"}
                   (nth spec-data 0 nil))
                :formatted
                :string)]
   "\n"
   (-> (? :data
          {:theme             "Neutral Light"
           :display-metadata? false}
          (with-meta (apply hash-map (rest spec-data))
            {:fw/hide-brackets? true}))
       :formatted
       :string)
   "\n\n"])


(defn bad-style-map-warning
  "Prints warning"
  [{:keys [fname
           invalid-args
           &form]
    :as m}]
  (generic-warning
   {:form
    &form

    :unwrap-quoted-symbols?
    true

    :header
    (apply
     bling
     (concat [[:italic "Bad value for :style entry to "] fname ":"
              "\n\n"]
             (interpose "\n"
                        (map (fn [arg]
                               #_[:bold (unwrap-quoted-symbol arg)]
                               (bling.hifi/hifi (unwrap-quoted-symbol arg)
                                                {:margin-inline-start 4}))
                             invalid-args))

             ["\n\n"]
             (when-let [[_ prop val]
                        (when (-> invalid-args first keyword?)
                          (re-find #"^([a-z]+)-(\$*[a-z0-9]+.*)"
                                   (name (-> invalid-args first))))]
               ["\n"
                "\n"
                "Did you mean "
                [:bold (str ":" prop "--" val)]
                "?"
                "\n\n"])))
    :body
    (apply
     bling
     (concat
      ["\n"
       [:italic "The value of the :style entry should be valid stylemap or style string"]
       "\n\n\n"
       [:italic "The value of the :style entry is validated with:"]
       "\n\n    "
       (bling.hifi/hifi ::schemas/style-map-for-style-attribute)
       "\n\n"]))}))


(defn cssrule-args-warning
  "Prints warning"
  [{:keys [fname
           invalid-args
           &form]
    :as m}]
  (generic-warning
   {:form
    &form

    :unwrap-quoted-symbols?
    true

    :header
    (apply
     bling
     (concat ["Bad args to " [:italic fname] ":"
              "\n  "]
             (interpose "\n"
                        (map (fn [arg]
                               [:bold (str (unwrap-quoted-symbol arg))])
                             invalid-args))

             ["\n\n"]
             (when-let [[_ prop val]
                        (when (-> invalid-args first keyword?)
                          (re-find #"^([a-z]+)-(\$*[a-z0-9]+.*)"
                                   (name (-> invalid-args first))))]
               ["\n"
                "\n"
                "Did you mean "
                [:bold (str ":" prop "--" val)]
                "?"
                "\n\n"])))
    :body
    (let [spec-data nil]
      (bling
       [:p
        [:br]
        [:italic (if (contains? #{"kushi.core/css-rule"} fname)
                   "All args beyond the first are validated with:"
                   "All args are validated with:")]
        [:br]
        [:bold (str ::schemas/valid-sx-arg)]]

       (when false
         (bad-args-spec-details spec-data))

       [:br]

       [:p
        [:italic "The bad arguments will be discarded, and"]
        [:br]
        [:italic "the following css ruleset will be created"]
        [:br]
        [:italic "from the remaining valid arguments:"]]

      ;; remove and use new one
      ;;  (ansi-colorized-css-block m)

       )
      #_(apply
         bling
         (concat
          ["\n"
           [:italic (if (contains? #{"kushi.core/css-rule"}
                                   fname)
                      "All args beyond the first are validated with:"
                      "All args are validated with:")]
           "\n  "
           [:bold (str ::schemas/valid-sx-arg)]
           "\n\n"]

          (when false (bad-args-spec-details spec-data))

          [[:italic "The bad arguments will be discarded, and"]
           "\n"
           [:italic "the following css ruleset will be created"]
           "\n"
           [:italic "from the remaining valid arguments:"]
           "\n\n"]
          (ansi-colorized-css-block m))))}))




;; -----------------------------------------------------------------------------
;; Utilities
;; -----------------------------------------------------------------------------




;; FFFFFFFFFFFFFFFFFFFFFFLLLLLLLLLLL       TTTTTTTTTTTTTTTTTTTTTTT
;; F::::::::::::::::::::FL:::::::::L       T:::::::::::::::::::::T
;; F::::::::::::::::::::FL:::::::::L       T:::::::::::::::::::::T
;; FF::::::FFFFFFFFF::::FLL:::::::LL       T:::::TT:::::::TT:::::T
;;   F:::::F       FFFFFF  L:::::L         TTTTTT  T:::::T  TTTTTT
;;   F:::::F               L:::::L                 T:::::T        
;;   F::::::FFFFFFFFFF     L:::::L                 T:::::T        
;;   F:::::::::::::::F     L:::::L                 T:::::T        
;;   F:::::::::::::::F     L:::::L                 T:::::T        
;;   F::::::FFFFFFFFFF     L:::::L                 T:::::T        
;;   F:::::F               L:::::L                 T:::::T        
;;   F:::::F               L:::::L         LLLLLL  T:::::T        
;; FF:::::::FF           LL:::::::LLLLLLLLL:::::LTT:::::::TT      
;; F::::::::FF           L::::::::::::::::::::::LT:::::::::T      
;; F::::::::FF           L::::::::::::::::::::::LT:::::::::T      
;; FFFFFFFFFFF           LLLLLLLLLLLLLLLLLLLLLLLLTTTTTTTTTTT      
;; -----------------------------------------------------------------------------
;; Flattening / Vectorizing
;; -----------------------------------------------------------------------------

;; (defn- conformed-map* 
;;   "Expects a vector of vectors, the output of `(schemas/conformed-args args)`"
;;   [coll]
;;   (reduce (fn [m [k v]]
;;             (assoc m
;;                    k 
;;                    (conj (or (some-> m k) [])
;;                          v)))
;;           {}
;;           coll))

(defn- pre-hydrated
  "This is for dealing with values that might be:
   - css vars like `$foo||10px`
   - css functions like `'(calc (+ 2px 3px))`
   - vectors (css comma separated values like `Arial, Helvetica, sans-serif`)
   - vectors of vectors (layered box-shadows)
   
   Each of the above needs to be handled in the order of the ->> macro."
  [coll]
  (->> coll
       (postwalk hydrated/hydrated-css-var2) ;; Could this one be done at later stage?
       (prewalk hydrated/dequote-cssfn)
       (postwalk hydrated/hydrated-cssfn)
       (postwalk hydrated/hydrate-vectors-containing-css-value-vectors)
       (postwalk hydrated/hydrate-layered-values)))

(defn- hydrate-css-prop+val [x]
  (if (map-entry? x)
    (let [[prop val] x
          hp         (hydrated/hydrated-prop2 prop)
          val        (if (map? val)
                       val
                       (hydrated/hydrated-val hp val))]
      [hp val])
    x))

;; (defn vector-of-style-maps [coll]
;;   (reduce 
;;    (fn [acc vc]
;;      (conj acc 
;;            (->> vc
;;                 (apply hash-map)
;;                 :style-map
;;                 pre-hydrated
;;                 (postwalk hydrate-css-prop+val
;;                  #_(fn [x] 
;;                             (if (map-entry? x)
;;                               (let [[prop val] x
;;                                     hp         (hydrated/hydrated-prop2 prop)
;;                                     val        (if (map? val)
;;                                                  val
;;                                                  (hydrated/hydrated-val hp val))]
;;                                 [hp val])
;;                               x))
;;                  ))))
;;    []
;;    coll))

(defn- map->vec [v]
  (if (map? v) (into [] v) v))

(defn top-level-maps->vecs
  [vc]
  (some->> vc
           (map #(into [] %))
           (apply concat)
           (apply conj [])
           (postwalk map->vec)))

;; (defn vectorized*
;;   [coll]
;;   (let [
;;         vectorized           (->> coll
;;                                   pre-hydrated
;;                                   (postwalk hydrate-css-prop+val)
;;                                   vector
;;                                   top-level-maps->vecs)]

;;     (!? (keyed [coll
;;                 ;; conformed-map 
;;                 vectorized]))              

;;     #_{
;;      ;;  :conformed-map conformed-map
;;      :vectorized vectorized2}
;;     vectorized
;;     ))


;;         GGGGGGGGGGGGGRRRRRRRRRRRRRRRRR   PPPPPPPPPPPPPPPPP   
;;      GGG::::::::::::GR::::::::::::::::R  P::::::::::::::::P  
;;    GG:::::::::::::::GR::::::RRRRRR:::::R P::::::PPPPPP:::::P 
;;   G:::::GGGGGGGG::::GRR:::::R     R:::::RPP:::::P     P:::::P
;;  G:::::G       GGGGGG  R::::R     R:::::R  P::::P     P:::::P
;; G:::::G                R::::R     R:::::R  P::::P     P:::::P
;; G:::::G                R::::RRRRRR:::::R   P::::PPPPPP:::::P 
;; G:::::G    GGGGGGGGGG  R:::::::::::::RR    P:::::::::::::PP  
;; G:::::G    G::::::::G  R::::RRRRRR:::::R   P::::PPPPPPPPP    
;; G:::::G    GGGGG::::G  R::::R     R:::::R  P::::P            
;; G:::::G        G::::G  R::::R     R:::::R  P::::P            
;;  G:::::G       G::::G  R::::R     R:::::R  P::::P            
;;   G:::::GGGGGGGG::::GRR:::::R     R:::::RPP::::::PP          
;;    GG:::::::::::::::GR::::::R     R:::::RP::::::::P          
;;      GGG::::::GGG:::GR::::::R     R:::::RP::::::::P          
;;         GGGGGG   GGGGRRRRRRRR     RRRRRRRPPPPPPPPPP          
;; -----------------------------------------------------------------------------
;; Grouping
;; -----------------------------------------------------------------------------

#_(defn- sel-and-vec-of-vecs?2 [x]
    (boolean (and (vector? x)
                  (string? (nth x 0 nil))
                  (vec-of-vecs? (nth x 1 nil)))))

#_(defn- dupe-reduce [grouped]
    (reduce-kv (fn [acc k v]
                 (->> v
                      (reduce (fn [acc [_ vc]] (apply conj acc vc)) [])
                      (vector k)
                      (conj acc)))
               []
               grouped))

#_(defn- lvfha-sorted* [coll]
    (into []
          (sort-by #(->> %
                         first
                         (get defs/lvfha-pseudos-order-strs))
                   coll)))

#_(defn- feature-query-sorted* [coll]
    (let [[fq others]
          (partition-by-pred
           #(re-find #"^\@[a-z]" (some-> % (nth 0) name))
           coll)]
      (if (seq fq)
        (into [] (concat others fq))
        coll)))


;; Sorts lvfha and feature queries such as @supports
#_(defn- lvfha-order [coll all-nested-sels]
    (if (some #(contains? defs/lvfha-pseudos-strs %) all-nested-sels)
      (-> coll
          lvfha-sorted*
          feature-query-sorted*)
      coll))


#_(defn- group-shared*
    "Groups things for nesting.
   Postions css properties in front of other selector bits.
   Pseudo-classes are ordered according to defs/lvfha-pseudos-order."
    ;; TODO - make pseudo-ordering override-able.
    [v all-nested-sels dupe-nested-sels]

    (let [        ;; debug?
          ;; (= v [:a :b])

          ;; If there are any duplicate selectors, partition them from others
          [dupe-vecs others]
          (partition-by-pred #(contains? dupe-nested-sels (nth % 0 nil)) v)

          ;; Partition nested and non-nested
          [others-nested others2]
          (partition-by-pred sel-and-vec-of-vecs?2 others)

          ;; Order nested and non-nested
          others
          (apply conj others2 others-nested)

          ;; Potentially group and reduce duplicates
          grouped-dupes
          (some->> dupe-vecs (group-by first) dupe-reduce)

          ;; Create new vec-of-vecs with non-dupes and grouped dupes
          ret*
          (!? 'ret* (apply conj others grouped-dupes))

          ;; Determine if there are selectors with lvfha pseudoclasses
          ;; Optionally resort based on selectors with lvfha pseudoclasses
          ret (lvfha-order ret* all-nested-sels)]

      #_(when debug? (? (keyed [dupe-nested-sels
                                dupe-vecs
                                others
                                grouped-dupes
                                ;; ret*
                                ;; ret
                                ])))
      ret))

#_(defn- order-nested-rules
    [v all-nested-sels nested-rules]
    (let [all-nested-sels (into #{} all-nested-sels)
          non-nested      (filter #(not (contains? all-nested-sels
                                                   (nth % 0 nil)))
                                  v)
          ret*            (into [] (concat non-nested nested-rules))]
      (lvfha-order ret* all-nested-sels)))


#_(defn- group-shared
    [v]
    (let [debug? false #_(= v [:a :b])]
      (if-let [nested-rules (seq (filter sel-and-vec-of-vecs?2 v))]
        (let [all-nested-sels  (map first nested-rules)]
          ;;  (when debug? (!? all-nested-sels))
          ;;  (when debug? (!? (more-than-one? nested-rules)))
          #_(println "\n\n------------------------------")
          (if (more-than-one? nested-rules)
            (let [dupe-nested-sels (->> all-nested-sels
                                        frequencies
                                        (keep (fn [[sel n]] (when (> n 1) sel)))
                                        (into #{}))]
              ;; (when debug? (!? dupe-nested-sels))
              (if (seq dupe-nested-sels)
                (group-shared* v all-nested-sels dupe-nested-sels)
                (order-nested-rules v all-nested-sels nested-rules)))
            (order-nested-rules v all-nested-sels nested-rules)))

        (if (string? v)
          (util/double-quote-data-attr-selector-values v)
          v))))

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
               (str spc k " {\n" (css-block-str v (+ indent 2)) spc "}\n")
               (str spc k ": " v ";\n")))))
    ""
    coll)))

;; (defn grouped-css-declarations [stylemap]
;;   (!? 'grouped-css-declarations
;;       (->> stylemap
;;            pre-hydrated
;;            (postwalk hydrate-css-prop+val)
;;            vector
;;            top-level-maps->vecs
;;            hydrated/hydrated-stacks
;;            ;;  (!? 'hydrated)
;;            ;;  (prewalk group-shared)
;;            ;;  (!? 'grouped)
;;            )))


(defn css-block* [x]
  (if (string? x)
    x
    (let [grouped-css-declarations
          (->> x
               pre-hydrated
               (postwalk hydrate-css-prop+val)
               vector
               top-level-maps->vecs
               hydrated/hydrated-stacks
               ;;  (!? 'hydrated)
               ;;  (prewalk group-shared)
               ;;  (!? 'grouped)
               )]
      (str "{\n" (css-block-str grouped-css-declarations) "}"))))


(defn nested-css-block
  "Returns a potentially nested block of css"
  [args &form &env fname sel]
  (? :- args)
  (let [;; {:keys [conformed-args invalid-args]}
        ;; (schemas/conformed-args args)

        ret
        (some->> args
                 first
                 css-block*)]
    #_(keyed [args &form &env fname sel conformed-args invalid-args])
    #_(when (seq invalid-args)
        ;; (spec/explain ::specs/sx-args args)
        (cssrule-args-warning
         {:fname             fname
          :args              args
          :invalid-args      invalid-args
          :&form             &form
          :&env              &env
          :block             ret
          :display-selector? true
          :sel               sel}))
    ret))

#_(defn nested-css-block2
    "Returns a potentially nested block of css"
    [{:keys [sel stylemap opts &form &env] :as m}]
    ;; clean opts here and issue warning about bad opts
    ;; clean map here and issue warning about bad args
    (let [{:keys [conformed-args invalid-args]}
          (schemas/conformed-args [stylemap])


          ;; TODO - FIX HERE
          ret
          (some->> conformed-args
                   grouped-css-declarations
                   css-block*)]
      #_(keyed [args &form &env fname sel conformed-args invalid-args])
      #_(when (seq invalid-args)
          ;; (spec/explain ::specs/sx-args args)
          (cssrule-args-warning
           {:fname             fname
            :args              args
            :invalid-args      invalid-args
            :&form             &form
            :&env              &env
            :block             ret
            :display-selector? true
            :sel               sel}))
      ret))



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


(defn double-nested-rule [nm blocks]
  (str nm
       " {\n"
       (str/replace (str "  " (str/join "\n" blocks)) #"\n" "\n  ")
       "\n}"))

(defn double-nested-blocks [blocks]
  (str " {\n"
       (str/replace (str "  " (str/join "\n" blocks)) #"\n" "\n  ")
       "\n}"))

;; TODO optimize for speed
;; Maybe this is not needed if you can do post-write validation with lightningcss?
(defn- bad-at-rule-name?
  "Determines wheter user is trying to create an at-rule but supplied an at rule
   without the leading @."
  [sel]
  (boolean
   (and (string? sel)
        (not (str/blank? sel))
        (not (re-find #"^[\.\#\[\@\~\+\*]" sel))
        (< 3 (count sel))
        (re-find #"^[cfiklmnpsv]" (subs sel 0))
        (->> (str/split sel #" ")
             first
             (contains? defs/at-rules)))))


#_(defn css-rule* [sel args &form &env]
  ;; Check if user supplied bad at-rule name, forgetting a leading "@".
  #_(when true #_(= sel ".colorway-neutral")
          (? :pp args #_(-> args first keys)))

  (try (let [sel   (if (string? sel)
                     (util/double-quote-data-attr-selector-values sel)
                     sel)
             fname (or (when-let [sym (nth &form 0 nil)]
                         (when (contains? '#{sx defcss} sym)
                           (str "kushi.core/" sym)))
                       "kushi.core/css-rule")]

         (!? (keyed [sel fname]))
         (if (bad-at-rule-name? sel)

           (bad-at-rule-name-warning sel &form)

           (if (schemas/valid? ::schemas/at-selector sel)

             ;; CSS at-rule -----------------------------------------------
             (let [f     (fn [sel args]
                           (str sel
                                " "
                                (nested-css-block args
                                                  &form
                                                  &env
                                                  fname
                                                  sel)))]
               (cond
                 ;; @ keyframes ---------------------------
                 (str/starts-with? sel "@keyframes")
                 (if-not (schemas/valid? ::schemas/keyframe-selector sel)
                   (bad-at-keyframes-name-warning sel &form)
                   (let [[vecs bad-vecs] (partition-by-pred #(schemas/valid? ::schemas/keyframe %) args)]
                     (if (seq bad-vecs)
                       (bad-at-rule-arg-warning bad-vecs &form)
                       (let [blocks (for [[nested-sel m] vecs]
                                      (f (name nested-sel) [m]))]
                         (double-nested-rule sel blocks)))))

                 ;; @ layers ------------------------------
                 ;; TODO make work with @layer to define multiple rules
                 ;; TODO - share with kushi.css.build.analyze
                 (str/starts-with? sel "@layer")
                 (if-not (schemas/valid? ::schemas/layer-selector sel)
                   (bad-at-layer-name-warning sel &form)
                   (let [[_ layer & sel-bits]
                         (str/split sel #"[\t\n\r\s]+")]
                     (str "@layer " layer " {\n  "
                          (str/replace (f (str/join " " sel-bits) args)
                                       #"\n"
                                       "\n  ")
                          "\n}")))

                 ;; CSS at-rule with nested css rules ------
                 ;; TODO
                 ;;  - created ::nested-css-rule spec
                 ;;  - then use partition-by-pred to remove bad ones and warn
                 (every? #(and (list? %) (= (first %) 'css-rule)) args)
                 (let [blocks (for [[_ nested-sel & style-args] args]
                                (f nested-sel style-args))]
                   (double-nested-rule sel blocks))

                 ;; @ CSS rule with no nested rules --------
                 :else
                 (do (f sel args))))

             ;; Normal css-rule -------------------------------------------
             (if-not (schemas/valid? ::schemas/css-selector sel)
               (do
                 (explain-malli [:and
                                 :string
                                 [:fn #(re-find schemas/css-selector-re %)]]
                                sel
                                (meta &form))

                 (rule-selector-warning (if (map? sel)
                                          (:selector sel)
                                          sel)
                                        &form))

               (let [sel (if (map? sel) (:selector sel) sel)]
                 (when-let [css-str (nested-css-block args
                                                      &form
                                                      &env
                                                      fname
                                                      sel)]
                   (str sel " " css-str)))))))
       (catch #?(:cljs js/Object :clj Throwable)
              e
         (println e))))

(defn normalized-args* [k args]
  (let [[a b c] args]
    (case k
      ::schemas/ruleset
      {:sel      a
       :css-body b
       :opts     nil}

      ::schemas/ruleset-with-options   ; <- ruleset with options
      {:sel      b
       :css-body c
       :opts     a}

      ::schemas/at-rule
      {:sel      a
       :css-body b
       :opts     nil}

      ::schemas/at-rule-with-options   ; <- at-rule with options
      {:sel      b
       :css-body c
       :opts     a}

      ::schemas/css-block              ; <- just a css-block
      {:css-body a}

      ::schemas/css-block-with-options ; <- just a css-block, with options
      {:css-body b
       :opts     a})))

(defn css-comment [comment]
  (when-not (-> comment str str/blank?)
    (let [multi-line-comment? (some-> comment
                                      (str/index-of "\n")
                                      pos?)
          lb                  (when multi-line-comment? "\n")]
      (str "/* " lb comment lb " */\n"))))

(defn semicolon-terminator-for-at-rules 
  "Provide semicolon for at-rules that do not have a css body"
  [sel]
  ;; TODO use schemas for these
  (when (some->> sel (re-find  #"^@charset *$|^@import *|^@custom-media *"))
    ";"))

(defn- css-ruleset-str [m css-block-str]
  (str (some-> m :opts :comment css-comment)
       (some-> m :sel (str " "))
       css-block-str
       (some->> m :sel semicolon-terminator-for-at-rules)))

(defn- at-rule-schema-key [&form k]
  (when (contains? #{::schemas/at-rule-with-options
                     ::schemas/at-rule}
                   k)
    (or (some-> &form
                schemas/css-args-at-rule-narrower-parser
                :key)
        k)))

(defn- bad-style-map-entries [k2 &form args]
  (let [bad-style-map 
        (->> &form
             (m/explain (m/schema k2))
             :errors
             (some #(when 
                     (and (-> % :value map?)
                          (-> %
                              :schema
                              m/form
                              (= [:fn kushi.css.schemas/valid-style-map?])))
                      (->> % :in vec (get-in (vec &form))))))

        bad-entries*
        (reduce-kv 
         (fn [vc k v]
           (if-not (m/validate ::schemas/style-map2-entry [k v])
             (conj vc [k v])
             vc))
         []
         bad-style-map)

        bad-entries   
        (mapv 
         (fn [vc]
           (hifi vc
                 {:display-metadata? false
                  :find              {:path  []
                                      :class :highlight-error}}))
         bad-entries*)

        new-style-map
        (apply dissoc bad-style-map (mapv first bad-entries*))

        conclusion-section-body
        (when (seq bad-entries)
          (bling [:p (str/join "\n\n" bad-entries)]
                 [:br]
                 [:p.italic "All entries must satisfy one of:"]
                 [:p (str/join "\n\n"
                               (mapv (fn [%]
                                       (hifi  
                                        %
                                        {:truncate? false
                                         :find      {:pred  #(contains? bling.explain/malli-schema-kw-tags %)
                                                     :style {:font-weight :bold}}}))
                                     (collect 
                                      (m/validator [:map [:desc :string] [:examples [:vector any?]]])
                                      (schemas/expand-form schemas/registry ::schemas/style-map2-entry))))]
                 [:br]
                 [:p 
                  "The bad entries in the style map will be stripped,"
                  [:br]
                  "and the resulting map will be passed to `css`:"]
                 
                 [:p (hifi (concat (drop-last &form) [new-style-map]))]))
        
        omit-sections 
        [:problem-value]

        new-args
        (when (seq bad-entries)
          (concat (drop-last args) [new-style-map]))]
    {:conclusion-section-label "Bad style map entries:"
     :conclusion-section-body  conclusion-section-body
     :omit-sections            omit-sections
     :new-args                 new-args}))

#_(defn css-rule* [& args]
  (let [&form (concat '[css-rule] args)]
    (try (let [k (? (some-> &form schemas/css-args-schema-loose-parser :key))]
           (if-not k

             ;; Invalid args, did not even pass a loose args parser, so we have no idea
             ;; what the intention was. Print humanized report via
             ;; bling.explain/explain-malli. This report should give examples of various
             ;; args profiles.
             (do
               (explain-malli* (schemas/expand-form schemas/registry ::schemas/css-args-schema-loose)
                               &form
                               (assoc (meta &form)
                                      :display-schema?
                                      false
                                      :preamble-section-label "Failed schema:"
                                      :preamble-section-body  (hifi ::schemas/css-args-schema-loose)
                                      ;; :usage-examples-label Usage examples
                                      :usage-examples-body (some->> ::schemas/css-args-schema-loose
                                                                    m/schema
                                                                    m/deref-all
                                                                    m/properties
                                                                    :examples
                                                                    (mapv #(hifi %))
                                                                    (str/join "\n\n"))
                                      ))
               nil)

             ;; Passed loose args parser, let's try to get a final validator
             (let [k2        (!? 'final-validator-key (or (at-rule-schema-key &form k) k))
                   validator (get schemas/css-sig-validator k2)]
               (if-not validator

                 ;; Warn if loose -> strict validation schemas or logic is broken.
                 ;; This is more a development warning, should not ever surface to user.
                 (do (println (str "No CSS args validator found for profile key: " k))
                     (println &form))

                 ;; Validator was found, validate and clean args
                 (let [valid? (? (validator &form))
                       {:keys [new-args]
                        :as   bad-value-opts}
                       (when-not valid?
                         (or (bad-style-map-entries k2 &form args)))] 
                   ;; If not valid, print something
                   (when-not valid?
                     (explain-malli 
                      (schemas/expand-form schemas/registry k2)
                      &form
                      (merge {:preamble-section-label "Failed schema:"
                              :preamble-section-body  (hifi (keyword (str k2)))
                              :display-schema?        false
                              :callout-opts           {}}
                             ;; Get more options based on detailed validation
                             bad-value-opts)))

                   ;; Normalize existing valid args, or new (cleaned) args into
                   ;; a map based on the profile, dispatch to implementation.
                   (let [{:keys [css-body]
                          :as   m}
                         (assoc (normalized-args* k (or new-args args))
                                :&form
                                &form)]
                     (!? (css-ruleset-str m (css-block* css-body)))))))))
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
               :regex  #"^kushi\.css\."}))))))

(defn css-rule-impl [args &form]
  ;; First, we use a Malli parser for a "loose" validation and narrowing based
  ;; on the profile of the args. In the majority of cases, this will yield the 
  ;; keyword of the loose schema in the registry that we can use to resolve
  ;; another keyword which maps to a schema in the registry to use for the final
  ;; validation. This final schema also has a pre-compiled validator, which will
  ;; be used to validate the args. The staged validation strategy helps
  ;; construct a more accurate warning if there is a problem with the args.
  (try 
    (let [k (some-> &form schemas/css-args-schema-loose-parser :key)]
      (if-not k

        ;; Invalid args, did not even pass a loose args parser, so we have no idea
        ;; what the intention was. Print humanized report via
        ;; bling.explain/explain-malli. This report should give examples of various
        ;; args profiles.
        (do
          (explain-malli* 
           (schemas/expand-form schemas/registry ::schemas/css-args-schema-loose)
           &form
           (assoc (meta &form)
                  :display-schema?
                  false
                  :preamble-section-label "Failed schema:"
                  :preamble-section-body  (hifi ::schemas/css-args-schema-loose)
                  ;; :usage-examples-label Usage examples
                  :usage-examples-body (some->> ::schemas/css-args-schema-loose
                                                m/schema
                                                m/deref-all
                                                m/properties
                                                :examples
                                                (mapv #(hifi %))
                                                (str/join "\n\n"))))
          nil)

        ;; Passed loose args parser, let's try to get a final validator
        (let [k2        (!? 'final-validator-key
                            (or (at-rule-schema-key &form k) k))
              validator (get schemas/css-sig-validator k2)]
          (if-not validator

            ;; Warn if loose -> strict validation schemas or logic is broken.
            ;; This is more a development warning, should not ever surface to user.
            (do (println (str "No CSS args validator found for profile key: " k))
                (println &form))

            ;; Validator was found, validate and clean args
            (let [valid? (validator &form)
                  {:keys [new-args]
                   :as   bad-value-opts}
                  (when-not valid?
                    (or (bad-style-map-entries k2 &form args)))] 
              ;; If not valid, print something
              (when-not valid?
                (explain-malli 
                 (schemas/expand-form schemas/registry k2)
                 &form
                 (merge {:preamble-section-label "Failed schema:"
                         :preamble-section-body  (hifi (keyword (str k2)))
                         :display-schema?        false
                         :callout-opts           {}}
                        ;; Get more options based on detailed validation
                        bad-value-opts)))

              ;; Normalize existing valid args, or new (cleaned) args into
              ;; a map based on the profile, dispatch to implementation.
              (let [{:keys [css-body]
                     :as   m}
                    (assoc (normalized-args* k (or new-args args))
                           :&form
                           &form)]
                (!? (css-ruleset-str m (css-block* css-body)))))))))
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
          :regex  #"^kushi\.css\."})))))

#?(:clj
   (defmacro ^:public css-rule
   "Returns a serialized css ruleset, with selector and potentially nested css
   block.

   Accepts multiple calling conventions (arities/argument profiles), which are
   normalized to a single options map and forwarded to the underlying
   implementation.

   Examples:"
     [& args]
     (css-rule-impl args &form)))


(defmacro ^:public ?css-rule
  "Returns a serialized css ruleset, with selector and potentially nested css
   block."
  [sel & args]

  ;; TODO - cannot use css-rule, go down to lower level
  ;; (printcss (css-rule sel args &form &env))

  )
