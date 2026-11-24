# Project O compiler

Compiler Construction, Innopolis University. Kotlin/JVM implementation of the
O language lexer, parser, semantic analyzer, AST optimizer, and JVM code generator.

## Code generation: complete executable pipeline

```bash
./gradlew clean build installDist
python3 scripts/verify_phase3.py
python3 scripts/verify_codegen.py
./gradlew run --args="--run --optimize examples/codegen/fibonacci.o --method=result --method-arg=10"
# 55
java -Xverify:all -cp build/o-output/fibonacci o.runtime.Runner Main --method=result --method-arg=10
# 55, independently of the compiler
```

`--compile` emits Jasmin `.j` files, assembled JVM `.class` files, and a standalone
runtime. `--run` compiles and executes with JVM verification. Use `--out=DIR`,
`--entry=CLASS`, repeated `--arg=VALUE` constructor arguments, and optional
`--method=NAME` / `--method-arg=VALUE` to observe method results. JDK 21 is required.

- [Code generation report (PDF)](output/pdf/phase4-report.pdf)
- [Report source and implementation boundaries](docs/PHASE4_REPORT.md)
- [Lab commands and defense preparation](docs/PHASE4_DEMO.md)
- 373 automated tests, 49 frontend process checks, and 16 code generation process checks.

## Semantic Analysis submission

- [English report (PDF, 2 pages)](output/pdf/phase3-report.pdf)
- [Report Markdown source](docs/PHASE3_REPORT.md)
- [Lab demonstration: commands and expected results](docs/PHASE3_DEMO.md)
- [Ten defense questions and answers](docs/PHASE3_DEFENSE.md)
- [Technical documentation](DOCUMENTATION.md)
- [Language specification](docs/Project-O-specification.pdf)

### Checks that do not modify the AST

`SemanticAnalyzer` builds separate symbols, lexical scopes, and type information.
It preserves the parser's input tree, including when diagnostics are reported.

| Check | Implemented behavior |
|---|---|
| Declarations and resolution | Detects undeclared names and unknown classes, types, and methods; locals must be declared before use. |
| Type checking | Checks assignments, arguments, constructors, return values, and Boolean conditions, with subtype compatibility. |
| Return validation | Checks block and arrow bodies consistently; value methods require returning paths. |
| Duplicate declarations | Rejects duplicate classes, same-scope variables, parameters, and routine signatures. |
| Inheritance | Detects unknown parents and cycles; resolves inherited members and validates overrides. |
| Overloads and forwards | Requires a unique applicable signature and matching implementations for forward declarations. |

### Optimizations that transform the AST

`Optimizer` returns a reconstructed tree. It validates the complete input before
any transformation, so deleting a branch cannot conceal a semantic error.

| CLI pass | Before | After |
|---|---|---|
| `fold` | `2.Plus(3.Mult(4))` | `14` |
| `conditional` | `if true then x := 10 else x := 20 end` | `x := 10` |
| `unreachable` | `return 42` followed by `var unused : 5` | `return 42` |
| `unused` | Unreferenced local `var unused : 7` | Declaration removed |

Selected branches containing declarations retain their lexical scope. Calls,
constructors, possible division failures, overflow, and uncertain Real rounding
are preserved when a safe transformation cannot be established. Fields are never
removed. See the [examples catalogue](examples/README.md) for runnable inputs.

## Build and test

Use JDK 21. The committed Gradle wrapper supplies Gradle.

```bash
./gradlew clean build installDist
python3 scripts/verify_phase3.py
```

The Gradle build runs all Kotlin tests. The optional Python verifier needs only
the standard library and checks the installed CLI's output and process exit
codes. Test reports are under `build/reports/tests/test/`; CLI transcripts are
under `build/phase3-smoke/`.

## Demonstrate

```bash
# Valid program: semantic checks
./gradlew run --args="--analyze examples/semantic_valid.o"

# Semantic error: exits nonzero and points at the source
./gradlew run --args="--analyze examples/semantic_type_error.o"

# All optimizations, with original and transformed trees
./gradlew run --args="--optimize --ast-before examples/optimization_constant_folding.o"

# Select independent passes
./gradlew run --args="--optimize --passes=fold,conditional --ast-before examples/optimization_if_simplification.o"

# Earlier phases
./gradlew run --args="examples/08_polymorphism.o"
./gradlew run --args="--tokens examples/03_tricky.o"
```

For direct exit statuses, use `build/install/o-compiler/bin/o-compiler` with
the same arguments. Status 0 means success, 1 means an input or compilation
error, and 2 means invalid CLI usage. `--help` lists all options.

## Scope

This submission meets the minimum of **two non-mutating checks and two AST
optimizations** with six groups of checks and four optimization passes. The
short English report and lab guide are included; slides are not required.

The CLI analyzes and transforms ASTs and generates executable JVM classes through
Jasmin. The bundled Java runtime implements the built-in scalar and collection types. General user-defined generics, static array-bounds proofs,
function inlining, and interprocedural field-initialization proofs are outside
this implementation. The library's `Array[T]` and `List[T]` uses are supported.
The language has no `break` construct or conventional infix arithmetic.
