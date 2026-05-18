# List all recipes
default:
    @just --list

# Run CLJ tests
test-clj:
    clojure -M:test -m cognitect.test-runner -d test -n kushi.css.generated-test

# Compile and run CLJS Node tests
test-cljs:
    npx shadow-cljs compile node-test

# Compile and run CLJS Browser tests
test-cljs-browser:
    npx shadow-cljs compile browser-test

# Run bb tests
test-bb:
    bb script/test.bb

# Run all tests (CLJ + CLJS + BB)
test-all: test-clj test-cljs test-bb

# Regenerate generated test file
generate-tests:
    bb script/generate_tests.bb

# Regenerate tests then run all
test-fresh: generate-tests test-all

# Update ^:snapshot deftest expected values in place
# Usage: just snapshot kushi.css/css-rule core-test
snapshot f ns:
    bb script/snapshot.bb {{f}} {{ns}}

# Interactive recipe picker
choose:
    @just --choose
