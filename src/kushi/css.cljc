;; TODO


;; Get wizard working


;; Need to do bad-args inside explain-malli


;; remove bad args inside machinery
;; right before you pass to css-block*


;; Force header "Bad arg to jcss.css/rule"


;; Turn off validation


;; Options from block-at-rule passed down


;; POI zoom into certain area


;; call stylesheet `css`


;; options to `css`


;; memoization?





;; Test validation logic with `_` in `[data=\"foo_bar\"]`


;; Move fallback-value macro out of util
;; beautify css as separate lib


;; Refactor util namespace, don't need alot of that stuff.
;; Refactor hydrate and remove extras
;; Fold defs, cssfn, media, and hydrated into main css namespace. Maybe util?
;; Remove specs.cljc. (only after you get shit working in regular kushi)
;; Lift remainder out of css so just jcss.api, jcss.schemas, jcss.terse, maybe jcss.util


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
    :.foo    :10px
    :.height :200px)]

  (at-layer "sub-layer"
            [".foo" {:color :red}]))

;; defcss       macro  (takes sel and & args, returns nil)
;; css          fn     (takes sel and & args, returns string)
;; css-block    fn     (takes & args, returns string)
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
   [kushi.css.schemas :as schemas]
   [kushi.css.util :as util :refer [beautify-css
                                    collect
                                    keyed
                                    partition-by-pred
                                    printcss
                                    spaces
                                    more-than-one? 
                                    vec-of-vecs? 
                                    nameable?
                                    when->>
                                    when->]]
  ;;  [kushi.css.media :as media]
   [kushi.css.terse :as terse]
   [kushi.css.schemas :as schemas]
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


;; -----------------------------------------------------------------------------
;; MEDIA
;; -----------------------------------------------------------------------------
(def default-kushi-responsive
  [:xsm {:min-width :480px}
   :sm {:min-width :640px}
   :md {:min-width :768px}
   :lg {:min-width :1024px}
   :xl {:min-width :1280px}
   :xxl {:min-width :1536px}])

(defn media* [vc] (apply array-map vc))

(def media (media* default-kushi-responsive))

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

(defn- unwrap-quoted-symbol [x]
  (or (some->> x
               (when->> list?)
               (when->> #(= 2 (count %)))
               second
               (when->> symbol?)
               name
               (str "'")
               symbol)
      x)

  #_(if (and (list? x)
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

(defn hydrated-css-var [s]
  (let [css-comma-separated-coll
        (-> s
            (str/replace #"\|\|" "____*DOUBLE-BAR*____")
            (str/split #"\|")
            (->> (map #(str/replace % #"____\*DOUBLE-BAR\*____" "||"))))

        ret
        (->> css-comma-separated-coll
             (map
              (fn [s]
                (map #(if (str/starts-with? % "$")
                        (hydrated-css-var-with-fallbacks %)
                        %)
                     (str/split s #":"))))
             (map #(str/join " " %))
             (str/join ", "))]
    ret))

(defn runtime-vars-hydrated [v]
  (let [runtime-vars-hydrated (str+ v)
        ret                   (hydrated-css-var runtime-vars-hydrated)]
    ret))


;; Should this be multi-arity so we can do `(hydrated-val :1px:solid:red)` ?
(defn hydrated-val
  "For hydrating values that are potentially shorthand or cssvars."
  [p v]
  (let [v (as-str v)
        p (as-str p)]
    (if-let [m (and (not (re-find #"[-: ]" v))
                    (get-in terse/shorthand-syntax
                            [:enums p]))]
      (get m v (runtime-vars-hydrated v))
      (runtime-vars-hydrated v))))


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
  (callout {:type          :warning
            :label-theme   :marquee
            :border-weight :bold
            :padding-top   1}
           (bling [:p
                   [:italic "Unknown breakpoint:"]
                   [:br]
                   (bling.core/with-ascii-underline
                     (bling [:bold.red prop])
                     {:line-index            0
                      :text-decoration-color :red})]
                  [:italic "Must be one of:"]
                  [:br]
                  (hifi (->> media
                             keys
                             (mapv #(->> %
                                         as-str
                                         (str "media/")
                                         keyword))
                             (into #{}))))))

(defn hydrated-prop2 [prop]
  (str/replace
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
         prop))
   #"_"
   " "))

(defn- hydrate-vector-values [prop v]
  (cond
    (schemas/valid? ::schemas/vector-of-scalars v)
    [prop (str/join ", " v)]))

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
      [prop
       (mapv #(if (vector? %)
                (let [children->strs
                      (mapv (fn [x] (hydrated-val prop x)) %)]
                  (str/join " " children->strs))
                %)
             v)]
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

(defn- quoted-cssfn? [x]
  (schemas/valid? ::schemas/quoted-cssfn-list x))

(defn- normalized-css-fn-seq*
  "If cssfn list is a Cons like `(quote (calc (+ 1 2)))`, it gets converted to
   `(calc (+ 1 2))`"
  [v]
  (if (schemas/valid? ::schemas/quoted-cssfn-list v)
    (second v)
    v))

(defn- cssfn-arg [x]
  (if (vector? x)
    (str/join " " (mapv cssfn-arg x))
    (-> x as-str symbol)))

(defn hydrated-cssfn
  "For hydrating values represented as nested vectors.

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
    (let [[cssfn-sym & args :as form] x]
      (cond
        ;; Arithmetic ops needs to be converted to infix
        (contains? '#{+ - * /} cssfn-sym)
        (->> args
             (mapv cssfn-arg)
             (interpose cssfn-sym)
             pr-str)

        ;; Does not need to be wrapped in "()", and always take single,
        ;; first arg, which should be a css arithmetic fn like '(+ 1 3)
        (contains? '#{calc abs} cssfn-sym)
        (str cssfn-sym (first args))

        ;; Take more than one expression and uses space syntax
        (contains? '#{'rgb rgba hsl hsla hwb lab lch oklab oklch color drop-shadow}
                   cssfn-sym)
        (str cssfn-sym "(" (str/join " " (mapv cssfn-arg args)) ")")

        :else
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

(defn dequote-cssfn [x]
  (if (quoted-cssfn? x)
    (normalized-css-fn-seq* x)
    x))

(defn kw->cssvar [x]
  (some->> x
           (when->> keyword?)
           name
           (re-find #"^\$\S+")))

(defn hydrated-css-var2 [x]
  (or (some->> x kw->cssvar hydrated-css-var)
      x))

(defn- sorted-lvfha [coll]
  (into []
        (sort-by #(->> % 
                       first
                       (get defs/lvfha-pseudos-order-strs))
                 coll)))

(defn- sorted-other [coll]
  (into []
        (sort-by #(->> % first)
                 coll)))

(defn- sorted-nested [coll]
  (into []
        (sort-by #(->> % first)
                 coll)))

(defn- sorted-mqs [coll]
  (sort-by (fn [[k]]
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
             (!? x)
             (!? ret)))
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

(defn- map->vec [v]
  (if (map? v) (into [] v) v))

(defn top-level-maps->vecs
  [vc]
  (some->> vc
           (map #(into [] %))
           (apply concat)
           (apply conj [])
           (postwalk map->vec)))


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


(defn cleaned [coll]
  coll)

(defn css-block* [x]
  (if (string? x)
    x
    (let [grouped-css-declarations
          (->> x
               cleaned
               pre-hydrated
               (postwalk hydrate-css-prop+val)
               vector
               top-level-maps->vecs
               hydrated-stacks)]
      (str "{\n" (css-block-str grouped-css-declarations) "}"))))


;;                AAA                    PPPPPPPPPPPPPPPPP        IIIIIIIIII
;;               A:::A                   P::::::::::::::::P       I::::::::I
;;              A:::::A                  P::::::PPPPPP:::::P      I::::::::I
;;             A:::::::A                 PP:::::P     P:::::P     II::::::II
;;            A:::::::::A                  P::::P     P:::::P       I::::I  
;;           A:::::A:::::A                 P::::P     P:::::P       I::::I  
;;          A:::::A A:::::A                P::::PPPPPP:::::P        I::::I  
;;         A:::::A   A:::::A               P:::::::::::::PP         I::::I  
;;        A:::::A     A:::::A              P::::PPPPPPPPP           I::::I  
;;       A:::::AAAAAAAAA:::::A             P::::P                   I::::I  
;;      A:::::::::::::::::::::A            P::::P                   I::::I  
;;     A:::::AAAAAAAAAAAAA:::::A           P::::P                   I::::I  
;;    A:::::A             A:::::A        PP::::::PP               II::::::II
;;   A:::::A               A:::::A       P::::::::P               I::::::::I
;;  A:::::A                 A:::::A      P::::::::P               I::::::::I
;; AAAAAAA                   AAAAAAA     PPPPPPPPPP               IIIIIIIIII
;; -----------------------------------------------------------------------------
;; Public API
;; -----------------------------------------------------------------------------




(defn css-comment [comment]
  (when-not (-> comment str str/blank?)
    (let [ml? (util/multi-line-str? comment)
          lb                  (when ml? "\n")
          comment (if ml? (util/str-ml comment) comment)]
      (str "/* "
           lb
           comment
           lb
           (when-not ml? " ")
           "*/\n"))))

(defn- css-ruleset-str [m css-block-str]
  (str (some-> m :sel (str " "))
       css-block-str))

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


(defn- bad-entries [k2 &form]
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

        {:keys [new-style-map bad-entries*]} 
        (walk-validate (m/validator ::schemas/style-map2-entry)
                       schemas/maybe-entry-with-style-map-value-validator
                       bad-style-map)

        bad-entries
        (some->> bad-entries* 
                 seq
                 (reduce
                  (fn [acc vc]
                    (if-not (schemas/maybe-entry-with-style-map-value-validator vc)
                      (conj acc
                            (hifi (let [[k v] vc]
                                    [k (if (map? v)
                                         {(symbol "") (symbol "... ")} 
                                         v)])
                                  {:display-metadata? false
                                   :find              {:path  []
                                                       :class :highlight-error}}))
                      acc))
                  []))]
    (when bad-entries
      (keyed [bad-entries new-style-map]))))

(defn- map-entry-specs 
  "Collects and formats all the relevant subforms within the map-entry schema,
   for display via explain-malli."
  []
  (str/join
   "\n\n"
   (mapv (fn [%]
           (hifi  
            %
            {:truncate? false
             :find      {:pred  #(contains? bling.explain/malli-schema-kw-tags %)
                         :style {:font-weight :bold}}}))
         (collect 
          (m/validator [:map [:desc :string] [:examples [:vector any?]]])
          (schemas/expand-form schemas/registry ::schemas/style-map2-entry)))))

(defn- bad-style-map-entries [k2 &form]
  (when-let [{:keys [new-style-map bad-entries]} (bad-entries k2 &form)]
    (let [conclusion-section-body
          (bling [:p (str/join "\n\n" bad-entries)]
                 [:br]
                 (when (< 1 (count bad-entries))
                   [:p.italic
                    "Some of the bad entries above may be nested."])
                 [:p.italic "All entries must satisfy one of:"]
                 [:p (map-entry-specs)]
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
       :new-map                  new-style-map})))


(defn- resolve-form-meta [&form opts]
  (if-let [m (when-not (meta &form)
               (some-> opts (when-> map?) :at))]
    (with-meta &form m)
    &form))

(defn- explain-level-2 [k2 &form bad-value-opts]
  (explain-malli* 
   (schemas/expand-form schemas/registry k2)
   &form
   (merge (meta &form) ; <- So we can get file, line, and column
          {:registry               schemas/registry
           :preamble-section-label "Failed schema:"
           :preamble-section-body  (hifi (keyword (str k2)))
           :display-schema?        false
           :callout-opts           {}}
          ;; Get more options based on detailed validation
          bad-value-opts)))


(defn- explain-level-1 [form-meta]
  (do
    (explain-malli* 
     (schemas/expand-form schemas/registry ::schemas/css-args-schema-loose)
     form-meta
     (assoc (meta form-meta)
            :display-schema? false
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
    nil))

(defn rule* [sel m &form opts]
  (try 
    (let [&form (resolve-form-meta (? &form) opts)
          k     (? (some-> &form schemas/css-args-schema-loose-parser :key))]
      (if-not k
        ;; Invalid args, did not even pass a loose args parser, so we have no idea
        ;; what the intention was. Print humanized report via
        ;; bling.explain/explain-malli. This report should give examples of various
        ;; args profiles.
        (explain-level-1 &form)        
        (let [k2        (? 'final-validator-key
                            (or (at-rule-schema-key &form k) k))
              validator (get schemas/css-sig-validator k2)]
          (if-not validator

            ;; Warn if loose -> strict validation schemas or logic is broken.
            ;; This is more a development warning, should not ever surface to user.
            (do (println (str "No CSS args validator found for profile key: " k))
                (println &form))

            ;; Validator was found, validate and clean args
            (let [
                  valid? (validator &form)
                  {:keys [new-style-map]
                   :as   bad-value-opts}
                  (when-not valid?
                    (or (bad-style-map-entries k2 &form)
                        ;; TODO - Add entries for other bad types if necessary
                        ))
                  ]

              ;; If not valid, print something
              (when-not valid?
                (explain-level-2 k2 &form bad-value-opts))

              ;; Normalize existing valid args, or new (cleaned) args into
              ;; a map based on the profile, dispatch to implementation.
              (let [{:keys [css-body]
                     :as   m}
                    (assoc {:sel      sel
                            :css-body (or new-style-map (? m))}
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
          :regex  #"^kushi\.css"})))))


(defn ^:public rule
  "Accepts a selector and a style-map.

   Returns a serialized css ruleset, with selector and potentially nested css
   block.

   Examples:
   <Add some examples>"
  ([sel m]
   (rule* sel m (list 'rule sel m) nil))
  ([sel m opts]
   (rule* sel m (list 'rule sel m) opts)))


(defmacro ^:public ?css-rule
  "Returns a serialized css ruleset, with selector and potentially nested css
   block."
  [sel & args]

  ;; TODO - cannot use css-rule, go down to lower level
  ;; (printcss (css-rule sel args &form &env))

  )

(defmacro ^:public at [] (meta &form))

(declare layer-arg)

;; If we go with rule for css, should this be css ?
(defn stylesheet [& args]
  (str/join "\n\n" (mapv layer-arg args)))

(defn- layer-arg [x]
  (cond
    (string? x)
    x
    (vector? x)
    (let [[sel m] x]
      (css-ruleset-str {:sel sel :css-body m}
                       (css-block* m)))))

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
                          (when-> list?)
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

;; -----------------------------------------------------------------------------
;; Statement at-rules
;; -----------------------------------------------------------------------------


(defn ^:public at-import
  {:examples [{:desc  "Import a stylesheet"
               :forms '[[(at-import "\"custom.css\"")
                         "@import \"custom.css\";"]]}
              {:desc  "With a media query"
               :forms '[[(at-import "\"fine-print.css\" print")
                         "@import \"fine-print.css\" print;"]]}
              {:desc  "With a cascade layer"
               :forms '[[(at-import "\"theme.css\" layer(utilities)")
                         "@import \"theme.css\" layer(utilities);"]]}]}
  ([s]
   (str "@import " s ";")))


(defn ^:public at-namespace
  {:examples [{:desc  "Default namespace"
               :forms '[[(at-namespace "url(http://www.w3.org/1999/xhtml)")
                         "@namespace url(http://www.w3.org/1999/xhtml);"]]}
              {:desc  "Prefixed namespace"
               :forms '[[(at-namespace "svg url(http://www.w3.org/2000/svg)")
                         "@namespace svg url(http://www.w3.org/2000/svg);"]]}]}
  ([s]
   (str "@namespace " s ";")))


(defn ^:public at-charset
  {:examples [{:desc  "Declare character encoding"
               :forms '[[(charset "utf-8")
                         "utf-8"]]}]}
  [s] s)


;; -----------------------------------------------------------------------------
;; Conditional block at-rules (nestable, wrap other rules)
;; -----------------------------------------------------------------------------

(defn rule* [sel m &form opts]
  (try 
    (let [&form (resolve-form-meta &form opts)
          k     (some-> &form schemas/css-args-schema-loose-parser :key)]
      (if-not k
        ;; Invalid args, did not even pass a loose args parser, so we have no idea
        ;; what the intention was. Print humanized report via
        ;; bling.explain/explain-malli. This report should give examples of various
        ;; args profiles.
        (explain-level-1 &form)        
        (let [k2        (? 'final-validator-key
                            (or (at-rule-schema-key &form k) k))
              validator (get schemas/css-sig-validator k2)]
          (if-not validator

            ;; Warn if loose -> strict validation schemas or logic is broken.
            ;; This is more a development warning, should not ever surface to user.
            (do (println (str "No CSS args validator found for profile key: " k))
                (println &form))

            ;; Validator was found, validate and clean args
            (let [
                  valid? (validator &form)
                  {:keys [new-style-map]
                   :as   bad-value-opts}
                  (when-not valid?
                    (or (bad-style-map-entries k2 &form)
                        ;; TODO - Add entries for other bad types if necessary
                        ))
                  ]

              ;; If not valid, print something
              (? bad-value-opts)
              (when-not valid?
                (explain-level-2 k2 &form {} #_bad-value-opts))

              ;; Normalize existing valid args, or new (cleaned) args into
              ;; a map based on the profile, dispatch to implementation.
              (let [css-body (or new-style-map m)
                    m        (assoc {:sel      (as-str sel)
                                     :css-body css-body}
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
          :regex  #"^kushi\.css"})))))

(defn- block-at-rule
  {:malli/schema [:cat
                  [:enum 'at-layer 'at-media 'at-container 'at-scope]
                  ::css-indentifier-name
                  [:* [:or
                       :string 
                       ::schemas/style-map2-entry]]]}
  [at-rule-id at-rule-id-name args]
  (let [&form (apply list
                     (get defs/at-rules-syms-by-id at-rule-id)
                     at-rule-id-name
                     args)
        &form (resolve-form-meta &form nil)
        k     (some-> &form schemas/css-args-schema-loose-parser :key)]
    (if-not k
      ;; Invalid args, did not even pass a loose args parser, so we have no idea
      ;; what the intention was. Print humanized report via
      ;; bling.explain/explain-malli. This report should give examples of various
      ;; args profiles.
      (explain-level-1 &form)        
      (let [k2        (!? 'final-validator-key
                          (or (at-rule-schema-key &form k) k))
            validator (get schemas/css-sig-validator k2)]
        (if-not validator

          ;; Warn if loose -> strict validation schemas or logic is broken.
          ;; This is more a development warning, should not ever surface to user.
          (do (println (str "No CSS args validator found for profile key: " k))
              (println &form))

          ;; Validator was found, validate and clean args
          (let [
                valid? (validator &form)
                {:keys [new-style-map]
                 :as   bad-value-opts}
                (when-not valid?
                  (or (bad-style-map-entries k2 &form)
                      ;; TODO - Add entries for other bad types if necessary
                      ))]

            (!? bad-value-opts)
            ;; If not valid, print something
            (when-not valid?
              (explain-level-2 k2 &form bad-value-opts))

            ;; Normalize existing valid args, or new (cleaned) args into
            ;; a map based on the profile, dispatch to implementation.
            (str at-rule-id
                 " " 
                 at-rule-id-name
                 " {\n  "
                 (->> args
                      (mapv layer-arg)
                      (join+indent-strings "  "))
                 "\n}")))))
    ))


(defn ^:public at-layer
  {:examples [{:desc  "Named layer with rules"
               :forms '[[(at-layer "utilities"
                                   [".padding-sm" {:padding "0.5rem"}])
                         "@layer utilities {
                           .padding-sm {
                             padding: 0.5rem;
                           }
                         }"]]}
              {:desc  "Named layer with multiple rule blocks"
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
                         }"]]}]}
  [s & args]
  (block-at-rule "@layer" s args)
  #_(str "@layer " s
       " {\n  "
       (->> args
            (mapv layer-arg)
            (join+indent-strings "  "))
       "\n}"))

(defn ^:public at-media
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
                         }"]]}]}
  [s & args]
  (block-at-rule "@media" s args)
  #_(str "@media " s
       " {\n  "
       (->> args
            (mapv layer-arg)
            (join+indent-strings "  "))
       "\n}"))



(defn ^:public at-supports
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
                         }"]]}]}
  [s & args]
  (block-at-rule "@media" s args)
  #_(str "@supports " s
       " {\n  "
       (->> args
            (mapv layer-arg)
            (join+indent-strings "  "))
       "\n}"))


(defn ^:public at-container
  {:examples [{:desc  "With a <size-query>"
               :forms '[[(at-container "(width > 400px)"
                                       ["h2" {:font-size "1.5em"}])
                         "@container (width > 400px) {
                           h2 {
                             font-size: 1.5em;
                           }
                         }"]]}
              {:desc  "With an optional <container-name>"
               :forms '[[(at-container "@container tall (height > 30rem)"
                                       ["p" {:line-height 1.6}])
                         "@container tall (height > 30rem) {
                             p {
                               line-height: 1.6;
                             }
                           }"]]}]}
  [s & args]
  (block-at-rule "@media" s args)
  #_(str "@container " s
       " {\n  "
       (->> args
            (mapv layer-arg)
            (join+indent-strings "  "))
       "\n}"))

;; -----------------------------------------------------------------------------
;; Descriptor block at-rules (name + declaration map)
;; -----------------------------------------------------------------------------

(defn ^:public at-keyframes
  {:examples [{:desc  "Simple from/to animation"
               :forms '[[(keyframes "slide-in"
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
               :forms '[[(keyframes "fade-move"
                                    {"0%"   {:opacity 0 :top "0"}
                                     "50%"  {:opacity 1 :top "50px"}
                                     "100%" {:opacity 0 :top "100px"}})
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
                           }}"]]}]}
  [s m]
  (str "@keyframes " s
       (rule* nil m (list 'at-keyframes s m) nil)))


(defn at-font-face 
  {:schema [:map]}
  [m]
  (str "@font-face "
       (rule nil
             (reduce-kv 
              (fn [m k v]
                (assoc m k (wrap-font-face-string-values k v)))
              {}
              m))))

(defn ^:public at-counter-style
  {:examples [{:desc  "Cyclic counter with emoji symbol"
               :forms '[[(at-counter-style "thumbs"
                                           {:system  "cyclic"
                                            :symbols "\"\\1F44D\""
                                            :suffix  "\" \""})
                         "@counter-style thumbs {
                           system: cyclic;
                           symbols: \"\\1F44D\";
                           suffix: \" \";
                         }"]]}
              {:desc  "Fixed counter with box-drawing characters"
               :forms '[[(at-counter-style "circled-alpha"
                                           {:system  "fixed"
                                            :symbols "Ⓐ Ⓑ Ⓒ Ⓓ Ⓔ"
                                            :suffix  "\" \""})
                         "@counter-style circled-alpha {
                           system: fixed;
                           symbols: Ⓐ Ⓑ Ⓒ Ⓓ Ⓔ;
                           suffix: \" \";
                         }"]]}]}
  [s m]
  (str "@counter-style " s " " (rule nil m)))


(defn ^:public at-page
  {:examples [{:desc  "Basic page with margins and size"
               :forms '[[(at-page {:size   "8.5in 9in"
                                   :margin "1cm"})
                         "@page {
                           size: 8.5in 9in;
                           margin: 1cm;
                         }"]]}
              {:desc  "With a :first pseudo-class"
               :forms '[[(at-page ":first"
                                  {:margin-top "2cm"})
                         "@page :first {
                           margin-top: 2cm;
                         }"]]}
              {:desc  "With a :left pseudo-class"
               :forms '[[(at-page ":left"
                                  {:margin-left "4in"
                                   :margin-right "2in"})
                         "@page :left {
                           margin-left: 4in;
                           margin-right: 2in;
                         }"]]}]}
  ([m]
   (str "@page " (rule nil m)))
  ([pseudo m]
   (str "@page " pseudo " " (rule nil m))))


(defn- wrap-property-syntax [k v]
  (if (and (contains? #{"syntax" :syntax} k)
           (string? v)
           (not (double-quoted-string v)))
    (str "\"" v "\"")
    v))

(defn ^:public at-property
  {:examples [{:desc  "Custom color property"
               :forms '[[(at-property "--my-color"
                                      {:syntax        "<color>"
                                       :inherits      "false"
                                       :initial-value "rebeccapurple"})
                         "@property --my-color {
                           syntax: \"<color>\";
                           inherits: false;
                           initial-value: rebeccapurple;
                         }"]]}
              {:desc  "Custom length property"
               :forms '[[(at-property "--my-width"
                                      {:syntax        "<length>"
                                       :inherits      "true"
                                       :initial-value "0px"})
                         "@property --my-width {
                           syntax: \"<length>\";
                           inherits: true;
                           initial-value: 0px;
                         }"]]}]}
  [s m]
  (str "@property " s " "
       (rule nil
             (reduce-kv
              (fn [acc k v]
                (assoc acc k (wrap-property-syntax k v)))
              {}
              m))))


(defn ^:public at-position-try
  {:examples [{:desc  "Position fallback below the anchor"
               :forms '[[(at-position-try "--custom-bottom"
                                          {:top          "anchor(bottom)"
                                           :justify-self "anchor-center"})
                         "@position-try --custom-bottom {
                           top: anchor(bottom);
                           justify-self: anchor-center;
                         }"]]}
              {:desc  "Position fallback to the left of the anchor"
               :forms '[[(at-position-try "--custom-left"
                                          {:position-area "left"
                                           :width         "100px"
                                           :margin-right  "10px"})
                         "@position-try --custom-left {
                           position-area: left;
                           width: 100px;
                           margin-right: 10px;
                         }"]]}]}
  [s m]
  (str "@position-try " s " " (rule nil m)))


(defn ^:public at-view-transition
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
                         }"]]}]}
  [m]
  (str "@view-transition " (rule nil m)))


;; -----------------------------------------------------------------------------
;; @scope, @starting-style (wrap nested rules)
;; -----------------------------------------------------------------------------


(defn ^:public at-scope
  {:examples [{:desc  "Basic scope with a root selector"
               :forms '[[(at-scope "(.article-body)"
                                   ["img" {:border           "5px solid black"
                                           :background-color "goldenrod"}])
                         "@scope (.article-body) {
                           img {
                             border: 5px solid black;
                             background-color: goldenrod;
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
                         }"]]}]}
  [s & args]
  (block-at-rule "@scope " s args))


(defn ^:public at-starting-style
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
                         }"]]}]}
  [& args]
  (str "@starting-style {\n  "
       (->> args
            (mapv layer-arg)
            (join+indent-strings "  "))
       "\n}"))


;; -----------------------------------------------------------------------------
;; @at-font-features-values (wrap nested rules)
;; -----------------------------------------------------------------------------

(defn ^:public at-font-feature-values
  {:examples [{:desc  "Define a swash feature value"
               :forms '[[(at-font-feature-values "\"Palatino Linotype\""
                                                  {"@swash" {:fancy 2}})
                         "@font-feature-values \"Palatino Linotype\" {
                           @swash {
                             fancy: 2;
                           }
                         }"]]}
              {:desc  "Multiple feature value blocks"
               :forms '[[(at-font-feature-values "\"Roboto\""
                                                  {"@styleset"  {:nice-style 12}
                                                   "@ornaments" {:fleurons 1}})
                         "@font-feature-values \"Roboto\" {
                           @styleset {
                             nice-style: 12;
                           }
                           @ornaments {
                             fleurons: 1;
                           }
                         }"]]}]}
  [font-family m]
  (rule nil (str "@font-feature-values " font-family) m))
