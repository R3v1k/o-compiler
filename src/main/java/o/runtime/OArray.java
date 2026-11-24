package o.runtime;

/** Mutable, one-based array. The compiler checks element types before erasure to OClass. */
public class OArray extends OAnyRef {
    private final OClass[] elements;

    /** Empty base initialization is available to generated subclasses. */
    public OArray() {
        this(new OInteger(0));
    }

    public OArray(OInteger length) {
        int size = ORuntimeException.requireValue(length, "Array length").value;
        if (size < 0) {
            throw new ORuntimeException("Array length cannot be negative: " + size);
        }
        elements = new OClass[size];
    }

    public OInteger Length() {
        return new OInteger(elements.length);
    }

    public OClass get(OInteger index) {
        int offset = offset(index);
        OClass value = elements[offset];
        if (value == null) {
            throw new ORuntimeException("Array element at index " + index.value + " has not been initialized");
        }
        return value;
    }

    public void set(OInteger index, OClass value) {
        elements[offset(index)] = ORuntimeException.requireValue(value, "Array element");
    }

    /** Convert a fully initialized array to a persistent snapshot of its references. */
    public OList toList() {
        for (int index = 0; index < elements.length; index++) {
            if (elements[index] == null) {
                throw new ORuntimeException("Array element at index " + (index + 1) + " has not been initialized");
            }
        }
        return OList.copyOf(elements);
    }

    private int offset(OInteger index) {
        int value = ORuntimeException.requireValue(index, "Array index").value;
        if (value < 1 || value > elements.length) {
            throw new ORuntimeException("Array index " + value + " is outside 1.." + elements.length);
        }
        return value - 1;
    }

    @Override
    public String toString() {
        return "Array(length=" + elements.length + ")";
    }
}
