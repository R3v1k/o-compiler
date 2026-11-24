package o.runtime;

/** A language runtime failure with a concise diagnostic suitable for the CLI. */
public class ORuntimeException extends RuntimeException {
    public ORuntimeException(String message) {
        super(message);
    }

    static <T> T requireValue(T value, String context) {
        if (value == null) {
            throw new ORuntimeException(context + " cannot be null");
        }
        return value;
    }
}
