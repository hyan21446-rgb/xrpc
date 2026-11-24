package com.xrpc.core.generic;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * POJO &harr; generic representation (Map with a "class" marker). Used only on
 * calls carrying the {@code xrpc.generic} attachment; ordinary calls are
 * untouched. Supports no-arg-constructed beans, nested beans, Lists and arrays;
 * generic type-erasure reconstruction is deliberately out of scope.
 */
public final class PojoGeneralizer {

    public static final String CLASS_KEY = "class";

    private PojoGeneralizer() {
    }

    /** Turn generic arguments into values matching the target method signature. */
    public static Object[] ungeneralize(Object[] args, Class<?>[] types) {
        if (args == null) {
            return new Object[0];
        }
        Object[] result = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            result[i] = toPojo(args[i], i < types.length ? types[i] : Object.class);
        }
        return result;
    }

    /** Turn a provider result into a class-free generic representation. */
    public static Object generalize(Object value) {
        if (value == null || isScalar(value)) {
            return value;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> list = new ArrayList<>(collection.size());
            collection.forEach(item -> list.add(generalize(item)));
            return list;
        }
        if (value.getClass().isArray()) {
            int len = Array.getLength(value);
            List<Object> list = new ArrayList<>(len);
            for (int i = 0; i < len; i++) {
                list.add(generalize(Array.get(value, i)));
            }
            return list;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> generic = new LinkedHashMap<>();
            map.forEach((k, v) -> generic.put(String.valueOf(k), generalize(v)));
            return generic;
        }
        Map<String, Object> generic = new LinkedHashMap<>();
        generic.put(CLASS_KEY, value.getClass().getName());
        for (Field field : allFields(value.getClass())) {
            try {
                field.setAccessible(true);
                generic.put(field.getName(), generalize(field.get(value)));
            } catch (IllegalAccessException ignored) {
                // skip unreadable fields
            }
        }
        return generic;
    }

    private static Object toPojo(Object value, Class<?> type) {
        if (value == null || type == null || type.isInstance(value)) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Object declared = map.get(CLASS_KEY);
            Class<?> target = type;
            if (declared instanceof String className && !className.equals(type.getName())) {
                try {
                    Class<?> resolved = Class.forName(className, false,
                            PojoGeneralizer.class.getClassLoader());
                    if (type.isAssignableFrom(resolved)) {
                        target = resolved;
                    }
                } catch (ClassNotFoundException ignored) {
                    // consumer's concrete class is absent; use the method signature
                }
            }
            try {
                Object bean = target.getDeclaredConstructor().newInstance();
                for (Field field : allFields(target)) {
                    if (!map.containsKey(field.getName())) {
                        continue;
                    }
                    field.setAccessible(true);
                    field.set(bean, toPojo(map.get(field.getName()), field.getType()));
                }
                return bean;
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException("cannot generalize argument into " + target, e);
            }
        }
        if (value instanceof Collection<?> collection) {
            if (type.isArray()) {
                Class<?> component = type.getComponentType();
                Object array = Array.newInstance(component, collection.size());
                int i = 0;
                for (Object item : collection) {
                    Array.set(array, i++, toPojo(item, component));
                }
                return array;
            }
            List<Object> list = new ArrayList<>();
            collection.forEach(item -> list.add(toPojo(item, Object.class)));
            return list;
        }
        return value;
    }

    private static List<Field> allFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) {
                    fields.add(f);
                }
            }
        }
        return fields;
    }

    private static boolean isScalar(Object value) {
        return value instanceof CharSequence || value instanceof Number
                || value instanceof Boolean || value instanceof Character
                || value instanceof Enum<?> || value instanceof java.util.Date;
    }
}
