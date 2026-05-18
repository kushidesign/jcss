(ns kushi.css.hydrated
  (:require
   [fireworks.core :refer [? !? ?> !?>]]
   [clojure.string :as string]
   [clojure.walk :refer [prewalk postwalk]]
   [fireworks.macros :refer [keyed]]
   [lasertag.core]
   [bling.core :refer [bling callout point-of-interest]]
   [bling.hifi :refer [hifi]]
   [kushi.css.defs :as defs]
   [kushi.css.media :as media]
   [kushi.css.shorthand :as shorthand]
   [kushi.css.cssfn]
   [kushi.css.schemas :as schemas]
   [kushi.css.util :refer [more-than-one? partition-by-pred vec-of-vecs? when-> when->>]]
   [clojure.walk :as walk]
   [clojure.string :as str]))


;; TODO - would there ever be any quoted backticks in css val?
(defn str+ [s]
  (if (string/index-of s "`")
    (-> s
        (string/replace schemas/css-custom-property-re
                        "var(--$1)")
        (string/replace schemas/runtime-var-re
                        "var(--_$1)"))
    s))


(defn as-str [x]
  (str (if (or (keyword? x) (symbol? x)) (name x) x)))

(defn hydrated-css-var-fallback [s]
  (when s
    (str ", "
         (if (string/starts-with? s "$")
           (str "var(--" (subs s 1) ")")
           s))))

(defn hydrated-css-var-with-fallbacks [s]
  (let [[a b c]
        (take 3 (string/split s #"\|\|"))]
    (str "var(--"
         (subs a 1)
         (hydrated-css-var-fallback b)
         (hydrated-css-var-fallback c)
         ")")))

(defn hydrated-css-var [s]
  (let [css-comma-separated-coll
        (-> s
            (string/replace #"\|\|" "____*DOUBLE-BAR*____")
            (string/split #"\|")
            (->> (map #(string/replace % #"____\*DOUBLE-BAR\*____" "||"))))

        ret
        (->> css-comma-separated-coll
             (map
              (fn [s]
                (map #(if (string/starts-with? % "$")
                        (hydrated-css-var-with-fallbacks %)
                        %)
                     (string/split s #":"))))
             (map #(string/join " " %))
             (string/join ", "))]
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
                    (get-in shorthand/shorthand-syntax
                            [:enums p]))]
      (get m v (runtime-vars-hydrated v))
      (runtime-vars-hydrated v)))
  #_(cond
      (css-fn? v)
      (hydrated-css-fn v)

      :else
      (let [nv (as-str v)
            np (as-str p)]
        (if-let [m (and (not (re-find #"[-: ]" nv))
                        (get-in shorthand/shorthand-syntax
                                [:enums np]))]
          (get m nv (runtime-vars-hydrated nv))
          (runtime-vars-hydrated nv)))))

;; -----------------------------------------------------------------------------
;; -----------------------------------------------------------------------------
;; "Bunching" reduction fns start 
;; -----------------------------------------------------------------------------
;;
;; This `stack-with-bunched` function below is an alternative to the above
;; `stack-unbunched`. Probably should not use this. Or mabye figure out how
;; to do this automatically when applicable?
;;
;; Given the following example, where the author chooses a little repetition
;; over more nested maps at the call site:
;; (css
;;   'foo
;;   :>p:last-child:c--blue
;;   :>p:last-child:after:c--orange
;;   {:>p:last-child:after:content "\"my-content\""})
;;
;; Will return a data structure that will subsequently get transformed
;; into the following nested css:
;; .foo {
;;   &>p:last-child {
;;     color: blue;
;;   }
;;   &>p:last-child::after {
;;     color: orange;
;;     content: "my-content";
;;   }
;; }

;; Contrast this with example in `stack-unbunched` comments 
;; There are some tradeoffs


;; -----------------------------------------------------------------------------
;; "Bunching" reduction end 
;; -----------------------------------------------------------------------------


(defn hydrated-prop
  [v]
  (let [s (name v)
        m      shorthand/shorthand-syntax]
    (if (and (not (string/index-of s "-"))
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
                  (hifi (->> media/media
                             keys
                             (mapv #(->> %
                                         name
                                         (str "media/")
                                         keyword))
                             (into #{}))))))

(defn hydrated-prop2 [prop]
  (str/replace
   (if (schemas/valid? ::schemas/breakpoint prop)
     (if-let [m (get media/media
                     (keyword
                      (name (if (string? prop)
                              (keyword prop)
                              prop))))]
       (media/m->hydrated-mq m)
       (do (unknown-breakpoint-warning prop)
           "@media not all"))
     (-> prop name hydrated-prop))
   #"_"
   " "))

;; TODO make separate version for stack-with-bunched

(defn- hydrate-vector-values [prop v]
  (cond
    (schemas/valid? ::schemas/vector-of-scalars v)
    [prop (string/join ", " v)]

    ;; (schemas/valid? ::schemas/vector-of-cssfns v)
    ;; [prop (string/join ", " (mapv hydrated-css-fn v))]

    ;; (schemas/valid? ::schemas/vector-of-scalars-and-cssfns v)
    ;; [prop (string/join ", " (mapv #(if (list? %) (hydrated-css-fn %) %) v))]
    ))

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
                  (string/join " " children->strs))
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

;; (defn- linear-gradient-walk [fallback x]
;;   (if (css-fn? x)
;;     (let [[cssfn-sym & args] (normalized-css-fn-seq* x)]
;;       (if-let [f (resolve-css-fn cssfn-sym)]
;;         (apply f args)
;;         fallback))
;;     x))

(defn- cssfn-arg [x]
  (if (vector? x)
    (string/join " " (mapv cssfn-arg x))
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
        (str cssfn-sym "(" (string/join " " (mapv cssfn-arg args)) ")")

        :else
        (str cssfn-sym "(" (string/join ", " (mapv cssfn-arg args)) ")"))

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
                            @media/hydrated-breakpoints)))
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
