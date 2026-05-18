Thanks to <a target="_blank" href="https://www.clojuriststogether.org/">Clojurists Together</a> for their generous support of this work during the 2024 Q3 funding cycle.

# kushi.css

`kushi.css` provides an idiomatic syntax for writing CSS in Clojure dialects.

- Define your css with a standard Clojure map
- Produces standardized, idiomatic, nested `CSS`
- Optional syntax lowering via `LightningCSS`
- Prefix notation for `calc`
- Keyframe animations
- Font-face declarations
- Google Fonts and Google Symbols loading helpers
- Stylesheet injection helpers


## Table of Contents

- [Usage](#usage)<br>
- [CSS vars](#using-css-custom-properties-(aka-css-variables))<br>
- [Nesting syntax](#nesting-syntax)<br>
- [Media queries and breakpoints](#media-queries-and-breakpoints)<br>
- [Light Dark Mode](#using-light-dark-mode)<br>
- [Defining CSS at-rules](#defining-css-at-rules)<br>
- [Injecting stylesheets](#injecting-stylesheets)<br>

<br>

## Usage

`kushi.css.core/css` takes a selector and hashmap, and returns a serialized
css ruleset:

```Clojure
(ns myns.core
  (:require
   [kushi.css.core :refer [css]]))

(css .foo
     {:color      :red
      :text-align :center
      :fs         :18px)})
```
Will produce:
```css
.foo {
  color: red;
  text-align: center;
  font-size: 18px;
}
```

You can also use strings for the keys or values:
```Clojure
(css .foo
     {:color      :red
      :text-align :center
      :fs         :18px
      "border"    "1px solid black")})
```


For the most commonly used props and values, a shorthand syntax is available
```Clojure
(css .foo
     {:c  :red
      :ta :c
      :fs :18px)})
```
<br>


### Using css custom properties (aka css variables)
In the tradition of Sass and Less, Kushi uses a leading `$` syntax for css
custom properties

The example below uses `:$red-500`, which will set the `color` property to
`var(--red-500)`. In this case, `var(--red-500)` is an example global variable
that is predefined within a design token system.

```Clojure
(css .foo {:color :$red-500})
```
<br>

### Nesting syntax
Kushi supports standard CSS nesting:

```Clojure
(css .foo 
    {:color   :silver
     :&:hover {:color           :blue
               :text-decoration :underline})
```

The above example produces the following css:
```css
.foo {
  color: silver;
  &:hover {
    color: red;
    text-decoration: underline;
  }
}
```

```Clojure
(css .foo 
    {:color   :silver
     :&p      {:color :black})
```
produces:
```css
.foo {
  color: silver;
  &p {
    color: black;
  }
}
```
Note the difference in output between "&span" "& span"
```Clojure
(css .foo 
    {:color   :silver
     "&span"      {:color :black}
     "& span"     {:color :red})
```
Produces:
```css
.foo {
  color: silver;
  &span {
    color: black;
  }
  & span {
    color: red;
  }
}
;; <p class="foo">black text <span>red text</span></div> 
```

If you want to use keywords with the above example, you can use underscores
```Clojure
(css .foo 
    {:color   :silver
     :&span      {:color :black}
     :&_span     {:color :red})
```
Produces:
```css
.foo {
  color: silver;
  &span {
    color: black;
  }
  & span {
    color: red;
  }
}
;; <p class="foo">black text <span>red text</span></div> 
```

You can nest as deep as you want:
```Clojure
(css ".foo"
     {:&>p {:&:hover {:c   :blue
                      :td  :underline
                      :bgc :yellow
                      :&_a  {:c   :purple
                              :td  :none
                              :bgc :pink}}})
```

The above example produces the following css:
```css
.foo {
  color: red;
  &>p {
    &:hover {
      color: blue;
      text-decoration: underline;
      background-color: yellow;
      & a {
        color: purple;
        text-decoration: none;
        background-color: pink;
      }
    }
  }
}
```


<br>





### Media queries and beakpoints 

`kushi.css` supports a special syntax for breakpoints:

```Clojure
(css .foo
     {:font-size :18px
      :media/md  {:font-size :22px}})
```
Produces
```css
.foo {
  font-size: 18px;
  @media (min-width: 1024px) {
    font-size: 22px;
  }
}


The `:media/md` corresponds to a key in `kushi.css.core/media`, a global config
for active breakpoints. kushi.css ships with the following, industry-standard, mobile-first breakpoint scale:
```Clojure
[:xsm {:min-width :480px}
 :sm {:min-width :640px}
 :md {:min-width :768px}
 :lg {:min-width :1024px}
 :xl {:min-width :1280px}
 :xxl {:min-width :1536px}]
```

Both the names and values can be customized via supplying a kwargs vector (not a
map). Because CSS Media Queries must be explicity ordered, this scale must be written as a vector of kwargs. Below is an example of a scale that is desktop-first and uses different names.<br>

Note that in the case of desktop-first (`max-width`), the order is reversed
(relative to mobile-first / `min-width`).
```Clojure
(ns myns.core
  (:require
   [kushi.css.core :refer [reset-breakpoints!]]))

(reset-breakpoints! 
 [:desktop {:max-width :1280px}
  :tablet {:max-width :1024px}
  :mobile {:max-width :768px}
  :small {:max-width :640px}]
```
Any media-query modifier that you use must correspond to a key in the breakpoint
scale.

Usage of an explicit string for a custom breakpoint
```Clojure
(css .foo
     {:font-size                   :18px
      "@media (min-width: 2020px)" {:font-size :22px}})
```

<br>

### Light and Dark mode 

```Clojure
(css .foo 
     {:color            '(light-dark :black :white)
      :background-color '(light-dark :white :black)})
```

<!-- todo - update -->
Produces:
```css
.foo {
   color:            light-dark(black, white);
   background-color: light-dark(white, black);
}
```
The above example assumes that you have the following setup in a global stylesheet, and that you have `[data-theme="light"]` or `[data-theme="dark"]` on an ancestor element, such
as the `<body>`:
```css
:root {
  color-scheme: light dark;
}

[data-theme="light"] { color-scheme: light; }
[data-theme="dark"]  { color-scheme: dark; }
```

<br>
<br>

### CSS Shorthand Properties
[CSS shorthand properties](https://developer.mozilla.org/en-US/docs/Web/CSS/Shorthand_properties)
are a fundamental feature of CSS. They are properties that let you set the
values of multiple other CSS properties simultaneously. With kushi.css, you can
write them like this:

```Clojure
;; with tokenized keyword
(css .foo {:border 1px:solid:black})

;; with a nested vector (similar to garden-css)
(css {:b [[:1px] [:solid] [:black]]})

;; with a strings
(css .foo {:border "1px solid black"})
```

All of the above examples will resolve to the following css declaration:
```css
border: 1px solid black;
```

<br>
<br>

### CSS Value Lists
In css, sometimes multiple values are seperated by commas to indicate they are
ordered, or that there are ordered alternatives. With kushi.css, you can write
them like this (similar to `garden-css`):
```Clojure
(css .foo {:font-family ["FiraCodeRegular" "Consolas" :monospace]})
```

The above will resolve to the following css declaration:
```css
font-family: FiraCodeRegular, Consolas, monospace;
```

The example below uses a list of css shorthand values in order to render
multiple text-shadows in different colors:
```Clojure
(css .foo {:text-shadow [[5px :5px :10px :red] [:5px :-5px :10px :blue]]})
```

The above will resolve to the following css declaration:
```css
text-shadow: 5px 5px 10px red, -5px -5px 10px blue;
```

<br>
<br>


## Shorthand grammer

More examples, using the optional shorthand grammer.
```Clojure
{:c  :red     ; :color--red
 :ai :c      ; :align-items--center
 :ai :e      ; :align-items--end
 :ta :r      ; :text-align--right
 :fs :18px   ; :font-size--18px
 :ff :serif} ; :font-family--serif
```
This shorthand grammer is available for the most commonly used props:
```Clojure
:ai   ; :align-items
:b    ; :border
:bc   ; :border-color
:bi   ; :border-inline
:bb   ; :border-block
:bs   ; :border-style
:bw   ; :border-width
:bg   ; :background
:c    ; :color
:d    ; :display
:ff   ; :font-family
:fs   ; :font-size
:fv   ; :font-variant
:fw   ; :font-weight
:h    ; :height
:jc   ; :justify-content
:ji   ; :justify-items
:lh   ; :line-height
:m    ; :margin
:mb   ; :margin-block
:mbs  ; :margin-block-start
:mbe  ; :margin-block-end
:mi   ; :margin-inline
:mis  ; :margin-inline-start
:mie  ; :margin-inline-end
:o    ; :opacity
:p    ; :padding
:pb   ; :padding-block
:pbs  ; :padding-block-start
:pbe  ; :padding-block-end
:pi   ; :padding-inline
:pis  ; :padding-inline-start
:pie  ; :padding-inline-end
:ta   ; :text-align
:td   ; :text-decoration
:tt   ; :text-transform
:w    ; :width
:ws   ; :white-space
:zi   ; :z-index
```

<!-- TODO maybe just link to source? -->
See the complete list of supported css properties
<a href="https://github.com/kushidesign/kushi/blob/main/docs/kushi-shorthand-reference.md"
target="_blank">here</a>.

Shorthand grammer extends to cover enumerated values:
```Clojure
;; text-decoration
{:td :u    ; text-decoration--uppercase
 :td :o    ; text-decoration--overline
 :td :lt}  ; text-decoration--line-through

;; background-repeat
{:bgr :nr  ; background-repeat--no-repeat
 :bgr :rx  ; background-repeat--repeat-x
 :bgr :ry  ; background-repeat--repeat-y
 :bgr :r   ; background-repeat--round
 :bgr :s}  ; background-repeat--space

;; align-items
{:ai :c   ; align-items--center
 :ai :fs  ; align-items--flex-start
 :ai :fe  ; align-items--flex-end
 :ai :n   ; align-items--normal
 :ai :s   ; align-items--start
 :ai :e   ; align-items--end
 :ai :b}  ; align-items--baseline
```

Note that the enumerated value `none`, as well as global properties such as
`inherit`, `initial`, `revert`, `unset`, etc. are intentially not supported with
shorthand syntax:

```Clojure
;; This will NOT work
{:td :r}

;; This will work
{:td :revert} ; => text-decoration: revert;
```
<!-- TODO maybe just link to source? -->
See the complete list of supported enum values
[here](https://github.com/kushidesign/kushi/blob/main/doc/kushi-shorthand-reference.md).

<br>
<br>

## Defining CSS at-rules
[at-rules](https://developer.mozilla.org/en-US/docs/Web/CSS/At-rule) are CSS 
statements that instruct CSS how to behave. You can define any at-rule with 
 `kushi.css.core/css` by supplying a selector that starts with `@` character.

Note - Although you can create global `@media` rules like this, `@media` rules
are typically defined within a rule using `css`. 

<br>

### @keyframes animations

Use `css` with the keyword such as `"@keyframes my-animation-name"`
to define CSS `@keyframes` animation. If you supply an `@keyframes` selector, the
remainder of the arguments must be 2 element vectors consisting of a keyword or
string at index 0, followed by a stylemap at index 1. The keyword or string at
index 0 must be one of `#{:from "from" :to "to"}`, or a percentage from 0 - 100,
expressed as a keyword or string, e.g. `:50%` or `"50%"`.
```Clojure
;; This will twirl something on its y-axis
(css "@keyframes yspinner"
  [:0% {:transform "rotateY(0deg)"}]
  [:100% {:transform "rotateY(360deg)"}])

;; Somewhere in your component code...
[:div
 {:style {:animation [[:yspinner :12s :linear :infinite]]}
 "Round & Round"]

;; ------------------------------------------------------------

;; Another example, creating a class that will transition color
(css "@keyframes blue-to-red"
  [:from {:color :blue}]
  [:to {:color :red}])

;; Somewhere in your shared styles code...
(defcss blue-to-red :animation--blue-to-red:5s:linear)

;; When you add the "blue-to-red" class on an element, it will
;; transition the element's `color` property from blue to red.

```

<br>


## Injecting Stylesheets
`kushi.css.inject/inject-stylesheet!` will inject a stylesheet, or a third-party
style library into the head of your `index.html`. This is more of an edge case, as you would typically
just do this with a `<link>` in your `index.html`. However, if your project uses a
clj file to generate the contents of your `<head>` at build time, it may be
 handy to use this during development to inject new stylesheets without
 restarting your build.

```Clojure
(ns myapp.core
  (:require
   [kushi.css.inject :refer [inject-stylesheet!]]))

(inject-stylesheet! {:rel "stylesheet"
                     :href "css/my-global-styles.css"})
```
### Loading Google Fonts
A more common use case for injecting a stylesheet would the loading of webfonts
via stylesheets, ala Google Fonts, or another similar webfonts service.

You can leverage `kushi.inject/add-google-fonts!` to simplify the process of
adding Google fonts to your project.

The example below is a typical use case which loads a stylesheet from Google
Fonts.
```Clojure
(ns myapp.core
  (:require
   [kushi.css.inject :refer [add-google-fonts!]]))

(add-google-fonts! {:family "Playfair Display"
                    :styles {:normal [400 700]
                             :italic [400 700]}})

;; The above call is equivalent to the following:

;; Note - the additional "preconnect" hints will improve Google Fonts performance.

;; (inject-stylesheet {:rel "preconnet"
;;                     :href "https://fonts.gstatic.com"
;;                     :cross-origin "anonymous"})

;; (inject-stylesheet {:rel "preconnet"
;;                     :href "https://fonts.googleapis.com"})

;; (inject-stylesheet {:rel "stylesheet"
;;                     :href "https://fonts.googleapis.com/css2?family=Playfair+Display:ital,wght@0,400;0,700;1,400;1,700&display=swap"})

```
<br>

`kushi.inject/add-google-fonts!` accepts any number of args, each one a single
map that represents a font-family and associated weights & styles. You can as
many different families as you want in a single go (although be mindful of
performance):


```Clojure
(ns myapp.core
  (:require
   [kushi.css.inject :refer [add-google-fonts!]]))

(add-google-fonts! {:family "Playfair Display"
                    :styles {:normal [400 700] :italic [400 700]}}
                   {:family "Lato"
                    :styles {:normal [100 400]}}
                   {:family "Pacifico"
                    :styles {:normal [400]}})
```
<br>
