package com.optona.servicestream.core;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reflective access to application and JDK types the agent is not compiled against (servlet API, HTTP clients).
 * Methods are resolved through a public, accessible declaring type first, so module encapsulation and
 * package-private implementation classes are not a problem.
 */
final class Reflect {
    private Reflect() {}

    private static final ClassValue<Map<String, Method>> CACHE = new ClassValue<Map<String, Method>>() {
        @Override
        protected Map<String, Method> computeValue(Class<?> type) {
            return new ConcurrentHashMap<String, Method>();
        }
    };

    static Object call(Object target, String name, Object... args) throws Exception {
        Class<?> type = target.getClass();
        Map<String, Method> cache = CACHE.get(type);
        String key = name + '/' + args.length;
        Method cached = cache.get(key);
        if (cached != null) {
            try {
                return cached.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw unwrap(e);
            } catch (IllegalArgumentException e) {
                // An overload with the same arity: resolve again below.
            }
        }
        List<Method> open = new ArrayList<Method>();
        List<Method> closed = new ArrayList<Method>();
        collect(type, name, args, open, closed);
        for (Method m : open) {
            try {
                Object result = m.invoke(target, args);
                cache.put(key, m);
                return result;
            } catch (IllegalAccessException e) {
                closed.add(m);
            } catch (InvocationTargetException e) {
                cache.put(key, m);
                throw unwrap(e);
            }
        }
        for (Method m : closed) {
            try {
                m.setAccessible(true);
                Object result = m.invoke(target, args);
                cache.put(key, m);
                return result;
            } catch (InvocationTargetException e) {
                cache.put(key, m);
                throw unwrap(e);
            } catch (Exception e) {
                // not accessible: try the next one
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    /** Like {@link #call} but returns {@code null} when the method is missing or fails. */
    static Object quiet(Object target, String name, Object... args) {
        if (target == null) return null;
        try {
            return call(target, name, args);
        } catch (Throwable t) {
            return null;
        }
    }

    static String string(Object target, String name, Object... args) {
        Object value = quiet(target, name, args);
        return value == null ? null : value.toString();
    }

    static int integer(Object target, String name, int fallback) {
        Object value = quiet(target, name);
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    static boolean bool(Object target, String name) {
        return Boolean.TRUE.equals(quiet(target, name));
    }

    /** Reads a (possibly private, inherited) field; {@code null} when it cannot be read. */
    static Object field(Object target, String name) {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) {
                // look in the super class
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** Finds a super type (class or interface) of {@code start} by its fully qualified name. */
    static Class<?> superType(Class<?> start, String name) {
        for (Class<?> c : hierarchy(start)) {
            if (c.getName().equals(name)) return c;
        }
        return null;
    }

    static Class<?> load(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void collect(Class<?> type, String name, Object[] args, List<Method> open, List<Method> closed) {
        for (Class<?> c : hierarchy(type)) {
            boolean publicType = Modifier.isPublic(c.getModifiers());
            Method[] methods;
            try {
                methods = c.getDeclaredMethods();
            } catch (Throwable t) {
                continue;
            }
            for (Method m : methods) {
                if (!m.getName().equals(name) || m.isBridge() || !fits(m.getParameterTypes(), args)) continue;
                if (publicType && Modifier.isPublic(m.getModifiers())) open.add(m);
                else closed.add(m);
            }
        }
    }

    /** Interfaces first (they are the most likely to be accessible), then the classes from top to bottom. */
    private static Set<Class<?>> hierarchy(Class<?> type) {
        Set<Class<?>> interfaces = new LinkedHashSet<Class<?>>();
        List<Class<?>> classes = new ArrayList<Class<?>>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            classes.add(0, c);
            addInterfaces(c, interfaces);
        }
        Set<Class<?>> all = new LinkedHashSet<Class<?>>(interfaces);
        all.addAll(classes);
        return all;
    }

    private static void addInterfaces(Class<?> c, Set<Class<?>> out) {
        for (Class<?> i : c.getInterfaces()) {
            if (out.add(i)) addInterfaces(i, out);
        }
    }

    private static boolean fits(Class<?>[] params, Object[] args) {
        if (params.length != args.length) return false;
        for (int i = 0; i < params.length; i++) {
            Class<?> p = params[i];
            Object a = args[i];
            if (a == null) {
                if (p.isPrimitive()) return false;
            } else if (p.isPrimitive()) {
                if (!wrapper(p).isInstance(a)) return false;
            } else if (!p.isInstance(a)) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> wrapper(Class<?> primitive) {
        if (primitive == int.class) return Integer.class;
        if (primitive == long.class) return Long.class;
        if (primitive == boolean.class) return Boolean.class;
        if (primitive == byte.class) return Byte.class;
        if (primitive == char.class) return Character.class;
        if (primitive == short.class) return Short.class;
        if (primitive == double.class) return Double.class;
        return Float.class;
    }

    private static Exception unwrap(InvocationTargetException e) {
        Throwable cause = e.getCause();
        if (cause instanceof Exception) return (Exception) cause;
        if (cause instanceof Error) throw (Error) cause;
        return e;
    }
}
