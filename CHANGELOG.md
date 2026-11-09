# Changelog
JCSS: an idiomatic syntax for writing CSS in Clojure dialects.


## Unreleased


### Added
- CSS functions can be built in code with `list`, `cons`, `concat`, `map` or syntax-quote, as well as written as quoted lists.
- `jcss.api/*hydration*` selects the pipeline that turns style map values into CSS: `:fast` (the default) or `:reference`. Both give the same output.
- README sections on CSS functions, invalid input and warnings, and hydration pipelines.


### Changed
- Rendering is about 45% faster. Sample 1 renders in about 10 ms, down from about 19 ms.


### Removed
- `jcss.api/validate?`. Validation always runs. To silence warnings, bind `jcss.report/*reporter*` to a no-op. Invalid entries are still removed.


### Fixed
- Keywords in a comma-separated list no longer get doubled spaces. `{:font-family [:serif :sans-serif]}` gave `font-family:  serif,  sans-serif`.
- `calc` and `abs` with an argument that is not arithmetic. `'(calc :10px)` gave `calc 10px`, now `calc(10px)`.
- Arithmetic in `calc` is no longer cut short when `*print-length*` is bound.
- Shorthand values expand in every token of a value, and in layers under a shorthand property. `{:bgp :t:l}` and `{:bgp [[:t :l]]}` gave `t l`, now `top left`.
- A quoted keyword inside a CSS function. `'(max :1px ':a)` gave `max(1px, quote(a))`, now `max(1px, a)`.
- The shorthand values `text-transform` `c` and `visibility` `v` gave the misspelled `captitalize` and `visibile`.
- README examples that passed the selector `.foo` as a symbol, and the text-shadow example in "CSS Value Lists".
