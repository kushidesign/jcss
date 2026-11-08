(ns sample-1.profile
  "Dev only. Profiles JCSS on sample 1 with clj-async-profiler. Run with
   `bb profile:sample-1` from the jcss root, or `bb profile:sample-1 validate`
   to profile with validation on.

   Writes dev/sample_1/flamegraph.html, an interactive flamegraph, and prints
   a summary of the collapsed stacks: the jcss and clojure fns with the most
   samples, counted inclusively (the fn or anything it calls) and by self
   time (the fn itself)."
  (:require [clj-async-profiler.core :as prof]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [jcss.api :as api]
            [sample-1.bench :refer [bench-rules]]))

(defn- render [] (apply api/stylesheet bench-rules))

(defn- frame-name
  "A readable name for a collapsed-stack frame. A Clojure fn frame such as
   jcss/api$css_block_STAR_.invokeStatic becomes jcss.api/css-block*. Inner
   fns are named after the fn they are in, and their numbered suffixes are
   dropped. Java frames are kept as is, minus the method."
  [frame]
  (if-let [[_ ns-path fn-part] (re-find #"^([\w/]+)\$([^.]+)\." frame)]
    (str (str/replace ns-path "/" ".")
         "/"
         (clojure.lang.Compiler/demunge
          (-> fn-part
              (str/split #"\$")
              first
              (str/replace #"__\d+$" ""))))
    frame))

(defn- summarize
  "Inclusive and self sample counts from a collapsed stacks file, whose lines
   are `frame;frame;...;frame count`."
  [file]
  (reduce (fn [acc line]
            (let [i      (str/last-index-of line " ")
                  n      (parse-long (subs line (inc i)))
                  frames (map frame-name (str/split (subs line 0 i) #";"))]
              (-> acc
                  (update :total + n)
                  (update :self update (last frames) (fnil + 0) n)
                  (update :inclusive
                          #(reduce (fn [m f] (update m f (fnil + 0) n)) % (distinct frames))))))
          {:total 0 :self {} :inclusive {}}
          (line-seq (io/reader file))))

(defn- print-top [title m total pred n]
  (println (str "\n" title))
  (doseq [[f c] (->> m (filter (comp pred key)) (sort-by val >) (take n))]
    (println (format "%6.1f%%  %s" (* 100.0 (/ c total)) f))))

(defn -main [& args]
  (let [validate? (= "validate" (first args))]
    (with-redefs [api/validate? validate?]
      (println "Validation" (if validate? "on" "off") ". Warming up ...")
      (dotimes [_ 200] (render))
      (println "Profiling 300 renders ...")
      (prof/profile {:event :cpu} (dotimes [_ 300] (render)))
      (let [newest     (fn [suffix]
                         (->> (.listFiles (io/file "/tmp/clj-async-profiler/results"))
                              (filter #(str/ends-with? (.getName %) suffix))
                              (sort-by #(.getName %))
                              last))
            flamegraph (newest "flamegraph.html")
            collapsed  (newest "collapsed.txt")
            {:keys [total self inclusive]} (summarize collapsed)
            ours? #(re-find #"^(jcss|malli|clojure)\." %)]
        (io/copy (io/file flamegraph) (io/file "dev/sample_1/flamegraph.html"))
        (println "Flamegraph: dev/sample_1/flamegraph.html")
        (println "Samples:" total)
        (print-top "Inclusive, jcss fns:" inclusive total #(str/starts-with? % "jcss.") 30)
        (print-top "Self, clojure/jcss/malli fns:" self total ours? 25)
        (print-top "Self, any frame:" self total any? 15))))
  (shutdown-agents))
