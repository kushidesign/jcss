(ns test-gen
  (:require [clojure.string :as str]
            [clojure.pprint :as pp]
            [fireworks.core :refer [? !? ?> !?>]]
            [clojure.walk :as walk]
            [rewrite-clj.node :as n]
            [rewrite-clj.parser :as p]
            [rewrite-clj.zip :as z]))

;; ---- snapshot (pure sexpr transformer) --------------------------------

(defn snapshot
  "Walks a deftest sexpr, evaluates every (f ...) call found inside
  (is (= (f ...) result)) forms where f matches f-sym by name, and
  returns the updated sexpr with results replaced by actual values.

  f-sym may be qualified or unqualified; matching is by name only.
  The call is evaluated via the fully-qualified f-sym."
  [f-sym deftest-as-form]
  (let [f-name (name f-sym)]
    (walk/prewalk
      (fn [form]
        (if (and (seq? form)
                 (= 'is (first form))
                 (let [eq (second form)]
                   (and (seq? eq)
                        (= '= (first eq))
                        (seq? (second eq))
                        (= f-name (name (first (second eq)))))))
          (let [fn-call   (-> form second second)
                qual-call (cons f-sym (rest fn-call))]
            (list 'is (list '= fn-call (eval qual-call))))
          form))
      deftest-as-form)))

;; ---- snapshot-runner (in-place file rewrite via rewrite-clj) ----------

(defn- ns-sym->rel-path [ns-sym]
  (-> (str ns-sym)
      (str/replace "." "/")
      (str/replace "-" "_")))

(defn- find-ns-file [ns-sym]
  (let [rel (ns-sym->rel-path ns-sym)]
    (some (fn [dir]
            (some (fn [ext]
                    (let [f (clojure.java.io/file (str dir "/" rel ext))]
                      (when (.exists f) (.getPath f))))
                  [".cljc" ".clj" ".cljs"]))
          ["src" "test"])))

(defn- snapshot-deftest? [zloc]
  (try
    (let [s (z/sexpr zloc)]
      (and (seq? s)
           (= 'deftest (first s))
           (symbol? (second s))
           (:snapshot (meta (second s)))))
    (catch Exception _ false)))

(defn- inside-snapshot-deftest? [zloc]
  (loop [loc (z/up zloc)]
    (cond
      (nil? loc)              false
      (snapshot-deftest? loc) true
      :else                   (recur (z/up loc)))))

(defn- inside-uneval? [zloc]
  (loop [loc zloc]
    (cond
      (nil? loc)              false
      (= :uneval (z/tag loc)) true
      :else                   (recur (z/up loc)))))

(defn- snapshot-is-form? [zloc f-sym]
  (try
    (let [s (z/sexpr zloc)]
      (and (seq? s)
           (= 'is (first s))
           (let [eq (second s)]
             (and (seq? eq)
                  (= '= (first eq))
                  (seq? (second eq))
                  (= (name f-sym) (name (first (second eq))))))))
    (catch Exception _ false)))

(defn- without-commas
  "Removes the commas pprint puts between map entries. Commas inside strings
  are untouched."
  [node]
  (if (n/inner? node)
    (n/replace-children node
                        (->> (n/children node)
                             (remove n/comma?)
                             (map without-commas)))
    node))

(defn- expected-str
  "Source text for `actual` as the expected value of a snapshot test.

  Collections are pretty printed and quoted, so any lists and symbols inside
  them stay data when the test runs. `col` is the 1-based column where the
  text starts, used to indent continuation lines."
  [actual col]
  (if (coll? actual)
    (->> (binding [*print-namespace-maps*  false
                   pp/*print-right-margin* 80]
           (with-out-str (pp/pprint actual)))
         str/trim-newline
         p/parse-string
         without-commas
         n/string
         str/split-lines
         (str/join (str "\n" (str/join (repeat col " "))))
         (str "'"))
    (pr-str actual)))

(defn- replace-result
  "Surgically replaces only the expected-result node in (is (= (f ...) result)),
  preserving all surrounding whitespace and comments.

  The call is evaluated in `ns-sym`, so unqualified symbols inside its args,
  such as the `rule` in (capture (css ...)), resolve as they do in the test."
  [zloc f-sym ns-sym]
  (let [fn-call   (-> zloc z/sexpr second second)
        qual-call (cons f-sym (rest fn-call))
        actual    (do (println "\n\n")
                      (binding [*ns* (the-ns ns-sym)]
                        (eval qual-call)))
        ;; Navigate: (is ...) -> is, -> (= ...) -> =, -> (f ...), -> result
        res-zloc  (-> zloc z/down z/right z/down z/right z/right)
        [_ col]   (z/position res-zloc)]
    (z/replace res-zloc
               (z/node (z/of-string (expected-str actual col))))))

(defn snapshot-runner
  "Rewrites ns-sym's source file in place. For every (is (= (f ...) result))
  form inside a ^:snapshot deftest where f matches f-sym by name, evaluates
  the call and replaces result with the actual return value.
  Formatting outside the changed nodes is preserved.

  Example: (snapshot-runner 'jcss.api/css 'core-test)"
  [f-sym ns-sym]
  (let [file (find-ns-file ns-sym)]
    (when-not file
      (throw (ex-info (str "Cannot find source file for namespace: " ns-sym) {})))
    (require ns-sym)
    (let [result (loop [zloc (z/of-file file {:track-position? true})]
                   (if (z/end? zloc)
                     zloc
                     (if (and (snapshot-is-form? zloc f-sym)
                              (inside-snapshot-deftest? zloc)
                              (not (inside-uneval? zloc)))
                       (recur (z/next (replace-result zloc f-sym ns-sym)))
                       (recur (z/next zloc)))))]
      (spit file (z/root-string result))
      (println (str "Wrote updated snapshot tests to " file)))))

(defn -main [& [f-sym-str ns-sym-str]]
  (when (or (nil? f-sym-str) (nil? ns-sym-str))
    (println "Usage: bb test:snapshot <f-sym> <ns-sym>")
    (println "  e.g. bb test:snapshot jcss.api/css core-test")
    (System/exit 1))
  (let [f-sym   (symbol f-sym-str)
        ns-part (namespace f-sym)]
    (when ns-part
      (require (symbol ns-part)))
    (snapshot-runner f-sym (symbol ns-sym-str))))
