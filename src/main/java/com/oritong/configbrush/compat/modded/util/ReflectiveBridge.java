package com.oritong.configbrush.compat.modded.util;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe cached reflection helper for pure soft-dependency mod adapters.
 * Guarantees zero compile-time coupling to optional tech mods and zero log spam
 * when an optional mod changes an internal method or field signature.
 */
public final class ReflectiveBridge {
    private static final Map<String, Optional<Class<?>>> CLASS_CACHE = new ConcurrentHashMap<>();
    private static final Map<MethodKey, Optional<Method>> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Map<FieldKey, Optional<Field>> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Map<MethodKey, Optional<Method>> DECLARED_METHOD_CACHE = new ConcurrentHashMap<>();

    private ReflectiveBridge() {
    }

    private record MethodKey(Class<?> owner, String name, Class<?>[] params) {
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MethodKey other)) return false;
            return owner.equals(other.owner) && name.equals(other.name) && Arrays.equals(params, other.params);
        }

        @Override
        public int hashCode() {
            int result = owner.hashCode();
            result = 31 * result + name.hashCode();
            result = 31 * result + Arrays.hashCode(params);
            return result;
        }
    }

    private record FieldKey(Class<?> owner, String name) {
    }

    public static Optional<Class<?>> findClass(String className) {
        if (className == null || className.isEmpty()) {
            return Optional.empty();
        }
        return CLASS_CACHE.computeIfAbsent(className, name -> {
            try {
                ClassLoader loader = ReflectiveBridge.class.getClassLoader();
                return Optional.of(Class.forName(name, false, loader));
            } catch (Throwable ignored) {
                return Optional.empty();
            }
        });
    }

    public static Optional<Class<?>> findFirstClass(String... classNames) {
        for (String name : classNames) {
            Optional<Class<?>> found = findClass(name);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    public static boolean isInstance(@Nullable Object target, String className) {
        if (target == null) {
            return false;
        }
        return findClass(className).map(cls -> cls.isInstance(target)).orElse(false);
    }

    public static boolean isInstance(@Nullable Object target, @Nullable Class<?> type) {
        return target != null && type != null && type.isInstance(target);
    }

    public static Optional<Method> findMethod(Class<?> owner, String name, Class<?>... params) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        MethodKey key = new MethodKey(owner, name, params);
        return METHOD_CACHE.computeIfAbsent(key, k -> {
            try {
                Method method = k.owner().getMethod(k.name(), k.params());
                method.setAccessible(true);
                return Optional.of(method);
            } catch (Throwable ignored) {
                return findDeclaredMethodHierarchy(k.owner(), k.name(), k.params());
            }
        });
    }

    public static Optional<Method> findDeclaredMethod(Class<?> owner, String name, Class<?>... params) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        MethodKey key = new MethodKey(owner, name, params);
        return DECLARED_METHOD_CACHE.computeIfAbsent(key, k -> findDeclaredMethodHierarchy(k.owner(), k.name(), k.params()));
    }

    private static Optional<Method> findDeclaredMethodHierarchy(Class<?> owner, String name, Class<?>[] params) {
        Class<?> cursor = owner;
        while (cursor != null && cursor != Object.class) {
            try {
                Method method = cursor.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return Optional.of(method);
            } catch (NoSuchMethodException ignored) {
                cursor = cursor.getSuperclass();
            } catch (Throwable ignored) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * Finds a method by name and arity when parameter types are optional-mod classes.
     */
    public static Optional<Method> findMethodByNameAndArity(Class<?> owner, String name, int argCount) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        try {
            for (Method m : owner.getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == argCount) {
                    m.setAccessible(true);
                    return Optional.of(m);
                }
            }
            Class<?> cursor = owner;
            while (cursor != null && cursor != Object.class) {
                for (Method m : cursor.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterCount() == argCount) {
                        m.setAccessible(true);
                        return Optional.of(m);
                    }
                }
                cursor = cursor.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }

    public static Optional<Object> invoke(@Nullable Object target, String methodName) {
        if (target == null) {
            return Optional.empty();
        }
        return findMethod(target.getClass(), methodName).flatMap(m -> invokeMethod(m, target));
    }

    public static Optional<Object> invoke(@Nullable Object target, String methodName, Class<?>[] paramTypes, Object... args) {
        if (target == null) {
            return Optional.empty();
        }
        return findMethod(target.getClass(), methodName, paramTypes).flatMap(m -> invokeMethod(m, target, args));
    }

    public static Optional<Object> invokeAny(@Nullable Object target, String methodName, Object... args) {
        if (target == null) {
            return Optional.empty();
        }
        return findMethodByNameAndArity(target.getClass(), methodName, args.length)
            .flatMap(m -> invokeMethod(m, target, args));
    }

    public static Optional<Object> invokeMethod(@Nullable Method method, @Nullable Object target, Object... args) {
        if (method == null) {
            return Optional.empty();
        }
        if (target == null && !Modifier.isStatic(method.getModifiers())) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(method.invoke(target, args));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    public static Optional<Object> invokeStatic(String className, String methodName, Class<?>[] paramTypes, Object... args) {
        return findClass(className)
            .flatMap(cls -> findMethod(cls, methodName, paramTypes))
            .flatMap(m -> invokeMethod(m, null, args));
    }

    public static Optional<Field> findField(Class<?> owner, String fieldName) {
        if (owner == null || fieldName == null) {
            return Optional.empty();
        }
        FieldKey key = new FieldKey(owner, fieldName);
        return FIELD_CACHE.computeIfAbsent(key, k -> {
            Class<?> cursor = k.owner();
            while (cursor != null && cursor != Object.class) {
                try {
                    Field field = cursor.getDeclaredField(k.name());
                    field.setAccessible(true);
                    return Optional.of(field);
                } catch (NoSuchFieldException ignored) {
                    cursor = cursor.getSuperclass();
                } catch (Throwable ignored) {
                    return Optional.empty();
                }
            }
            return Optional.empty();
        });
    }

    public static Optional<Object> getField(@Nullable Object target, String fieldName) {
        if (target == null) {
            return Optional.empty();
        }
        return findField(target.getClass(), fieldName).flatMap(field -> {
            try {
                return Optional.ofNullable(field.get(target));
            } catch (Throwable ignored) {
                return Optional.empty();
            }
        });
    }

    public static Optional<Object> getField(@Nullable Object target, Field field) {
        if (target == null || field == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(field.get(target));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    public static boolean setField(@Nullable Object target, String fieldName, @Nullable Object value) {
        if (target == null) {
            return false;
        }
        Optional<Field> fieldOpt = findField(target.getClass(), fieldName);
        if (fieldOpt.isEmpty()) {
            return false;
        }
        try {
            Field field = fieldOpt.get();
            if (Modifier.isFinal(field.getModifiers())) {
                return false;
            }
            field.set(target, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Optional<Object> getStaticField(String className, String fieldName) {
        return findClass(className)
            .flatMap(cls -> findField(cls, fieldName))
            .flatMap(field -> {
                try {
                    return Optional.ofNullable(field.get(null));
                } catch (Throwable ignored) {
                    return Optional.empty();
                }
            });
    }

    public static Optional<Object> findEnumConstant(Class<?> enumClass, String name) {
        if (enumClass == null || !enumClass.isEnum() || name == null) {
            return Optional.empty();
        }
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) {
            return Optional.empty();
        }
        for (Object constant : constants) {
            if (constant instanceof Enum<?> e) {
                if (e.name().equals(name) || e.name().equalsIgnoreCase(name)) {
                    return Optional.of(e);
                }
            }
        }
        String normalized = name.toUpperCase(Locale.ROOT);
        for (Object constant : constants) {
            if (constant instanceof Enum<?> e && e.name().toUpperCase(Locale.ROOT).equals(normalized)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    public static Optional<Object> findEnumByOrdinal(Class<?> enumClass, int ordinal) {
        if (enumClass == null || !enumClass.isEnum()) {
            return Optional.empty();
        }
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null || ordinal < 0 || ordinal >= constants.length) {
            return Optional.empty();
        }
        return Optional.of(constants[ordinal]);
    }

    public static boolean asBoolean(@Nullable Object value, boolean fallback) {
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        return fallback;
    }

    public static int asInt(@Nullable Object value, int fallback) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static long asLong(@Nullable Object value, long fallback) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    @Nullable
    public static Direction parseDirection(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        return Direction.byName(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns a single-count copy of an ItemStack for virtual filter payloads.
     */
    public static ItemStack stripToGhost(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        return stack.copyWithCount(1);
    }

    public static @Nullable ResourceLocation itemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    public static ItemStack stackFromId(@Nullable ResourceLocation id, int count) {
        if (id == null || count <= 0 || !BuiltInRegistries.ITEM.containsKey(id)) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.get(id);
        return new ItemStack(item, Math.max(1, count));
    }

    /**
     * Reads a BlockEntity's serialized NBT to inspect whitelisted scalar config flags.
     */
    public static Optional<CompoundTag> readConfigViewNbt(BlockEntity be) {
        try {
            return Optional.of(be.saveWithoutMetadata());
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    public static Optional<CompoundTag> readConfigViewNbt(BlockEntity be, Object unusedRegistries) {
        return readConfigViewNbt(be);
    }

    public static void writeConfigDeltaNbt(BlockEntity be, CompoundTag patch) {
        try {
            CompoundTag merged = be.saveWithoutMetadata();
            for (String key : patch.getAllKeys()) {
                merged.put(key, patch.get(key).copy());
            }
            be.load(merged);
            be.setChanged();
        } catch (Throwable ignored) {
        }
    }

    public static void writeConfigDeltaNbt(BlockEntity be, CompoundTag patch, Object unusedRegistries) {
        writeConfigDeltaNbt(be, patch);
    }
}
