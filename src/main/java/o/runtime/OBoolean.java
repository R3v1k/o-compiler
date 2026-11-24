package o.runtime;

/** Immutable boxed Boolean. Boolean method arguments are evaluated eagerly by O calls. */
public class OBoolean extends OAnyValue {
    public final boolean value;

    public OBoolean() {
        this(false);
    }

    public OBoolean(boolean value) {
        this.value = value;
    }

    public OBoolean(OBoolean value) {
        this(ORuntimeException.requireValue(value, "Boolean constructor argument").value);
    }

    public OInteger toInteger() {
        return new OInteger(value ? 1 : 0);
    }

    public OBoolean Not() {
        return new OBoolean(!value);
    }

    public OBoolean Or(OBoolean other) {
        return new OBoolean(value | other.value);
    }

    public OBoolean And(OBoolean other) {
        return new OBoolean(value & other.value);
    }

    public OBoolean Xor(OBoolean other) {
        return new OBoolean(value ^ other.value);
    }

    @Override
    public String toString() {
        return Boolean.toString(value);
    }
}
