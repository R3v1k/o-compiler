package o.runtime;

/** IEEE 754 binary64 Real, using JVM floating-point arithmetic and cast conversions. */
public class OReal extends OAnyValue {
    /** Smallest finite signed value, largest finite value, and spacing above 1.0. */
    public static final OReal Min = new OReal(-Double.MAX_VALUE);
    public static final OReal Max = new OReal(Double.MAX_VALUE);
    public static final OReal Epsilon = new OReal(Math.ulp(1.0));

    public final double value;

    public OReal() {
        this(0.0);
    }

    public OReal(double value) {
        this.value = value;
    }

    public OReal(OReal value) {
        this(ORuntimeException.requireValue(value, "Real constructor argument").value);
    }

    public OReal(OInteger value) {
        this((double) ORuntimeException.requireValue(value, "Real constructor argument").value);
    }

    /** Finite fractions truncate toward zero; Java specifies saturation and NaN-to-zero. */
    public OInteger toInteger() {
        return new OInteger((int) value);
    }

    public OReal UnaryMinus() {
        return new OReal(-value);
    }

    public OReal Plus(OReal other) {
        return new OReal(value + other.value);
    }

    public OReal Plus(OInteger other) {
        return new OReal(value + other.value);
    }

    public OReal Minus(OReal other) {
        return new OReal(value - other.value);
    }

    public OReal Minus(OInteger other) {
        return new OReal(value - other.value);
    }

    public OReal Mult(OReal other) {
        return new OReal(value * other.value);
    }

    public OReal Mult(OInteger other) {
        return new OReal(value * other.value);
    }

    public OReal Div(OReal other) {
        return new OReal(value / other.value);
    }

    public OReal Div(OInteger other) {
        return new OReal(value / other.value);
    }

    public OReal Rem(OInteger other) {
        return new OReal(value % other.value);
    }

    public OBoolean Less(OReal other) {
        return new OBoolean(value < other.value);
    }

    public OBoolean Less(OInteger other) {
        return new OBoolean(value < other.value);
    }

    public OBoolean LessEqual(OReal other) {
        return new OBoolean(value <= other.value);
    }

    public OBoolean LessEqual(OInteger other) {
        return new OBoolean(value <= other.value);
    }

    public OBoolean Greater(OReal other) {
        return new OBoolean(value > other.value);
    }

    public OBoolean Greater(OInteger other) {
        return new OBoolean(value > other.value);
    }

    public OBoolean GreaterEqual(OReal other) {
        return new OBoolean(value >= other.value);
    }

    public OBoolean GreaterEqual(OInteger other) {
        return new OBoolean(value >= other.value);
    }

    public OBoolean Equal(OReal other) {
        return new OBoolean(value == other.value);
    }

    public OBoolean Equal(OInteger other) {
        return new OBoolean(value == other.value);
    }

    @Override
    public String toString() {
        return Double.toString(value);
    }
}
