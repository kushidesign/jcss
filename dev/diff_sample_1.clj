(ns diff-sample-1
  "Dev only. Checks the fast hydration pipeline against the reference one on
   sample 1. Run with `bb diff:sample-1`.

   Loading sample-1.main writes dev/sample_1/main.css, as `bb sample:1` does.
   Then every style map that css-block* renders for sample 1 is run through
   both pipelines, and the first differences are printed. Last, main.css is
   compared with git HEAD, which must match byte for byte."
  (:require [babashka.process :as p]
            [hydration-diff-test :as hd]
            [jcss.api :as api]
            [sample-1.main]))

(defn -main [& _]
  (let [checked    (atom 0)
        diffs      (atom [])
        css-block* api/css-block*]
    (with-redefs [api/css-block* (fn [x]
                                   (when-not (string? x)
                                     (swap! checked inc)
                                     (some->> (hd/difference x) (swap! diffs conj)))
                                   (css-block* x))]
      (apply api/stylesheet sample-1.main/rules))
    (println "Checked" @checked "style maps," (count @diffs) "differ.")
    (doseq [d (take 3 @diffs)]
      (println)
      (println (hd/report d)))
    (let [git-diff (p/shell {:continue true}
                            "git" "diff" "--exit-code" "--stat" "dev/sample_1/main.css")]
      (println (if (zero? (:exit git-diff))
                 "dev/sample_1/main.css matches git HEAD."
                 "dev/sample_1/main.css differs from git HEAD."))
      (when (or (seq @diffs) (not (zero? (:exit git-diff))))
        (System/exit 1)))))
