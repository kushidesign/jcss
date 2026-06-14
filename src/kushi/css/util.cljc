(ns kushi.css.util
  (:require
   [fireworks.core :refer [? !? ?> !?>]]
   [fireworks.pp :refer [pprint]]
   [clojure.string :as str]
   [bling.core :refer [bling]]
   [clojure.spec.alpha :as s])
  #?(:cljs
     (:require-macros [kushi.css.util :refer [fallback-value]])))

;; Maybe these are better

;; (defn ^:public when->
;;   "If `(pred x)`, returns x, otherwise nil.
;;    Useful in a `clojure.core/some->` threading form."
;;   [x pred]
;;   (when (pred x) x))

;; (defn ^:public when->>
;;   "If (= (pred x) true), returns x, otherwise nil.
;;    Useful in a `clojure.core/some->>` threading form."
;;   [pred x]
;;   (when (pred x) x))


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

;; TODO - convert all to when-> or when->> and delete
(defn ^:public maybe [x pred]
  (when (if (set? pred)
          (contains? pred x)
          (pred x))
    x))

(defn as-str [x]
  (str (if (or (keyword? x) (symbol? x)) (name x) x)))

(defn nameable? [x]
  (or (string? x) (keyword? x) (symbol? x)))

(defn stringify [x]
  (if (nameable? x) (name x) (str x)))

(defn kebab->shorthand [x]
  (->> (-> x
           stringify
           (str/split #"-"))
       (map #(nth % 0 nil))
       str/join))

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

(defn ml-str->vec [s]
  (-> s
      str-ml
      (str/split #"\n")
      vec))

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

(defn partition-by-spec
  "Given a coll and a spec, returns a vector of two vectors. The first vector
   contains all the values from coll that satisfy the spec. The second vector
   contains all the values from the coll that do not satisfy the spec."
  [spec coll]
  (let [ret* (reduce (fn [acc v]
                       (let [k (if (s/valid? spec v) :valid :invalid)]
                         (assoc acc k (conj (k acc) v))))
                     {:valid [] :invalid []}
                     coll)]
    [(:valid ret*) (:invalid ret*)]))

(defn partition-by-pred [pred coll]
  "Given a coll and a pred, returns a vector of two vectors. The first vector
   contains all the values from coll that satisfy the pred. The second vector
   contains all the values from the coll that do not satisfy the pred."
  (let [ret* (reduce (fn [acc v]
                       (let [k (if (pred v) :valid :invalid)]
                         (assoc acc k (conj (k acc) v))))
                     {:valid [] :invalid []}
                     coll)]
    [(:valid ret*) (:invalid ret*)]))

(defn map-css-tuple-args [coll]
  (map #(let [x (if (vector? %) % [%])]
          (->> x
               (map kw->cssvar2)
               (str/join " ")))
       coll))

(defn double-quote-data-attr-selector-values [v]
  (if (re-find #"=" v)
    (str/replace v
                    #"\[([a-z-\*\|\$\~\^]+)=([^\"\]]+)\]"
                    "[$1=\"$2\"]")
    v))

(defn collect [pred data]
  (cond
    (pred data)        [data]
    (map? data)        (into [] (mapcat #(collect pred %) (vals data)))
    (coll? data)       (into [] (mapcat #(collect pred %) data))
    :else              []))


(defn spaces [n] (str/join (repeat n " ")))


;; -----------------------------------------------------------------------------
;; css beautification  
;; -----------------------------------------------------------------------------

(declare beautify-css)

(def default-beautify-css-theme 
  {:selectors      :magenta
   :curly-brackets :blue
   :round-brackets :yellow
   :semi-colons    :gray
   :properties     :green
   :values         :neutral
   :vars           :blue
   :commas         :red
   :colons         :red
   :numbers        :neutral
   :cssfn          :purple
   :psuedo-colons  :green})

(defn printcss 
  "Themed printing with indentation, returns the CSS string"
  ([s]
   (printcss s nil))
  ([s opts]
   (println 
    (beautify-css s
                  (merge
                   (dissoc opts :theme)
                   {:indentation 2
                    :theme       default-beautify-css-theme})))
   s))



(def ^:private ansi-colors
  "A map of theme keys to their corresponding 256-color ANSI escape codes."
  {:red     "\033[38;5;161m"
   :orange  "\033[38;5;172m"
   :yellow  "\033[38;5;178m"
   :olive   "\033[38;5;106m"
   :green   "\033[38;5;40m"
   :blue    "\033[38;5;39m"
   :purple  "\033[38;5;141m"
   :magenta "\033[38;5;200m"
   :gray    "\033[38;5;246m"
   :black   "\033[38;5;16m"
   :white   "\033[38;5;231m"
   :reset   "\033[0m"})

(defn- colorize
  "Applies an ANSI color code to a string based on a provided theme map.
  Returns the original string if no matching theme or color is found.

  Example:
    (colorize \"{\" :curly-brackets {:curly-brackets :blue})"
  [text theme-key theme]
  (if (or (empty? text) (nil? text))
    text
    (let [color-kw  (get theme theme-key)
          ansi-code (get ansi-colors color-kw)]
      (if ansi-code
        (str ansi-code text (:reset ansi-colors))
        text))))

(defn- make-indent
  "Generates a string of spaces for the given indentation level.

  Example:
    (make-indent 2 2) ;; Returns \"    \""
  [level spaces]
  (apply str (repeat (* level spaces) " ")))

(def ^:private css-token-re
  #"(?i)(?s)/\*.*?\*/|url\([^)]+\)|'(?:\\'|[^'])*'|\"(?:\\\"|[^\"])*\"|[{};()]|[^{};()'\"]+")

(def ^:private selector-token-re 
  #"::|:|,|\(|\)|\s+|[a-zA-Z0-9_.-]+|.")

(def ^:private value-token-re
  #"(?i)'(?:\\'|[^'])*'|\"(?:\\\"|[^\"])*\"|--[a-zA-Z0-9_-]+|[a-zA-Z0-9_-]+\(|#[a-zA-Z0-9]+|(?:\d*\.\d+|\d+)(?:[a-zA-Z]+|%)?|\(|\)|,|\s+|[a-zA-Z_-]+|.")

{
 :a         1
 :basdfsadf "afasdfasfds"
 :cadfsaf   3}

(defn- block-max-prop-length
  "Looks ahead in the token stream to find the maximum property length
  within the current CSS block, ignoring nested blocks. Used for
  left-justifying values.

  Example:
    (block-max-prop-length '(\"width\" \":\" \" 10px\" \";\" \"}\"))"
  [toks]
  (loop [ts toks
         chunk []
         max-len 0
         depth 0]
    (if (empty? ts)
      max-len
      (let [t (first ts)]
        (cond
          ;; Skip over comments without affecting block depth or length
          (str/starts-with? t "/*")
          (recur (rest ts) chunk max-len depth)

          ;; Increment depth when entering a nested scope (e.g., media queries)
          (= t "{")
          (recur (rest ts) [] max-len (inc depth))

          ;; Decrement depth, or calculate final property length if exiting
          (= t "}")
          (if (zero? depth)
            (let [full-str  (str/trim (str/join "" chunk))
                  colon-idx (str/index-of full-str ":")]
              (if colon-idx
                (max max-len (count (str/trim (subs full-str 0 colon-idx))))
                max-len))
            (recur (rest ts) [] max-len (dec depth)))

          ;; Check property length at the end of a standard declaration
          (= t ";")
          (if (zero? depth)
            (let [full-str  (str/trim (str/join "" chunk))
                  colon-idx (str/index-of full-str ":")
                  prop-str  (if colon-idx 
                              (subs full-str 0 colon-idx) 
                              "")
                  prop-len  (if colon-idx 
                              (count (str/trim prop-str)) 
                              0)]
              (recur (rest ts) [] (max max-len prop-len) depth))
            (recur (rest ts) [] max-len depth))

          ;; Accumulate standard tokens into the current chunk
          :else
          (recur (rest ts) (conj chunk t) max-len depth))))))

(defn- format-selector
  "Tokenizes and applies syntax highlighting to a CSS selector string.

  Example:
    (format-selector \".btn:hover\" {:selectors :blue :pseudo-colons :red})"
  [sel-str theme]
  (let [tokens (re-seq selector-token-re sel-str)]
    (->> tokens
         (map (fn [t]
                (cond
                  ;; Colorize pseudo-classes and pseudo-elements
                  (or (= t ":") (= t "::"))
                  (colorize t :pseudo-colons theme)

                  ;; Colorize commas separating multiple selectors
                  (= t ",")
                  (colorize t :commas theme)

                  ;; Colorize round brackets in structural pseudo-classes
                  (or (= t "(") (= t ")"))
                  (colorize t :round-brackets theme)

                  ;; Preserve whitespace exactly as authored
                  (re-matches #"\s+" t)
                  t

                  ;; Treat all other text as standard selector text
                  :else
                  (colorize t :selectors theme))))
         (str/join ""))))

(defn- format-value-aligned
  "Tokenizes a CSS value string and applies syntax highlighting.
  Also manages parenthesis depth to correctly align multi-layered values
  on newlines without breaking internal function arguments.

  Example:
    (format-value-aligned \"calc(2px + 3px)\" my-theme 12)"
  [val-str theme align-spaces]
  (let [tokens    (re-seq value-token-re val-str)
        align-str (apply str (repeat align-spaces " "))]
    (loop [toks        tokens
           depth       0
           skip-space? true
           out         []]
      (if (empty? toks)
        (str/join "" out)
        (let [t         (first toks)
              next-toks (rest toks)]
          (cond
            ;; Handle spaces: drop them if they follow an alignment newline
            (re-matches #"\s+" t)
            (if skip-space?
              (recur next-toks depth skip-space? out)
              (recur next-toks depth false (conj out t)))

            ;; Catch CSS functions (e.g., calc(, min(, linear-gradient()
            (str/ends-with? t "(")
            (let [fn-name (subs t 0 (dec (count t)))]
              (recur next-toks
                     (inc depth)
                     false
                     (conj out
                           (colorize fn-name :cssfn theme)
                           (colorize "(" :round-brackets theme))))

            ;; Catch standalone opening brackets
            (= t "(")
            (recur next-toks
                   (inc depth)
                   false
                   (conj out (colorize t :round-brackets theme)))

            ;; Catch standalone closing brackets and reduce depth
            (= t ")")
            (recur next-toks
                   (max 0 (dec depth))
                   false
                   (conj out (colorize t :round-brackets theme)))

            ;; Top-level commas trigger a newline; nested commas do not
            (= t ",")
            (let [colored-comma (colorize t :commas theme)]
              (if (zero? depth)
                (recur next-toks
                       depth
                       true
                       (conj out colored-comma "\n" align-str))
                (recur next-toks
                       depth
                       false
                       (conj out colored-comma))))

            ;; Colorize the argument side of CSS variables
            (str/starts-with? t "--")
            (recur next-toks
                   depth
                   false
                   (conj out (colorize t :vars theme)))

            ;; Colorize numerical values including percentages and units
            (re-matches #"(?i)^(?:\d*\.\d+|\d+)(?:[a-zA-Z]+|%)?$" t)
            (recur next-toks
                   depth
                   false
                   (conj out (colorize t :numbers theme)))

            ;; Default to standard value styling for text and hex codes
            :else
            (recur next-toks
                   depth
                   false
                   (conj out (colorize t :values theme)))))))))

(defn- process-declaration
  "Formats a single CSS property-value declaration. Applies padding
  to the property side so that all values in the block align vertically.

  Example:
    (process-declaration [\"width\" \":\" \" 10px\"] 1 2 theme 15)"
  [chunk indent indent-spaces theme prop-align]
  (let [full-str  (str/trim (str/join "" chunk))
        colon-idx (str/index-of full-str ":")]
    (if (and colon-idx (not (empty? full-str)))
      (let [prop               (str/trim (subs full-str 0 colon-idx))
            val-part           (subs full-str (inc colon-idx))
            indent-str         (make-indent indent indent-spaces)
            effective-prop-len (max prop-align (count prop))
            pad-len            (- effective-prop-len (count prop))
            padding            (apply str (repeat pad-len " "))
            align-spaces       (+ (* indent indent-spaces)
                                  effective-prop-len
                                  2)]
        (str indent-str
             (colorize prop :properties theme)
             (colorize ":" :colons theme)
             padding
             " "
             (format-value-aligned val-part theme align-spaces)))
      
      ;; Handle blocks missing a colon (e.g., nested selectors or media queries)
      (when-not (empty? full-str)
        (str (make-indent indent indent-spaces)
             (format-selector full-str theme))))))

;; TODO - respect no-color
(defn beautify-css
  "Formats and syntax highlights a valid CSS string for Clojure/Babashka.
  Maintains exact alignment for layered values and left-justifies properties.

  Options map supports:
    :indentation   - Number of spaces for each level (default: 2)
    :align-values? - Left-justify values across the block (default: true)
    :theme         - Map of syntax elements to color keywords
                     (e.g., :properties :blue, :numbers :orange)

  Example:
    (beautify-css \".btn { color: red; }\" {:indentation 2})"
  [css-string & [opts]]
  (let [ret (let [indent-spaces (:indentation opts 2)
                  theme         (get opts :theme default-beautify-css-theme)
                  align-vals?   (:align-values? opts true)
                  tokens        (re-seq css-token-re css-string)]
              (loop [toks        tokens
                     indent      0
                     chunk       []
                     out         []
                     align-stack '(0)]
                (if (empty? toks)
                  (str (str/trim (str/join "" out)) "\n")
                  (let [t         (first toks)
                        next-toks (rest toks)]
                    (cond
                      ;; Format floating comments and maintain indentation levels
                      (str/starts-with? t "/*")
                      (recur next-toks
                             indent
                             []
                             (conj out
                                   (make-indent indent indent-spaces)
                                   (colorize t :comments theme)
                                   "\n")
                             align-stack)

                      ;; Enter a new block: format the selector and scan for max prop len
                      (= t "{")
                      (let [selector   (str/trim (str/join "" chunk))
                            next-align (if align-vals?
                                         (block-max-prop-length next-toks)
                                         0)]
                        (recur next-toks
                               (inc indent)
                               []
                               (conj out
                                     (make-indent indent indent-spaces)
                                     (format-selector selector theme)
                                     " "
                                     (colorize "{" :curly-brackets theme)
                                     "\n")
                               (conj align-stack next-align)))

                      ;; Exit a block: process remaining declarations and decrease indent
                      (= t "}")
                      (let [decl       (process-declaration chunk
                                                            indent
                                                            indent-spaces
                                                            theme
                                                            (first align-stack))
                            new-indent (max 0 (dec indent))
                            new-stack  (if (next align-stack)
                                         (pop align-stack)
                                         '(0))]
                        (recur next-toks
                               new-indent
                               []
                               (conj out
                                     (if decl (str decl "\n") "")
                                     (make-indent new-indent indent-spaces)
                                     (colorize "}" :curly-brackets theme)
                                     "\n")
                               new-stack))

                      ;; End of declaration: process property and value string
                      (= t ";")
                      (let [decl (process-declaration chunk
                                                      indent
                                                      indent-spaces
                                                      theme
                                                      (first align-stack))]
                        (recur next-toks
                               indent
                               []
                               (conj out
                                     (if decl
                                       (str decl (colorize ";" :semi-colons theme) "\n")
                                       ""))
                               align-stack))

                      ;; Accumulate text into the chunk until a structural token is hit
                      :else
                      (recur next-toks
                             indent
                             (conj chunk t)
                             out
                             align-stack))))))
        ret (str/replace ret #"\n$" "")]
    ret))



;; TODO  - Move this somewhere else
;; -----------------------------------------------------------------------------
;; For generating fallback value from malli schema in function meta map
;; -----------------------------------------------------------------------------

;; CoDE FROM DOCSTRING LIB -----------------------------------------------------
;; Maybe move this into bling.explain?

(defn- dequote-vec [x]
  (if (and (list? x)
           (= (first x) 'quote))
    (second x)
    x))

(defn- example-form->str [forms opts]
  (str/join 
   "\n"
   (mapv (fn [[form result :as vc]]
           (let [result 
                 (if (= 2 (count vc)) 
                   result
                   ::result-unsupplied)]

             (if (:hifi? opts)
               ;; TODO - use hifi, when you get quoted lists working
               (bling (-> form
                          (pprint {:max-width 70})
                          with-out-str)
                      (when-not (= result ::result-unsupplied)
                        (bling [:italic.dim.yellow ";; =>\n"]
                               (-> result
                                   (pprint {:max-width 70})
                                   with-out-str))))
               (str (-> form
                        (pprint {:max-width 70})
                        with-out-str)
                    (when-not (= result ::result-unsupplied)
                      (str ";; =>\n"
                           (-> result
                               (pprint {:max-width 24})
                               with-out-str)))))))
         (dequote-vec forms))))


(defn- adjusted-indentation [s]
  (let [re #"\n( +)"
        n  (some->> s
                    str
                    (re-seq re)
                    (group-by #(count (second %)))
                    keys
                    (apply min))
        f  (fn [[a]] (str "\n" (subs a (inc n))))
        s  (str/replace s re f)]
    s))

(defn- escape-escaped-double-quote [s]
  (str/replace s #"\"" "\\\""))

(defn- escape-escaped-backslashes [s]
  (str/replace s #"\\" "\\\\\\\\"))

(defn- desc->str [s]
  (some-> s adjusted-indentation))

(defn- example->md
  ([example]
   (example->md example nil))
  ([example {:keys [markdown? hifi?]
             :or   {markdown? true
                    hifi?     false}
             :as   opts}]
   (let [{:keys [desc forms]} example
         desc+forms?          (boolean (and desc forms))
         no-doc?              (-> example meta :no-doc)]
     (!? {:example    example
          :no-doc?    no-doc?
          :desc+form? desc+forms?})
     (when-not no-doc?
       (when desc+forms?
         (str (when-not markdown? (bling  [:italic.dim.yellow (str ";; " (desc->str desc))]))
              "\n"
              (when markdown? "```clojure\n")
              (if (string? forms)
                ;; Example form (and maybe result) supplied as a potentially
                ;; multi-line string
                ;; E.g.
                ;; "(callout {:type        :error   ; :warning, :info
                ;; |          :label-theme :simple  ; :simple :marquee
                ;; |         }
                ;; |         (bling [:bold (str \"Line 1\" \"\\n\" \"Line 2\")]))"
                (-> (str/join "\n" (str/split forms #"\n *\|"))
                    escape-escaped-double-quote
                    escape-escaped-backslashes)

                ;; Example form(s) (and maybe corresponding result(s)) supplied
                ;; as a vector or 1 or 2 element vectors
                ;; E.g.
                ;; [[(my-adder 1 2) 3]
                ;;  [(my-adder 1 2 3) 6]]
                (-> forms
                    (example-form->str opts) 
                    (str/replace #"\n$" "")))
              (when markdown? "\n```")))))))

;; CoDE FROM DOCSTRING LIB END -------------------------------------------------

(defn- usage-examples
  [selected-example-descriptions
   examples]
  ;; (? selected-example-descriptions)
  ;; (? examples)
  (let [examples
        (if (nil? selected-example-descriptions)
          examples
          (some->> selected-example-descriptions
                   (keep (fn [desc]
                           (some #(when (= (:desc %) desc) %)
                                 examples)))
                   (when->> #(not (empty? %)))))]
    (some->> examples
             (when->> #(not (empty? %)))
             ;; TODO - move this and supporting code to malli-explain ----------
             ;; refactor back into docstring and share code
             (keep #(example->md % {:markdown? false
                                    :hifi?     true}))
             (str/join "\n\n")
             ;; ----------------------------------------------------------------
             

             (hash-map :usage-examples-body))))

;; TODO - should this have a stub, for clojurescript prod?
(defmacro ^:public ^:experimental fallback-value 
  "Returns a fallback value if a function's supplied args are malformed, meaning
   not validated with `malli.core/valid`.

   Prints a warning with bling.explain/explain-malli.

   First argument must be the function itself.
   
   Second argument must be a map with the following entries:
   ```
   [:args                ; <- collection of the args
    :fallback-value      ; <- this will be returned if validation fails
    :fallback-value-desc ; <- this will be used to annotate the `malli-explain` callout 
    :examples]           ; <- `:examples` from metadata map, used for annotation in `malli-explain` callout
   ```
   
   The `:fallback-value-desc` and `:examples` entries are optional.

   The function must have a metadata map with a `:schema` entry, which must be
   a valid Malli schema. Additional entries such as `:doc` and `:examples` are
   optional but recommended."
  [fn-sym {:keys                         [args fallback-value]
           selected-example-descriptions :examples
           :as                           fallback-opts}]
  `(let [m#              (-> ~fn-sym var meta)
         schema#         (:schema m#)
         fn-ns#          (:ns m#)
         fn-name#        (:name m#)
         doc#            (:doc m#)
         examples#       (:examples m#)
         usage-examples# (usage-examples ~selected-example-descriptions
                                         examples#)
         fq-fn-name#     (str fn-ns# "/" fn-name#)]
     
     (when-not (bling.explain/explain-malli*
                schema#
                (list (quote ~fn-sym) ~@args)
                (merge {:highlighted-problem-section-label (hifi (symbol fq-fn-name#))
                        :docs-section-label                (str "Docs for " fq-fn-name# ":")
                        :docs-section-body                 (str-ml doc#)
                        :section-body-indentation          3
                        :return-boolean?                   true}
                       usage-examples#
                       (dissoc ~fallback-opts :args :examples)))
       ~fallback-value)))
