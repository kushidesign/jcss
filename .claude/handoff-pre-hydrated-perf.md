# Handoff: pre-hydrated-perf

## Goal
Write `pre-hydrated-perf`, a faster alternative to `pre-hydrated` in
`src/jcss/api.cljc`. Keep the original in place and unchanged, so the two can
be compared on the same input.

`pre-hydrated` walks each style map five times, once per kind of value:

```clojure
(->> coll
     (postwalk hydrated-css-var2)
     (prewalk dequote-cssfn)
     (postwalk hydrated-cssfn)
     (postwalk hydrate-vectors-containing-css-value-vectors)
     (postwalk hydrate-layered-values))
```

`css-block*` then walks it a sixth time with `hydrate-css-prop+val`. The idea is
one pass that does the same work. There is a TODO above `pre-hydrated` saying
the same. The order of the five steps matters, so the single pass has to keep
it.

## Order of work
1. **Measure coverage.** Cloverage is not in deps.edn yet. Add it to an alias,
   run it over the test suite, and see which branches of the hydration code
   (`pre-hydrated` and the fns it calls, `hydrate-css-prop+val`, `hydrated-val`,
   `hydrated-cssfn`, `hydrated-css-var*`) the tests never reach.
2. **Fill the gaps** with tests, before changing any code.
3. **Differential tests.** Run `pre-hydrated` and `pre-hydrated-perf` on the
   same input and require equal output:
   - every style map the test suite already uses
   - sample 1: `bb sample:1` must produce a byte-identical
     `dev/sample_1/main.css`
   - property-based tests with test.check (already in the `:test` alias),
     generating values from keywords, `:$var` and `:$var||fallback`, quoted
     function lists (including nested `calc`), and vectors and vectors of
     vectors
4. Write `pre-hydrated-perf`, then switch `css-block*` to it once it matches.

The user wants to plan steps 1 to 3 before any code changes.

## Tools
- `bb test`, `bb test:bb`, `bb test:cljs`, `bb test:jolt`: the suite on all
  four platforms. 30 tests and 414 assertions pass everywhere. jcss's
  CLAUDE.md says to run tests only when the user asks.
- `bb bench:sample-1`: JCSS against Garden on sample 1 (JVM, criterium).
- `bb profile:sample-1 [validate]`: clj-async-profiler. Writes
  `dev/sample_1/flamegraph.html` and prints inclusive and self time per fn.

## Where things stand (all committed, ae04f9f)
- Sample 1, validation off: JCSS about 15 ms, Garden about 16 ms.
- Profile shares of render time: `pre-hydrated` about 30%,
  `hydrate-css-prop+val` about 20%, `hydrated-stacks` (selector ordering)
  about 17%, writing the CSS text about 4%.
- Already fixed: malli validators and parsers are compiled once per schema
  (`schemas/valid?`, `schemas/parse`), `split-outside-strings+parens` returns
  early when the separator is absent, and `stylesheet` joins with one
  `apply str`.

## Watch out for
- `:&::after` style keywords are invalid on the JVM. Use strings for `::`.
- Keep everything `.cljc` and portable. The suite runs on Clojure,
  ClojureScript, Babashka and Jolt.
