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
| `at-font-face`           | no                  | no             | none                  |
| `at-font-feature-values` | no                  | no             | none                  |
| `at-counter-style`       | no                  | no             | none                  |
| `at-page`                | no                  | no             | none                  |
| `at-property`            | no                  | no             | none                  |
| `at-position-try`        | no                  | no             | none                  |
| `at-view-transition`     | no                  | no             | none                  |
| `at-import`              | no                  | no             | none                  |
| `at-namespace`           | no                  | no             | none                  |
| `at-charset`             | no                  | no             | none                  |

## Decisions

- `rule` is deprecated. Use `css`. Internal callers use the private `ruleset*`.
- Block at-rules (`at-layer`, `at-media`, `at-supports`, `at-container`,
  `at-scope`) take a prelude and any number of args. Each arg is a string of
  CSS, usually a call to `css`. `[selector style-map]` vectors still work, but are not shown in
  docs, examples, or warnings.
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

## Deferred ideas

- **Breakpoint keywords in `at-media`.** Accept `(at-media :media/sm ...)` and
  expand the keyword to its media query, the same way `:media/sm` works as a
  key inside a style map. Currently a keyword prelude is rejected.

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
- `at-font-feature-values` calls `ruleset*` with the map in the opts position.
- `at-font-face` is not `^:public` and has no examples.
- The descriptor at-rules (`at-counter-style`, `at-page`, `at-property`,
  `at-position-try`, `at-view-transition`) go through `ruleset*`, so their
  reports name `jcss.api/rule`, and their names are not checked.
