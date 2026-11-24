package o

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeGeneratorTest {
    private fun parse(source: String): Program = Parser(Lexer(source).tokenize()).parseProgram()
    private fun generate(source: String, name: String = "A"): String =
        CodeGenerator().generate(parse(source)).getValue(JvmNames.internalName(name))

    private fun method(jasmin: String, signature: String): String =
        jasmin.substringAfter(".method $signature\n").substringBefore(".end method")

    @Test
    fun boxedDescriptorsAndLibraryNamesAreStable() {
        assertEquals("o/runtime/OInteger", JvmNames.internalName("Integer"))
        assertEquals("o/generated/Counter", JvmNames.internalName(OType("Counter")))
        assertEquals("Lo/runtime/OReal;", JvmNames.descriptor(OType.REAL))
        assertEquals("V", JvmNames.descriptor(OType.VOID))
        assertEquals("(Lo/runtime/OInteger;Lo/runtime/OBoolean;)Lo/runtime/OReal;",
            JvmNames.methodDescriptor(listOf(OType.INTEGER, OType.BOOLEAN), OType.REAL))
    }

    @Test
    fun generatesOneClassPerDeclarationWithDefaultSuperclassAndConstructor() {
        val output = CodeGenerator().generate(parse("class A is end class B is end"))
        assertEquals(listOf("o/generated/A", "o/generated/B"), output.keys.toList())
        val jasmin = output.getValue("o/generated/A")
        assertTrue(".class public o/generated/A" in jasmin)
        assertTrue(".super o/runtime/OAnyRef" in jasmin)
        assertTrue(".method public <init>()V" in jasmin)
        assertTrue("invokespecial o/runtime/OAnyRef/<init>()V" in jasmin)
        assertTrue(".method protected <init>(Lo/runtime/OInit;)V" in jasmin)
    }

    @Test
    fun fieldDefinitionsAreBoxedAndInitializersKeepSourceOrder() {
        val jasmin = generate("class A is var first : 1 var second : first.Plus(2) end")
        assertTrue(".field public \"first\" Lo/runtime/OInteger;" in jasmin)
        assertTrue(".field public \"second\" Lo/runtime/OInteger;" in jasmin)
        assertTrue(jasmin.indexOf("putfield o/generated/A/first") < jasmin.indexOf("putfield o/generated/A/second"))
        assertTrue("getfield o/generated/A/first Lo/runtime/OInteger;" in jasmin)
    }

    @Test
    fun constructorBodyRunsAfterFieldInitializationAndUsesParameterSlots() {
        val jasmin = generate("class A is var value : 1 this(n: Integer) is value := n end end")
        val constructor = method(jasmin, "public <init>(Lo/runtime/OInteger;)V")
        assertTrue(".limit locals 2" in constructor)
        assertTrue(constructor.indexOf("invokespecial o/generated/A/<init>(Lo/runtime/OInit;)V") < constructor.indexOf("putfield o/generated/A/value"))
        assertTrue("aload 1" in constructor)
    }

    @Test
    fun inheritanceUsesNoArgumentBaseConstructorWhenAvailable() {
        val source = "class Base is var x : 1 this is x := 2 end end class A extends Base is end"
        val jasmin = generate(source)
        assertTrue(".super o/generated/Base" in jasmin)
        assertTrue("invokespecial o/generated/Base/<init>()V" in jasmin)
    }

    @Test
    fun parameterOnlyBaseHasFieldInitializationMarkerFallback() {
        val source = "class Base is var x : 1 this(n: Integer) is x := n end end class A extends Base is end"
        val jasmin = generate(source)
        assertTrue("aload_1\n    invokespecial o/generated/Base/<init>(Lo/runtime/OInit;)V" in jasmin)
    }

    @Test
    fun implicitMethodsExplicitCallsAndForwardDeclarationsUseResolvedSignatures() {
        val jasmin = generate("""
            class A is
                method later(n: Integer) : Integer
                method zero : Integer => 0
                method answer : Integer => later(zero)
                method later(n: Integer) : Integer => n
            end
        """.trimIndent())
        assertEquals(1, Regex("\\.method public later\\(").findAll(jasmin).count())
        assertTrue("invokevirtual o/generated/A/zero()Lo/runtime/OInteger;" in jasmin)
        assertTrue("invokevirtual o/generated/A/later(Lo/runtime/OInteger;)Lo/runtime/OInteger;" in jasmin)
    }

    @Test
    fun builtinOverloadsKeepTheirExactParameterAndReturnDescriptors() {
        val jasmin = generate("class A is method answer : Real => 2.Plus(3.5) end")
        assertTrue("invokevirtual o/runtime/OInteger/Plus(Lo/runtime/OReal;)Lo/runtime/OReal;" in jasmin)
    }

    @Test
    fun genericMethodOverloadsHaveDistinctNamesAfterErasure() {
        val jasmin = generate("""
            class A is
                method take(a: Array[Integer]) : Integer => 1
                method take(a: Array[Boolean]) : Integer => 2
                method answer : Integer => this.take(Array[Integer](1))
            end
        """.trimIndent())
        val integerName = JvmNames.methodName("take", listOf(OType("Array", listOf(OType.INTEGER))))
        val booleanName = JvmNames.methodName("take", listOf(OType("Array", listOf(OType.BOOLEAN))))
        assertFalse(integerName == booleanName)
        assertTrue(".method public $integerName(Lo/runtime/OArray;)Lo/runtime/OInteger;" in jasmin)
        assertTrue(".method public $booleanName(Lo/runtime/OArray;)Lo/runtime/OInteger;" in jasmin)
        assertTrue("invokevirtual o/generated/A/$integerName(Lo/runtime/OArray;)Lo/runtime/OInteger;" in jasmin)
    }

    @Test
    fun genericConstructorErasureCollisionsUseTrailingInitializationMarkers() {
        val jasmin = generate("""
            class A is
                this(a: Array[Integer]) is end
                this(a: Array[Boolean]) is end
                method make : A => A(Array[Boolean](1))
            end
        """.trimIndent())
        assertTrue(".method public <init>(Lo/runtime/OArray;)V" in jasmin)
        assertTrue(".method public <init>(Lo/runtime/OArray;Lo/runtime/OInit;)V" in jasmin)
        assertTrue("aconst_null\n    invokespecial o/generated/A/<init>(Lo/runtime/OArray;Lo/runtime/OInit;)V" in jasmin)
    }

    @Test
    fun collectionMethodsUseRawElementDescriptorsAndCastReturnedElements() {
        val jasmin = generate("""
            class A is
                method read(a: Array[Integer]) : Integer => a.get(1)
                method write(a: Array[Integer]) is a.set(1, 2) end
                method head(a: List[Real]) : Real => a.head()
            end
        """.trimIndent())
        assertTrue("invokevirtual o/runtime/OArray/get(Lo/runtime/OInteger;)Lo/runtime/OClass;" in jasmin)
        assertTrue("checkcast o/runtime/OInteger" in jasmin)
        assertTrue("invokevirtual o/runtime/OArray/set(Lo/runtime/OInteger;Lo/runtime/OClass;)V" in jasmin)
        assertTrue("invokevirtual o/runtime/OList/head()Lo/runtime/OClass;" in jasmin)
        assertTrue("checkcast o/runtime/OReal" in jasmin)
    }

    @Test
    fun collectionConstructionUsesErasedElementDescriptor() {
        val jasmin = generate("class A is var values : List[Integer](1, 2) end")
        assertTrue("invokespecial o/runtime/OList/<init>(Lo/runtime/OClass;Lo/runtime/OInteger;)V" in jasmin)
    }

    @Test
    fun covariantOverridesEmitBridgesForAllAncestorReturnDescriptors() {
        val jasmin = generate("""
            class Base is method self : Base => this end
            class Middle extends Base is method self : Middle => this end
            class A extends Middle is method self : A => this end
        """.trimIndent())
        assertTrue(".method public self()Lo/generated/A;" in jasmin)
        assertTrue(".method public self()Lo/generated/Base;" in jasmin)
        assertTrue(".method public self()Lo/generated/Middle;" in jasmin)
        assertEquals(2, Regex("invokevirtual o/generated/A/self\\(\\)Lo/generated/A;").findAll(jasmin).count())
    }

    @Test
    fun nestedScopesAllocateDistinctSlotsWithoutLeakingShadowedLocals() {
        val jasmin = generate("""
            class A is
                method answer(flag: Boolean) : Integer is
                    var x : 1
                    if flag then var x : x x := 2 end
                    return x
                end
            end
        """.trimIndent())
        val body = method(jasmin, "public answer(Lo/runtime/OBoolean;)Lo/runtime/OInteger;")
        assertTrue(".limit locals 4" in body)
        assertTrue("astore 2" in body)
        assertTrue("astore 3" in body)
        assertTrue(body.substringBeforeLast("areturn").trimEnd().endsWith("aload 2"))
    }

    @Test
    fun inheritedAndHiddenFieldAssignmentsUseTheirDeclaringOwners() {
        val jasmin = generate("class Base is var x : 1 var y : 2 end class A extends Base is var x : 3 this is x := 4 y := 5 end end")
        assertTrue("putfield o/generated/A/x Lo/runtime/OInteger;" in jasmin)
        assertTrue("putfield o/generated/Base/y Lo/runtime/OInteger;" in jasmin)
    }

    @Test
    fun ifAndWhileUnboxBooleanConditionsAndGenerateRealBranches() {
        val jasmin = generate("""
            class A is
                method answer(n: Integer) : Integer is
                    var x : 0
                    while x.Less(n) loop
                        if x.Equal(1) then x := x.Plus(2) else x := x.Plus(1) end
                    end
                    return x
                end
            end
        """.trimIndent())
        assertEquals(2, Regex("getfield o/runtime/OBoolean/value Z").findAll(jasmin).count())
        assertEquals(2, Regex("ifeq L[0-9]+").findAll(jasmin).count())
        assertTrue(Regex("goto L[0-9]+").containsMatchIn(jasmin))
    }

    @Test
    fun returnAndExpressionStatementsUseCorrectStackInstructions() {
        val jasmin = generate("class A is method answer : Integer is 1.Plus(2) return 3 end method stop is return end end")
        val answer = method(jasmin, "public answer()Lo/runtime/OInteger;")
        val stop = method(jasmin, "public stop()V")
        assertTrue("pop" in answer)
        assertTrue("areturn" in answer)
        assertTrue("    return" in stop)
        assertFalse("areturn" in stop)
    }

    @Test
    fun voidArrowIsRejectedBeforeGeneration() {
        assertFailsWith<SemanticException> {
            generate("class A is method stop is end method again => this.stop() end")
        }
    }

    @Test
    fun numericStaticConstantsAreResolvedWithoutEvaluatingClassNames() {
        val jasmin = generate("class A is var bound : Integer.Max var epsilon : Real.Epsilon end")
        assertTrue("getstatic o/runtime/OInteger/Max Lo/runtime/OInteger;" in jasmin)
        assertTrue("getstatic o/runtime/OReal/Epsilon Lo/runtime/OReal;" in jasmin)
    }

    @Test
    fun staticConstantAccessViaInstanceRetainsReceiverEvaluation() {
        val jasmin = generate("class A is method value : Integer => 1 method answer : Integer => this.value().Max end")
        val body = method(jasmin, "public answer()Lo/runtime/OInteger;")
        assertTrue(body.indexOf("invokevirtual o/generated/A/value()") < body.indexOf("getstatic o/runtime/OInteger/Max"))
        assertTrue("pop" in body)
    }

    @Test
    fun methodShadowingALibraryClassUsesMethodBindingBeforeStaticConstant() {
        val jasmin = generate("class A is method Integer : Real => 1.0 method answer : Real => Integer.Min end")
        assertTrue("invokevirtual o/generated/A/Integer()Lo/runtime/OReal;" in jasmin)
        assertTrue("getstatic o/runtime/OReal/Min Lo/runtime/OReal;" in jasmin)
    }

    @Test
    fun realConstantsPreserveRawBitsAndUseTwoStackSlots() {
        val program = parse("class A is var value : 1.5 end")
        val jasmin = CodeGenerator().generate(program).getValue("o/generated/A")
        assertTrue("ldc2_w ${1.5.toRawBits()}L" in jasmin)
        assertTrue("invokestatic java/lang/Double/longBitsToDouble(J)D" in jasmin)
        assertTrue("invokespecial o/runtime/OReal/<init>(D)V" in jasmin)
        assertTrue(".limit stack 5" in method(jasmin, "protected <init>(Lo/runtime/OInit;)V"))
    }

    @Test
    fun stackLimitsAreDerivedFromNestedExpressionsRatherThanFixedConstants() {
        val jasmin = generate("class A is method answer : Integer => 1.Plus(2.Plus(3.Plus(4))) end")
        // Three pending literal receivers, plus new/dup/value for the final literal.
        assertTrue(".limit stack 6" in method(jasmin, "public answer()Lo/runtime/OInteger;"))
        assertTrue(".limit stack 1" in method(jasmin, "protected <init>(Lo/runtime/OInit;)V"))
    }

    @Test
    fun semanticallyProvenReturnsStillHaveAVerifierSafeFallthroughGuard() {
        val jasmin = generate("class A is method answer : Integer is if true then return 1 end end end")
        assertTrue("new java/lang/IllegalStateException" in jasmin)
        assertTrue("athrow" in jasmin)
    }

    @Test
    fun directUnreachableSuffixIsNotEmittedButStillSemanticallyValidated() {
        val jasmin = generate("class A is method answer : Integer is return 1 var dead : 99 end end")
        assertFalse("bipush 99" in jasmin)
        assertFailsWith<SemanticException> {
            generate("class A is method answer : Integer is return 1 var dead : missing end end")
        }
    }

    @Test
    fun sourceMetadataIsMeaningfulAndCannotInjectJasminDirectives() {
        val program = parse("class A is\n    method answer : Integer => 1\nend")
        val jasmin = CodeGenerator().generate(program, "/tmp/demo name.o").getValue("o/generated/A")
        assertTrue(jasmin.startsWith(".source demo_name.o\n"))
        assertTrue(".line 2" in jasmin)
    }

    @Test
    fun generationIsDeterministicNonMutatingAndSupportsOptimizedTrees() {
        val program = parse("class A is method answer : Integer => 2.Plus(3) end")
        val before = AstPrinter.render(program)
        assertEquals(CodeGenerator().generate(program), CodeGenerator().generate(program))
        assertEquals(before, AstPrinter.render(program))
        assertTrue("iconst_5" in CodeGenerator().generate(Optimizer().optimize(program)).getValue("o/generated/A"))
    }

    @Test
    fun everySemanticallyValidLegacyExampleGeneratesJasmin() {
        val excluded = setOf("04_error.o", "11_probe_spec_examples.o", "13_parse_error.o")
        for (file in File("examples").listFiles().orEmpty().filter { it.extension == "o" && it.name !in excluded }) {
            val program = parse(file.readText())
            if (SemanticAnalyzer().analyze(program).isSuccess) {
                assertEquals(program.classes.size, CodeGenerator().generate(program, file.name).size, file.name)
            }
        }
    }
}
