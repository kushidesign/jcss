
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
