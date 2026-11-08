<sub>Thanks to <a target="_blank" href="https://www.clojuriststogether.org/">Clojurists Together</a> for their generous support of the exploratory phase of work on this (within kushi) during the [2024 Q3 funding cycle](https://www.clojuriststogether.org/news/q3-2024-funding-announcement/#kushi-jeremiah-coyle).</sub> 

<br>
<br>

<p align="left">
  <img src="docs/jcss-logo-1.svg" alt="JCSS logo" width="128">
</p>

#

**JCSS** offers an idiomatic syntax for writing CSS in Clojure dialects.

<br>

### Key features:
- Define styles with Clojure hashmap syntax 
- Produces modern (2026), standardized, idiomatic, nested CSS
- Rich, robust, actionable humanized warnings.
- Simplified syntax for CSS vars
- List notation for CSS functions
- Prefix notation for `calc` CSS function
- Keyframe animations
- Font-face declarations
- Loading helpers for web fonts and icons
- Stylesheet injection helpers
- Optional syntax lowering via `LightningCSS`

<br>

### Supported Dialects
The following dialects all pass `jcss-test-suite`:
- Clojure (JVM)
- ClojureScript (JS)
- Babashka
- Jolt (Chez Scheme)
<!-- - Joker (Go) -->

<br>

### Quick tour
Some basic call signature examples to demonstrate the syntax. All examples return a serialized css ruleset.

```clojure
(require '[jcss.api :refer [css]])

(css ".foo"
     {:color :red})

;; Nesting
(css ".foo"
     {:color   :red
      "& p"    {:color :green}
      :&:hover {:color :blue}}
             
;; No special DSL for selector, just use a string
(css ".foo, .bar, .baz, not([data-foo=\"bat\"])"
     {:color :purple})


;; CSS vars with optional fallbacks
(css ".foo" 
     {:--my-width :16px             ;; <- declare a css var
      :width      :$my-width        ;; <- expands to "var(--my-width)"
      :height     :$my-height||10px ;; <- expands to "var(--my-width, 10px)"
      })


;; CSS functions are expressed with a quoted list
(css ".foo" 
     {:background-image '(linear-gradient [:to :bottom-right] :black :white))


;; You can use prefix notation with the `calc` function
(css ".foo" 
     {:width '(calc (* 2 (max :5px :$my-width))))


;; light-dark CSS function example
(css ".foo" 
     {:color            '(light-dark black white)
      :background-color '(light-dark white black))


;; Predefined media queries via global config
;; Using a special namespaced kw syntax: `:media/sm`, `:media/xl`, etc.
(css ".foo" 
     {:font-size :18px
      :media/sm  {:font-size :22px})


;; Custom media queries 
(css ".foo" 
     {:font-size :18px
      "@media screen and (min-width: 768px) and (max-width: 1280px) and (orientation: landscape)" {:font-size :24px})


;; Custom @rules, such as @supports, to supply fallbacks based on feature queries 
(css ".foo" 
     {:color                                       '(rgb 234 155 90)      
      "@supports (color: color(display-p3 0 0 0))" {:color '(display-p3 1 0 0)}})
      

;; CSS value lists use vector notation
(css .foo 
     {:font-family ["FiraCodeRegular" "Consolas" "monospace"]})


;; CSS shorthand properties use double vector notation
(css ".foo" 
     {:border [[:1px :solid :black]]})


;; Strings are ok too (sometimes required)
(css ".foo" 
     {"& p:not(.bar)" {"border" "1px solid black"}})


;; Optional terse syntax for common properties
(css ".foo"
     {:ai :c        ; align-items: center
      :jc :fe       ; justify-content: flex-end
      :ai :e        ; align-items: end
      :ta :r        ; text-align: right
      :c  :red      ; color: red
      :fs :18px     ; font-size: 18px
      :ff :serif    ; font-family: serif
      }


;; Keyframe animations
(css "@keyframes yspinner"
     {:0%   {:transform "rotateY(0deg)"}
      :100% {:transform "rotateY(360deg)"}})
```

<br>

## Table of Contents

- [Setup](#setup)<br>
- [Basic usage](#basic-usage)<br>
- [SVG data URLs](#svg-data-urls)<br>
- [CSS vars](#using-css-custom-properties-(aka-css-variables))<br>
- [Nesting syntax](#nesting-syntax)<br>
- [Media queries and breakpoints](#media-queries-and-breakpoints)<br>
- [Light Dark Mode](#using-light-dark-mode)<br>
- [Defining CSS at-rules](#defining-css-at-rules)<br>
- [Injecting stylesheets](#injecting-stylesheets)<br>


<br>

## Setup

### Add as a dependency to your project:

deps:
```Clojure
design.kushi/jcss {:mvn/version "0.1.0"}
```

lein:
```Clojure
[design.kushi/jcss "0.1.0"]
```

To use JCSS as a git dependency, without Maven, see
[Consuming JCSS as a git dependency](docs/git-deps.md).

<br>

### Require:

```Clojure
(require '[jcss.api :refer [css]])
```

<br>

Or, import into your namespace:

```Clojure
(ns myns.core
  (:require
    [jcss.api :refer [css]]))
```

<br>

## Basic Usage

Passing `jcss.api/css` a selector and hashmap returns a serialized
css ruleset:

```Clojure
(ns myns.core
  (:require
   [jcss.api :refer [css]]))

(css ".foo"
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
(css ".foo"
     {"border" "1px solid black")})
```


For the most commonly used props and values, a [terse shorthand grammer](#terse-grammer) is available
```Clojure
(css ".foo"
     {:c  :red
      :ta :c
      :fs :18px)})
```

Passing `jcss.api/css` just the style map returns a serialized css block (no selector):
```
(css {:color      :red
      :text-align :center
      :fs         :18px)})
; =>
"{
  color: red;
  text-align: center;
  font-size: 18px;
}"
```

You can pass an optional leading config map to  `jcss.api/css` to control formatting, output, comments, etc:
```
(css {:comment   "This is my css rule"
      :format    false
      :out       "./public/css/styles.css"
      :append    true}
     ".foo"
     {:color      :red
      :text-align :center
      :fs         :18px)})
; =>
/* This is my css rule */
".foo {color: red; text-align: center; font-size: 18px;}"
```

<br>
<br>

## Producing style sheets
The baseline functionality of JCSS is encapsulated in the `css` function, which provides a straightforward DSL that gives you back
a CSS string. You are free to incorporate it into your project or workflow any way you see fit.
That being said, `JCSS` provides a few helpers and suggestions for incorporation into a typical project that uses HTML & CSS.

<br>

### Usage of `stylesheet`
`stylesheet` joins its args into one stylesheet string. Each arg is a vector
of args to `css`, such as `[".foo" {:color :red}]`, or a string, such as the
return value of `css-comment` or `css`. With `:out`, it also writes the
stylesheet to that file. `:out` is not supported in ClojureScript.
```clojure
(ns myns.core
  (:require
   [jcss.api :refer [css-comment stylesheet]]))

(stylesheet
 {:out "./public/css/styles.css"}
 (css-comment "Base styles")
 [".foo" {:color :red}]
 [".bar" {:text-align :center}])
```
```css
/* Base styles */
.foo {
  color: red;
}

.bar {
  text-align: center;
}
```

### Usage of `defcss`
`defcss` is the same as `jcss.api/css`, but computes nothing, and returns `nil`.
It is meant to be used with an analyzer, at compile time, with the analyzer
dispatches the args to `jcss.api/css`, and then doing something with them.

```clojure
(ns myns.core
  (:require
   [jcss.api :refer [defcss]]))

(defcss
 ".foo"
 {color: red})

```


<br>
<br>

## SVG data URLs
`svg-data-url` takes an SVG written as hiccup and returns a CSS `url()` value
with the SVG inlined as a data URL. Use it for small icons in properties such
as `background-image`, `mask-image` or `list-style-image`.

```Clojure
(require '[jcss.api :refer [css svg-data-url]])

(def chevron
  (svg-data-url [:svg {:viewBox "0 0 10 6"}
                 [:path {:d "M0 0h10L5 6z" :fill "#161f27"}]]))

(css ".select" {:background-image chevron})
```
```css
.select {
  background-image: url("data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 6'><path d='M0 0h10L5 6z' fill='%23161f27'/></svg>");
}
```

- `xmlns` is added to the root `<svg>` if it is missing. An SVG in a data URL
  needs it.
- Attribute values are single-quoted. Text and attribute values are escaped
  for XML.
- Only the characters a data URL requires are percent-encoded: `#`, which
  would otherwise start a URL fragment (as in `fill='#fff'`), `%`, double
  quotes and line breaks. `<` and `>` are left as is, so the output is
  readable.
- Child elements can come from a seq, such as a `for`. `nil` children and
  attributes with a `nil` or `false` value are skipped.

<br>
<br>

## Using CSS custom properties (aka CSS variables)
In the tradition of Sass and Less, JCSS uses a leading `$` syntax for CSS
custom properties

The example below uses `:$red-500`, which will set the `color` property to
`var(--red-500)`. In this case, `var(--red-500)` is an example global variable
that is predefined within a design token system.

```Clojure
(css .foo {:color :$red-500})
```
<br>

## Nesting syntax
JCSS supports standard CSS nesting:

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
     "& p"    {:color :black})
```
produces:
```css
.foo {
  color: silver;
  & p {
    color: black;
  }
}
```
Note that `&` must not be followed directly by an element name. `"&span"` is not valid nested CSS, so it is reported and left out of the output. Use `"& span"` instead:
```Clojure
(css .foo 
    {:color   :silver
     "& span" {:color :red}})
```
Produces:
```css
.foo {
  color: silver;
  & span {
    color: red;
  }
}
;; <p class="foo">black text <span>red text</span></div> 
```

A keyword works as a nested selector when the selector is already a valid
keyword, such as `:&:hover`, `:&.active` or `:&>p`. Use a string for anything
else, such as a selector with a space. Selectors are used exactly as written.

Pseudo-elements such as `::before` and `::after` must be strings. Clojure
reserves `::` for auto-resolved keywords, so `:&::after` is an invalid token
on the JVM, even though Babashka reads it:
```Clojure
(css ".foo"
     {:&:hover   {:color :red}      ;; ok, a single colon
      "&::after" {:content "\"\""}}) ;; a string, not :&::after
```

`&` can also come after a selector, which matches an element that is both the parent and the selector. `p&` and `.bar&` are valid because the element name or class comes first:
```Clojure
(css .foo 
    {:p&    {:color :black}
     :.bar& {:color :red}})
```
Produces:
```css
.foo {
  p& {
    color: black;
  }
  .bar& {
    color: red;
  }
}
;; matches <p class="foo"> and <div class="foo bar">
```

Compare with a space, which makes a descendant selector. Here `&` can appear anywhere in the selector:
```Clojure
(css .foo 
    {"a & .gold" {:color :gold}})
```
Produces:
```css
.foo {
  a & .gold {
    color: gold;
  }
}
;; matches <a><div class="foo"><span class="gold"></span></div></a>
```

The following examples are invalid and will be reported and removed from the output, because an element name, an underscore or a hyphen cannot directly follow `&`:
```Clojure
(css .foo 
    {:color :silver
     :&p    {:color :black}
     :&-bar {:color :red}})
```
Produces:
```css
.foo {
  color: silver;
}
```

You can nest as deep as you want:
```Clojure
(css ".foo"
     {:&>p {:&:hover {:c   :blue
                      :td  :underline
                      :bgc :yellow
                      "& a" {:c   :purple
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





## Media queries and beakpoints 

`JCSS` supports a special syntax for predefined breakpoints:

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
```


The `:media/md` corresponds to a key in `jcss.api/media`, a global config
for active breakpoints. JCSS ships with the following, industry-standard, mobile-first breakpoint scale:
```Clojure
[:xsm {:min-width :480px}
 :sm  {:min-width :640px}
 :md  {:min-width :768px}
 :lg  {:min-width :1024px}
 :xl  {:min-width :1280px}
 :xxl {:min-width :1536px}]
```

Both the names and values can be customized via supplying a kwargs vector (not a
map). Because CSS Media Queries must be explicity ordered, this scale must be written as a vector of kwargs. Below is an example of how to reset the scale, with a scale that is desktop-first and uses different names.<br>

Note that in the case of desktop-first (`max-width`), the order is reversed
(relative to mobile-first / `min-width`).
```Clojure
(ns myns.core
  (:require
   [jcss.api :refer [reset-breakpoints!]]))

(reset-breakpoints! 
 [:desktop {:max-width :1280px}
  :tablet {:max-width :1024px}
  :mobile {:max-width :768px}
  :small {:max-width :640px}]
```
Any namespaced keyword that you use for nested styles under a breakpoint must correspond to a key in the breakpoint scale.

You can of course use an explicit string for a custom breakpoint
```Clojure
(css .foo
     {:font-size                   :18px
      "@media (min-width: 2020px)" {:font-size :22px}})
```

<br>

## Light and Dark mode 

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
Suggested setup to use the above example:

Make sure you have `[data-theme="light"]` or `[data-theme="dark"]` on an ancestor element, such
as the `<body>`.

Then, make sure you have this in your global style sheet:
```css
:root {
  color-scheme: light dark;
}

[data-theme="light"] { color-scheme: light; }
[data-theme="dark"]  { color-scheme: dark; }
```

<br>
<br>


## Ordering of CSS properties
Internally, JCSS reorders CSS properties (sub-ordering is alphabetic):
1. Standard properties
2. Nested elements
3. Nested pseudo elements
4. Nested pseudo classes
    1. `:link`
    2. `:visited`
    3. `:focus`
    4. `:hover`
    5. `:active`
    6. Any other pseudo elements 
5. Nested pre-defined media queries (sorted based on `jcss.api/media` breakpoint scale)
6. Nested media queries
8. Nested @supports, for supplying overrides based on detected feature support

```
.foo {
    color: black;
    padding: 10px

    & div {padding: 10px;}
    & p {padding: 10px;}

    &:link
    &:visited
    &:focus
    &:hover
    &:active

    @media screen and (min-width: 768px){
        color: red;
    }

    @supports (color: color(display-p3 0 0 0)) {
        color: color(display-p3 1 0 0);
    }
}
```

If, for some reason, you want to disable this ordering, you can do so ala-carte by passing an array map to `css`:
```clojure
(css ".foo"
     (array-map
      :&:hover {:color :red}
      "@media screen and (min-width: 768px)" {:color :red}
      :color :black
      :padding :10px))
```

<br>
<br>

## CSS Shorthand Properties
[CSS shorthand properties](https://developer.mozilla.org/en-US/docs/Web/CSS/Shorthand_properties)
are a fundamental feature of CSS. They are properties that let you set the
values of multiple other CSS properties simultaneously. With JCSS, you can
write them like this:

<!-- ;; with tokenized keyword
(css .foo {:border 1px:solid:black}) -->
```Clojure
;; with a nested vector (similar to garden-css)
(css ".foo" {:border [[:1px] [:solid] [:black]]})

;; with a string
(css ".foo" {:border "1px solid black"})
```

All of the above examples will resolve to the following css declaration:
```css
.foo {
  border: 1px solid black;
}
```

<br>
<br>

## CSS Value Lists
In css, sometimes multiple values are seperated by commas to indicate they are
ordered, or that there are ordered alternatives. With JCSS, you can write
them like this (similar to `garden-css`):
```Clojure
(css ".foo" {:font-family ["FiraCodeRegular" "Consolas" :monospace]})
```

The above will resolve to the following css declaration:
```css
.foo {
  font-family: FiraCodeRegular, Consolas, monospace;
}
```

The example below uses a list of css shorthand values in order to render
multiple text-shadows in different colors:
```Clojure
(css ".foo" {:text-shadow [[5px :5px :10px :red] [:5px :-5px :10px :blue]]})
```

The above will resolve to the following css declaration:
```css
.foo {
  text-shadow: 5px 5px 10px red, -5px -5px 10px blue;
}
```

<br>
<br>


## Terse grammer

More examples, using the optional shorthand grammer.
```Clojure
{:c  :red    ; :color--red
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
 `jcss.api/css` by supplying a selector that starts with `@` character.

```clojure
(css ".foo" 
     {:color                                       {:color '(rgb 234 155 90)}      
      "@supports (color: color(display-p3 0 0 0))" {:color '(display-p3 1 0 0)}})
```

<br>

<!-- at-rule-examples:start -->
<!-- Generated by `bb readme` from the :examples metadata of the at-rule fns in jcss.api. Do not edit by hand. -->

### @media

With a min-width media query
```Clojure
(css "@media (min-width: 768px)"
     [".container" {:max-width "720px"}])
```
```css
@media (min-width: 768px) {
  .container {
    max-width: 720px;
  }
}
```

<br>

### @supports

Basic property support check
```Clojure
(css "@supports (display: flex)"
     [".flex-container" {:display "flex"}])
```
```css
@supports (display: flex) {
  .flex-container {
    display: flex;
  }
}
```

<br>

### @container

With a &lt;size-query&gt;
```Clojure
(css "@container (width > 400px)"
     ["h2" {:font-size "1.5em"}])
```
```css
@container (width > 400px) {
  h2 {
    font-size: 1.5em;
  }
}
```

<br>

### @layer

Named layer with a rule
```Clojure
(css "@layer utilities"
     [".padding-sm" {:padding "0.5rem"}])
```
```css
@layer utilities {
  .padding-sm {
    padding: 0.5rem;
  }
}
```

<br>

### @keyframes

Simple from/to animation
```Clojure
(css "@keyframes slide-in"
     {:from {:transform "translateX(0%)"}
      :to   {:transform "translateX(100%)"}})
```
```css
@keyframes slide-in {
  from {
    transform: translateX(0%);
  }
  to {
    transform: translateX(100%);
  }
}
```

<br>

### @font-face

Local font
```Clojure
(css "@font-face"
     {:font-family "Bang"
      :src         [(local "Bang")]})
```
```css
@font-face {
  font-family: "Bang";
  src: local("Bang");
}
```

<br>

### @scope

Basic scope with a root selector
```Clojure
(css "@scope (.card)"
     ["img" {:border "1px solid black"}])
```
```css
@scope (.card) {
  img {
    border: 1px solid black;
  }
}
```

<br>

### @starting-style

Set starting values
```Clojure
(css "@starting-style"
     ["#target" {:background-color "transparent"}])
```
```css
@starting-style {
  #target {
    background-color: transparent;
  }
}
```

<br>

### @property

Custom color property
```Clojure
(css "@property --my-color"
     {:syntax        "<color>"
      :inherits      false
      :initial-value "rebeccapurple"})
```
```css
@property --my-color {
  inherits: false;
  initial-value: rebeccapurple;
  syntax: "<color>";
}
```

<br>

### @counter-style

Cyclic counter
```Clojure
(css "@counter-style thumbs"
     {:system  "cyclic"
      :symbols "\"\\1F44D\""})
```
```css
@counter-style thumbs {
  symbols: "\1F44D";
  system: cyclic;
}
```

<br>

### @font-feature-values

Define a swash feature value
```Clojure
(css "@font-feature-values Roboto"
     {"@swash" {:fancy 2}})
```
```css
@font-feature-values Roboto {
  @swash {
    fancy: 2;
  }
}
```

<br>

### @page

With a :first pseudo-class
```Clojure
(css "@page :first"
     {:margin-top "2cm"})
```
```css
@page :first {
  margin-top: 2cm;
}
```

<br>

### @position-try

Position fallback below the anchor
```Clojure
(css "@position-try --custom-bottom"
     {:top          "anchor(bottom)"
      :justify-self "anchor-center"})
```
```css
@position-try --custom-bottom {
  justify-self: anchor-center;
  top: anchor(bottom);
}
```

<br>

### @view-transition

Enable view transitions
```Clojure
(css "@view-transition" {:navigation "auto"})
```
```css
@view-transition {
  navigation: auto;
}
```

<br>

### @import

Import a stylesheet
```Clojure
(css "@import url(\"custom.css\")")
```
```css
@import url("custom.css");
```

<br>

### @namespace

Prefixed namespace
```Clojure
(css "@namespace svg url(http://www.w3.org/2000/svg)")
```
```css
@namespace svg url(http://www.w3.org/2000/svg);
```

<br>

### @charset

Declare character encoding
```Clojure
(css "@charset utf-8")
```
```css
@charset "utf-8";
```

<br>

<!-- at-rule-examples:end -->

### Using a @keyframes animation
Once a `@keyframes` rule is defined, refer to it by name in an `animation`
value:
```Clojure
;; This will twirl something on its y-axis
(css "@keyframes yspinner"
     {:0%   {:transform "rotateY(0deg)"}
      :100% {:transform "rotateY(360deg)"}})

;; Somewhere in your component code...
[:div
 {:style {:animation [[:yspinner :12s :linear :infinite]]}}
 "Round & Round"]
```

<br>
<br>

## Injecting Stylesheets
`jcss.inject/inject-stylesheet!` will inject a stylesheet, or a third-party
style library into the head of your `index.html`. This is more of an edge case, as you would typically
just do this with a `<link>` in your `index.html`. However, if your project uses a
clj file to generate the contents of your `<head>` at build time, it may be
 handy to use this during development to inject new stylesheets without
 restarting your build.

```Clojure
(ns myapp.core
  (:require
   [jcss.inject :refer [inject-stylesheet!]]))

(inject-stylesheet! {:rel "stylesheet"
                     :href "css/my-global-styles.css"})
```

<br>
<br>

## Loading Web Fonts
A more common use case for injecting a stylesheet would the loading of webfonts
via stylesheets, ala Google Fonts, or another similar webfonts service.

You can leverage `kushi.inject/add-google-fonts!` to simplify the process of
adding Google fonts to your project.

The example below is a typical use case which loads a stylesheet from Google
Fonts.
```Clojure
(ns myapp.core
  (:require
   [jcss.inject :refer [add-google-fonts!]]))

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
   [jcss.inject :refer [add-google-fonts!]]))

(add-google-fonts! {:family "Playfair Display"
                    :styles {:normal [400 700] :italic [400 700]}}
                   {:family "Lato"
                    :styles {:normal [100 400]}}
                   {:family "Pacifico"
                    :styles {:normal [400]}})
```
<br>
