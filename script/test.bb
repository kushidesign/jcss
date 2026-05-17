#!/usr/bin/env bb

(require '[clojure.test :as t])
(require 'kushi.css.generated-test)

(let [{:keys [fail error]} (t/run-tests 'kushi.css.generated-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
