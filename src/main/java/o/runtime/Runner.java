package o.runtime;

import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;

/** Standalone entry point shipped with generated programs; no compiler dependencies. */
public final class Runner {
    private Runner() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Construct the selected O class and optionally call a method to observe its result. */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0) {
                throw new IllegalArgumentException("Usage: o.runtime.Runner <Class> [--arg=value] " +
                    "[--method=name] [--method-arg=value]");
            }
            String entry = args[0];
            if (entry.isEmpty() || !entry.codePoints().allMatch(c -> Character.isLetterOrDigit(c) || c == '_')) {
                throw new IllegalArgumentException("Invalid entry class name '" + entry + "'");
            }
            String methodName = null;
            ArrayList<Object> constructorArgs = new ArrayList<>();
            ArrayList<Object> methodArgs = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                if (arg.startsWith("--arg=")) constructorArgs.add(parseValue(arg.substring(6)));
                else if (arg.startsWith("--method-arg=")) methodArgs.add(parseValue(arg.substring(13)));
                else if (arg.startsWith("--method=") && methodName == null) methodName = arg.substring(9);
                else throw new IllegalArgumentException("Unknown or repeated runner option '" + arg + "'");
            }
            if (methodName == null && !methodArgs.isEmpty()) {
                throw new IllegalArgumentException("--method-arg requires --method");
            }
            Class<?> entryClass = Class.forName("o.generated." + entry);
            Constructor<?> constructor = (Constructor<?>) select(
                Arrays.asList(entryClass.getConstructors()), constructorArgs.toArray(), "constructor " + entry);
            Object instance = constructor.newInstance(constructorArgs.toArray());
            if (methodName != null) {
                ArrayList<Executable> candidates = new ArrayList<>();
                for (Method method : entryClass.getMethods()) {
                    if (Modifier.isStatic(method.getModifiers()) || method.isBridge() || method.isSynthetic()) continue;
                    if (method.getDeclaringClass() == Object.class) continue;
                    if (method.getReturnType() != void.class && !OClass.class.isAssignableFrom(method.getReturnType())) continue;
                    String sourceName = method.getName().split("\\$", 2)[0];
                    if (sourceName.equals(methodName)) candidates.add(method);
                }
                Method method = (Method) select(candidates, methodArgs.toArray(), "method " + methodName);
                Object result = method.invoke(instance, methodArgs.toArray());
                if (method.getReturnType() != void.class) out.println(result);
            }
            return 0;
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            err.println("Runtime error: " + cause.getClass().getSimpleName() +
                (cause.getMessage() == null ? "" : ": " + cause.getMessage()));
            for (StackTraceElement frame : cause.getStackTrace()) {
                if (frame.getClassName().startsWith("o.generated.")) {
                    err.println("  at " + frame);
                }
            }
            return 1;
        } catch (ClassNotFoundException failure) {
            err.println("Runtime error: unknown compiled entry class '" + args[0] + "'");
            return 1;
        } catch (ReflectiveOperationException | IllegalArgumentException | LinkageError failure) {
            err.println("Runtime error: " + failure.getMessage());
            return 1;
        }
    }

    private static Executable select(java.util.List<? extends Executable> candidates, Object[] args, String label) {
        ArrayList<Executable> applicable = new ArrayList<>();
        for (Executable candidate : candidates) {
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length != args.length) continue;
            boolean matches = true;
            for (int i = 0; i < params.length; i++) {
                if (!params[i].isInstance(args[i])) { matches = false; break; }
            }
            if (matches) applicable.add(candidate);
        }
        ArrayList<Executable> best = new ArrayList<>();
        for (Executable candidate : applicable) {
            boolean dominated = false;
            for (Executable other : applicable) {
                if (other == candidate) continue;
                Class<?>[] wider = candidate.getParameterTypes();
                Class<?>[] narrower = other.getParameterTypes();
                boolean moreSpecific = false;
                boolean allCompatible = true;
                for (int i = 0; i < wider.length; i++) {
                    if (!wider[i].isAssignableFrom(narrower[i])) { allCompatible = false; break; }
                    if (wider[i] != narrower[i]) moreSpecific = true;
                }
                // Covariant overrides may be exposed together by reflection.
                if (allCompatible && !moreSpecific && candidate instanceof Method && other instanceof Method) {
                    Method a = (Method) candidate;
                    Method b = (Method) other;
                    moreSpecific = a.getReturnType() != b.getReturnType() &&
                        a.getReturnType().isAssignableFrom(b.getReturnType());
                }
                if (allCompatible && moreSpecific) { dominated = true; break; }
            }
            if (!dominated) best.add(candidate);
        }
        if (best.size() != 1) {
            throw new IllegalArgumentException(label + (best.isEmpty() ? " has no matching overload" : " is ambiguous") +
                " for " + args.length + " argument(s); use Integer:, Real:, or Boolean: prefixes when needed");
        }
        return best.get(0);
    }

    private static Object parseValue(String text) {
        String type = null;
        String value = text;
        int colon = text.indexOf(':');
        if (colon >= 0) {
            type = text.substring(0, colon);
            value = text.substring(colon + 1);
        }
        try {
            if ("Boolean".equals(type) || (type == null && (value.equals("true") || value.equals("false")))) {
                if (!value.equals("true") && !value.equals("false")) throw new IllegalArgumentException("Expected true or false");
                return new OBoolean(value.equals("true"));
            }
            if ("Real".equals(type) || (type == null && (value.contains(".") || value.contains("e") || value.contains("E")))) {
                return new OReal(Double.parseDouble(value));
            }
            if ("Integer".equals(type) || type == null) return new OInteger(Integer.parseInt(value));
            throw new IllegalArgumentException("Unsupported argument type '" + type + "'");
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Invalid numeric argument '" + text + "'");
        }
    }
}
