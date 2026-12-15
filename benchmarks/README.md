# Macro checks

Run these commands at the repository root with a JDK and Python 3. Keep the baseline in a separate checkout. The two builds must use the same Scala compiler.

```sh
./mill --no-server -j 4 zioRuntime.test.compile
python3 benchmarks/limits.py
python3 benchmarks/edits.py

base=$(mktemp -d)
git worktree add --detach "$base" origin/master
(cd "$base" && ./mill --no-server -j 4 zioRuntime.test.compile)
python3 benchmarks/compare.py "$base"
git worktree remove "$base"
```

## What runs in CI?

- The main test job runs `limits.py`. It compiles consumer code with macro checking and the compiler's default inline budget. It then runs every generated getter for two wide plans and decodes every case of three enums. A compilation or assertion failure blocks CI.
- The advisory workflow runs on pull requests and on demand. It compiles both sides serially on the same machine and posts a summary. Warnings flag a median increase above 15% for time or 10% for allocation. Rerun noisy results before drawing conclusions.
- `edits.py` creates a temporary Mill build and changes the consumer, blueprint body and shape signature separately. After warmup, the consumer edit must leave the derivation class alone. A field rename must recompile it.

## Reading the numbers

`compare.py` uses a single warm compiler JVM. One complete warmup round precedes four measured rounds with alternating order. The timer covers compilation of the entire source file, including declarations and placeholder loaders. The driver requests GC before each sample. Allocation counts all JVM threads and differs from peak heap usage. Class sizes exclude TASTy.

The scripts keep generated Scala sources, compiler logs and CSV samples in fresh directories under `out/macro-*`. Run comparisons without other builds competing for CPU or rewriting either classpath.
