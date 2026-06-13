(ns core-test
  (:require #?(:clj  [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [fireworks.core :refer [? !? ?> !?>]]
            [bling.explain :refer [explain-malli]]
            [bling.hifi :refer [hifi print-hifi]]
            [clojure.string :as str]
            [bling.core :refer [callout print-bling bling]]
            [lasertag.core]
            [kushi.css.schemas :as schemas]
            [malli.core :as m]
            [kushi.css.util :refer [printcss]]
            [kushi.css :refer [at-keyframes at-font-face at-layer stylesheet css rule #_css* #_?css at] :refer-macros [at]]))

#_(defn ? [x] (fireworks.core/? {:print-with printcss} x))

#_(deftest invalid-args
  "These test if the arguments do NOT validate.
   Expect them to issue warnings, which can be turned off manually via:
   `kushi.css/suppress-warnings-during-dev-for-testing-warnings?`"
  (testing "Expected a css value"
    (is (do
          (? (css ".foo" {:p {:color :red}}))
          (false? (validate {:p {:color :red}})))))

  (testing "bad prop, contains colon with no leading `&`"
    (is (do
          (? (css ".foo" {:c:p {:color :red}}))
          (false? (validate {:c:p :red})))))

  (testing "expected map as value"
    (is (do
          (css ".foo" {:&p :red})
          (false? (validate ".foo" {:&p :red})))))

  (testing "expected css-value (not map)"
    (is (do
          (css ".foo" {:p {:color :red}})
          (false? (validate ".foo" {:p {:color :red}})))))

  (testing "missing selector"
    (is (do
          (css {:c :red})
          (false? (validate {:c :red})))))

  (testing "bad style-map key (integer)"
    (is (do
          (css ".foo" {12 :red})
          (false? (validate ".foo" {12 :red})))))

  (testing "bad style-map key (vector)"
    (is (do
          (css ".foo" {[] :red})
          (false? (validate ".foo" {[] :red})))))

  (testing "bad style-map key (map)"
    (is (do
          (css ".foo" {{} :red})
          (false? (validate ".foo" {{} :red})))))

  (testing "extra-arg"
    (is (do
          (css ".foo" {:c :red} 12)
          (false? (validate ".foo" {:c :red} 12)))))

  (testing "quoted list must start with symbol"
    (is (do
          (css ".foo" {:p '(:calc (+ :1px :2px))})
          (false? (validate ".foo" {:p '(:calc (+ :1px :2px))})))))

  (testing "bad arg (vector)"
    (is (do
          (css ".foo" [])
          (false? (validate ".foo" [])))))

  (testing "bad arg (number)"
    (is (do
          (css ".foo" 42)
          (false? (validate ".foo" 42)))))

  (testing "bad arg (string)"
    (is (do
          (css ".foo" "bar")
          (false? (validate ".foo" "bar")))))

  (testing "bad arg (keyword)"
    (is (do
          (css ".foo" :bar)
          (false? (validate ".foo" :bar)))))

  (testing "empty vector"
    (is (do
          (css ".foo" {:border []})
          (false? (validate ".foo" {:border []}))))))



#_(deftest ^:snapshot basic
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
         (css ".foo" {:--foo 2 :c :$medium-red})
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
         (css ".foo" {:&p {:color :red}})
         ".foo {\n  &p {\n    color: red;\n  }\n}")))
  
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


(defn printcss+ [label s]
  (print-bling [:bold.gray-bg.white (str " " label " ")])
  (some-> s printcss)
  (print-bling [:bold.light-grey (str/join (repeat (+  2 (count label)) "━"))])
  (println "\n")
  (println "\n"))


#_(do 
  (printcss+
   "Ruleset with map as body"
   (css ".foo"
             {:color :red}))

  (printcss+
   "Ruleset with map as body, bad entries"
   (css ".foo"
             {:color :red
              :s     {:color :red}
              :p     {:color :gold}}))

  (printcss+
   "Ruleset with map as body, with options"
   (css {:comment "Foo"}
             ".foo"
             {:color :red}))


  (printcss+
   "CSS block with map as body"
   (css {:color :red}))

  (printcss+
   "CSS block with map as body, with-options"
   (css {:comment "Foo"} {:color :red}))

  (printcss+
   "Keyframes with map, bad map entry"
   (css "@keyframes foo"
             {:10% {:color :red}
              :blow {:bgc :gold}}))

  (printcss+
   "Keyframes with map and options"
   (css {:comment "Foo"}
             "@keyframes foo"
             {:10% {:color :red}
              :50% {:bgc :gold}}))


  (printcss+
   "charset at-rule, with options"
   (css {:comment "Foo"}
             "@charset"
             "utf-8"))

  #_(printcss+
   "charset at-rule"
   (css "@charset"
             "utf-8"))

  #_(printcss+
   "at-rule, bad name"
   (css "@dumb" {:color :red}))

  

  #_(printcss+
   "Bad second args"
   (css ".foo" 12))
)


#_(printcss+
 "nested rule"
 (css "@layer foo"
           {".bar" {:color :black}}))



#_(css "@keyframes foo"
     {:10%  {:color :red}
      :blow {:bgc :gold
            ;; 12 :gold
            :girl :yes}})

(println (css ".foo" {:color 12}))

(def dumb-layer
  (at-layer "dumb"
            [".x" {:bgc :blue
                   :src '(url "bang.jpg")}]
            ["a" {:margin :10px}]))



#_(? (at-keyframes "goo"
                 {:10% {:color :red}
                  :20% {:bgc  :gold
                        ;; 12 :gold
                        :girl :yes}}))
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

  (css ".guh" {:font-display :swap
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

