package o.runtime;

/** Signed 32-bit Integer. Arithmetic wraps as on the JVM; division truncates toward zero. */
public class OInteger extends OAnyValue {
    public static final OInteger Min = new OInteger(Integer.MIN_VALUE);
    public static final OInteger Max = new OInteger(Integer.MAX_VALUE);

    public final int value;

    public OInteger() {
        this(0);
    }

    public OInteger(int value) {
        this.value = value;
    }

    public OInteger(OInteger value) {
        this(ORuntimeException.requireValue(value, "Integer constructor argument").value);
    }

    /** Java casts truncate finite fractions, saturate infinities/out-of-range values, and map NaN to zero. */
    public OInteger(OReal value) {
        this((int) ORuntimeException.requireValue(value, "Integer constructor argument").value);
    }

    public OReal toReal() {
        return new OReal((double) value);
    }

    public OBoolean toBoolean() {
        return new OBoolean(value != 0);
    }

    public OInteger UnaryMinus() {
        return new OInteger(-value);
    }

    public OInteger Plus(OInteger other) {
        return new OInteger(value + other.value);
    }

    public OReal Plus(OReal other) {
        return new OReal(value + other.value);
    }

    public OInteger Minus(OInteger other) {
        return new OInteger(value - other.value);
    }

    public OReal Minus(OReal other) {
        return new OReal(value - other.value);
    }

    public OInteger Mult(OInteger other) {
        return new OInteger(value * other.value);
    }

    public OReal Mult(OReal other) {
        return new OReal(value * other.value);
    }

    public OInteger Div(OInteger other) {
        if (other.value == 0) {
            throw new ORuntimeException("Integer division by zero");
        }
        return new OInteger(value / other.value);
    }

    public OReal Div(OReal other) {
        return new OReal(value / other.value);
    }

    public OInteger Rem(OInteger other) {
        if (other.value == 0) {
            throw new ORuntimeException("Integer remainder by zero");
        }
        return new OInteger(value % other.value);
    }

    public OBoolean Less(OInteger other) {
        return new OBoolean(value < other.value);
    }

    public OBoolean Less(OReal other) {
        return new OBoolean(value < other.value);
    }

    public OBoolean LessEqual(OInteger other) {
        return new OBoolean(value <= other.value);
    }

    public OBoolean LessEqual(OReal other) {
        return new OBoolean(value <= other.value);
    }

    public OBoolean Greater(OInteger other) {
        return new OBoolean(value > other.value);
    }

    public OBoolean Greater(OReal other) {
        return new OBoolean(value > other.value);
    }

    public OBoolean GreaterEqual(OInteger other) {
        return new OBoolean(value >= other.value);
    }

    public OBoolean GreaterEqual(OReal other) {
        return new OBoolean(value >= other.value);
    }

    public OBoolean Equal(OInteger other) {
        return new OBoolean(value == other.value);
    }

    public OBoolean Equal(OReal other) {
        return new OBoolean(value == other.value);
    }

    @Override
    public String toString() {
        return Integer.toString(value);
    }
}
