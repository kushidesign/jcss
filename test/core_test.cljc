(ns core-test
  (:require #?(:clj  [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            #?(:clj [criterium.core :as crit])
            [clojure.walk :as walk]
            [clojure.pprint :refer [pprint]]
            [fireworks.core :refer [? !? ?> !?>]]
            [bling.explain :refer [explain-malli]]
            [bling.core :refer [with-floating-label ?sgr]]
            [bling.hifi :refer [hifi print-hifi]]
            [clojure.string :as str]
            [bling.core :refer [callout print-bling bling]]
            [lasertag.core]
            [jcss.schemas :as schemas]
            [malli.core :as m]
            [jcss.util :refer [when-> when->> str-ml]]
            [cssyes.core :refer [printcss]]
            [jcss.api :refer [css css-comment at-keyframes at-font-face at-layer stylesheet rule #_css* #_?css at] :refer-macros [at]]
            [fireworks.sample]
            [lasertag.core :refer [tag-map]]
            [clojure.set :as set]))

#_#?(:clj
     (do
       (binding [crit/*default-quick-bench-opts*
                 (merge crit/*default-quick-bench-opts*
                        {:samples               3
                         :warmup-jit-period     1000000  ;; 0.5 sec warmup
                         :target-execution-time 10000})] ;; 10 ms per sample (way fewer calls)
         (crit/quick-bench (tag-map [1 2 3])))
       #_(crit/quick-bench (tag-map fireworks.sample/my-data-type))))



#_(deftest invalid-args
    "These test if the arguments do NOT validate.
   Expect them to issue warnings, which can be turned off manually via:
   `jcss.api/suppress-warnings-during-dev-for-testing-warnings?`"
    (testing "Expected a css value"
      (is (do
            (rule ".foo" {:p {:color :red}})
            (false? (validate {:p {:color :red}})))))

    (testing "bad prop, contains colon with no leading `&`"
      (is (do
            (rule ".foo" {:c:p {:color :red}})
            (false? (validate {:c:p :red})))))

    (testing "expected map as value"
      (is (do
            (rule ".foo" {:&p :red})
            (false? (validate ".foo" {:&p :red})))))

    (testing "expected css-value (not map)"
      (is (do
            (rule ".foo" {:p {:color :red}})
            (false? (validate ".foo" {:p {:color :red}})))))

    (testing "missing selector"
      (is (do
            (rule {:c :red})
            (false? (validate {:c :red})))))

    (testing "bad style-map key (integer)"
      (is (do
            (rule ".foo" {12 :red})
            (false? (validate ".foo" {12 :red})))))

    (testing "bad style-map key (vector)"
      (is (do
            (rule ".foo" {[] :red})
            (false? (validate ".foo" {[] :red})))))

    (testing "bad style-map key (map)"
      (is (do
            (rule ".foo" {{} :red})
            (false? (validate ".foo" {{} :red})))))

    (testing "extra-arg"
      (is (do
            (rule ".foo" {:c :red} 12)
            (false? (validate ".foo" {:c :red} 12)))))

    (testing "quoted list must start with symbol"
      (is (do
            (rule ".foo" {:p '(:calc (+ :1px :2px))})
            (false? (validate ".foo" {:p '(:calc (+ :1px :2px))})))))

    (testing "bad arg (vector)"
      (is (do
            (rule ".foo" [])
            (false? (validate ".foo" [])))))

    (testing "bad arg (number)"
      (is (do
            (rule ".foo" 42)
            (false? (validate ".foo" 42)))))

    (testing "bad arg (string)"
      (is (do
            (rule ".foo" "bar")
            (false? (validate ".foo" "bar")))))

    (testing "bad arg (keyword)"
      (is (do
            (rule ".foo" :bar)
            (false? (validate ".foo" :bar)))))

    (testing "empty vector"
      (is (do
            (rule ".foo" {:border []})
            (false? (validate ".foo" {:border []}))))))

(deftest ^:snapshot basic
  (testing "single prop and value"
    (is (=
         (rule ".foo" {:color :red})
         ".foo {\n  color: red;\n}")))

  (testing "single prop and value, shorthand"
    (is (=
         (rule ".foo" {:c :red})
         ".foo {\n  color: red;\n}")))

  (testing "with css-custom-prop"
    (is (=
         (rule ".foo" {:--foo 2
                       :c     :$medium-red})
         ".foo {\n  --foo: 2;\n  color: var(--medium-red);\n}")))

  (testing "single prop and value, css-var"
    (is (=
         (rule ".foo" {:c :$medium-red})
         ".foo {\n  color: var(--medium-red);\n}")))

  (testing "single prop and value, shorthand on both sides"
    (is (=
         (rule ".foo" {:ta :c})
         ".foo {\n  text-align: center;\n}")))

  (testing "CSS shorthand, vector notation"
    (is (=
         (rule ".foo" {:border [[:1px :solid :red]]})
         ".foo {\n  border: 1px solid red;\n}")))

  (testing "CSS shorthand, vector notation with css-var"
    (is (=
         (rule ".foo" {:border [[:1px :solid :$border-color]]})
         ".foo {\n  border: 1px solid var(--border-color);\n}")))

  (testing "cssfn, calc"
    (is (=
         (rule ".foo" {:height '(calc (* 2 :3px))})
         ".foo {\n  height: calc(2 * 3px);\n}")))

  (testing "cssfn, light-dark"
    (is (=
         (rule ".foo" {:color '(light-dark :black :white)})
         ".foo {\n  color: light-dark(black, white);\n}")))

  (testing "cssfn, calc, with nested max"
    (is (=
         (rule ".foo" {:height '(calc (* 2 (max :3px :$other-val)))})
         ".foo {\n  height: calc(2 * max(3px, var(--other-val)));\n}")))

  (testing "cssfn, linear-gradient"
    (is (=
         (rule ".foo" {:bgc '(linear-gradient "to bottom" "#0000 50%" [:$classic-trim-color :80%])})
         ".foo {\n  background-color: linear-gradient(to bottom, #0000 50%, var(--classic-trim-color) 80%);\n}")))

  (testing "CSS shorthand, multiple layers"
    (is (=
         (rule ".foo" {:box-shadow [[0 0 :10px :2px :blue]
                                    [0 0 :10px :12px :blue]]})
         ".foo {\n  box-shadow: 0 0 10px 2px blue, 0 0 10px 12px blue;\n}")))

  (testing "CSS shorthand, multiple layers, with nested calc"
    (is (=
         (rule ".foo" {:box-shadow [[0 0 :10px '(max :8px (calc (* 2 :3px))) :blue]
                                    [0 0 :10px :12px :blue]]})
         ".foo {\n  box-shadow: 0 0 10px max(8px, calc(2 * 3px)) blue, 0 0 10px 12px blue;\n}")))

  (testing "CSS alternations, vector notation with css-var"
    (is (=
         (rule ".foo" {:font-family ["Arial" "Helvetica" :$fallback-font-stack]})
         ".foo {\n  font-family: Arial, Helvetica, var(--fallback-font-stack);\n}")))

  (testing "padding"
    (is (=
         (rule ".foo" {:p :10px})
         ".foo {\n  padding: 10px;\n}")))

  (testing "nested p"
    (is (=
         (rule ".foo" {:&p {:color :red}})
         ".foo {\n  &p {\n    color: red;\n  }\n}")))

  (testing "pseudo"
    (is (=
         (rule ".foo" {"&:not(.bizbang)" {:color :purple}})
         ".foo {\n  &:not(.bizbang) {\n    color: purple;\n  }\n}")))

  (testing "pseudo, nested"
    (is (=
         (rule ".foo" {"&:not(.bizbang)" {:color :red
                                          :&.foo {:color :purple}
                                          :&.bar {:color :yellow}}})
         ".foo {\n  &:not(.bizbang) {\n    color: red;\n    &.bar {\n      color: yellow;\n    }\n    &.foo {\n      color: purple;\n    }\n  }\n}")))

  (testing "pseudo, complex"
    (is (=
         (rule ".foo" {"&:not(.bizbang) > li:hover" {:&.foo {:color :purple}
                                                     :&.bar {:color :yellow}}})
         ".foo {\n  &:not(.bizbang) > li:hover {\n    &.bar {\n      color: yellow;\n    }\n    &.foo {\n      color: purple;\n    }\n  }\n}")))

  (testing "ancestor"
    (is (=
         (rule ".foo" {"&.ancestor-class &" {:color :purple}})
         ".foo {\n  &.ancestor-class & {\n    color: purple;\n  }\n}")))

  (testing "pseudo-element"
    (is (=
         (rule ".foo" {"&::before" {:content "\"hey\""}})
         ".foo {\n  &::before {\n    content: \"hey\";\n  }\n}")))

  (testing "media-queries, features"
    (is (=
         (rule ".foo" {"@supports(color: color-mix(in oklch, red, red))" {:color :blue}})
         ".foo {\n  @supports(color: color-mix(in oklch, red, red)) {\n    color: blue;\n  }\n}")))

  (testing "media-queries, breakpoints"
    (is (=
         (rule ".foo" {:media/xl {:color :orange}
                       :media/sm {:color :blue}})
         ".foo {\n  @media(min-width: 640px) {\n    color: blue;\n  }\n  @media(min-width: 1280px) {\n    color: orange;\n  }\n}")))

  (testing "media-queries, feature support, lvfha, reordering"
    (is (=
         (rule ".foo" {:media/xl                                         {:color :orange}
                       :media/sm                                         {:color :blue}
                       "@supports(color: color-mix(in oklch, red, red))" {:color :blue}
                       :&:active
                       {:color :maroon}
                       :&:hover
                       {:color :gold}
                       :&:visited
                       {:color :silver}
                       :&:link
                       {:color :silver}
                       :&:focus
                       {:color :silver}})
         ".foo {\n  &:link {\n    color: silver;\n  }\n  &:visited {\n    color: silver;\n  }\n  &:focus {\n    color: silver;\n  }\n  &:hover {\n    color: gold;\n  }\n  &:active {\n    color: maroon;\n  }\n  @media(min-width: 640px) {\n    color: blue;\n  }\n  @media(min-width: 1280px) {\n    color: orange;\n  }\n  @supports(color: color-mix(in oklch, red, red)) {\n    color: blue;\n  }\n}")))

  #_(testing "keyframes"
      (is (=
           (rule
            "@keyframes yspinner"
            [:0% {:transform "rotateY(0deg)"}]
            [:100% {:transform "rotateY(360deg)"}])
           "@keyframes yspinner {\n  0% {\n    transform: rotateY(0deg);\n  }\n  100% {\n    transform: rotateY(360deg);\n  }\n}"))))

(deftest css-dispatch
  (testing "single style map returns a css block"
    (is (=
         (css {:color :red})
         "{\n  color: red;\n}")))

  (testing "single style map, bad entry is stripped"
    (is (=
         (css {:color :red
               :s     {:color :blue}})
         "{\n  color: red;\n}")))

  (testing "single non-map, non-at-rule arg returns nil and prints a report"
    (is (nil? (css ".foo"))))

  (testing "ruleset"
    (is (=
         (css ".foo" {:color :red})
         ".foo {\n  color: red;\n}")))

  (testing "@keyframes dispatches to at-keyframes"
    (let [expected "@keyframes fade {\n  from {\n    opacity: 0;\n  }\n  to {\n    opacity: 1;\n  }\n}"]
      (is (=
           (css "@keyframes fade" {:from {:opacity 0}
                                   :to   {:opacity 1}})
           expected))
      (is (=
           (at-keyframes "fade" {:from {:opacity 0}
                                 :to   {:opacity 1}})
           expected))))

  (testing "unknown at-rule returns nil and prints a report"
    (is (nil? (css "@nonsense foo" {}))))

  (testing "extra whitespace in at-rule selector is trimmed"
    (is (=
         (css "@keyframes  fade " {:from {:opacity 0}})
         "@keyframes fade {\n  from {\n    opacity: 0;\n  }\n}")))

  (testing "invalid @keyframes name returns nil and prints a report"
    (is (nil? (css "@keyframes 12" {:from {:opacity 0}})))))

;; Checks every example in the :examples metadata of at-keyframes against the
;; actual output. Expected strings are indented for readability in the source,
;; so they are normalized with str-ml. JVM only, because it resolves the
;; example's fn symbol with ns-resolve.
#?(:clj
   (deftest at-keyframes-examples
     (doseq [{:keys [desc forms]} (:examples (meta #'at-keyframes))
             [form expected]      forms]
       (testing desc
         (is (=
              (apply (ns-resolve 'jcss.api (first form)) (rest form))
              (str-ml expected)))))))

#_(printcss (rule ".foo" {:media/xl                                         {:color :orange}
                          :media/sm                                         {:color :blue}
                          "@supports(color: color-mix(in oklch, red, red))" {:color :blue}
                          :&:active
                          {:color :maroon}
                          :&:hover
                          {:color :gold}
                          :&:visited
                          {:color :silver}
                          :&:link
                          {:color :silver}
                          :&:focus
                          {:color :silver}}))

(? (css
    "@keyframes yspinner"
    {:0%   {:transform "rotateY(0deg)"}
     :100% {:transform "rotateY(360deg)"}}))

#_(? (css {:color      :red
           :text-align :center
           :fs         :18px}))

(defn printcss+ [label s]
  (print-bling [:bold.gray-bg.white (str " " label " ")])
  (some-> s printcss)
  (print-bling [:bold.light-grey (str/join (repeat (+  2 (count label)) "━"))])
  (println "\n")
  (println "\n"))

#_(do
    (printcss+
     "Ruleset with map as body"
     (rule ".foo"
           {:color :red}))

    (printcss+
     "Ruleset with map as body, bad entries"
     (rule ".foo"
           {:color :red
            :s     {:color :red}
            :p     {:color :gold}}))

    (printcss+
     "CSS block with map as body"
     (rule {:color :red}))

    (printcss+
     "Keyframes with map, bad map entry"
     (rule "@keyframes foo"
           {:10% {:color :red}
            :blow {:bgc :gold}}))

    #_(printcss+
       "charset at-rule"
       (rule "@charset"
             "utf-8"))

    #_(printcss+
       "at-rule, bad name"
       (rule "@dumb" {:color :red}))

    #_(printcss+
       "Bad second args"
       (rule ".foo" 12)))

#_(printcss+
   "nested rule"
   (rule "@layer foo"
         {".bar" {:color :black}}))

#_(rule "@keyframes foo"
        {:10%  {:color :red}
         :blow {:bgc :gold
                ;; 12 :gold
                :girl :yes}})

#_(println
   (stylesheet
    (css-comment "hey there
                what the hey
                  - hi
                  - bye")

    (css-comment "hey there")
    (rule ".foo"
          {:color :red
           ;; 42     :10px
           :&p    {:color :gold}}
          {:at (at)})))

#_(def dumb-layer
    (at-layer "dumb"
              [".x" {:bgc :blue
                     :src '(url "bang.jpg")}]
              ["a" {:margin :10px}]))

#_(at-layer
   "gold"
   #_[".boo" {:color :blue
              32 :bl
              :&p    {:color :black
                      44 :gold}}]
   "hey"
   ;;  {:10%  {:color :red}
   ;;   :blow {:bgc  :gold
   ;;          ;; 12 :gold
   ;;          :girl :yes}}
   [".foo" {:color :blue
            12 :bl
            :&p    {:color :black
                    33 :gold}}])

#_(at-keyframes 12
                {:10%  {:color :red
                        12     :blue}
                 :30%  {:color :white :w {:bold 3}}
                 :blow {:bgc  :gold
                        ;; 12 :gold
                        :girl :yes}})

;; (? (m/validate ::schemas/css-selector "12"))
;; (? ((m/validator ::schemas/css-selector) 12))

#_(rule "12"
        {:media/xsm {:color :blue
                     :horus #{}}
         :bgc       {:color :dude}
         :dude      :bl})

#_(m/validate ::schemas/css-prop-standard-potential :media/xsm)

;; #_(println 
;;  (-> (hifi '(at-layer "gold" [".foo" {12 :red}] "hey" 33 [:.foo {:color :blue}])
;;            {:find [{:path  [2 1 12 :fireworks.highlight/map-key] 
;;                     :class :highlight-error}
;;                    {:path  [4] 
;;                     :class :highlight-error}]})
;;      (with-floating-label {:line-index  2
;;                            :label-text  "<- Problem"
;;                            :label-style {:color :red :font-style :italic}})
;;      (with-floating-label {:line-index  4
;;                            :label-text  "<- Problem"
;;                            :label-style {:color :red :font-style :italic}})))

;; (? ((m/parser ::schemas/style-map2-entry-narrower) [:media/xsm 12]))

#_(rule :.foo {:color :blue :&p {:color :black 33 :gold}})

#_(explain-malli ::schemas/css-prop-stack+style-map
                 [:&p {:color :black 22 :gold}])

#_(printcss
   (stylesheet
    (keyframes "goo"
               {:10% {:color :red}
                :20% {:bgc  :gold
                      ;; 12 :gold
                      :girl :yes}})

    (font-face {:font-family "Bang"
                :src         ['(local "Bang")
                              ['(url "asdf.otf") '(format "opentype")]]})

    dumb-layer

    (rule ".guh" {:font-display :swap
                  "@swash" {:fancy :gold}})

    "/* Bang */"
    ["a" {:color :blue}]

    [".foo"
     {:&.blow {:bgc  :gold
               ;;  12    :gold
               :girl :yes}}]

    #_(rule ".foo"
            {:&.blow {:bgc  :gold
                      ;;  12    :gold
                      :girl :yes}})))

#_(printcss+
   "nested rule"
   (css* "@layer foo" (css* ".bar" {:color :black})))

