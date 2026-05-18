### Debug malli explain in macro
#### 2026-05-18
- **Prompt**: On line 844 `kushi.css`, call to `malli.core/explain` is causing error.
- **Outcome**: The `malli.core/explain` call was inside `css-rule*` which runs at macro expansion time. It returned a map containing Malli schema reify objects that can't be serialized into bytecode (`Can't embed object in code, maybe print-dup not defined`). Removed the debug call — it was the last expression in a `do` block, so its return value was being emitted as macro output. The `rule-selector-warning` call (which returns `nil`) is now the only expression.
- **Files**: `src/kushi/css.cljc`

### Fully replace Spec with Malli
#### 2026-05-17
- **Prompt**: Change all usage of clojure spec functions in `kushi.css` and `core-test` and specs to equivalent malli functions.
- **Outcome**: Replaced all `s/valid?` with `schemas/valid?`, `s/conform` with `schemas/parse`, and `partition-by-spec` with `partition-by-pred` + `schemas/valid?`. Updated `::vectorized-style-map-with-reorderables` to use `:orn` for tagged parsing. Added public `parse` helper and made `tags->vecs` public in schemas. Removed `clojure.spec.alpha` and `kushi.css.specs` requires from `css.cljc`, `hydrated.cljc`, and `core-test.cljc`. The `specs.cljc` file remains but is no longer referenced.
- **Files**: `src/kushi/css.cljc`, `src/kushi/css/hydrated.cljc`, `src/kushi/css/schemas.cljc`, `test/core_test.cljc`

### Port specs to Malli schemas
#### 2026-05-17
- **Prompt**: Create `kushi.css.schemas` as a Malli port of `kushi.css.specs`. Copy regex defs and helper fns; translate all `s/def` specs to Malli schemas; no changes to other namespaces.
- **Outcome**: Created `src/kushi/css/schemas.cljc`. All regex defs/helpers copied verbatim. Malli registry uses keyword refs for cross-schema references (resolved lazily). Recursive schemas (`::style-map2` ↔ `::style-map2-entry`) work via `:fn` lambdas closing over the `registry` var. Added `valid?`, `explain`, and `conformed-args` helpers. `malli` was already in main deps.
- **Files**: `src/kushi/css/schemas.cljc` (new)

### 2026-05-17 snapshot Extracted to test-gen Namespace
- **Prompt**: Move `snapshot` fn into new `test/test_gen.cljc` namespace. Add `snapshot-runner` that takes a fully-qualified fn sym and a namespace sym, uses rewrite-clj to find all `^:snapshot` deftests, runs `snapshot`, and rewrites the file in place. Add a bb task.
- **Outcome**: Created `test/test_gen.cljc` with `snapshot` (enhanced: matches by `name` not `=`, qualifies the call before `eval`) and `snapshot-runner` (rewrite-clj depth-first walk, surgically replaces only result nodes, preserving formatting). Removed `snapshot` and `clojure.walk` require from `core_test.cljc`. Created `script/snapshot.bb`. Added `snapshot` recipe to `justfile`. Added `:snapshot` alias to `deps.edn` with `rewrite-clj/rewrite-clj 1.1.47`.
- **Files**: `test/test_gen.cljc` (new), `test/core_test.cljc`, `script/snapshot.bb` (new), `justfile`, `deps.edn`

### 2026-05-17 snapshot Macro
- **Prompt**: Create a `snapshot` macro in `core-test` that walks a `deftest` form, evaluates each `(f ...)` call in `(is (= (f ...) result))` patterns, replaces the expected value with the actual return, and pretty-prints the updated deftest.
- **Outcome**: Added `clojure.walk` and `clojure.pprint` requires (Clojure-only via `#?(:clj ...)`); defined `snapshot` macro using `walk/prewalk` to find matching `(is (= (f ...) result))` forms, evaluating `f`-calls at macro-expansion time via `eval`, then emitting `(do (pp/pprint '~updated) '~updated)` — prints then returns the updated form as data.
- **Files**: `test/core_test.cljc`

### 2026-05-17 snapshot Return Fix 1
- **Prompt**: `snapshot` was returning `#object[core_test$basic ...]` — the deftest object — instead of the updated form as a list.
- **Outcome**: Changed `~updated` → `'~updated` as the last expression in the emitted `do` block.
- **Files**: `test/core_test.cljc`

### 2026-05-17 snapshot Return Fix 2
- **Prompt**: `snapshot` was returning `basic` (a symbol) instead of the full updated deftest form as a list.
- **Outcome**: Moved `pp/pprint` out of the emitted code and into the macro body (runs at expansion time). Changed macro return to just `` `'~updated `` — expands to `(quote <updated-form>)` which evaluates to the full list at the call site.
- **Files**: `test/core_test.cljc`

### Bring schema conformed-args to parity with specs
#### 2026-05-17
- **Prompt**: The value of `conformed-args-same?` on line 685 in `kushi.css` should always be true. Make necessary adjustments to `kushi.css.schemas`.
- **Outcome**: Three bugs in schemas: (1) `:number` is not a valid malli type — changed to `number?`; (2) bare `:vector` in `::vector-containing-css-value-vectors` needs a child — changed to `[:fn vector?]`; (3) `m/parse` output format didn't match `s/conform` — changed `::valid-sx-arg` to `:orn` with matching tags, added inner `:orn` to `::supplied-selector`, and added `tags->vecs` to convert malli `Tag` records to plain `[:tag value]` vectors.
- **Files**: `src/kushi/css/schemas.cljc`

### 2026-05-17 Fix CSS Beautification
- **Prompt**: Fix indentation, empty lines between nested rules, and empty lines between trailing `}` chars in `beautify-css`.
- **Outcome**: Two fixes in `src/kushi/css/util.cljc` `beautify-css` fn: (1) added `(make-indent indent indent-spaces)` before selector in `{` handler so nested selectors are properly indented; (2) changed `"\n\n"` to `"\n"` in `}` handler to eliminate spurious blank lines after closing braces.
- **Files**: `src/kushi/css/util.cljc`
