package dev.relism.flash.ext.validation;

import dev.relism.flash.ext.serde.Check;
import dev.relism.flash.ext.serde.Codec;
import dev.relism.flash.ext.validation.ValidationException.Violation;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Hands each type a codec decodes to the one engine that checks it; a collection or an array goes
 * by its element, and an array reaches the engine as a list. A refusal's pointer names properties
 * as the codec does. Installed by {@link Validation#module}, and loaded only when flash-ext-serde is there.
 */
final class ValidationCheck implements Check {

    private final List<Validation> engines;

    ValidationCheck(List<Validation> engines) {
        this.engines = engines;
    }

    /** @throws IllegalStateException when two engines check the type, naming both */
    @Override
    public Consumer<Object> of(Type type, Codec codec) {
        Class<?> checked = element(type);
        Validation found = null;
        for (Validation engine : engines) {
            if (!engine.checks(checked)) continue;
            if (found != null) throw new IllegalStateException(found.getClass().getName() + " and "
                    + engine.getClass().getName() + " both check " + checked.getName() + ": a type is checked by one engine");
            found = engine;
        }
        if (found == null) return null;
        Validation engine = found;
        // Engines walk a collection element by element; an array is handed over as one.
        boolean array = type instanceof GenericArrayType || type instanceof Class<?> c && c.isArray();
        return value -> {
            try {
                engine.verify(array && value instanceof Object[] items ? Arrays.asList(items) : value);
            } catch (ValidationException invalid) {
                List<Violation> named = new ArrayList<>(invalid.violations().size());
                for (Violation violation : invalid.violations())
                    named.add(new Violation(wire(violation.pointer(), type, codec), violation.message()));
                throw new ValidationException(named);
            }
        };
    }

    static String wire(String pointer, Type type, Codec codec) {
        if (pointer.isEmpty()) return pointer;
        List<String> segments = new ArrayList<>();
        Type at = type;
        for (String escaped : pointer.substring(1).split("/", -1)) {
            String segment = escaped.replace("~1", "/").replace("~0", "~");
            Class<?> raw = raw(at);
            if (at instanceof GenericArrayType array) at = array.getGenericComponentType();
            else if (raw.isArray()) at = raw.getComponentType();
            else if (Collection.class.isAssignableFrom(raw)) at = argument(at, 0);
            else if (Map.class.isAssignableFrom(raw)) at = argument(at, 1);
            else {
                Field field = field(raw, segment);
                at = field == null ? Object.class : field.getGenericType();
                String name = field == null ? null : codec.wireName(field);
                if (name != null) segment = name;
            }
            segments.add(segment);
        }
        return Violation.pointer(segments);
    }

    private static Field field(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) if (field.getName().equals(name)) return field;
        }
        return null;
    }

    private static Type argument(Type type, int index) {
        return type instanceof ParameterizedType p ? p.getActualTypeArguments()[index] : Object.class;
    }

    private static Class<?> raw(Type type) {
        if (type instanceof ParameterizedType p && p.getRawType() instanceof Class<?> raw) return raw;
        return type instanceof Class<?> c ? c : Object.class;
    }

    /** What the values of {@code type} are checked as: {@code User} for a {@code List<User>} or a {@code User[]}. */
    private static Class<?> element(Type type) {
        if (type instanceof ParameterizedType p && p.getRawType() instanceof Class<?> raw)
            return Collection.class.isAssignableFrom(raw) ? element(p.getActualTypeArguments()[0]) : raw;
        if (type instanceof GenericArrayType array) return element(array.getGenericComponentType());
        if (type instanceof Class<?> c) return c.isArray() ? c.getComponentType() : c;
        return Object.class;
    }
}
