(ns jcss.util
  (:require
   [fireworks.core :refer [? !? ?> !?>]]
   [fireworks.pp :refer [pprint]]
   [clojure.string :as str]
   [bling.core :refer [bling]]
   [clojure.spec.alpha :as s]))

(defn ^:public when->
  "If `(= (pred x) true)`, returns x, otherwise nil.
   Useful in a `clojure.core/some->` threading form."
  [x pred]
  (when (or (true? (pred x))
            (when (set? pred) (contains? pred x)))
    x))

(defn ^:public when->>
  "If (= (pred x) true), returns x, otherwise nil.
   Useful in a `clojure.core/some->>` threading form."
  [pred x]
  (when (or (true? (pred x))
            (when (set? pred) (contains? pred x)))
    x))

(defn as-str [x]
  (str (if (or (keyword? x) (symbol? x)) (name x) x)))

(defn nameable? [x]
  (or (string? x) (keyword? x) (symbol? x)))

(defn unquoted
  "If `x` is a quoted form, (quote form), returns form, otherwise x.
   In cljs, var metadata is not evaluated, so a quoted value in it, such as
   the :forms in :examples, is still (quote form) at runtime."
  [x]
  (if (and (seq? x) (= 'quote (first x)))
    (second x)
    x))

;; REMOVE?
;; (defn stringify [x]
;;   (if (nameable? x) (name x) (str x)))

;; REMOVE?
;; (defn kebab->shorthand [x]
;;   (->> (-> x
;;            stringify
;;            (str/split #"-"))
;;        (map #(nth % 0 nil))
;;        str/join))

(defn- normalize-blank-lines
  "Any blank lines with whitespace will be collapsed to an empty string"
  [s]
  (->> s
       str/split-lines
       (mapv #(if (and (str/blank? %) (some-> % count pos?))
                ""
                %))
       (str/join "\n")))

(defn- ml-str-with-adjusted-indentation [s]
  (let [re #"\n( +)"
        s  (normalize-blank-lines s)
        n  (some->> s
                    str
                    (re-seq re)
                    (group-by #(count (second %)))
                    keys
                    (apply min))
        f  (fn [[a]] (str "\n" (subs a (inc n))))
        s  (str/replace s re f)]
    s))

(defn str-ml
  {:doc "Takes a multi-line string and normalizes the indentation.
         Useful for multi-line strings that are nested inside data structures,
         because some editors automatically format these for readability, but
         the resulting strings have unexpected indentations on lines after the
         first."
   :examples '[{:desc "String as map entry value"
                :forms [[(ml-str "Line one
                                  Line two
                                  Line three
                                    - Line four")
                         "Line one\nLine two\nLine three\n  - Line four"]]}]}
  [s]
  (ml-str-with-adjusted-indentation s))

(defn multi-line-str? [x]
  (boolean (and (string? x) (re-find #"\n" x))))

;; REMOVE?
;; (defn ml-str->vec [s]
;;   (-> s
;;       str-ml
;;       (str/split #"\n")
;;       vec))

;; TODO - get this to support ||
;; Check out kushi.css.hydrated/hydrated-css-var
(defn extract-cssvar-token [s]
  (some-> s
          (when-> #(str/starts-with? % "$"))
          (subs 1)))


(defn css-varize [& args] (str "var(--" (apply str args) ")"))

(defn- s->cssvar [s]
  (if-let [token (extract-cssvar-token s)]
    (css-varize token)
    s))

;; Supports up to 2 fallbacks
(defn kw->cssvar2  [x]
  (if-let [token (some-> x
                         (when-> keyword?)
                         name
                         extract-cssvar-token)]
    (let [[token fallback1 fallback2] (str/split token #"\|\|")]
      (css-varize token
                  (some->> fallback1 s->cssvar (str ", "))
                  (some->> fallback2 s->cssvar (str ", "))))
    (as-str x)))


(let [transforms {:keys keyword
                  :strs str
                  :syms identity}]
  (defmacro ^:public keyed
    "Create a map in which, for each symbol S in vars, (keyword S) is a
       key mapping to the value of S in the current scope. If passed an optional
     :strs or :syms first argument, use strings or symbols as the keys."
    ([vars] `(keyed :keys ~vars))
    ([key-type vars]
     (let [transform (comp (partial list `quote)
                           (transforms key-type))]
       (into {} (map (juxt transform identity) vars))))))

(defn vec-of-vecs? [v]
  (and (vector? v)
       (every? vector? v)))

(defn more-than-one? [coll]
  (> (count coll) 1))

;; REMOVE?
;; (defn map-css-tuple-args [coll]
;;   (map #(let [x (if (vector? %) % [%])]
;;           (->> x
;;                (map kw->cssvar2)
;;                (str/join " ")))
;;        coll))

;; REMOVE?
;; (defn double-quote-data-attr-selector-values [v]
;;   (if (re-find #"=" v)
;;     (str/replace v
;;                     #"\[([a-z-\*\|\$\~\^]+)=([^\"\]]+)\]"
;;                     "[$1=\"$2\"]")
;;     v))

(defn collect [pred data]
  (cond
    (pred data)        [data]
    (map? data)        (into [] (mapcat #(collect pred %) (vals data)))
    (coll? data)       (into [] (mapcat #(collect pred %) data))
    :else              []))


(defn spaces [n] (str/join (repeat n " ")))
