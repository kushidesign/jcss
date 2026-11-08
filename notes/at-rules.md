# At-rule notes

Notes from fixing the public at-rule fns one at a time. Ideas we deferred,
decisions, and known gaps.

## Status

| Fn                       | Validates + reports | `css` dispatch | Deftest               |
|--------------------------|---------------------|----------------|-----------------------|
| `at-keyframes`           | yes                 | yes            | `at-keyframes-examples` |
| `at-layer`               | yes                 | yes            | `at-layer-test`       |
| `at-media`               | yes                 | yes            | `at-media-test`       |
| `at-supports`            | yes                 | yes            | `at-supports-test`    |
| `at-container`           | yes                 | yes            | `at-container-test`   |
| `at-scope`               | yes                 | yes            | `at-scope-test`       |
| `at-starting-style`      | yes                 | yes            | `at-starting-style-test` |
| `at-font-face`           | yes                 | yes            | `at-font-face-test`   |
| `at-font-feature-values` | yes                 | yes            | `at-font-feature-values-test` |
| `at-counter-style`       | yes                 | yes            | `at-counter-style-test` |
| `at-page`                | yes                 | yes            | `at-page-test`        |
| `at-property`            | yes                 | yes            | `at-property-test`    |
| `at-position-try`        | yes                 | yes            | `at-position-try-test` |
| `at-view-transition`     | yes                 | yes            | `at-view-transition-test` |
| `at-import`              | no                  | no             | none                  |
| `at-namespace`           | no                  | no             | none                  |
| `at-charset`             | no                  | no             | none                  |

## Decisions

- `rule` is deprecated. Use `css`. Internal callers use the private `ruleset*`.
- Block at-rules (`at-layer`, `at-media`, `at-supports`, `at-container`,
  `at-scope`) take a prelude and any number of args. Each arg is a string of
  CSS, usually a call to `css`. `[selector style-map]` vectors still work, but
  are not shown in docs, examples, or warnings.
- Block at-rules share `block-at-rule*` in `jcss.api`. Each one supplies a
  small config: symbol, `:invalid` key for a bad prelude, a prelude check, and
  an optional statement form.
- Prelude checks are loose. They do not parse the query or condition, only
  catch common mistakes: blank, not a string, a leading `@`, a `{`, or
  unbalanced parentheses. `@supports` also requires at least one `(`.
  `@scope` must start with `(` or with `to (`.
- An invalid prelude returns nil. Invalid args and style map entries are
  stripped.
- `at-layer` with no args is a statement: `(at-layer "reset, base")` returns
  `@layer reset, base;`. A block takes a single name.
- `at-starting-style` takes no prelude, only args. Through `css`, a prelude
  such as `(css "@starting-style foo" ...)` is reported under `:prelude` and
  returns nil. In `at-rule-impls` it uses `:schemas :any`, so `css` dispatch
  skips the loose and strict schemas for it.
- A block at-rule with no rules returns an empty block, e.g.
  `(at-media "print")` returns `@media print {\n}`. Not reported.
- Descriptor at-rules (`at-font-face`, `at-counter-style`, `at-page`,
  `at-property`, `at-position-try`, `at-view-transition`) share
  `descriptor-at-rule*`. They take an optional prelude and a single map
  of descriptors. Each descriptor must be a plain property and value, no
  nesting. Invalid descriptors are stripped and reported under
  `:descriptors`. Args that are not a single map return nil.
- A `@counter-style` name must be a CSS identifier, and not `none`, a CSS-wide
  keyword, or a predefined style that cannot be overridden (`decimal`, `disc`,
  `square`, `circle`, `disclosure-open`, `disclosure-closed`).
- A `@page` selector is optional. Each comma-separated selector is an
  optional page name followed by any of `:left`, `:right`, `:first`, or
  `:blank`.
- A descriptor value is checked after the at-rule's `:value-fn` runs, so the
  fn can turn a value into valid CSS first. A stripped descriptor is reported
  with the value the user passed.
- A `@property` name must be a custom property name, e.g. `"--my-color"`. A
  `:syntax` string is wrapped in double quotes, and a boolean such as
  `:inherits false` becomes `"false"`.
- A `@position-try` name must be a dashed identifier, e.g.
  `"--custom-bottom"`. Same check as a `@property` name.
- `at-font-feature-values` takes a font family and a map of feature value
  blocks, e.g. `{"@swash" {:fancy 1}}`. Block names are strings, since
  `:@swash` is not a valid Clojure keyword. Each value is a non-negative
  integer, or a vector of them, serialized space-separated. `:font-display` is
  the only other entry allowed. Invalid entries are reported under
  `:feature-values` and stripped. It has its own implementation, not
  `descriptor-at-rule*`, because of the nested blocks.
- `at-counter-style` uses string values as is, unlike `at-font-face`, which
  adds double quotes. Users quote `symbols` and `suffix` themselves.
- `at-rule-impls` entries with `:schemas :any` can set `:arity`. Through
  `css`, a different number of args gets an `:invalid-args-shape` report with
  usage forms, instead of an `:invalid-args` report.

## Deferred ideas

- **Breakpoint keywords in `at-media`.** Accept `(at-media :media/sm ...)` and
  expand the keyword to its media query, the same way `:media/sm` works as a
  key inside a style map. Currently a keyword prelude is rejected.
- **Required descriptors in `at-font-face`.** `@font-face` needs
  `font-family` and `src` to do anything. We could report when either is
  missing. Currently not checked.
- **Required descriptors in `at-property`.** `@property` needs `syntax` and
  `inherits`, and `initial-value` unless the syntax is `"*"`. Browsers ignore
  the rule without them. Currently not checked.
- **Margin boxes in `at-page`.** `@page` can nest margin at-rules such as
  `@top-center { content: "Title"; }`. A nested map like
  `{"@top-center" {:content "\"Title\""}}` is currently reported as an invalid
  descriptor and stripped.

## Known gaps

- Block at-rule fns are plain fns, so they receive the string a nested `css`
  call already returned. A warning's `:form` shows that string, not the
  `(css ...)` call.
- `[selector style-map]` vector args skip the property ordering that `css`
  applies, so the same rule can serialize in a different order.
- Anonymous layers (`@layer { ... }`) are not supported.
- The `:invalid-args` warning always ends with "Invalids in the style map will
  be stripped", even when the only problem is a bad name or prelude and nil is
  returned.
- `@scope` with no prelude (`@scope { ... }`, which scopes to the parent
  element) is not supported by `at-scope`.
- `at-charset` returns its arg unchanged, and its example calls `charset`.
- A bad entry inside a feature value block, e.g. `[:fancy -1]` in
  `{"@swash" {:fancy -1}}`, is reported without its block name.
- Font family names are used as is in `at-font-feature-values`, so users
  quote names with spaces. `at-font-face` quotes `font-family` for them.
