(ns core-test
  (:require #?(:clj  [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [fireworks.core :refer [? !? ?> !?>]]
            [clojure.spec.alpha :as s]
            [lasertag.core]
            [kushi.css.specs :as specs]
            [kushi.css.util :refer [maybe
                                    keyed
                                    nameable?
                                    as-str
                                    kw->cssvar2
                                    when->
                                    when->>
                                    cssval->ks
                                    printcss]]
            [kushi.css :refer [css-rule ?css-rule css-rule*]]))

(defn validate [& args]
  (s/valid? ::specs/css-rule-args args))

#_(deftest invalid-args
  (testing "bad prop, contains colon with no leading `&`"
    (is (do
          (? (css-rule ".foo" {:c:p {:color :red}}))
          (false? (validate {:c:p :red})))))

  (testing "expected map as value"
    (is (do
          (css-rule ".foo" {:&p :red})
          (false? (validate ".foo" {:&p :red})))))
  
  (testing "missing selector"
    (is (do
          (css-rule {:c :red})
          (false? (validate {:c :red})))))

  (testing "bad style-map key (integer)"
    (is (do
          (css-rule ".foo" {12 :red})
          (false? (validate ".foo" {12 :red})))))

  (testing "bad style-map key (vector)"
    (is (do
          (css-rule ".foo" {[] :red})
          (false? (validate ".foo" {[] :red})))))

  (testing "bad style-map key (map)"
    (is (do
          (css-rule ".foo" {{} :red})
          (false? (validate ".foo" {{} :red})))))

  (testing "extra-arg"
    (is (do
          (css-rule ".foo" {:c :red} 12)
          (false? (validate ".foo" {:c :red} 12)))))

  (testing "quoted list must start with symbol"
    (is (do
          (css-rule ".foo" {:p '(:calc (+ :1px :2px))})
          (false? (validate ".foo" {:p '(:calc (+ :1px :2px))})))))

  (testing "bad arg (vector)"
    (is (do
          (css-rule ".foo" [])
          (false? (validate ".foo" [])))))

  (testing "bad arg (number)"
    (is (do
          (css-rule ".foo" 42)
          (false? (validate ".foo" 42)))))

  (testing "bad arg (string)"
    (is (do
          (css-rule ".foo" "bar")
          (false? (validate ".foo" "bar")))))

  (testing "bad arg (keyword)"
    (is (do
          (css-rule ".foo" :bar)
          (false? (validate ".foo" :bar)))))

  (testing "empty vector"
    (is (do
          (css-rule ".foo" {:border []})
          (false? (validate ".foo" {:border []}))))))



(deftest ^:snapshot basic
  (testing "single prop and value"
    (is (=
         (css-rule ".foo" {:color :red})
         ".foo {\n  color: red;\n}"
         )))

  (testing "single prop and value, shorthand"
    (is (=
         (css-rule ".foo" {:c :red})
         ".foo {\n  color: red;\n}"
         )))

  (testing "single prop and value, shorthand on both sides"
    (is (=
         (css-rule ".foo" {:ta :c})
         ".foo {\n  text-align: center;\n}"
         )))

  )

;; Fix the printing from printcss

#_(def myccc
  (css-rule ".bang"
            {
             ;;  :w           :$foo
             ;;  :h           '(calc (+ 2 3))
             ;;  :border      [[:1px :solid :$border-color]]
             ;;  :border           :1px:solid:$border-color
             ;;  :box-shadow  [[0 0 :10px '(max :8px (calc (* 2 :3px))) :blue]
             ;;                [0 0 :10px :12px :blue]]
             ;;  :font-family ["Arial" "Helvetica" :$fallback-font-stack]
             ;;  :background-color :blue
             ;;  "p"          {:color :red} #_{:&li {:&.bone      {:color :orange}
             ;;                      :&.foo:hover {:color :black}}}
             
             ;; TODO figure out how to correct this in hydrate 
             ;;  :c                                                '(light-dark :orange :pink)
             
             ;;  :hover     {:color :gold}
             ;;  :bgc                                              '(linear-gradient "to bottom" "#0000 50%" [:$classic-trim-color :80%])
             ;; :media/xl                                         {:color :orange}
             ;; :media/sm                                         {:color :orange
             ;;                                                    }
            ;;  "@supports(color: color-mix(in oklch, red, red))" {:color :blue}
             ;; "@media min-width(680px)" {:color :orange}
             ;;  :ff                                               :FiraCodeRegular|Consolas|monospace
             ;;  "&:not(.bizbang)"                                 {:color :purple}
            ;;  :&:active                                         {:color :maroon}
            ;;  :&:hover                                          {:color :gold}
            ;;  :&:visited                                        {:color :silver}
            ;;  :&:link                                           {:color :silver}
            ;;  :&:focus                                          {:color :silver}
             :&p                                               {:&:active  {:color :maroon}
                                                                :&:hover   {:color :gold}
                                                                ;; :&:visited {:color :silver}
                                                                ;; :&:link    {:color :silver}
                                                                ;; :&:focus   {:color :silver}
                                                                }
             }))

#_(printcss myccc)
