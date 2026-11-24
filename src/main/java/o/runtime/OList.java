package o.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persistent list of references; append and tail leave their receiver unchanged. */
public class OList extends OAnyRef {
    private final List<OClass> elements;

    public OList() {
        elements = Collections.emptyList();
    }

    public OList(OClass value) {
        elements = Collections.singletonList(ORuntimeException.requireValue(value, "List element"));
    }

    public OList(OClass value, OInteger count) {
        OClass item = ORuntimeException.requireValue(value, "List element");
        int size = ORuntimeException.requireValue(count, "List count").value;
        if (size < 0) {
            throw new ORuntimeException("List count cannot be negative: " + size);
        }
        elements = Collections.nCopies(size, item);
    }

    private OList(List<OClass> elements) {
        this.elements = Collections.unmodifiableList(new ArrayList<>(elements));
    }

    static OList copyOf(OClass[] values) {
        List<OClass> snapshot = new ArrayList<>(values.length);
        for (OClass value : values) {
            snapshot.add(ORuntimeException.requireValue(value, "List element"));
        }
        return new OList(snapshot);
    }

    public OList append(OClass value) {
        OClass item = ORuntimeException.requireValue(value, "List element");
        List<OClass> result = new ArrayList<>(elements.size() + 1);
        result.addAll(elements);
        result.add(item);
        return new OList(result);
    }

    public OClass head() {
        if (elements.isEmpty()) {
            throw new ORuntimeException("Cannot read the head of an empty List");
        }
        return elements.get(0);
    }

    public OList tail() {
        if (elements.isEmpty()) {
            throw new ORuntimeException("Cannot read the tail of an empty List");
        }
        return new OList(elements.subList(1, elements.size()));
    }

    @Override
    public String toString() {
        return elements.toString();
    }
}
