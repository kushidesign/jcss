#!/usr/bin/env bb

;; Updates ^:snapshot deftest expected values in place.
;; Delegates to clojure -M:snapshot so all project deps are available.
;; Usage: bb script/snapshot.bb <f-sym> <ns-sym>
;; e.g.:  bb script/snapshot.bb kushi.css/css-rule core-test

(require '[babashka.process :refer [shell]])

(let [[f-sym-str ns-sym-str] *command-line-args*]
  (when (or (nil? f-sym-str) (nil? ns-sym-str))
    (println "Usage: bb script/snapshot.bb <f-sym> <ns-sym>")
    (println "  e.g. bb script/snapshot.bb kushi.css/css-rule core-test")
    (System/exit 1))
  (shell {:inherit true} "clojure" "-M:snapshot" f-sym-str ns-sym-str))
