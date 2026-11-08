(ns jcss.data)

(def cssfn-syntax
  "CSS functions whose args do not follow the default syntax, which is
   comma-separated, e.g. (minmax 0 :1fr) => minmax(0, 1fr).

   :kind
     :infix       Arithmetic operator, rendered infix.
                  (+ :2px :3px) => (2px + 3px)
     :expression  Takes a single arithmetic expression, already in parens.
                  (calc (+ :2px :3px)) => calc(2px + 3px)
     :space       Space-separated args.
                  (drop-shadow :4px :2px :3px :black) => drop-shadow(4px 2px 3px black)

   :channels
     For color functions, the number of args before an optional alpha. With
     exactly one more arg than this, and no `/` or `from` among the args, a `/`
     goes before the alpha.
     (rgba 31 143 255 0.1)      => rgba(31 143 255 / 0.1)
     (color :display-p3 1 0 0)  => color(display-p3 1 0 0)
     (rgb :from :red :r :g :b / :50%) is left as is."
  '{+           {:kind :infix}
    -           {:kind :infix}
    *           {:kind :infix}
    /           {:kind :infix}
    calc        {:kind :expression}
    abs         {:kind :expression}
    rgb         {:kind :space :channels 3}
    rgba        {:kind :space :channels 3}
    hsl         {:kind :space :channels 3}
    hsla        {:kind :space :channels 3}
    hwb         {:kind :space :channels 3}
    lab         {:kind :space :channels 3}
    lch         {:kind :space :channels 3}
    oklab       {:kind :space :channels 3}
    oklch       {:kind :space :channels 3}
    ;; color space, then 3 channels
    color       {:kind :space :channels 4}
    drop-shadow {:kind :space}})

(def lvfha-pseudos-order
  '{&:link    0
    &:visited 2
    &:focus   3
    &:hover   4 
    &:active  5})


(def lvfha-pseudos 
  (->> lvfha-pseudos-order keys (into #{})))

(def lvfha-pseudos-order-strs
  '{"&:link"    0
    "&:visited" 2
    "&:focus"   3
    "&:hover"   4 
    "&:active"  5})

(def lvfha-pseudos-strs
  (->> lvfha-pseudos-order-strs keys (into #{})))


(def pseudo-elements*
  [:after
   :before
   :selection
   :backdrop
   :placeholder
   :cue
   :cue-region
   :first-letter
   :first-line
   :grammar-error
   :marker
   :part    ;;()
   :slotted ;;()
   :spelling-error
   :-moz-progress-bar
   :-moz-range-progress
   :-moz-range-thumb
   :-moz-range-track
   :-webkit-progress-bar
   :-webkit-progress-value
   :-webkit-slider-runnable-track
   :-webkit-slider-thumb])

(def functional-pseudo-elements*
  [:part    ;;()
   :slotted ;;()
   ])

(def pseudo-elements
  (into #{} pseudo-elements*))

;; These are sorted roughly be most-commonly used, for speeding up for regex (alternations)
(def int-vals*
  [:opacity
   :font-weight
   :stroke-width
   :line-height
   :order
   :flex-grow
   :flex-shrink
   :z-index
   :grid-row
   :grid-row-start
   :grid-row-end
   :grid-column
   :grid-column-start
   :grid-column-end
   :columns
   :column-count
   :counter-increment
   :counter-reset
   :counter-set])

(def int-vals
  (into #{} int-vals*))

;: left and :right (used with @page rule) have been removed from this check to avoid clash with standard css props
;; These are sorted roughly be most-commonly used, for speeding up for regex (alternations)
(def pseudo-classes*
  [:hover
   :active
   :focus
   :not ;;()
   :first-child
   :last-child
   :nth-child ;;()
   :visited
   :checked
   :disabled
   :nth-of-type ;;()
   :nth-last-child ;;()
   :nth-last-of-type ;;()
   :has ;; ()
   :is ;; ()
   :where ;; ()
   :first-of-type 
   :last-of-type
   :only-child
   :required
   :default
   :empty
   :enabled
   :link
   :root
   :valid
   :target
   :first
   :focus-visible
   :focus-within
   :any-link
   :blank
   :dir ;;()
   :host ;;()
   :indeterminate
   :in-range
   :invalid
   :lang ;;()
   :local-link
   :only-of-type
   :optional
   :out-of-range
   :current ;;()
   :past ;;()
   :future ;;()
   :placeholder-shown
   :playing
   :paused
   :read-only
   :read-write
   :scope])

(def functional-pseudo-classes* 
  [
   :not ;;()
   :nth-child ;;()
   :nth-of-type ;;()
   :nth-last-child ;;()
   :nth-last-of-type ;;()
   :has ;; ()
   :is ;; ()
   :where ;; ()
   :dir ;;()
   :host ;;()
   :lang ;;()
   :current ;;()
   :past ;;()
   :future ;;()
   ])

(def pseudo-classes-set
  (into #{} pseudo-classes*))

(def at-rules
  #{"charset"
    "import"
    "layer"
    "namespace"
    "media"
    "supports"
    "container"
    "font-face"
    "font-feature-values"
    "swash"
    "ornaments"
    "annotation"
    "stylistic"
    "styleset"
    "character-variant"
    "keyframes"
    "counter-style"
    "page"
    "property"
    "scope"
    "starting-style"
    "position-try"
    "view-transition"})

(def at-rules-syms-by-id
  '{"@charset"             at-charset
    "@import"              at-import
    "@layer"               at-layer
    "@namespace"           at-namespace
    "@media"               at-media
    "@supports"            at-supports
    "@container"           at-container
    "@font-face"           at-font-face
    "@font-feature-values" at-font-feature-values
    "@swash"               at-swash
    "@ornaments"           at-ornaments
    "@annotation"          at-annotation
    "@stylistic"           at-stylistic
    "@styleset"            at-styleset
    "@character-variant"   at-character-variant
    "@keyframes"           at-keyframes
    "@counter-style"       at-counter-style
    "@page"                at-page
    "@property"            at-property
    "@scope"               at-scope
    "@starting-style"      at-starting-style
    "@position-try"        at-position-try
    "@view-transition"     at-view-transition})
