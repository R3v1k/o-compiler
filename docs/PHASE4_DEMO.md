# Code generation lab demonstration

Use JDK 21. From the repository root:

```bash
./gradlew clean build installDist
python3 scripts/verify_phase3.py
python3 scripts/verify_codegen.py
```

The build runs 373 tests. The two process verifiers check 49 and 16 cases.

## Compile, run, and inspect bytecode

```bash
build/install/o-compiler/bin/o-compiler --run --optimize \
  examples/codegen/fibonacci.o --method=result --method-arg=10
# Last line: 55

java -Xverify:all -cp build/o-output/fibonacci \
  o.runtime.Runner Main --method=result --method-arg=10
# 55; only the generated directory and JDK are needed

javap -classpath build/o-output/fibonacci -c -l o.generated.Main
cat build/o-output/fibonacci/o/generated/Main.j
```

Show `.limit stack`, local slots, `invokevirtual`, `ifeq`, `goto`, `areturn`, and
line numbers. Source values are references; Boolean.value controls branches.

```bash
build/install/o-compiler/bin/o-compiler --run examples/codegen/collections.o --method=result
# 60: the List snapshot still contains 10 after the original Array element becomes 99
build/install/o-compiler/bin/o-compiler --run examples/codegen/inheritance.o --method=result
# 42: Base-typed calls reach Derived, including the covariant self() bridge
build/install/o-compiler/bin/o-compiler --compile --out=build/demo \
  --ast-before --ast-after examples/codegen/collections.o
```

`--optimize` selects all passes; `--passes=fold,conditional` selects a subset.
`--ast-after` explicitly displays the optimized tree even in compilation mode.
Default output is `build/o-output/<source stem>`. Entry is Main or the first class;
select another with `--entry=Class`. Repeat `--arg=VALUE` for constructor arguments
and `--method-arg=VALUE` for method arguments. Values are numbers or true/false;
explicit prefixes `Integer:2`, `Real:2`, and `Boolean:true` disambiguate types.

## Explain the architecture

1. `SemanticModel.kt`: raw declaration signatures and specialized call types are
   separate; identity maps do not modify AST nodes.
2. `CodeGenerator.kt`: emits one class per declaration; calculates stack heights
   at branch joins and allocates lexical locals.
3. `JvmNames.kt`: boxed descriptors, generic method name encoding, constructor markers.
4. `ProgramCompiler.kt`: assembles Jasmin in memory and publishes classes plus runtime.
5. `src/main/java/o/runtime`: actual library operations; Runner selects scalar overloads.
6. `ProgramCompilerTest.kt`: standalone JVM execution checks optimized/unoptimized equivalence.

## Failure demonstration

```bash
build/install/o-compiler/bin/o-compiler --compile examples/semantic_type_error.o
# Status 1 and positioned semantic diagnostic; no generated program
build/install/o-compiler/bin/o-compiler --run examples/codegen/fibonacci.o --entry=Missing
# Status 1 and unknown entry diagnostic
build/install/o-compiler/bin/o-compiler --run examples/codegen/fibonacci.o \
  --method=result --method-arg=Boolean:maybe
# Status 1 and invalid Boolean argument diagnostic
```

Runtime tests also demonstrate one-based array bounds, uninitialized element reads,
empty lists, and integer zero division. Runtime exceptions show generated source
frames and exit 1. CLI misuse exits 2. On repeated compilation, the manifest removes
only unchanged owned stale artifacts; manual output edits cause an explicit refusal.

## Likely defense questions

- **Why box values?** Uniform nominal subtyping, virtual dispatch, and generic references.
- **Why analyze again after optimization?** Rebuilt expression nodes need new identity bindings.
- **Why Jasmin?** Inspectable assembly feeding actual JVM bytecode, matching the project target.
- **How are stack limits chosen?** Instruction effects and equal stack heights at control-flow joins.
- **How does shadowing work?** Each lexical declaration gets a distinct local slot.
- **How do Array[T] reads remain typed?** Erased OClass result followed by a static-type checkcast.
- **How do erased overloads stay distinct?** Encoded method names and constructor marker parameters.
- **Why bridge methods?** JVM descriptors include return types; covariant source overrides need ancestor descriptors.
- **What does a child constructor do?** Calls the parent noarg body if present; otherwise initializes parent fields only.
- **How is correctness tested?** Real class assembly, JVM verification, execution with/without optimization, and legacy regression tests.
