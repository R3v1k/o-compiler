# Project O — Phase 4: JVM Code Generation

Compiler Construction, Innopolis University. Implementation report, November 2026.

## 1. Objective and complete pipeline

The compiler now translates O source into executable JVM bytecode. The pipeline is
Lexer → Parser → SemanticAnalyzer → optional Optimizer → CodeGenerator → Jasmin
assembler → JVM. Each source class produces a readable `.j` file and an assembled
`.class` file. The output directory also contains a Java runtime and a standalone
launcher, so running a generated program needs JDK 21 but neither Kotlin nor the
compiler's dependency jars. Earlier token, AST, analysis, and optimization modes
remain available.

`CodeGenerator` emits assembly without changing the input AST. `ProgramCompiler`
uses the embedded Jasmin 3.0.3 assembler, prepares all artifacts before publication,
and records generated files in a SHA-256 manifest. Recompilation removes unchanged
stale generated files, preserves unrelated files, and refuses to overwrite manually
modified output. Invalid semantic input is rejected before assembly or publication.

## 2. Semantic information and JVM representation

The analyzer records resolved calls, constructors, fields, and expression types in
identity-keyed maps outside the AST. A call binding preserves its declaring class,
selected raw signature, and specialized source types. This prevents the backend
from guessing overloads or confusing local variables, class names, and implicit
zero-argument calls. Optimized trees are analyzed again before emission because
their expression identities differ from the original tree.

User classes live in `o.generated`; library classes live in `o.runtime`. Every O
value is a reference: Integer, Real, and Boolean wrap JVM int, double, and boolean
values. Fields, parameters, and return values use reference descriptors. This
uniform representation supports primitive subclasses and normal virtual dispatch.
`this` occupies local slot 0, parameters follow, and local declarations receive
fresh slots. Nested lexical scopes preserve shadowing without reusing live slots.

Array[T] and List[T] erase their element type to OClass at the JVM boundary.
Generated reads insert `checkcast` to the statically resolved element type.
User method overloads that differ only in generic arguments receive deterministic
encoded JVM names. Constructor erasure collisions use trailing internal marker
parameters. Covariant overrides receive forwarding methods with ancestor return
descriptors, preserving dispatch when called through a base-class reference.

## 3. Instruction generation and control flow

A literal is constructed as a boxed runtime object. Arithmetic such as
`2.Plus(3)` becomes an `invokevirtual` call using the selected overload descriptor.
Real constants are loaded through their raw 64-bit representation, preserving
signed zero and avoiding assembler decimal-rounding differences. Field reads and
writes use the declaring owner's descriptor; static numeric constants use
`getstatic`. Expression statements discard a returned reference, while void calls
leave no value to discard.

Conditions unwrap Boolean.value and branch with `ifeq`. While loops use labels
and backward jumps. Return statements emit `areturn` or `return`; directly
unreachable suffixes need no instructions. The method builder tracks operand-stack
height and control-flow joins and calculates actual `.limit stack` and `.limit
locals` values. Source filenames and `.line` entries make runtime errors traceable.
A verifier-safe throwing path covers syntactic fallthrough in methods whose
return is guaranteed by semantic constant-condition analysis.

```text
class Main is
    method result(n: Integer) : Integer is
        var total : 0
        while n.Greater(0) loop
            total := total.Plus(n)
            n := n.Minus(1)
        end
        return total
    end
end
```

The example executes reference assignments, virtual arithmetic, a Boolean branch,
and a loop. Invoking result with 4 returns 10. Field initialization precedes a
constructor body. A parent's zero-argument constructor is called when available.
Because O has no super(args) syntax, a parameter-only parent contributes its field
initializers through an internal constructor; its parameterized body is not run.
This convention is explicit rather than supplying invented argument values.

## 4. Runtime and observable execution

The dependency-free Java runtime implements the built-in hierarchy and all
signatures declared by the semantic library: numeric overloads and conversions,
Boolean operations, arrays, and persistent lists. Integer arithmetic follows JVM
signed 32-bit wraparound and truncating division; division or remainder by zero
raises a language runtime error. Real operations use IEEE binary64. Boolean
arguments are evaluated eagerly, as ordinary method arguments.

Arrays use the specification's one-based indices. Invalid indices, negative sizes,
and reads of uninitialized elements produce explicit runtime errors. Array writes
mutate storage. List append and tail return new lists; Array.toList creates a
snapshot. Empty-list access and invalid counts are checked. Collections cannot
store null as an O value.

`--compile` publishes artifacts; `--run` additionally starts a fresh JVM with
`-Xverify:all`. The entry class is Main, or the first source class, unless selected
with `--entry`. Repeated `--arg` options supply scalar constructor arguments.
`--method` and repeated `--method-arg` invoke a method and print its result for
laboratory observation. This adds no invented printing syntax to O itself.

## 5. Verification and demonstration

`./gradlew clean build installDist` runs 373 automated tests: 51 lexer, 53 parser,
125 semantic, 6 scope, 40 optimizer, 14 existing CLI, 28 generator, 35 runtime,
and 21 backend integration tests. All pass with zero failures. Integration tests
assemble and execute actual JVM classes, including optimized and unoptimized
versions. They cover recursion, loops, scopes, generic erasure, covariant dispatch,
primitive overrides, constructor initialization, binary64 constants, signed zero,
overflow, eager Boolean side effects, dynamic bounds failures, source lines,
output ownership, and legacy examples.

The installed CLI also passes 49 previous-stage process checks and 16 new code
execution checks. The demonstrations compute Fibonacci(10) = 55, a collection
snapshot sum = 60, and a polymorphic result = 42. Each runs both with and without
optimization and independently through the standalone JVM launcher.

```bash
./gradlew run --args="--run --optimize examples/codegen/fibonacci.o \
  --method=result --method-arg=10"
java -Xverify:all -cp build/o-output/fibonacci \
  o.runtime.Runner Main --method=result --method-arg=10
```

## 6. Scope and implementation boundaries

This completes the project's executable compiler pipeline. General user-defined
generics, closures, and new I/O syntax are outside the existing language grammar.
The command-line launcher accepts Integer, Real, and Boolean arguments; O programs
can construct and pass objects and collections internally. Initialization analysis
does not prove safety of indirect method calls that read not-yet-initialized
fields. Java 21 is the supported runtime. The implementation does not claim native
machine-code output or production-grade optimization; it produces genuine JVM
bytecode through Jasmin and preserves the established language frontend.
