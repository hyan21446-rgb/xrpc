package com.xrpc.api.spi;

import com.xrpc.api.annotation.SPI;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal extension loader: JDK {@link ServiceLoader} + name index + per-type
 * cache. Extension names come from {@code @SPI} on the implementation class,
 * or are derived from the class name with the interface simple-name suffix
 * stripped ({@code HessianSerialization} + {@code Serialization} -> "hessian").
 *
 * <p>Implementations are cached as singletons: they MUST be stateless or
 * thread-safe. Deliberately no IOC/AOP/adaptive bytecode generation - the
 * simplified-loader decision is ADR D3 of the design spec.
 */
public final class ExtensionLoader {

    private static final ConcurrentHashMap<Class<?>, Map<String, Object>> CACHE = new ConcurrentHashMap<>();

    private ExtensionLoader() {
    }

    /** Resolve by explicit name; empty/null falls back to the interface's {@code @SPI} default. */
    @SuppressWarnings("unchecked")
    public static <T> T get(Class<T> type, String name) {
        Map<String, Object> indexed = CACHE.computeIfAbsent(type, ExtensionLoader::loadAll);
        String target = (name == null || name.isEmpty()) ? defaultName(type) : name;
        Object impl = indexed.get(target);
        if (impl == null) {
            throw new IllegalStateException("no " + type.getSimpleName()
                    + " extension named '" + target + "' (found: " + indexed.keySet() + ")");
        }
        return (T) impl;
    }

    public static <T> T getDefault(Class<T> type) {
        return get(type, null);
    }

    /** All implementations of an SPI (e.g. to build a serdeId -> Serialization index). */
    public static <T> List<T> all(Class<T> type) {
        Map<String, Object> indexed = CACHE.computeIfAbsent(type, ExtensionLoader::loadAll);
        return indexed.values().stream().map(o -> (T) o).toList();
    }

    private static Map<String, Object> loadAll(Class<?> type) {
        Map<String, Object> indexed = new LinkedHashMap<>();
        ServiceLoader<?> loader = ServiceLoader.load(type, ExtensionLoader.class.getClassLoader());
        for (Object impl : loader) {
            indexed.putIfAbsent(nameOf(type, impl.getClass()), impl);
        }
        return indexed;
    }

    private static String nameOf(Class<?> type, Class<?> impl) {
        SPI declared = impl.getAnnotation(SPI.class);
        if (declared != null && !declared.value().isEmpty()) {
            return declared.value();
        }
        String simple = impl.getSimpleName();
        String suffix = type.getSimpleName();
        String stripped = simple.endsWith(suffix) ? simple.substring(0, simple.length() - suffix.length()) : simple;
        if (stripped.isEmpty()) {
            stripped = simple;
        }
        return Character.toLowerCase(stripped.charAt(0)) + stripped.substring(1);
    }

    private static <T> String defaultName(Class<T> type) {
        SPI spi = type.getAnnotation(SPI.class);
        if (spi == null || spi.value().isEmpty()) {
            throw new IllegalStateException(type.getName() + " is not an @SPI extension point");
        }
        return spi.value();
    }
}
