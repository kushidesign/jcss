(ns core-test
  (:require #?(:clj  [clojure.test :refer [deftest is testing use-fixtures]]
               :cljs [cljs.test :refer-macros [deftest is testing use-fixtures]])
            ;; criterium is JVM only, and not on the bb classpath
            #?@(:bb [] :clj [[criterium.core :as crit]])
            [clojure.walk :as walk]
            [clojure.pprint :refer [pprint]]
            [fireworks.core :refer [? !? ?> !?>]]
            [bling.explain :refer [explain-malli]]
            [bling.core :refer [with-floating-label ?sgr]]
            [bling.hifi :refer [hifi print-hifi]]
            [clojure.string :as str]
            [bling.core :refer [callout print-bling bling]]
            [lasertag.core]
            [jcss.report :as report :refer [capture]]
            [jcss.schemas :as schemas]
            [malli.core :as m]
            [jcss.util :refer [when-> when->> str-ml unquoted]]
            [cssyes.core :refer [print-css]]
            [jcss.api :refer [css css-comment at-keyframes at-font-face at-layer at-media at-supports at-container at-scope at-starting-style at-counter-style at-page at-property at-position-try at-view-transition at-font-feature-values at-import at-namespace at-charset stylesheet svg-data-url #_css* #_?css at] :refer-macros [at]]
            [fireworks.sample]
            [lasertag.core :refer [tag-map]]
            [clojure.set :as set]
            [hydration-diff-test :refer [check-css-block*]]))

;; Every style map rendered by a test here is also checked against the fast
;; hydration pipeline. See hydration-diff-test.
(use-fixtures :each check-css-block*)

#_#?(:clj
     (do
       (binding [crit/*default-quick-bench-opts*
                 (merge crit/*default-quick-bench-opts*
                        {:samples               3
                         :warmup-jit-period     1000000  ;; 0.5 sec warmup
                         :target-execution-time 10000})] ;; 10 ms per sample (way fewer calls)
         (crit/quick-bench (tag-map [1 2 3])))
       #_(crit/quick-bench (tag-map fireworks.sample/my-data-type)))
     ;; Without a :cljs branch, #_ would discard the next form in cljs
     :cljs nil)



(deftest ^:snapshot invalid-args
  ;; Each call has invalid args. `capture` collects the reports instead of
  ;; printing them, so each assertion checks the returned css and the reports.
  ;; Fill in or update the expected values with:
  ;; bb test:snapshot jcss.report/capture core-test
  (testing "invalid-args, style map entry: colon with no leading &"
    (is (= (capture (css ".foo" {:c:p :red :color :blue}))
           '{:result ".foo {\n  color: blue;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo" {:color :blue :c:p :red})
               :invalid {:style-map-entries [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, style map key is an integer"
    (is (= (capture (css ".foo" {12 :red}))
           '{:result ".foo {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo" {12 :red})
               :invalid {:style-map-entries [[12 :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, empty vector as value"
    (is (= (capture (css ".foo" {:border []}))
           '{:result ".foo {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo" {:border []})
               :invalid {:style-map-entries [[:border []]]}
               :outcome :stripped}]})))

  (testing "invalid-args, bad selector"
    (is (= (capture (css "{}" {:c :red}))
           '{:result "{} {\n  color: red;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "{}" {:c :red})
               :invalid {:selector ["{}"]}
               :outcome :passed-through}]})))

  (testing "invalid-args, single style map"
    (is (= (capture (css {:c:p :red :color :blue}))
           '{:result "{\n  color: blue;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css {:color :blue :c:p :red})
               :invalid {:style-map-entries [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, bad @keyframes offset"
    (is (= (capture (at-keyframes "fade" {:middle {:opacity 0}
                                          :to     {:opacity 1}}))
           '{:result "@keyframes fade {\n  to {\n    opacity: 1;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-keyframes
               :form (at-keyframes "fade" {:middle {:opacity 0} :to {:opacity 1}})
               :invalid {:top-level-keys [:middle]}
               :outcome :stripped}]})))

  (testing "invalid-args, bad @keyframes name"
    (is (= (capture (at-keyframes "1fade" {:from {:opacity 0}}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-keyframes
               :form (at-keyframes "1fade" {:from {:opacity 0}})
               :invalid {:keyframes-name ["1fade"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, bad entry nested in a keyframe"
    (is (= (capture (at-keyframes "fade" {:from {:c:p :red}}))
           '{:result "@keyframes fade {\n  from {\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-keyframes
               :form (at-keyframes "fade" {:from {:c:p :red}})
               :invalid {:style-map-entries [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "schema-mismatch, unknown at-rule"
    (is (= (capture (css "@foo bar" {:c :red}))
           '{:result nil
             :reports
             [{:jcss.report/type :schema-mismatch
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (at-foo "bar" {:c :red})
               :schema :jcss.schemas/at-rule
               :outcome :nil-returned}]})))

  (testing "invalid-at-rule-selector"
    (is (= (capture (css "@" {:color :red}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-at-rule-selector
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@" {:color :red})
               :invalid {:selector ["@"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, selector with no style map"
    (is (= (capture (css ".foo"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo")
               :usage-forms
               [(css {:color :red})
                (css ".foo" {:color :red})
                (css "@keyframes fade" {:from {:opacity 0} :to {:opacity 1}})
                (css "@import url(foo.css)")]
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, @keyframes with two maps"
    (is (= (capture (css "@keyframes fade" {:from {:opacity 0}} {:to {:opacity 1}}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@keyframes fade" {:from {:opacity 0}} {:to {:opacity 1}})
               :usage-forms
               [(css
                 "@keyframes slide-in"
                 {:from {:transform "translateX(0%)"}
                  :to {:transform "translateX(100%)"}})]
               :outcome :nil-returned}]})))

  (testing "unknown-breakpoint"
    (is (= (capture (css ".foo" {:media/huge {:color :red}}))
           '{:result ".foo {\n  @media not all {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :unknown-breakpoint
               :jcss.report/level :warning
               :breakpoint :media/huge
               :known [:media/lg :media/md :media/sm :media/xl :media/xsm :media/xxl]
               :outcome :fallback}]})))

  (testing "unsupported-at-rule"
    (is (= (capture (css "@swash" {:fancy 1}))
           '{:result nil
             :reports
             [{:jcss.report/type :unsupported-at-rule
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (at-swash {:fancy 1})
               :schema :jcss.schemas/at-rule
               :outcome :nil-returned}]}))))

(deftest invalid-args-reports-conform
  ;; Every report from the calls in `invalid-args` matches jcss.report/Report.
  (doseq [r (:reports
             (capture
              (css ".foo" {:c:p :red :color :blue})
              (css ".foo" {12 :red})
              (css ".foo" {:border []})
              (css "{}" {:c :red})
              (css {:c:p :red :color :blue})
              (at-keyframes "fade" {:middle {:opacity 0} :to {:opacity 1}})
              (at-keyframes "1fade" {:from {:opacity 0}})
              (at-keyframes "fade" {:from {:c:p :red}})
              (at-layer "base" [".foo" {:c:p :red}])
              (at-layer "base" 42)
              (css "@foo bar" {:c :red})
              (at-layer :base [".foo" {:c :red}])
              (css "@" {:color :red})
              (css ".foo")
              (css "@keyframes fade" {:from {:opacity 0}} {:to {:opacity 1}})
              (css ".foo" {:media/huge {:color :red}})
              (css "@swash" {:fancy 1})))]
    (is (report/valid-report? r)
        (pr-str (m/explain report/Report r)))))

(deftest ^:snapshot basic
  (testing "single prop and value"
    (is (=
         (css ".foo" {:color :red})
         ".foo {\n  color: red;\n}")))

  (testing "single prop and value, shorthand"
    (is (=
         (css ".foo" {:c :red})
         ".foo {\n  color: red;\n}")))

  (testing "with css-custom-prop"
    (is (=
         (css ".foo" {:--foo 2
                       :c     :$medium-red})
         ".foo {\n  --foo: 2;\n  color: var(--medium-red);\n}")))

  (testing "single prop and value, css-var"
    (is (=
         (css ".foo" {:c :$medium-red})
         ".foo {\n  color: var(--medium-red);\n}")))

  (testing "single prop and value, shorthand on both sides"
    (is (=
         (css ".foo" {:ta :c})
         ".foo {\n  text-align: center;\n}")))

  (testing "CSS shorthand, vector notation"
    (is (=
         (css ".foo" {:border [[:1px :solid :red]]})
         ".foo {\n  border: 1px solid red;\n}")))

  (testing "CSS shorthand, vector notation with css-var"
    (is (=
         (css ".foo" {:border [[:1px :solid :$border-color]]})
         ".foo {\n  border: 1px solid var(--border-color);\n}")))

  (testing "cssfn, calc"
    (is (=
         (css ".foo" {:height '(calc (* 2 :3px))})
         ".foo {\n  height: calc(2 * 3px);\n}")))

  (testing "cssfn, light-dark"
    (is (=
         (css ".foo" {:color '(light-dark :black :white)})
         ".foo {\n  color: light-dark(black, white);\n}")))

  (testing "cssfn, calc, with nested max"
    (is (=
         (css ".foo" {:height '(calc (* 2 (max :3px :$other-val)))})
         ".foo {\n  height: calc(2 * max(3px, var(--other-val)));\n}")))

  (testing "cssfn, linear-gradient"
    (is (=
         (css ".foo" {:bgc '(linear-gradient "to bottom" "#0000 50%" [:$classic-trim-color :80%])})
         ".foo {\n  background-color: linear-gradient(to bottom, #0000 50%, var(--classic-trim-color) 80%);\n}")))

  (testing "CSS shorthand, multiple layers"
    (is (=
         (css ".foo" {:box-shadow [[0 0 :10px :2px :blue]
                                    [0 0 :10px :12px :blue]]})
         ".foo {\n  box-shadow: 0 0 10px 2px blue, 0 0 10px 12px blue;\n}")))

  (testing "CSS shorthand, multiple layers, with nested calc"
    (is (=
         (css ".foo" {:box-shadow [[0 0 :10px '(max :8px (calc (* 2 :3px))) :blue]
                                    [0 0 :10px :12px :blue]]})
         ".foo {\n  box-shadow: 0 0 10px max(8px, calc(2 * 3px)) blue, 0 0 10px 12px blue;\n}")))

  (testing "CSS alternations, vector notation with css-var"
    (is (=
         (css ".foo" {:font-family ["Arial" "Helvetica" :$fallback-font-stack]})
         ".foo {\n  font-family: Arial, Helvetica, var(--fallback-font-stack);\n}")))

  (testing "padding"
    (is (=
         (css ".foo" {:p :10px})
         ".foo {\n  padding: 10px;\n}")))

  (testing "nested p"
    (is (=
         (css ".foo" {"& p" {:color :red}})
         ".foo {\n  & p {\n    color: red;\n  }\n}")))

  (testing "nesting selector after a compound selector"
    (is (=
         (css ".foo" {:p& {:color :red}})
         ".foo {\n  p& {\n    color: red;\n  }\n}"))
    (is (=
         (css ".foo" {:.bar& {:color :red}})
         ".foo {\n  .bar& {\n    color: red;\n  }\n}")))

  (testing "nesting selector glued to a type selector is an invalid entry"
    (doseq [k [:&p "&p" :&-foo :&li>p :&_p "&_p"]]
      (is (=
           (:result (capture (css ".foo" {:color :red k {:color :gold}})))
           ".foo {\n  color: red;\n}")
          (str k))))

  (testing "pseudo"
    (is (=
         (css ".foo" {"&:not(.bizbang)" {:color :purple}})
         ".foo {\n  &:not(.bizbang) {\n    color: purple;\n  }\n}")))

  (testing "pseudo, nested"
    (is (=
         (css ".foo" {"&:not(.bizbang)" {:color :red
                                          :&.foo {:color :purple}
                                          :&.bar {:color :yellow}}})
         ".foo {\n  &:not(.bizbang) {\n    color: red;\n    &.bar {\n      color: yellow;\n    }\n    &.foo {\n      color: purple;\n    }\n  }\n}")))

  (testing "pseudo, complex"
    (is (=
         (css ".foo" {"&:not(.bizbang) > li:hover" {:&.foo {:color :purple}
                                                     :&.bar {:color :yellow}}})
         ".foo {\n  &:not(.bizbang) > li:hover {\n    &.bar {\n      color: yellow;\n    }\n    &.foo {\n      color: purple;\n    }\n  }\n}")))

  (testing "ancestor"
    (is (=
         (css ".foo" {"&.ancestor-class &" {:color :purple}})
         ".foo {\n  &.ancestor-class & {\n    color: purple;\n  }\n}")))

  (testing "pseudo-element"
    (is (=
         (css ".foo" {"&::before" {:content "\"hey\""}})
         ".foo {\n  &::before {\n    content: \"hey\";\n  }\n}")))

  (testing "media-queries, features"
    (is (=
         (css ".foo" {"@supports(color: color-mix(in oklch, red, red))" {:color :blue}})
         ".foo {\n  @supports(color: color-mix(in oklch, red, red)) {\n    color: blue;\n  }\n}")))

  (testing "media-queries, breakpoints"
    (is (=
         (css ".foo" {:media/xl {:color :orange}
                       :media/sm {:color :blue}})
         ".foo {\n  @media(min-width: 640px) {\n    color: blue;\n  }\n  @media(min-width: 1280px) {\n    color: orange;\n  }\n}")))

  (testing "media-queries, feature support, lvfha, reordering"
    (is (=
         (css ".foo" {:media/xl                                         {:color :orange}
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
           (css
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
         (:result (capture (css {:color :red
                                 :s     {:color :blue}})))
         "{\n  color: red;\n}")))

  (testing "single style map, &p entry is stripped like :s"
    (is (=
         (:result (capture (css ".foo"
                                {:color :red
                                 :s     {:color :red}
                                 :&p    {:color :gold}})))
         ".foo {\n  color: red;\n}")))

  (testing "selector with two style maps returns nil and reports"
    (is (= (capture (css ".foo" {:color :red} {:color :blue}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo" {:color :red} {:color :blue})
               :usage-forms
               [(css {:color :red})
                (css ".foo" {:color :red})
                (css "@keyframes fade" {:from {:opacity 0} :to {:opacity 1}})
                (css "@import url(foo.css)")]
               :outcome :nil-returned}]})))

  (testing "single non-map, non-at-rule arg returns nil and reports"
    (is (nil? (:result (capture (css ".foo"))))))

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

  (testing "unknown at-rule returns nil and reports"
    (is (nil? (:result (capture (css "@nonsense foo" {}))))))

  (testing "extra whitespace in at-rule selector is trimmed"
    (is (=
         (css "@keyframes  fade " {:from {:opacity 0}})
         "@keyframes fade {\n  from {\n    opacity: 0;\n  }\n}")))

  (testing "invalid @keyframes name returns nil and reports"
    (is (nil? (:result (capture (css "@keyframes 12" {:from {:opacity 0}})))))))

(deftest cssfn-syntax
  (testing "color fns are space-separated, with / before a 4th alpha arg"
    (is (= (css ".a" {:color '(rgba 31 143 255 0.1)})
           ".a {\n  color: rgba(31 143 255 / 0.1);\n}"))
    (is (= (css ".a" {:color '(rgb 0 0 0 :7%)})
           ".a {\n  color: rgb(0 0 0 / 7%);\n}"))
    (is (= (css ".a" {:color '(rgb 128 128 128)})
           ".a {\n  color: rgb(128 128 128);\n}"))
    (is (= (css ".a" {:color '(oklch :30% 0.3 44 0.8)})
           ".a {\n  color: oklch(30% 0.3 44 / 0.8);\n}")))

  (testing "color() takes a color space before its channels"
    (is (= (css ".a" {:color '(color :display-p3 1 0 0)})
           ".a {\n  color: color(display-p3 1 0 0);\n}"))
    (is (= (css ".a" {:color '(color :display-p3 1 0 0 0.5)})
           ".a {\n  color: color(display-p3 1 0 0 / 0.5);\n}")))

  (testing "relative color syntax is left as is"
    (is (= (css ".a" {:color '(rgb :from :red :r :g :b / :50%)})
           ".a {\n  color: rgb(from red r g b / 50%);\n}")))

  (testing "other fns are comma-separated"
    (is (= (css ".a" {:grid-template-columns '(minmax 0 :1fr)})
           ".a {\n  grid-template-columns: minmax(0, 1fr);\n}"))))

(deftest string-values-with-colons-and-bars
  (testing "a : or | inside quotes or parens is not a token separator"
    (is (= (css ".a" {:background-image "url(\"data:image/svg+xml;x='http://w'\")"})
           ".a {\n  background-image: url(\"data:image/svg+xml;x='http://w'\");\n}"))
    (is (= (css ".a" {:content "\"a:b|c\""})
           ".a {\n  content: \"a:b|c\";\n}")))

  (testing "tokenized values still split"
    (is (= (css ".a" {:border :1px:solid:red})
           ".a {\n  border: 1px solid red;\n}"))))

(deftest custom-property-names
  (is (= (css ".a" {:--c1 :red :--gap_2X :4px})
         ".a {\n  --c1: red;\n  --gap_2X: 4px;\n}")))

(deftest nested-selectors-with-non-ascii-chars
  (is (= (css "#s" {"& .ͼ1.cm-focused" {:outline-width :0px}})
         "#s {\n  & .ͼ1.cm-focused {\n    outline-width: 0px;\n  }\n}"))
  (is (= (css "#s" {"& .\\37C 1" {:outline-width :0px}})
         "#s {\n  & .\\37C 1 {\n    outline-width: 0px;\n  }\n}")))

(deftest underscores
  (testing "_ in a keyword selector key is used as is"
    (is (= (css ".a" {:&.card__title {:color :red}})
           ".a {\n  &.card__title {\n    color: red;\n  }\n}")))

  (testing "_ in a string selector key is used as is"
    (is (= (css ".card" {"& .card__title"            {:color :red}
                         "&[data-state=\"is_open\"]" {:color :blue}})
           ".card {\n  & .card__title {\n    color: red;\n  }\n  &[data-state=\"is_open\"] {\n    color: blue;\n  }\n}")))

  (testing "_ in a custom property name is used as is"
    (is (= (css ".a" {:--gap_2X :4px})
           ".a {\n  --gap_2X: 4px;\n}"))))

(deftest lvfha-order
  (testing ":focus-visible is not ranked as :focus"
    (is (= (css ".a" {"&:hover" {:c :red} "&:focus-visible" {:c :blue}})
           ".a {\n  &:focus-visible {\n    color: blue;\n  }\n  &:hover {\n    color: red;\n  }\n}")))

  (testing "a selector list ranks by its earliest pseudo-class"
    (is (= (css ".a" {"&:hover" {:c :red} "&:active, &:focus" {:c :blue}})
           ".a {\n  &:active, &:focus {\n    color: blue;\n  }\n  &:hover {\n    color: red;\n  }\n}")))

  (testing "ties sort by selector, not by map order"
    (let [m (into {"&:hover:not(.b)" {:c :red} "&:hover:not(.a)" {:c :blue}}
                  (map (fn [i] [(str "--v" i) i]))
                  (range 10))]
      (is (re-find #"(?s)&:hover:not\(\.a\).*&:hover:not\(\.b\)" (css ".x" m))))))

;; Covers branches of the value hydration code (pre-hydrated and the fns it
;; calls, plus hydrate-css-prop+val) that no other test reaches.
(deftest hydration-values
  (testing "css var with a literal fallback"
    (is (= (css ".a" {:c :$a||10px})
           ".a {\n  color: var(--a, 10px);\n}")))

  (testing "css var with a css var fallback"
    (is (= (css ".a" {:c :$a||$b})
           ".a {\n  color: var(--a, var(--b));\n}")))

  (testing "css var with two fallbacks"
    (is (= (css ".a" {:c :$a||$b||10px})
           ".a {\n  color: var(--a, var(--b), 10px);\n}")))

  (testing "css var fallbacks past the second are dropped"
    (is (= (css ".a" {:c :$a||$b||$c||1px})
           ".a {\n  color: var(--a, var(--b), var(--c));\n}")))

  (testing "css vars, space-separated"
    (is (= (css ".a" {:m :$a:$b})
           ".a {\n  margin: var(--a) var(--b);\n}")))

  (testing "css vars, comma-separated"
    (is (= (css ".a" {:ff :$a|$b})
           ".a {\n  font-family: var(--a), var(--b);\n}")))

  (testing "backtick css var and runtime var in a string"
    (is (= (css ".a" {:w "`$w`"})
           ".a {\n  width: var(--w);\n}"))
    (is (= (css ".a" {:w "`w`"})
           ".a {\n  width: var(--_w);\n}"))
    (is (= (css ".a" {:w "calc(`$w` + `x`)"})
           ".a {\n  width: calc(var(--w) + var(--_x));\n}")))

  (testing "tokenized keyword with a css var"
    (is (= (css ".a" {:border :1px:solid:$c})
           ".a {\n  border: 1px solid var(--c);\n}")))

  (testing "| in a string separates values, and a trailing | is dropped"
    (is (= (css ".a" {:ff "a|b"})
           ".a {\n  font-family: a, b;\n}"))
    (is (= (css ".a" {:ff "a|"})
           ".a {\n  font-family: a;\n}")))

  (testing "| in a quoted string inside parens is left alone"
    (is (= (css ".a" {:bgi "url('a|b')"})
           ".a {\n  background-image: url('a|b');\n}")))

  (testing "enum value on a full prop name"
    (is (= (css ".a" {:background-position :t})
           ".a {\n  background-position: top;\n}")))

  (testing "value not in the prop's enums is used as is"
    (is (= (css ".a" {:ta :justify})
           ".a {\n  text-align: justify;\n}"))
    (is (= (css ".a" {:ta :match-parent})
           ".a {\n  text-align: match-parent;\n}")))

  (testing "string breakpoint key"
    (is (= (css ".a" {"media/sm" {:c :red}})
           ".a {\n  @media(min-width: 640px) {\n    color: red;\n  }\n}")))

  (testing "number values"
    (is (= (css ".a" {:z-index 2 :opacity 0.5})
           ".a {\n  opacity: 0.5;\n  z-index: 2;\n}")))

  (testing "cssfn, abs"
    (is (= (css ".a" {:w '(abs (- :1px :5px))})
           ".a {\n  width: abs(1px - 5px);\n}")))

  (testing "cssfn, drop-shadow is space-separated"
    (is (= (css ".a" {:filter '(drop-shadow :4px :2px :3px :black)})
           ".a {\n  filter: drop-shadow(4px 2px 3px black);\n}")))

  (testing "cssfn, quoted fn nested in a quoted fn"
    (is (= (css ".a" {:w '(max :1px '(calc (+ :1px :2px)))})
           ".a {\n  width: max(1px, calc(1px + 2px));\n}")))

  (testing "cssfn, nested infix"
    (is (= (css ".a" {:w '(calc (+ :1px (* 2 :3px)))})
           ".a {\n  width: calc(1px + (2 * 3px));\n}")))

  (testing "vector of cssfns"
    (is (= (css ".a" {:bgi ['(url "a.png") '(url "b.png")]})
           ".a {\n  background-image: url(a.png), url(b.png);\n}")))

  (testing "vector of numbers, vector of strings"
    (is (= (css ".a" {:font-weight [400 700]})
           ".a {\n  font-weight: 400, 700;\n}"))
    (is (= (css ".a" {:ff ["Arial" "sans-serif"]})
           ".a {\n  font-family: Arial, sans-serif;\n}")))

  (testing "layer with a cssfn"
    (is (= (css ".a" {:box-shadow [[:1px '(calc (* 2 :2px)) :red]]})
           ".a {\n  box-shadow: 1px calc(2 * 2px) red;\n}")))

  (testing "layers mixed with a string"
    (is (= (css ".a" {:transition [[:opacity :1s] "none"]})
           ".a {\n  transition: opacity 1s, none;\n}")))

  (testing "hydration inside nested selectors and media queries"
    (is (= (css ".a" {"&:hover"  {:filter     '(drop-shadow :4px :2px :3px :black)
                                  :box-shadow [[:1px '(calc (* 2 :2px)) :red]]}
                      :media/sm {:w          '(max :1px '(calc (+ :1px :2px)))
                                 :transition [[:opacity :1s] "none"]}})
           ".a {\n  &:hover {\n    box-shadow: 1px calc(2 * 2px) red;\n    filter: drop-shadow(4px 2px 3px black);\n  }\n  @media(min-width: 640px) {\n    transition: opacity 1s, none;\n    width: max(1px, calc(1px + 2px));\n  }\n}"))))

(deftest hydration-bug-fixes
  (testing "keywords in a comma-separated list"
    (is (= (css ".a" {:font-family [:serif :sans-serif]})
           ".a {\n  font-family: serif, sans-serif;\n}"))
    (is (= (css ".a" {:font-family [:1px:solid:red :b]})
           ".a {\n  font-family: 1px solid red, b;\n}")))

  (testing "keywords in layers mixed with scalars"
    (is (= (css ".a" {:transition [[:opacity :1s] :none]})
           ".a {\n  transition: opacity 1s, none;\n}")))

  (testing "calc and abs with an arg that is not arithmetic"
    (is (= (css ".a" {:w '(calc :10px)})
           ".a {\n  width: calc(10px);\n}"))
    (is (= (css ".a" {:w '(calc (max :1px :2px))})
           ".a {\n  width: calc(max(1px, 2px));\n}"))
    (is (= (css ".a" {:w '(abs :-5px)})
           ".a {\n  width: abs(-5px);\n}"))
    (is (= (css ".a" {:w '(calc "(1px) + (2px)")})
           ".a {\n  width: calc((1px) + (2px));\n}")))

  (testing "arithmetic is not cut short by *print-length*"
    (is (= (binding [*print-length* 2]
             (css ".a" {:w '(calc (+ :1px :2px :3px))}))
           ".a {\n  width: calc(1px + 2px + 3px);\n}")))

  (testing "shorthand values in layers, under a shorthand prop"
    (is (= (css ".a" {:bgp [[:t :l]]})
           ".a {\n  background-position: top left;\n}")))

  (testing "shorthand values in a tokenized value or a string"
    (is (= (css ".a" {:bgp :t:l})
           ".a {\n  background-position: top left;\n}"))
    (is (= (css ".a" {:bgp "c t"})
           ".a {\n  background-position: center top;\n}")))

  (testing "shorthand values that were misspelled"
    (is (= (css ".a" {:text-transform :c})
           ".a {\n  text-transform: capitalize;\n}"))
    (is (= (css ".a" {:visibility :v})
           ".a {\n  visibility: visible;\n}")))

  (testing "a quoted keyword inside a cssfn"
    (is (= (css ".a" {:w '(max :1px ':a)})
           ".a {\n  width: max(1px, a);\n}")))

  (testing "cssfns built in code as seqs rather than lists"
    (let [n 3]
      (is (= (css ".a" {:w `(~'calc (~'* ~n :4px))})
             ".a {\n  width: calc(3 * 4px);\n}"))
      (is (= (css ".a" {:w (cons 'calc (list (list '* n :4px)))})
             ".a {\n  width: calc(3 * 4px);\n}"))
      (is (= (css ".a" {:w (concat '(max :1px) [:2px])})
             ".a {\n  width: max(1px, 2px);\n}"))
      (is (= (css ".a" {:w (cons 'max (map #(keyword (str % "px")) [1 2 3]))})
             ".a {\n  width: max(1px, 2px, 3px);\n}"))
      (is (= (at-font-face {:font-family "Bang" :src (cons 'url ["bang.otf"])})
             "@font-face {\n  font-family: \"Bang\";\n  src: url(\"bang.otf\");\n}")))))

(deftest svg-data-url-test
  (testing "adds xmlns, single-quotes attrs, encodes #"
    (is (= (svg-data-url [:svg {:viewBox "0 0 10 6"}
                          [:path {:d "M0 0h10L5 6z" :fill "#161f27"}]])
           "url(\"data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 6'><path d='M0 0h10L5 6z' fill='%23161f27'/></svg>\")")))

  (testing "keeps an existing xmlns, splices seqs, skips nil and false attrs"
    (is (= (svg-data-url [:svg {:xmlns "http://www.w3.org/2000/svg"}
                          [:g {:fill nil :hidden false :stroke :red}
                           (for [i (range 2)] [:circle {:r i}])]])
           "url(\"data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg'><g stroke='red'><circle r='0'/><circle r='1'/></g></svg>\")")))

  (testing "escapes text and attr values, and encodes % and double quotes"
    (is (= (svg-data-url [:svg {:xmlns "x"} [:text {:font-family "a\"b"} "50% <b>"]])
           "url(\"data:image/svg+xml,<svg xmlns='x'><text font-family='a%22b'>50%25 &lt;b&gt;</text></svg>\")")))

  (testing "works as a css value"
    (is (= (css ".a" {:background-image (svg-data-url [:svg {:xmlns "x"}])})
           ".a {\n  background-image: url(\"data:image/svg+xml,<svg xmlns='x'/>\");\n}"))))

(deftest multi-line-selectors
  (testing "a selector list that spans lines prints one selector per line"
    (is (= (css "#a,
                 #b > .c" {:flex 1})
           "#a,\n#b > .c {\n  flex: 1;\n}")))

  (testing "in a block at-rule"
    (is (= (css "@media print" ["#a,
                                 #b" {:flex 1}])
           "@media print {\n  #a,\n  #b {\n    flex: 1;\n  }\n}")))

  (testing "as a nested selector"
    (is (= (css "#s" {"& .a,
                       & .b" {:color :red}})
           "#s {\n  & .a,\n  & .b {\n    color: red;\n  }\n}"))))

(deftest stylesheet-test
  (testing "rulesets are separated by a blank line, comments hug the next arg"
    (is (= (stylesheet (css-comment "Base")
                       (css "body" {:margin 0})
                       (css ".a" {:color :red}))
           "/* Base */\nbody {\n  margin: 0;\n}\n\n.a {\n  color: red;\n}")))

  (testing "vectors are applied to css, including at-rules"
    (is (= (stylesheet (css-comment "Base")
                       ["body" {:margin 0}]
                       ["@keyframes fade" {:from {:opacity 0}}]
                       ["@import url(\"a.css\")"])
           (str "/* Base */\nbody {\n  margin: 0;\n}\n\n"
                "@keyframes fade {\n  from {\n    opacity: 0;\n  }\n}\n\n"
                "@import url(\"a.css\");"))))

  (testing "nil args are skipped"
    (is (= (stylesheet (css "body" {:margin 0}) nil)
           "body {\n  margin: 0;\n}")))

  (testing "no args"
    (is (= (stylesheet) ""))))

;; A deftest pattern for testing public fns against the quoted examples in the
;; :examples entry of their metadata map.
;;
;; Expected strings are indented for readability in the source, so they are
;; normalized with str-ml. Each example's fn symbol is looked up in
;; `fns-by-sym`, so a fn used in a new example must be added there.
(def ^:private fns-by-sym
  {'at-keyframes at-keyframes
   'at-layer     at-layer
   'at-media     at-media
   'at-supports  at-supports
   'at-container at-container
   'at-scope     at-scope
   'at-starting-style at-starting-style
   'at-font-face at-font-face
   'at-counter-style at-counter-style
   'at-page      at-page
   'at-property  at-property
   'at-position-try at-position-try
   'at-view-transition at-view-transition
   'at-font-feature-values at-font-feature-values
   'at-import    at-import
   'at-namespace at-namespace
   'at-charset   at-charset
   'css          css})

(defn- eval-example-form
  "Evaluates a quoted example form, including nested calls such as
   (at-layer \"base\" (css \".foo\" {:color :red})). Only calls to fns in
   `fns-by-sym` are evaluated, other values are left as is."
  [form]
  (if (and (seq? form) (contains? fns-by-sym (first form)))
    (apply (fns-by-sym (first form)) (map eval-example-form (rest form)))
    form))

(defn- check-examples
  "Checks every example in the :examples metadata of `fn-var` against the
   actual output."
  [fn-var]
  (doseq [{:keys [desc forms]} (:examples (meta fn-var))
          [form expected]      (unquoted forms)]
    (testing desc
      (is (contains? fns-by-sym (first form))
          (str "No fn for " (first form) " in fns-by-sym"))
      (when (contains? fns-by-sym (first form))
        (is (=
             (eval-example-form form)
             (str-ml expected)))))))

(deftest at-keyframes-examples
  (check-examples #'at-keyframes))


;; -----------------------------------------------------------------------------
;; # At-rules
;; -----------------------------------------------------------------------------
;; One deftest per at-rule fn. Each checks the :examples metadata, then some
;; valid calls, then calls with invalid args. The invalid-args cases use
;; `capture`, so their reports are collected instead of printed. To see the
;; printed warnings for those cases:
;; bb test:reports at-layer
;; bb test:reports at-media
;; bb test:reports at-supports
;; bb test:reports at-container
;; bb test:reports at-scope
;; bb test:reports at-starting-style
;; bb test:reports at-font-face
;; bb test:reports at-counter-style
;; bb test:reports at-page
;; bb test:reports at-property
;; bb test:reports at-position-try
;; bb test:reports at-view-transition
;; bb test:reports at-font-feature-values
;; bb test:reports at-import
;; bb test:reports at-namespace
;; bb test:reports at-charset

(deftest ^:snapshot at-layer-test
  (check-examples #'at-layer)

  (testing "at-layer, statement with a single name"
    (is (= (at-layer "base")
           "@layer base;")))

  (testing "at-layer, block with a string arg"
    (is (= (at-layer "base" (css ".a" {:c :red}))
           "@layer base {\n  .a {\n    color: red;\n  }\n}")))

  (testing "at-layer, statement dispatch from css"
    (is (= (css "@layer reset, base")
           "@layer reset, base;")))

  (testing "at-layer, rulesets in arg order"
    (is (= (at-layer "base" [".zeta" {:c :red}] [".alpha" {:c :blue}])
           "@layer base {\n  .zeta {\n    color: red;\n  }\n  .alpha {\n    color: blue;\n  }\n}")))

  (testing "at-layer, vectors and strings mixed, in arg order"
    (is (= (at-layer "base" [".a" {:c :red}] (css ".b" {:c :blue}))
           "@layer base {\n  .a {\n    color: red;\n  }\n  .b {\n    color: blue;\n  }\n}")))

  (testing "invalid-args, at-layer, ruleset with a bad selector"
    (is (= (capture (at-layer "base" ["{}" {:c :red}] [".a" {:c :blue}]))
           '{:result "@layer base {\n  .a {\n    color: blue;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "base" ["{}" {:c :red}] [".a" {:c :blue}])
               :invalid {:rulesets [["{}" {:c :red}]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, bad style map entry in a ruleset"
    (is (= (capture (at-layer "base" [".a" {:c:p :red :c :blue}]))
           '{:result "@layer base {\n  .a {\n    color: blue;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "base" [".a" {:c:p :red :c :blue}])
               :invalid {:style-map-entries [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, map arg"
    (is (= (capture (at-layer "base" {".a" {:c :red}} [".b" {:c :blue}]))
           '{:result "@layer base {\n  .b {\n    color: blue;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "base" {".a" {:c :red}} [".b" {:c :blue}])
               :invalid {:args [{".a" {:c :red}}]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, bad style map entry in a nested css call"
    (is (= (capture (at-layer "base" (css ".foo" {:c:p :red :c :blue})))
           '{:result "@layer base {\n  .foo {\n    color: blue;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css ".foo" {:c:p :red :c :blue})
               :invalid {:style-map-entries [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, arg is a number"
    (is (= (capture (at-layer "base" 42))
           '{:result "@layer base {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "base" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, ruleset value is not a style map"
    (is (= (capture (at-layer "base" [:color :red] (css ".a" {:c :red})))
           '{:result "@layer base {\n  .a {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "base" [:color :red] ".a {\n  color: red;\n}")
               :invalid {:rulesets [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, name starts with a digit"
    (is (= (capture (at-layer "1base" (css ".foo" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "1base" ".foo {\n  color: red;\n}")
               :invalid {:layer-name ["1base"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-layer, block with a list of names"
    (is (= (capture (at-layer "a, b" (css ".foo" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer "a, b" ".foo {\n  color: red;\n}")
               :invalid {:layer-name ["a, b"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-layer, name is a keyword"
    (is (= (capture (at-layer :base (css ".foo" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-layer
               :form (at-layer :base ".foo {\n  color: red;\n}")
               :invalid {:layer-name [:base]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-layer, dispatch from css, arg is a number"
    (is (= (capture (css "@layer base" 42))
           '{:result "@layer base {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@layer base" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-layer, dispatch from css, bad name"
    (is (= (capture (css "@layer 1base" (css ".foo" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@layer 1base" ".foo {\n  color: red;\n}")
               :invalid {:layer-name ["1base"]}
               :outcome :nil-returned}]})))

  (testing "at-layer, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-layer "base" (css ".foo" {:c:p :red}))
                (at-layer "base" 42)
                (at-layer "1base" 42 (css ".foo" {:c:p :red}))
                (at-layer "base" ["{}" {:c :red}])
                (at-layer "base" {".a" {:c :red}})
                (at-layer :base)
                (css "@layer 1base" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-media-test
  (check-examples #'at-media)

  (testing "at-media, with no rules"
    (is (= (at-media "print")
           "@media print {\n}")))

  (testing "at-media, nested in at-layer"
    (is (= (at-layer "base" (at-media "print" (css ".a" {:c :red})))
           "@layer base {\n  @media print {\n    .a {\n      color: red;\n    }\n  }\n}")))

  (testing "invalid-args, at-media, query is blank"
    (is (= (capture (at-media "" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media "" ".a {\n  color: red;\n}")
               :invalid {:media-query [""]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-media, query starts with @media"
    (is (= (capture (at-media "@media print" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media "@media print" ".a {\n  color: red;\n}")
               :invalid {:media-query ["@media print"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-media, query has unbalanced parens"
    (is (= (capture (at-media "(min-width: 768px" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media "(min-width: 768px" ".a {\n  color: red;\n}")
               :invalid {:media-query ["(min-width: 768px"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-media, query is a keyword"
    (is (= (capture (at-media :print (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media :print ".a {\n  color: red;\n}")
               :invalid {:media-query [:print]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-media, arg is a number"
    (is (= (capture (at-media "print" 42))
           '{:result "@media print {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media "print" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-media, ruleset value is not a style map"
    (is (= (capture (at-media "print" [:color :red] (css ".a" {:c :red})))
           '{:result "@media print {\n  .a {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-media
               :form (at-media "print" [:color :red] ".a {\n  color: red;\n}")
               :invalid {:rulesets [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-media, dispatch from css, arg is a number"
    (is (= (capture (css "@media print" 42))
           '{:result "@media print {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@media print" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-media, dispatch from css, unbalanced parens"
    (is (= (capture (css "@media (min-width: 768px" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@media (min-width: 768px" ".a {\n  color: red;\n}")
               :invalid {:media-query ["(min-width: 768px"]}
               :outcome :nil-returned}]})))

  (testing "at-media, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-media "print" (css ".foo" {:c:p :red}))
                (at-media "print" 42)
                (at-media "@media print" 42)
                (at-media :print)
                (css "@media (min-width: 768px" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-supports-test
  (check-examples #'at-supports)

  (testing "at-supports, nested in at-layer"
    (is (= (at-layer "base" (at-supports "(display: grid)" (css ".a" {:display :grid})))
           "@layer base {\n  @supports (display: grid) {\n    .a {\n      display: grid;\n    }\n  }\n}")))

  (testing "invalid-args, at-supports, condition is blank"
    (is (= (capture (at-supports "" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "" ".a {\n  color: red;\n}")
               :invalid {:supports-condition [""]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-supports, condition starts with @supports"
    (is (= (capture (at-supports "@supports (display: flex)" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "@supports (display: flex)" ".a {\n  color: red;\n}")
               :invalid {:supports-condition ["@supports (display: flex)"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-supports, condition has no parens"
    (is (= (capture (at-supports "display: flex" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "display: flex" ".a {\n  color: red;\n}")
               :invalid {:supports-condition ["display: flex"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-supports, condition has unbalanced parens"
    (is (= (capture (at-supports "(display: flex" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "(display: flex" ".a {\n  color: red;\n}")
               :invalid {:supports-condition ["(display: flex"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-supports, condition is a keyword"
    (is (= (capture (at-supports :flex (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports :flex ".a {\n  color: red;\n}")
               :invalid {:supports-condition [:flex]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-supports, arg is a number"
    (is (= (capture (at-supports "(display: flex)" 42))
           '{:result "@supports (display: flex) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "(display: flex)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-supports, ruleset value is not a style map"
    (is (= (capture (at-supports "(display: flex)" [:color :red] (css ".a" {:c :red})))
           '{:result "@supports (display: flex) {\n  .a {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-supports
               :form (at-supports "(display: flex)" [:color :red] ".a {\n  color: red;\n}")
               :invalid {:rulesets [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-supports, dispatch from css, arg is a number"
    (is (= (capture (css "@supports (display: flex)" 42))
           '{:result "@supports (display: flex) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@supports (display: flex)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "at-supports, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-supports "(display: flex)" (css ".foo" {:c:p :red}))
                (at-supports "(display: flex)" 42)
                (at-supports :flex 42)
                (css "@supports (display: flex)" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-container-test
  (check-examples #'at-container)

  (testing "at-container, nested in at-layer"
    (is (= (at-layer "base" (at-container "(width > 400px)" (css "h2" {:font-size :1.5em})))
           "@layer base {\n  @container (width > 400px) {\n    h2 {\n      font-size: 1.5em;\n    }\n  }\n}")))

  (testing "invalid-args, at-container, query is blank"
    (is (= (capture (at-container "" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container "" ".a {\n  color: red;\n}")
               :invalid {:container-query [""]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-container, query starts with @container"
    (is (= (capture (at-container "@container (width > 400px)" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container "@container (width > 400px)" ".a {\n  color: red;\n}")
               :invalid {:container-query ["@container (width > 400px)"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-container, query has unbalanced parens"
    (is (= (capture (at-container "(width > 400px" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container "(width > 400px" ".a {\n  color: red;\n}")
               :invalid {:container-query ["(width > 400px"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-container, query is a keyword"
    (is (= (capture (at-container :sidebar (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container :sidebar ".a {\n  color: red;\n}")
               :invalid {:container-query [:sidebar]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-container, arg is a number"
    (is (= (capture (at-container "(width > 400px)" 42))
           '{:result "@container (width > 400px) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container "(width > 400px)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-container, ruleset value is not a style map"
    (is (= (capture (at-container "(width > 400px)" [:color :red] (css ".a" {:c :red})))
           '{:result "@container (width > 400px) {\n  .a {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-container
               :form (at-container "(width > 400px)" [:color :red] ".a {\n  color: red;\n}")
               :invalid {:rulesets [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-container, dispatch from css, arg is a number"
    (is (= (capture (css "@container (width > 400px)" 42))
           '{:result "@container (width > 400px) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@container (width > 400px)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "at-container, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-container "(width > 400px)" (css ".foo" {:c:p :red}))
                (at-container "(width > 400px)" 42)
                (at-container :sidebar 42)
                (css "@container (width > 400px)" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-scope-test
  (check-examples #'at-scope)

  (testing "at-scope, with only a scope limit"
    (is (= (at-scope "to (.content)" (css "img" {:border :none}))
           "@scope to (.content) {\n  img {\n    border: none;\n  }\n}")))

  (testing "at-scope, nested in at-layer"
    (is (= (at-layer "base" (at-scope "(.card)" (css "img" {:border :none})))
           "@layer base {\n  @scope (.card) {\n    img {\n      border: none;\n    }\n  }\n}")))

  (testing "invalid-args, at-scope, prelude is blank"
    (is (= (capture (at-scope "" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope "" ".a {\n  color: red;\n}")
               :invalid {:scope-prelude [""]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-scope, prelude starts with @scope"
    (is (= (capture (at-scope "@scope (.card)" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope "@scope (.card)" ".a {\n  color: red;\n}")
               :invalid {:scope-prelude ["@scope (.card)"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-scope, prelude has no parens"
    (is (= (capture (at-scope ".card" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope ".card" ".a {\n  color: red;\n}")
               :invalid {:scope-prelude [".card"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-scope, prelude has unbalanced parens"
    (is (= (capture (at-scope "(.card" (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope "(.card" ".a {\n  color: red;\n}")
               :invalid {:scope-prelude ["(.card"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-scope, prelude is a keyword"
    (is (= (capture (at-scope :.card (css ".a" {:c :red})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope :.card ".a {\n  color: red;\n}")
               :invalid {:scope-prelude [:.card]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-scope, arg is a number"
    (is (= (capture (at-scope "(.card)" 42))
           '{:result "@scope (.card) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope "(.card)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-scope, ruleset value is not a style map"
    (is (= (capture (at-scope "(.card)" [:color :red] (css ".a" {:c :red})))
           '{:result "@scope (.card) {\n  .a {\n    color: red;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-scope
               :form (at-scope "(.card)" [:color :red] ".a {\n  color: red;\n}")
               :invalid {:rulesets [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-scope, dispatch from css, arg is a number"
    (is (= (capture (css "@scope (.card)" 42))
           '{:result "@scope (.card) {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@scope (.card)" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "at-scope, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-scope "(.card)" (css ".foo" {:c:p :red}))
                (at-scope "(.card)" 42)
                (at-scope ".card" 42)
                (css "@scope (.card)" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-starting-style-test
  (check-examples #'at-starting-style)

  (testing "at-starting-style, with no rules"
    (is (= (at-starting-style)
           "@starting-style {\n}")))

  (testing "at-starting-style, nested in at-layer"
    (is (= (at-layer "base" (at-starting-style (css ".a" {:opacity 0})))
           "@layer base {\n  @starting-style {\n    .a {\n      opacity: 0;\n    }\n  }\n}")))

  (testing "invalid-args, at-starting-style, arg is a number"
    (is (= (capture (at-starting-style 42 (css ".a" {:opacity 0})))
           '{:result "@starting-style {\n  .a {\n    opacity: 0;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-starting-style
               :form (at-starting-style 42 ".a {\n  opacity: 0;\n}")
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-starting-style, ruleset value is not a style map"
    (is (= (capture (at-starting-style [:opacity 0]))
           '{:result "@starting-style {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-starting-style
               :form (at-starting-style [:opacity 0])
               :invalid {:rulesets [[:opacity 0]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-starting-style, dispatch from css, arg is a number"
    (is (= (capture (css "@starting-style" 42))
           '{:result "@starting-style {\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@starting-style" 42)
               :invalid {:args [42]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-starting-style, dispatch from css, has a prelude"
    (is (= (capture (css "@starting-style foo" (css ".a" {:opacity 0})))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@starting-style foo" ".a {\n  opacity: 0;\n}")
               :invalid {:prelude ["foo"]}
               :outcome :nil-returned}]})))

  (testing "at-starting-style, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-starting-style (css ".foo" {:c:p :red}))
                (at-starting-style 42)
                (css "@starting-style" 42)
                (css "@starting-style foo" 42)))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-font-face-test
  (check-examples #'at-font-face)

  (testing "at-font-face, empty map"
    (is (= (at-font-face {})
           "@font-face {\n}")))

  (testing "invalid-args, at-font-face, bad descriptors"
    (is (= (capture (at-font-face {:font-family "A" :c:p :red :&:hover {:c :red}}))
           '{:result "@font-face {\n  font-family: \"A\";\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-face
               :form (at-font-face {:font-family "A" :c:p :red :&:hover {:c :red}})
               :invalid {:descriptors [[:c:p :red] [:&:hover {:c :red}]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-font-face, arg is not a map"
    (is (= (capture (at-font-face 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-face
               :form (at-font-face 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-font-face, dispatch from css, bad descriptor"
    (is (= (capture (css "@font-face" {:font-family "A" :c:p :red}))
           '{:result "@font-face {\n  font-family: \"A\";\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@font-face" {:font-family "A" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-font-face, dispatch from css, has a prelude"
    (is (= (capture (css "@font-face foo" {:font-family "A"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@font-face foo" {:font-family "A"})
               :invalid {:prelude ["foo"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, at-font-face, dispatch from css, two maps"
    (is (= (capture (css "@font-face" {:font-family "A"} {:font-weight 700}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@font-face" {:font-family "A"} {:font-weight 700})
               :usage-forms
               [(css "@font-face" {:font-family "Bang" :src [(local "Bang")]})]
               :outcome :nil-returned}]})))

  (testing "at-font-face, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-font-face {:font-family "A" :c:p :red})
                (at-font-face 42)
                (css "@font-face foo" {:font-family "A"})
                (css "@font-face")))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-counter-style-test
  (check-examples #'at-counter-style)

  (testing "invalid-args, at-counter-style, name is reserved"
    (is (= (capture (at-counter-style "decimal" {:system "cyclic"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-counter-style
               :form (at-counter-style "decimal" {:system "cyclic"})
               :invalid {:counter-style-name ["decimal"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-counter-style, name starts with a digit"
    (is (= (capture (at-counter-style "1x" {:system "cyclic"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-counter-style
               :form (at-counter-style "1x" {:system "cyclic"})
               :invalid {:counter-style-name ["1x"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-counter-style, name is a keyword"
    (is (= (capture (at-counter-style :thumbs {:system "cyclic"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-counter-style
               :form (at-counter-style :thumbs {:system "cyclic"})
               :invalid {:counter-style-name [:thumbs]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-counter-style, bad descriptor"
    (is (= (capture (at-counter-style "thumbs" {:system "cyclic" :c:p :red}))
           '{:result "@counter-style thumbs {\n  system: cyclic;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-counter-style
               :form (at-counter-style "thumbs" {:system "cyclic" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-counter-style, arg is not a map"
    (is (= (capture (at-counter-style "thumbs" 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-counter-style
               :form (at-counter-style "thumbs" 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-counter-style, dispatch from css, no name"
    (is (= (capture (css "@counter-style" {:system "cyclic"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@counter-style" {:system "cyclic"})
               :invalid {:counter-style-name [nil]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, at-counter-style, dispatch from css, two maps"
    (is (= (capture (css "@counter-style thumbs" {:system "cyclic"} {:suffix "x"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@counter-style thumbs" {:system "cyclic"} {:suffix "x"})
               :usage-forms
               [(css "@counter-style thumbs" {:system "cyclic" :symbols "\"\\1F44D\""})]
               :outcome :nil-returned}]})))

  (testing "at-counter-style, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-counter-style "decimal" {:system "cyclic"})
                (at-counter-style "1x" {:c:p :red})
                (at-counter-style "thumbs" 42)
                (css "@counter-style" {:system "cyclic"})))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-page-test
  (check-examples #'at-page)

  (testing "at-page, named page with a pseudo-class"
    (is (= (at-page "wide:left" {:size "A4"})
           "@page wide:left {\n  size: A4;\n}")))

  (testing "at-page, selector list"
    (is (= (at-page ":left, :right" {:size "A4"})
           "@page :left, :right {\n  size: A4;\n}")))

  (testing "at-page, dispatch from css with no selector"
    (is (= (css "@page" {:size "A4"})
           "@page {\n  size: A4;\n}")))

  (testing "invalid-args, at-page, unknown pseudo-class"
    (is (= (capture (at-page ":middle" {:size "A4"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page ":middle" {:size "A4"})
               :invalid {:page-selector [":middle"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-page, name starts with a digit"
    (is (= (capture (at-page "1wide" {:size "A4"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page "1wide" {:size "A4"})
               :invalid {:page-selector ["1wide"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-page, trailing comma"
    (is (= (capture (at-page ":first," {:size "A4"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page ":first," {:size "A4"})
               :invalid {:page-selector [":first,"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-page, selector is a keyword"
    (is (= (capture (at-page :first {:size "A4"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page :first {:size "A4"})
               :invalid {:page-selector [:first]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-page, bad descriptor"
    (is (= (capture (at-page {:size "A4" :c:p :red}))
           '{:result "@page {\n  size: A4;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page {:size "A4" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-page, arg is not a map"
    (is (= (capture (at-page 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-page
               :form (at-page 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-page, dispatch from css, bad selector"
    (is (= (capture (css "@page :nope" {:size "A4"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@page :nope" {:size "A4"})
               :invalid {:page-selector [":nope"]}
               :outcome :nil-returned}]})))

  (testing "at-page, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-page ":middle" {:size "A4"})
                (at-page {:c:p :red})
                (at-page 42)
                (css "@page :nope" {:size "A4"})
                (css "@page")))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-property-test
  (check-examples #'at-property)

  (testing "at-property, string values and an already quoted syntax"
    (is (= (at-property "--x" {:syntax "\"<length>\"" :inherits "true" :initial-value :0px})
           "@property --x {\n  inherits: true;\n  initial-value: 0px;\n  syntax: \"<length>\";\n}")))

  (testing "invalid-args, at-property, name has no leading dashes"
    (is (= (capture (at-property "my-color" {:syntax "<color>" :inherits false}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-property
               :form (at-property "my-color" {:syntax "<color>" :inherits false})
               :invalid {:property-name ["my-color"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-property, name has one leading dash"
    (is (= (capture (at-property "-my-color" {:syntax "<color>" :inherits false}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-property
               :form (at-property "-my-color" {:syntax "<color>" :inherits false})
               :invalid {:property-name ["-my-color"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-property, name is a keyword"
    (is (= (capture (at-property :--my-color {:syntax "<color>" :inherits false}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-property
               :form (at-property :--my-color {:syntax "<color>" :inherits false})
               :invalid {:property-name [:--my-color]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-property, bad descriptor"
    (is (= (capture (at-property "--x" {:syntax "<color>" :c:p :red}))
           '{:result "@property --x {\n  syntax: \"<color>\";\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-property
               :form (at-property "--x" {:syntax "<color>" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-property, arg is not a map"
    (is (= (capture (at-property "--x" 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-property
               :form (at-property "--x" 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-property, dispatch from css, no name"
    (is (= (capture (css "@property" {:syntax "<color>"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@property" {:syntax "<color>"})
               :invalid {:property-name [nil]}
               :outcome :nil-returned}]})))

  (testing "at-property, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-property "my-color" {:syntax "<color>"})
                (at-property "--x" {:c:p :red})
                (at-property "--x" 42)
                (css "@property" {:syntax "<color>"})))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-position-try-test
  (check-examples #'at-position-try)

  (testing "invalid-args, at-position-try, name has no leading dashes"
    (is (= (capture (at-position-try "custom-bottom" {:top "anchor(bottom)"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-position-try
               :form (at-position-try "custom-bottom" {:top "anchor(bottom)"})
               :invalid {:position-try-name ["custom-bottom"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-position-try, name is a keyword"
    (is (= (capture (at-position-try :--custom-bottom {:top "anchor(bottom)"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-position-try
               :form (at-position-try :--custom-bottom {:top "anchor(bottom)"})
               :invalid {:position-try-name [:--custom-bottom]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-position-try, bad descriptor"
    (is (= (capture (at-position-try "--x" {:top "anchor(bottom)" :c:p :red}))
           '{:result "@position-try --x {\n  top: anchor(bottom);\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-position-try
               :form (at-position-try "--x" {:top "anchor(bottom)" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-position-try, arg is not a map"
    (is (= (capture (at-position-try "--x" 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-position-try
               :form (at-position-try "--x" 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-position-try, dispatch from css, no name"
    (is (= (capture (css "@position-try" {:top "anchor(bottom)"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@position-try" {:top "anchor(bottom)"})
               :invalid {:position-try-name [nil]}
               :outcome :nil-returned}]})))

  (testing "at-position-try, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-position-try "custom-bottom" {:top "anchor(bottom)"})
                (at-position-try "--x" {:c:p :red})
                (at-position-try "--x" 42)
                (css "@position-try" {:top "anchor(bottom)"})))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-view-transition-test
  (check-examples #'at-view-transition)

  (testing "invalid-args, at-view-transition, bad descriptor"
    (is (= (capture (at-view-transition {:navigation "auto" :c:p :red}))
           '{:result "@view-transition {\n  navigation: auto;\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-view-transition
               :form (at-view-transition {:navigation "auto" :c:p :red})
               :invalid {:descriptors [[:c:p :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-view-transition, arg is not a map"
    (is (= (capture (at-view-transition 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-view-transition
               :form (at-view-transition 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-view-transition, dispatch from css, has a prelude"
    (is (= (capture (css "@view-transition foo" {:navigation "auto"}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@view-transition foo" {:navigation "auto"})
               :invalid {:prelude ["foo"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, at-view-transition, dispatch from css, no map"
    (is (= (capture (css "@view-transition"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@view-transition")
               :usage-forms [(css "@view-transition" {:navigation "auto"})]
               :outcome :nil-returned}]})))

  (testing "at-view-transition, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-view-transition {:c:p :red})
                (at-view-transition 42)
                (css "@view-transition foo" {:navigation "auto"})
                (css "@view-transition")))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-font-feature-values-test
  (check-examples #'at-font-feature-values)

  (testing "at-font-feature-values, with font-display"
    (is (= (at-font-feature-values "Roboto" {"@swash" {:fancy 1} :font-display :swap})
           "@font-feature-values Roboto {\n  @swash {\n    fancy: 1;\n  }\n  font-display: swap;\n}")))

  (testing "invalid-args, at-font-feature-values, unknown feature value block"
    (is (= (capture (at-font-feature-values "Roboto" {"@nope" {:fancy 2} "@swash" {:fancy 1}}))
           '{:result "@font-feature-values Roboto {\n  @swash {\n    fancy: 1;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values "Roboto" {"@nope" {:fancy 2} "@swash" {:fancy 1}})
               :invalid {:feature-values [["@nope" {:fancy 2}]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-font-feature-values, negative feature value"
    (is (= (capture (at-font-feature-values "Roboto" {"@swash" {:fancy -1 :ok 1}}))
           '{:result "@font-feature-values Roboto {\n  @swash {\n    ok: 1;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values "Roboto" {"@swash" {:fancy -1 :ok 1}})
               :invalid {:feature-values [[:fancy -1]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-font-feature-values, descriptor other than font-display"
    (is (= (capture (at-font-feature-values "Roboto" {"@swash" {:ok 1} :color :red}))
           '{:result "@font-feature-values Roboto {\n  @swash {\n    ok: 1;\n  }\n}"
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values "Roboto" {"@swash" {:ok 1} :color :red})
               :invalid {:feature-values [[:color :red]]}
               :outcome :stripped}]})))

  (testing "invalid-args, at-font-feature-values, font family is blank"
    (is (= (capture (at-font-feature-values "" {"@swash" {:fancy 2}}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values "" {"@swash" {:fancy 2}})
               :invalid {:font-family [""]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-font-feature-values, font family is a keyword"
    (is (= (capture (at-font-feature-values :roboto {"@swash" {:fancy 2}}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values :roboto {"@swash" {:fancy 2}})
               :invalid {:font-family [:roboto]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-font-feature-values, arg is not a map"
    (is (= (capture (at-font-feature-values "Roboto" 42))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-font-feature-values
               :form (at-font-feature-values "Roboto" 42)
               :invalid {:args [42]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-font-feature-values, dispatch from css, no font family"
    (is (= (capture (css "@font-feature-values" {"@swash" {:fancy 2}}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@font-feature-values" {"@swash" {:fancy 2}})
               :invalid {:font-family [nil]}
               :outcome :nil-returned}]})))

  (testing "at-font-feature-values, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-font-feature-values "Roboto" {"@nope" {:fancy 2}})
                (at-font-feature-values "" {"@swash" {:fancy -1}})
                (at-font-feature-values "Roboto" 42)
                (css "@font-feature-values" {"@swash" {:fancy 2}})))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-import-test
  (check-examples #'at-import)

  (testing "at-import, url() with a supports condition and a media query"
    (is (= (at-import "url(foo.css) supports(display: grid) screen")
           "@import url(foo.css) supports(display: grid) screen;")))

  (testing "invalid-args, at-import, bare path with no quotes"
    (is (= (capture (at-import "custom.css"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-import
               :form (at-import "custom.css")
               :invalid {:import-prelude ["custom.css"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-import, has a semicolon"
    (is (= (capture (at-import "\"a.css\"; body{}"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-import
               :form (at-import "\"a.css\"; body{}")
               :invalid {:import-prelude ["\"a.css\"; body{}"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-import, prelude is a keyword"
    (is (= (capture (at-import :custom.css))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-import
               :form (at-import :custom.css)
               :invalid {:import-prelude [:custom.css]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-import, dispatch from css, no prelude"
    (is (= (capture (css "@import"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@import")
               :invalid {:import-prelude [nil]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, at-import, dispatch from css, extra arg"
    (is (= (capture (css "@import \"a.css\"" {:x 1}))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@import \"a.css\"" {:x 1})
               :usage-forms [(css "@import url(\"custom.css\")")]
               :outcome :nil-returned}]})))

  (testing "at-import, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-import "custom.css")
                (css "@import")
                (css "@import \"a.css\"" {:x 1})))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-namespace-test
  (check-examples #'at-namespace)

  (testing "at-namespace, quoted url"
    (is (= (at-namespace "\"http://www.w3.org/1999/xhtml\"")
           "@namespace \"http://www.w3.org/1999/xhtml\";")))

  (testing "invalid-args, at-namespace, url is not quoted or in url()"
    (is (= (capture (at-namespace "svg http://x"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-namespace
               :form (at-namespace "svg http://x")
               :invalid {:namespace-prelude ["svg http://x"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-namespace, two prefixes"
    (is (= (capture (at-namespace "a b url(http://x)"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-namespace
               :form (at-namespace "a b url(http://x)")
               :invalid {:namespace-prelude ["a b url(http://x)"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-namespace, dispatch from css, no prelude"
    (is (= (capture (css "@namespace"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@namespace")
               :invalid {:namespace-prelude [nil]}
               :outcome :nil-returned}]})))

  (testing "at-namespace, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-namespace "svg http://x")
                (css "@namespace")))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

(deftest ^:snapshot at-charset-test
  (check-examples #'at-charset)

  (testing "at-charset, already quoted"
    (is (= (at-charset "\"utf-8\"")
           "@charset \"utf-8\";")))

  (testing "invalid-args, at-charset, has a space"
    (is (= (capture (at-charset "utf 8"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-charset
               :form (at-charset "utf 8")
               :invalid {:charset ["utf 8"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-charset, unbalanced quotes"
    (is (= (capture (at-charset "\"utf-8"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-charset
               :form (at-charset "\"utf-8")
               :invalid {:charset ["\"utf-8"]}
               :outcome :nil-returned}]})))

  (testing "invalid-args, at-charset, is a keyword"
    (is (= (capture (at-charset :utf-8))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args
               :jcss.report/level :warning
               :fn jcss.api/at-charset
               :form (at-charset :utf-8)
               :invalid {:charset [:utf-8]}
               :outcome :nil-returned}]})))

  (testing "invalid-args-shape, at-charset, dispatch from css, extra arg"
    (is (= (capture (css "@charset utf-8" "x"))
           '{:result nil
             :reports
             [{:jcss.report/type :invalid-args-shape
               :jcss.report/level :warning
               :fn jcss.api/css
               :form (css "@charset utf-8" "x")
               :usage-forms [(css "@charset utf-8")]
               :outcome :nil-returned}]})))

  (testing "at-charset, every report conforms to jcss.report/Report"
    (doseq [r (:reports
               (capture
                (at-charset "utf 8")
                (css "@charset")
                (css "@charset utf-8" "x")))]
      (is (report/valid-report? r)
          (pr-str (m/explain report/Report r))))))

#_(print-css (css ".foo" {:media/xl                                         {:color :orange}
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

#_(? {:print-with print-css}
    (css ".foo" {:border [[:1px :solid :black]]}))

#_(? {:print-with print-css}
   (css ".foo"
        {"a & .gold" {:color :gold}}))

#_(!? (css
     "@keyframes yspinner"
     {:0%   {:transform "rotateY(0deg)"}
      :100% {:transform "rotateY(360deg)"}}))

#_(? (css {:color      :red
           :text-align :center
           :fs         :18px}))

(defn print-css+ [label s]
  (print-bling [:bold.gray-bg.white (str " " label " ")])
  (some-> s print-css)
  (print-bling [:bold.light-grey (str/join (repeat (+  2 (count label)) "━"))])
  (println "\n")
  (println "\n"))

#_(do
    (print-css+
     "Ruleset with map as body"
     (css ".foo"
           {:color :red}))

    (print-css+
     "Ruleset with map as body, bad entries"
     (css ".foo"
           {:color :red
            :s     {:color :red}
            :p     {:color :gold}}))

    (print-css+
     "CSS block with map as body"
     (css {:color :red}))

    (print-css+
     "Keyframes with map, bad map entry"
     (css "@keyframes foo"
           {:10% {:color :red}
            :blow {:bgc :gold}}))

    #_(print-css+
       "charset at-rule"
       (css "@charset"
             "utf-8"))

    #_(print-css+
       "at-rule, bad name"
       (css "@dumb" {:color :red}))

    #_(print-css+
       "Bad second args"
       (css ".foo" 12)))

#_(print-css+
   "nested rule"
   (css "@layer foo"
         [".bar" {:color :black}]))

#_(css "@keyframes foo"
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
    (css ".foo"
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

#_(css "12"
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

#_(css :.foo {:color :blue :&p {:color :black 33 :gold}})

#_(explain-malli ::schemas/css-prop-stack+style-map
                 [:&p {:color :black 22 :gold}])

#_(print-css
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

    (css ".guh" {:font-display :swap
                  "@swash" {:fancy :gold}})

    "/* Bang */"
    ["a" {:color :blue}]

    [".foo"
     {:&.blow {:bgc  :gold
               ;;  12    :gold
               :girl :yes}}]

    #_(css ".foo"
            {:&.blow {:bgc  :gold
                      ;;  12    :gold
                      :girl :yes}})))

#_(print-css+
   "nested rule"
   (css* "@layer foo" (css* ".bar" {:color :black})))

