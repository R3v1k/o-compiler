package o

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ProgramCompilerTest {
    private fun parse(source: String) = Parser(Lexer(source).tokenize()).parseProgram()
    private fun <T> temporary(block: (Path) -> T): T {
        val directory = Files.createTempDirectory("o-backend-test-")
        try { return block(directory) } finally { directory.toFile().deleteRecursively() }
    }
    private fun execute(directory: Path, vararg args: String): Pair<Int, String> {
        val log = directory.resolve("execution.log").toFile()
        val process = ProcessBuilder(listOf(File(System.getProperty("java.home"), "bin/java").path,
            "-Xverify:all", "-cp", directory.toString(), "o.runtime.Runner", "Main") + args)
            .redirectErrorStream(true).redirectOutput(log).start()
        if (!process.waitFor(20, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Generated program timed out") }
        return process.exitValue() to log.readText().trim()
    }
    private fun result(source: String, expected: String, vararg args: String) = temporary { directory ->
        val program = parse(source)
        for (optimize in listOf(false, true)) {
            val tree = if (optimize) Optimizer().optimize(program) else program
            ProgramCompiler().compile(tree, directory, "integration.o")
            assertEquals(0 to expected, execute(directory, "--method=result", *args), "optimized=$optimize")
        }
    }

    @Test fun iterativeFibonacciRunsWithAndWithoutOptimization() =
        result(File("examples/codegen/fibonacci.o").readText(), "55", "--method-arg=10")
    @Test fun collectionsEraseCastMutateAndSnapshotCorrectly() =
        result(File("examples/codegen/collections.o").readText(), "60")
    @Test fun covariantBridgesPreserveDynamicDispatch() =
        result(File("examples/codegen/inheritance.o").readText(), "42")
    @Test fun methodsNamedAfterJvmMonitorOperationsRunNormally() = result("""
        class Main is
            var count : 0
            method wait is count := count.Plus(1) end
            method notify is count := count.Plus(2) end
            method notifyAll is count := count.Plus(4) end
            method result : Integer is this.wait() this.notify() this.notifyAll() return count end
        end
    """, "7")
    @Test fun recursionAndReturnBranchesVerify() = result("""
        class Main is
            method factorial(n: Integer) : Integer is
                if n.LessEqual(1) then return 1 else return n.Mult(this.factorial(n.Minus(1))) end
            end
            method result : Integer => factorial(6)
        end
    """, "720")
    @Test fun constructorArgumentsFieldsAndShadowingRetainTheirScopes() = result("""
        class Main is
            var x : 1
            this(n: Integer) is x := n end
            method result : Integer is
                var x : x.Plus(1)
                if true then var x : x.Plus(100) x := x.Plus(1) end
                return x.Plus(this.x)
            end
        end
    """, "15", "--arg=7")
    @Test fun superclassConstructorsAndHiddenFieldsHaveCorrectOwners() = result("""
        class Base is
            var x : 1
            this is x := 5 end
            method baseValue : Integer => x
        end
        class Main extends Base is
            var x : 2
            method result : Integer is x := 3 return x.Plus(baseValue()) end
        end
    """, "8")
    @Test fun parameterOnlySuperclassInitializesFieldsWithoutInventingArguments() = result("""
        class Base is var x : 7 this(n: Integer) is x := n end end
        class Main extends Base is method result : Integer => x end
    """, "7")
    @Test fun realConstantsConversionsAndArithmeticAssemble() = result("""
        class Main is method result : Real => 1.5.Plus(2).Mult(2.0) end
    """, "7.0")
    @Test fun signedZeroSurvivesAssemblyAndOptimization() = result("""
        class Main is method result : Real => 0.0.UnaryMinus() end
    """, "-0.0")
    @Test fun integerOverflowHasTheSameRuntimeBehaviorWhenOptimized() = result("""
        class Main is method result : Integer => 2147483647.Plus(1) end
    """, "-2147483648")
    @Test fun booleanArgumentsAreEagerAndPreserveSideEffects() = result("""
        class Main is
            var count : 0
            method tick : Boolean is count := count.Plus(1) return true end
            method result : Integer is false.And(tick()) true.Or(tick()) return count end
        end
    """, "2")
    @Test fun primitiveSubclassesUseVirtualBuiltinOverrides() = result("""
        class Special extends Integer is method Plus(n: Integer) : Integer => 99 end
        class Main is
            method use(n: Integer) : Integer => n.Plus(1)
            method result : Integer => use(Special())
        end
    """, "99")
    @Test fun genericOverloadsAndConstructorErasureAreDistinct() = result("""
        class Choice is
            var value : 0
            this(a: Array[Integer]) is value := 1 end
            this(a: Array[Boolean]) is value := 2 end
        end
        class Main is
            method pick(a: List[Integer]) : Integer => 10
            method pick(a: List[Boolean]) : Integer => 20
            method result : Integer => Choice(Array[Boolean](1)).value.Plus(pick(List[Integer]()))
        end
    """, "12")
    @Test fun nestedGenericElementsAreCastToTheirActualRuntimeType() = result("""
        class Main is
            method result : Integer is
                var inner : List[Integer](7)
                var outer : Array[List[Integer]](1)
                outer.set(1, inner)
                return outer.get(1).head()
            end
        end
    """, "7")
    @Test fun runtimeFailuresHaveSourceLinesAndNonzeroStatus() = temporary { directory ->
        ProgramCompiler().compile(parse("class Main is\n method result : Integer => 1.Div(0)\nend"), directory, "failure.o")
        val (status, output) = execute(directory, "--method=result")
        assertEquals(1, status)
        assertContains(output, "division by zero")
        assertContains(output, "failure.o:2")
    }
    @Test fun dynamicArrayBoundsAreCheckedAtRuntime() = temporary { directory ->
        ProgramCompiler().compile(parse("""
            class Main is method result(index: Integer) : Integer is
                var a : Array[Integer](1) a.set(1, 7) return a.get(index)
            end end
        """), directory)
        val (status, output) = execute(directory, "--method=result", "--method-arg=0")
        assertEquals(1, status)
        assertContains(output, "outside 1..1")
    }
    @Test fun allValidLegacyExamplesAssembleAndLoadUnderJvmVerification() = temporary { directory ->
        val excluded = setOf("04_error.o", "11_probe_spec_examples.o", "13_parse_error.o")
        for (file in File("examples").listFiles().orEmpty().filter { it.extension == "o" && it.name !in excluded }) {
            val program = parse(file.readText())
            if (!SemanticAnalyzer().analyze(program).isSuccess) continue
            val output = ProgramCompiler().compile(program, directory, file.name)
            java.net.URLClassLoader(arrayOf(directory.toUri().toURL()), javaClass.classLoader).use { loader ->
                output.classNames.forEach { name ->
                    val klass = Class.forName(name, false, loader)
                    klass.declaredMethods
                    klass.declaredConstructors
                }
            }
        }
    }
    @Test fun publicationPreservesUnrelatedFilesAndRemovesOnlyOwnedStaleClasses() = temporary { directory ->
        val compiler = ProgramCompiler()
        compiler.compile(parse("class A is end class B is end"), directory)
        Files.writeString(directory.resolve("notes.txt"), "user data")
        compiler.compile(parse("class A is end"), directory)
        assertFalse(Files.exists(directory.resolve("o/generated/B.class")))
        assertEquals("user data", Files.readString(directory.resolve("notes.txt")))
        val assembly = directory.resolve("o/generated/A.j")
        Files.writeString(assembly, "user edit")
        assertFailsWith<IOException> { compiler.compile(parse("class A is end"), directory) }
        assertEquals("user edit", Files.readString(assembly))
    }
    @Test fun invalidProgramDoesNotPublishFiles() = temporary { directory ->
        val output = directory.resolve("output")
        assertFailsWith<SemanticException> {
            ProgramCompiler().compile(parse("class Main is var x : missing end"), output)
        }
        assertFalse(Files.exists(output))
    }
    @Test fun cliCompilesAndRunsWithDocumentedFlags() = temporary { directory ->
        val buffer = ByteArrayOutputStream()
        val status = runCompiler(arrayOf("--run", "--optimize", "--out=$directory", "--entry=Main",
            "--method=result", "--method-arg=10", "examples/codegen/fibonacci.o"), PrintStream(buffer))
        assertEquals(0, status, buffer.toString())
        assertContains(buffer.toString().lines(), "55")
        assertTrue(Files.isRegularFile(directory.resolve("o/generated/Main.class")))
        assertTrue(Files.isRegularFile(directory.resolve("o/generated/Main.j")))
    }
    @Test fun cliRejectsMisplacedExecutionOptions() {
        for (args in listOf(arrayOf("--out=x", "examples/codegen/fibonacci.o"),
            arrayOf("--compile", "--method=result", "examples/codegen/fibonacci.o"),
            arrayOf("--tokens", "--run", "examples/codegen/fibonacci.o"))) {
            assertEquals(2, runCompiler(args, PrintStream(ByteArrayOutputStream())))
        }
    }
}
