(ns sample-1.bench
  "Dev only. Times JCSS against Garden on sample 1. Run with
   `bb bench:sample-1` from the jcss root.

   Both sides compile the same rules: sample-1.main/rules without @property,
   @starting-style and comments, which Garden cannot express, and
   sample-1.garden/styles, generated from those rules by `bb sample:1:garden`.

   Writes each side's output to dev/sample_1/bench-jcss.css and
   bench-garden.css. The two are equivalent but not identical: JCSS writes
   native CSS nesting and Garden flattens it."
  (:require [criterium.core :as crit]
            [garden.core :as garden]
            [jcss.api :as api]
            [sample-1.garden]
            [sample-1.main]))

(def bench-rules
  (remove #(or (string? %)
               (re-find #"^@(property|starting-style)" (api/as-str (first %))))
          sample-1.main/rules))

(defn- jcss-css [] (apply api/stylesheet bench-rules))

(defn- garden-css [] (apply garden/css sample-1.garden/styles))

(defn- mean-ms [result]
  (* 1000 (first (:mean result))))

(defn- bench [label f]
  (println "Timing" label "...")
  (let [result (crit/quick-benchmark* f {})]
    {:label  label
     :mean   (mean-ms result)
     :stddev (* 1000 (Math/sqrt (first (:variance result))))}))

(defn -main [& _]
  (spit "dev/sample_1/bench-jcss.css" (jcss-css))
  (spit "dev/sample_1/bench-garden.css" (garden-css))
  (println (count bench-rules) "rules. Outputs written to dev/sample_1/bench-*.css\n")
  (let [results [(bench "JCSS, validation on" jcss-css)
                 (with-redefs [api/validate? false]
                   (bench "JCSS, validation off" jcss-css))
                 (bench "Garden" garden-css)]
        garden-ms (:mean (last results))]
    (println)
    (doseq [{:keys [label mean stddev]} results]
      (println (format "%-22s %9.3f ms  ± %7.3f   %6.2fx Garden"
                       label mean stddev (/ mean garden-ms)))))
  (shutdown-agents))
