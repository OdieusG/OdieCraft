package io.github.odieusg.odiecraft.spigot;

import org.bukkit.Bukkit;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Reaches Minecraft's own classes on Spigot by their Mojang names. Spigot renames Minecraft's classes and
 * keeps methods and fields obfuscated on 1.21.x, differently in every version; spigot-names.properties
 * (made by tools/spigot_names.py from Mojang's and Spigot's mappings) holds the run-time names of the few
 * members OdieCraft uses. From 26.1 Minecraft ships unobfuscated and the Mojang names are used as they are.
 */
public final class SpigotNms {
    private static final Properties NAMES = new Properties();
    /** The Minecraft version, e.g. 1.21.1 (Paper 26.x reports "26.4.1.build.94-beta"). */
    static final String VERSION = minecraftVersion(Bukkit.getBukkitVersion());
    /**
     * True where the server's Minecraft classes have Mojang's names: Paper and its forks (the jar tells Paper not
     * to remap it), and Spigot from 26.1. Then the names are used as they are.
     */
    private static final boolean MOJANG_NAMES = exists("net.minecraft.world.level.block.entity.BlockEntity");

    static {
        try (InputStream in = SpigotNms.class.getClassLoader().getResourceAsStream("odiecraft/spigot-names.properties")) {
            if (in != null) {
                NAMES.load(in);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("OdieCraft's Spigot name list could not be read", exception);
        }
    }

    private SpigotNms() {
    }

    private static String minecraftVersion(String bukkitVersion) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("^\\d+(\\.\\d+)*").matcher(bukkitVersion);
        return matcher.find() ? matcher.group() : bukkitVersion.split("-")[0];
    }

    private static boolean exists(String className) {
        try {
            Class.forName(className, false, SpigotNms.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException exception) {
            return false;
        }
    }

    private static String name(String key, String fallback) {
        return MOJANG_NAMES ? fallback : NAMES.getProperty(VERSION + key, fallback);
    }

    /** A Minecraft class by its Mojang name. */
    public static Class<?> forName(String mojangName) throws ClassNotFoundException {
        return Class.forName(name("|class|" + mojangName, mojangName));
    }

    /** A CraftBukkit class, e.g. "inventory.CraftItemStack" (Spigot keeps CraftBukkit in a versioned package). */
    public static Class<?> craft(String relative) throws ClassNotFoundException {
        return Class.forName(Bukkit.getServer().getClass().getPackage().getName() + "." + relative);
    }

    /** A public method by its Mojang name. */
    public static Method method(Class<?> type, String name, Class<?>... parameters) throws NoSuchMethodException {
        StringJoiner signature = new StringJoiner(",", "(", ")");
        for (Class<?> parameter : parameters) {
            signature.add(parameter.getName());
        }
        String runtime = lookup(type, "#" + name + signature);
        return type.getMethod(runtime == null ? name : runtime, parameters);
    }

    /** A field by its Mojang name, public or not, declared on the class or a superclass. */
    public static Field field(Class<?> type, String name) throws NoSuchFieldException {
        String runtime = lookup(type, "#" + name);
        String wanted = runtime == null ? name : runtime;
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getName().equals(wanted)) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    /** The run-time name of a member, looked up on the class, its superclasses and interfaces. */
    private static String lookup(Class<?> type, String member) {
        if (MOJANG_NAMES) {
            return null;
        }
        Deque<Class<?>> queue = new ArrayDeque<>();
        Set<Class<?>> seen = new HashSet<>();
        queue.add(type);
        while (!queue.isEmpty()) {
            Class<?> c = queue.poll();
            if (!seen.add(c)) {
                continue;
            }
            String found = NAMES.getProperty(VERSION + "|" + c.getName() + member);
            if (found != null) {
                return found;
            }
            if (c.getSuperclass() != null) {
                queue.add(c.getSuperclass());
            }
            queue.addAll(java.util.List.of(c.getInterfaces()));
        }
        return null;
    }

    /** The Minecraft object behind a Bukkit one (CraftEntity, CraftItemStack, ...). */
    public static Object handle(Object bukkit) {
        try {
            return bukkit.getClass().getMethod("getHandle").invoke(bukkit);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("No Minecraft object behind " + bukkit, exception);
        }
    }
}
