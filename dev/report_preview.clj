(ns report-preview
  "Prints each invalid-args case in the `core-test` deftests twice: as the
   report data that jcss produces, and as the warning that is printed by
   default. A case is a (testing label (is (= (capture call) expected))) form
   at the top level of any deftest.

   The cases are read from the test file, so this always matches the tests.

   Usage:
   bb test:reports              ; every case
   bb test:reports keyframes    ; only cases whose testing label contains \"keyframes\"
   bb test:reports at-layer     ; only the at-layer cases"
  (:require [bling.core :refer [print-bling]]
            [bling.hifi :refer [hifi]]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [jcss.report :as report]))


;; -----------------------------------------------------------------------------
;; # Reading the test cases
;; -----------------------------------------------------------------------------

(def ^:private test-ns 'core-test)
(def ^:private test-file "test/core_test.cljc")

(defn- read-all-forms
  "Reads every top-level form in `file`, taking the :clj branch of reader
   conditionals. Reads in the test ns so its aliases resolve."
  [file]
  (with-open [r (java.io.PushbackReader. (io/reader file))]
    (binding [*ns* (the-ns test-ns)]
      (let [opts {:eof ::eof :read-cond :allow :features #{:clj}}]
        (->> (repeatedly #(read opts r))
             (take-while #(not= ::eof %))
             doall)))))

(defn- capture-case
  "{:label label :call call} if `form` is
   (testing label (is (= (capture call) expected))), otherwise nil."
  [form]
  (when (and (seq? form) (= 'testing (first form)))
    (let [[_ label is-form] form
          capture-form      (some-> is-form
                                    (as-> x (when (seq? x) x))
                                    second
                                    (as-> x (when (seq? x) x))
                                    second)]
      (when (and (seq? capture-form)
                 (= 'capture (first capture-form)))
        {:label label
         :call  (second capture-form)}))))

(defn- invalid-args-cases
  "Each capture case at the top level of every deftest in the test file."
  []
  (for [deftest (read-all-forms test-file)
        :when   (and (seq? deftest) (= 'deftest (first deftest)))
        form    (drop 2 deftest)
        :let    [c (capture-case form)]
        :when   c]
    c))


;; -----------------------------------------------------------------------------
;; # Printing
;; -----------------------------------------------------------------------------

(defn- section [label]
  (println)
  (print-bling [:bold.italic label])
  (println))

(defn- print-case [n total {:keys [label call]}]
  (let [{:keys [result reports]}
        (report/capture* #(binding [*ns* (the-ns test-ns)]
                            (eval call))
                         {:keep-location? true})]
    (println "\n")
    (print-bling [:bold.gray-bg.white (str " " n "/" total "  " label " ")])
    (section "Call")
    (println (hifi call))
    (doseq [[i r] (map-indexed vector reports)]
      (section (str "Report data"
                    (when (< 1 (count reports))
                      (str " " (inc i) "/" (count reports)))))
      (println (hifi r {:truncate? false}))
      (section "Default warning")
      (report/render r))
    (section "Returned")
    (println (hifi result))))

(defn -main [& [filter-str]]
  ;; Loading the test ns prints from a stray top-level form, so hide that.
  (binding [*out* (java.io.StringWriter.)]
    (require test-ns))
  (let [cases (cond->> (invalid-args-cases)
                filter-str
                (filter #(str/includes? (:label %) filter-str)))
        total (count cases)]
    (if (zero? total)
      (println (str "No invalid-args cases match \"" filter-str "\""))
      (doseq [[i c] (map-indexed vector cases)]
        (print-case (inc i) total c)))
    (println)
    (shutdown-agents)))
