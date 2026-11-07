
### Session: 2026-11-06 - Evening
- **Task**: Reorient on validation/at-rule dispatch design, then rename kushi.css to JCSS with flat namespaces.
- **Outcome**: Decided public API is a single `css` fn (selector-prefix dispatch to at-rule impls via `jcss.data/at-rules-syms-by-id`) plus `stylesheet`; keyframes arg is a map. Renamed `kushi.css` → `jcss.api` and `kushi.css.*` → `jcss.*` (files moved to `src/jcss/`). `bb test` passes (24 assertions). `bb test:bb` fails on missing criterium, same as before the rename. Nothing committed.
- **Key Files Changed**: src/jcss/*.cljc (moved), test/core_test.cljc, dev/test_gen.cljc, script/*.bb, justfile, package.json, build.clj
- **Notes**: clj-surgeon `:rename-ns!` rewrites ns forms but does not move files, and a prefix rename of `kushi.css` rewrote `kushi.css.schemas/x` qualified symbols to `jcss.api.schemas/x`. Rename sub-namespaces' qualified symbols first. Next: Step 2 of plan (css dispatch for @keyframes).

### Session: 2026-11-06 - Evening (cont.)
- **Task**: Remove justfile and stale scripts. Fix and keep rewrite-clj snapshot tooling.
- **Outcome**: Deleted justfile and script/ (test.bb, generate_tests.bb, snapshot.bb). Fixed dev/test_gen.cljc to skip forms inside `#_`. Added `bb snapshot` task (defaults to jcss.api/rule core-test). Checked that it restores a deliberately wrong expected value. Renamed default-kushi-responsive to default-breakpoints. Nothing committed.
- **Key Files Changed**: dev/test_gen.cljc, bb.edn, src/jcss/api.cljc, justfile and script/ (deleted)
- **Notes**: Snapshot runner crashed before the fix on a `#_(testing "keyframes" ...)` block that uses the old vector keyframes syntax.

### Session: 2026-11-06 - Night
- **Task**: Step 2 of plan: catch-all `css` fn that dispatches @keyframes to `at-keyframes`.
- **Outcome**: Added `css`, `dispatch-at-rule`, `at-rule-form`, `at-rule-impls`, `invalid-args-shape-report` in jcss.api. `at-keyframes` gained an opts arity (`:form`, `:fq-fn-sym`) so reports show the user's `(css ...)` call. Tightened `::maybe-at-keyframes` to exactly 2 args. Fixed stray example text in `::css-args-schema-loose`. Added `css-dispatch` deftest (not run). Probed behavior in a JVM: all cases correct.
- **Key Files Changed**: src/jcss/api.cljc, src/jcss/schemas.cljc, test/core_test.cljc
- **Notes**: bling `explain-malli*` throws IndexOutOfBoundsException on malli end-of-input errors (missing/extra args), so wrong-arity calls use a custom callout instead. Local bling has leftover debug taps in bling.explain (lines ~104, ~431).

### Session: 2026-11-06 - Night (cont.)
- **Task**: Harden at-rule selector handling in `css` dispatch.
- **Outcome**: Added `at-rule-selector-re` + `::at-rule-selector` schema. `css` validates the selector before splitting (new selector report). Prelude is trimmed. `at-keyframes` returns nil on an invalid name. `cleaned-map` now uses its `:name-validator`. Fixed `example-values-label` / `examples-values-label` key mismatch so "must satisfy" labels render. Fixed stale `::at-keyframes-name` desc and pointed `at-keyframes-name-specs` at it. Tests: 29 assertions pass.
- **Key Files Changed**: src/jcss/api.cljc, src/jcss/schemas.cljc, test/core_test.cljc

### Session: 2026-11-06 - Night (cont.)
- **Task**: Move session log out of version control.
- **Outcome**: Moved to ~/.claude/projects/-Users-jc-Dropbox-Dev-kushi-kushi-css/session-log.md. Updated CLAUDE.md paths, added .claude/session-log.md to .gitignore.
- **Key Files Changed**: CLAUDE.md, .gitignore
- **Update**: Moved back into the project at .claude/session-log.md, gitignored (relative path survives folder renames).

### Session: 2026-11-06 - Night (cont.)
- **Task**: Tests with real expected output for css dispatch and every at-keyframes example.
- **Outcome**: css-dispatch tests now assert literal expected strings. New `at-keyframes-examples` deftest (JVM only) runs each `:examples` form from the fn metadata and compares to `str-ml`-normalized expected. Found and fixed: keyframes were string-sorted (0%, 100%, 50%), now sorted by timeline offset via `keyframe-offset` in `sorted-other`. Fixed `}}` typo in multi-step example. 33 assertions pass.
- **Key Files Changed**: src/jcss/api.cljc, test/core_test.cljc

### Session: 2026-11-06 - Night (cont.)
- **Task**: Single-arity `(css m)` with a style map dispatches to `css-block*`.
- **Outcome**: Added `css-block-from-map` (validates against `::style-map2`, reports and strips bad entries via `cleaned-map` as `jcss.api/css`) and `css-with-selector`. `css` is now `([x] [sel & args])`. Two new assertions, 35 pass.
- **Key Files Changed**: src/jcss/api.cljc, test/core_test.cljc

### Session: 2026-11-06 - Night (cont.)
- **Task**: Fix single-arity `css` with a non-map arg (threw ArityException via `rule`).
- **Outcome**: Single arity now: map -> `css-block-from-map`, at-rule selector -> `dispatch-at-rule` (statement at-rules like @import), else -> `invalid-args-report` with `css-usage-forms`, returns nil. Extracted `invalid-args-report` from `invalid-args-shape-report`. Removed `css-with-selector`. 36 assertions pass.
- **Key Files Changed**: src/jcss/api.cljc, test/core_test.cljc
