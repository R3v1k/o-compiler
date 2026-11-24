package o

import java.lang.reflect.Modifier
import o.runtime.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Exercises the dependency-free runtime independently of code generation. */
class RuntimeTest {
    private fun integer(value: Int) = OInteger(value)
    private fun real(value: Double) = OReal(value)

    private fun runtimeType(type: OType): Class<*> = when (type) {
        OType.VOID -> Void.TYPE
        OType("<element>") -> OClass::class.java
        else -> Class.forName("o.runtime.O${type.name}")
    }

    private fun fails(message: String, action: () -> Unit) {
        val error = assertFailsWith<ORuntimeException>(block = action)
        assertTrue(error.message.orEmpty().contains(message), error.message)
    }

    @Test fun everyDeclaredLibrarySignatureHasTheExactRuntimeDescriptor() {
        for (symbol in Builtins.classes().values) {
            val implementation = runtimeType(OType(symbol.name))
            for (constructor in symbol.constructors) {
                val parameters = constructor.parameters.map(::runtimeType).toTypedArray()
                assertTrue(Modifier.isPublic(implementation.getConstructor(*parameters).modifiers))
            }
            for (method in symbol.methods) {
                val parameters = method.parameters.map(::runtimeType).toTypedArray()
                val implementationMethod = implementation.getMethod(method.name, *parameters)
                assertEquals(runtimeType(method.returnType), implementationMethod.returnType,
                    "${symbol.name}.${method.signature} must match the backend descriptor")
                assertFalse(Modifier.isStatic(implementationMethod.modifiers))
            }
        }
    }

    @Test fun runtimeHierarchyMatchesTheSemanticHierarchy() {
        for (symbol in Builtins.classes().values) {
            val implementation = runtimeType(OType(symbol.name))
            val expected = symbol.baseName?.let { runtimeType(OType(it)) } ?: Any::class.java
            assertEquals(expected, implementation.superclass)
            assertFalse(Modifier.isFinal(implementation.modifiers))
        }
    }

    @Test fun everyRuntimeBaseHasANoArgumentConstructor() {
        for (symbol in Builtins.classes().values) {
            assertIs<OClass>(runtimeType(OType(symbol.name)).getConstructor().newInstance())
        }
    }

    @Test fun constructorMarkerCannotBeInstantiatedByGeneratedCode() {
        assertTrue(Modifier.isFinal(OInit::class.java.modifiers))
        assertTrue(Modifier.isPrivate(OInit::class.java.declaredConstructors.single().modifiers))
        assertFalse(OClass::class.java.isAssignableFrom(OInit::class.java))
    }

    @Test fun scalarValuesArePublicPrimitiveAndImmutable() {
        for ((type, primitive) in listOf(
            OInteger::class.java to Int::class.javaPrimitiveType,
            OReal::class.java to Double::class.javaPrimitiveType,
            OBoolean::class.java to Boolean::class.javaPrimitiveType
        )) {
            val field = type.getField("value")
            assertEquals(primitive, field.type)
            assertTrue(Modifier.isFinal(field.modifiers))
            assertFalse(Modifier.isStatic(field.modifiers))
        }
    }

    @Test fun defaultScalarConstructorsUseZeroAndFalse() {
        assertEquals(0, OInteger().value)
        assertEquals(0.0, OReal().value)
        assertFalse(OBoolean().value)
    }

    @Test fun scalarCopyConstructorsCopyTheValue() {
        val original = integer(7)
        val copied = OInteger(original)
        assertEquals(7, copied.value)
        assertNotSame(original, copied)
        assertEquals(2.5, OReal(real(2.5)).value)
        assertTrue(OBoolean(OBoolean(true)).value)
    }

    @Test fun numericConstructorsConvertExplicitly() {
        assertEquals(-2, OInteger(real(-2.9)).value)
        assertEquals(2, OInteger(real(2.9)).value)
        assertEquals(2147483647.0, OReal(integer(Int.MAX_VALUE)).value)
    }

    @Test fun realToIntegerFollowsTheJavaCastForSpecialValues() {
        assertEquals(0, real(Double.NaN).toInteger().value)
        assertEquals(Int.MAX_VALUE, real(Double.POSITIVE_INFINITY).toInteger().value)
        assertEquals(Int.MIN_VALUE, real(Double.NEGATIVE_INFINITY).toInteger().value)
        assertEquals(Int.MAX_VALUE, OInteger(real(1.0e100)).value)
        assertEquals(Int.MIN_VALUE, OInteger(real(-1.0e100)).value)
    }

    @Test fun scalarConversionsProduceTheSpecifiedBoxedType() {
        assertEquals(-3.0, integer(-3).toReal().value)
        assertEquals(-3, real(-3.75).toInteger().value)
        assertFalse(integer(0).toBoolean().value)
        assertTrue(integer(-1).toBoolean().value)
        assertEquals(0, OBoolean(false).toInteger().value)
        assertEquals(1, OBoolean(true).toInteger().value)
    }

    @Test fun integerArithmeticReturnsNewValuesWithoutChangingOperands() {
        val left = integer(7)
        val right = integer(3)
        assertEquals(10, left.Plus(right).value)
        assertEquals(4, left.Minus(right).value)
        assertEquals(21, left.Mult(right).value)
        assertEquals(2, left.Div(right).value)
        assertEquals(1, left.Rem(right).value)
        assertEquals(-7, left.UnaryMinus().value)
        assertEquals(7, left.value)
        assertEquals(3, right.value)
    }

    @Test fun integerArithmeticWrapsAtSigned32BitBoundaries() {
        assertEquals(Int.MIN_VALUE, integer(Int.MAX_VALUE).Plus(integer(1)).value)
        assertEquals(Int.MAX_VALUE, integer(Int.MIN_VALUE).Minus(integer(1)).value)
        assertEquals(-2, integer(Int.MAX_VALUE).Mult(integer(2)).value)
        assertEquals(Int.MIN_VALUE, integer(Int.MIN_VALUE).UnaryMinus().value)
        assertEquals(Int.MIN_VALUE, integer(Int.MIN_VALUE).Div(integer(-1)).value)
        assertEquals(0, integer(Int.MIN_VALUE).Rem(integer(-1)).value)
    }

    @Test fun integerDivisionTruncatesTowardZeroAndRemainderKeepsDividendSign() {
        assertEquals(-2, integer(-7).Div(integer(3)).value)
        assertEquals(-2, integer(7).Div(integer(-3)).value)
        assertEquals(-1, integer(-7).Rem(integer(3)).value)
        assertEquals(1, integer(7).Rem(integer(-3)).value)
    }

    @Test fun integerZeroDivisionAndRemainderHaveLanguageDiagnostics() {
        fails("Integer division by zero") { integer(1).Div(integer(0)) }
        fails("Integer remainder by zero") { integer(1).Rem(integer(0)) }
    }

    @Test fun integerRealOverloadsReturnRealWithoutTruncation() {
        assertEquals(9.5, integer(7).Plus(real(2.5)).value)
        assertEquals(4.5, integer(7).Minus(real(2.5)).value)
        assertEquals(17.5, integer(7).Mult(real(2.5)).value)
        assertEquals(2.8, integer(7).Div(real(2.5)).value)
    }

    @Test fun realArithmeticSupportsBothNumericArgumentTypes() {
        val left = real(7.5)
        assertEquals(10.0, left.Plus(real(2.5)).value)
        assertEquals(9.5, left.Plus(integer(2)).value)
        assertEquals(5.0, left.Minus(real(2.5)).value)
        assertEquals(5.5, left.Minus(integer(2)).value)
        assertEquals(18.75, left.Mult(real(2.5)).value)
        assertEquals(15.0, left.Mult(integer(2)).value)
        assertEquals(3.0, left.Div(real(2.5)).value)
        assertEquals(3.75, left.Div(integer(2)).value)
        assertEquals(1.5, left.Rem(integer(2)).value)
        assertEquals(-7.5, left.UnaryMinus().value)
        assertEquals(7.5, left.value)
    }

    @Test fun realArithmeticUsesBinary64RoundingAndNonfiniteResults() {
        assertEquals(0.1 + 0.2, real(0.1).Plus(real(0.2)).value)
        assertEquals(Double.POSITIVE_INFINITY, real(1.0).Div(integer(0)).value)
        assertEquals(Double.POSITIVE_INFINITY, integer(1).Div(real(0.0)).value)
        assertTrue(real(0.0).Div(real(0.0)).value.isNaN())
        assertTrue(real(1.0).Rem(integer(0)).value.isNaN())
        assertEquals(Double.POSITIVE_INFINITY, real(Double.MAX_VALUE).Mult(integer(2)).value)
    }

    @Test fun realUnaryMinusPreservesSignedZero() {
        assertEquals((-0.0).toRawBits(), real(0.0).UnaryMinus().value.toRawBits())
        assertEquals(0.0.toRawBits(), real(-0.0).UnaryMinus().value.toRawBits())
    }

    @Test fun integerRelationsSupportIntegerAndRealArguments() {
        val value = integer(3)
        assertTrue(value.Less(integer(4)).value)
        assertTrue(value.Less(real(3.5)).value)
        assertTrue(value.LessEqual(integer(3)).value)
        assertTrue(value.LessEqual(real(3.0)).value)
        assertTrue(value.Greater(integer(2)).value)
        assertTrue(value.Greater(real(2.5)).value)
        assertTrue(value.GreaterEqual(integer(3)).value)
        assertTrue(value.GreaterEqual(real(3.0)).value)
        assertTrue(value.Equal(integer(3)).value)
        assertTrue(value.Equal(real(3.0)).value)
        assertFalse(value.Equal(real(3.5)).value)
    }

    @Test fun realRelationsSupportRealAndIntegerArguments() {
        val value = real(3.0)
        assertTrue(value.Less(real(4.0)).value)
        assertTrue(value.Less(integer(4)).value)
        assertTrue(value.LessEqual(real(3.0)).value)
        assertTrue(value.LessEqual(integer(3)).value)
        assertTrue(value.Greater(real(2.5)).value)
        assertTrue(value.Greater(integer(2)).value)
        assertTrue(value.GreaterEqual(real(3.0)).value)
        assertTrue(value.GreaterEqual(integer(3)).value)
        assertTrue(value.Equal(real(3.0)).value)
        assertTrue(value.Equal(integer(3)).value)
        assertFalse(value.Equal(integer(4)).value)
    }

    @Test fun realRelationsFollowIeeeNaNAndSignedZeroRules() {
        val nan = real(Double.NaN)
        assertFalse(nan.Less(real(1.0)).value)
        assertFalse(nan.LessEqual(integer(1)).value)
        assertFalse(nan.Greater(real(1.0)).value)
        assertFalse(nan.GreaterEqual(integer(1)).value)
        assertFalse(nan.Equal(real(Double.NaN)).value)
        assertTrue(real(-0.0).Equal(real(0.0)).value)
    }

    @Test fun booleanOperationsFollowTheirCompleteTruthTables() {
        for (left in listOf(false, true)) for (right in listOf(false, true)) {
            val receiver = OBoolean(left)
            val argument = OBoolean(right)
            assertEquals(left || right, receiver.Or(argument).value)
            assertEquals(left && right, receiver.And(argument).value)
            assertEquals(left xor right, receiver.Xor(argument).value)
            assertEquals(!left, receiver.Not().value)
            assertEquals(left, receiver.value)
        }
    }

    @Test fun numericConstantsAreFiniteBoxedAndPublicStaticFinal() {
        assertEquals(Int.MIN_VALUE, OInteger.Min.value)
        assertEquals(Int.MAX_VALUE, OInteger.Max.value)
        assertEquals(-Double.MAX_VALUE, OReal.Min.value)
        assertEquals(Double.MAX_VALUE, OReal.Max.value)
        assertEquals(Math.ulp(1.0), OReal.Epsilon.value)
        for ((type, names) in listOf(
            OInteger::class.java to listOf("Min", "Max"),
            OReal::class.java to listOf("Min", "Max", "Epsilon")
        )) for (name in names) {
            val field = type.getField(name)
            assertEquals(type, field.type)
            assertTrue(Modifier.isStatic(field.modifiers))
            assertTrue(Modifier.isFinal(field.modifiers))
        }
    }

    @Test fun boxedScalarsRemainSubclassableWithVirtualLibraryMethods() {
        val derived = object : OInteger(3) {
            override fun Plus(other: OInteger): OInteger = integer(99)
        }
        val base: OInteger = derived
        assertEquals(3, base.value)
        assertEquals(99, base.Plus(integer(1)).value)
    }

    @Test fun arraysUseOneBasedAccessAndSupportMutation() {
        val array = OArray(integer(2))
        val first = integer(10)
        array.set(integer(1), first)
        array.set(integer(2), OBoolean(true))
        assertEquals(2, array.Length().value)
        assertSame(first, array.get(integer(1)))
        assertTrue(assertIs<OBoolean>(array.get(integer(2))).value)
        array.set(integer(1), integer(20))
        assertEquals(20, assertIs<OInteger>(array.get(integer(1))).value)
    }

    @Test fun arrayBoundsRejectZeroNegativeAndPastTheEndIndices() {
        val array = OArray(integer(2))
        for (index in listOf(Int.MIN_VALUE, -1, 0, 3, Int.MAX_VALUE)) {
            fails("outside 1..2") { array.get(integer(index)) }
            fails("outside 1..2") { array.set(integer(index), integer(1)) }
        }
    }

    @Test fun readingAnUninitializedArrayElementIsAnExplicitRuntimeError() {
        val array = OArray(integer(2))
        array.set(integer(1), integer(7))
        fails("index 2 has not been initialized") { array.get(integer(2)) }
        fails("index 2 has not been initialized") { array.toList() }
    }

    @Test fun emptyArraysAndNegativeLengthsHaveDefinedBehavior() {
        assertEquals(0, OArray(integer(0)).Length().value)
        assertEquals("[]", OArray().toList().toString())
        fails("outside 1..0") { OArray().get(integer(1)) }
        fails("cannot be negative") { OArray(integer(-1)) }
    }

    @Test fun arraysRejectNullElementsAndNullIndicesAtTheRuntimeBoundary() {
        val array = OArray(integer(1))
        fails("cannot be null") { array.set(integer(1), null) }
        fails("cannot be null") { array.get(null) }
        fails("cannot be null") { OArray(null) }
    }

    @Test fun arrayToListCreatesAPersistentSnapshotInIndexOrder() {
        val array = OArray(integer(2))
        array.set(integer(1), integer(10))
        array.set(integer(2), integer(20))
        val snapshot = array.toList()
        array.set(integer(1), integer(99))
        assertEquals("[10, 20]", snapshot.toString())
        assertEquals(10, assertIs<OInteger>(snapshot.head()).value)
        assertEquals(20, assertIs<OInteger>(snapshot.tail().head()).value)
    }

    @Test fun listAppendReturnsANewListAndLeavesTheReceiverUnchanged() {
        val empty = OList()
        val one = empty.append(integer(1))
        val two = one.append(integer(2))
        assertEquals("[]", empty.toString())
        assertEquals("[1]", one.toString())
        assertEquals("[1, 2]", two.toString())
        assertNotSame(one, two)
    }

    @Test fun listHeadAndTailPreserveOrderAndReceiver() {
        val original = OList(integer(1)).append(integer(2)).append(integer(3))
        assertEquals(1, assertIs<OInteger>(original.head()).value)
        val tail = original.tail()
        assertEquals("[2, 3]", tail.toString())
        assertEquals("[1, 2, 3]", original.toString())
        assertEquals("[]", tail.tail().tail().toString())
        fails("empty List") { OList().head() }
        fails("empty List") { OList().tail() }
    }

    @Test fun repeatedElementListsRetainReferencesAndRejectNegativeCounts() {
        val element = OArray(integer(1))
        val repeated = OList(element, integer(2))
        assertSame(element, repeated.head())
        assertSame(element, repeated.tail().head())
        assertEquals("[]", OList(integer(1), integer(0)).toString())
        fails("cannot be negative") { OList(integer(1), integer(-1)) }
    }

    @Test fun listRejectsNullValuesAtTheRuntimeBoundary() {
        fails("cannot be null") { OList(null as OClass?) }
        fails("cannot be null") { OList().append(null) }
        fails("cannot be null") { OList(integer(1), null) }
    }

    @Test fun stringRepresentationsExposeValuesWithoutAddingSourceIoMethods() {
        assertEquals("42", integer(42).toString())
        assertEquals("1.5", real(1.5).toString())
        assertEquals("true", OBoolean(true).toString())
        assertEquals("[1, false]", OList(integer(1)).append(OBoolean(false)).toString())
        assertEquals("Array(length=2)", OArray(integer(2)).toString())
    }
}
