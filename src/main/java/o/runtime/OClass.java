package o.runtime;

/** Root of the nominal O runtime hierarchy. Runtime classes require only the JDK. */
public class OClass {
    public OClass() {}

    @Override
    public String toString() {
        return getClass().getSimpleName();
    }
}
