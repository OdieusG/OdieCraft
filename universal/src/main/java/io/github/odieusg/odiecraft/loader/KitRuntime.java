package io.github.odieusg.odiecraft.loader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * The one OdieCraft jar carries every Minecraft version's build of the mods, each under its own package
 * (io.github.odieusg.odiecraft.nodes.&lt;build&gt;). This picks the build for the running loader and Minecraft
 * version, and starts the mods and mixins from it. It uses no Minecraft or loader classes directly, so it
 * runs unchanged on every loader and version.
 */
public final class KitRuntime {
    public static final String MIXIN_PACKAGE = "io.github.odieusg.odiecraft.mixins";
    private static Properties node;
    private static String loader;
    private static String minecraftVersion;

    private KitRuntime() {
    }

    /** fabric, neoforge or forge, from which loader's classes are present. */
    public static synchronized String loader() {
        if (loader == null) {
            if (present("net.fabricmc.loader.api.FabricLoader")) {
                loader = "fabric";
            } else if (present("net.neoforged.fml.loading.FMLLoader")) {
                loader = "neoforge";
            } else if (present("net.minecraftforge.fml.loading.FMLLoader")) {
                loader = "forge";
            } else {
                throw new IllegalStateException("OdieCraft found no Fabric, NeoForge or Forge loader");
            }
        }
        return loader;
    }

    /** The running Minecraft version, asked of the loader. */
    public static synchronized String minecraftVersion() {
        if (minecraftVersion == null) {
            try {
                minecraftVersion = switch (loader()) {
                    case "fabric" -> {
                        // Through Fabric's public interfaces (its implementation classes aren't public).
                        Object fabric = call(api("net.fabricmc.loader.api.FabricLoader"), null, "getInstance");
                        Object container = ((java.util.Optional<?>) call(api("net.fabricmc.loader.api.FabricLoader"), fabric,
                                "getModContainer", "minecraft")).orElseThrow();
                        Object metadata = call(api("net.fabricmc.loader.api.ModContainer"), container, "getMetadata");
                        Object version = call(api("net.fabricmc.loader.api.metadata.ModMetadata"), metadata, "getVersion");
                        yield (String) call(api("net.fabricmc.loader.api.Version"), version, "getFriendlyString");
                    }
                    case "neoforge" -> {
                        Class<?> fml = Class.forName("net.neoforged.fml.loading.FMLLoader");
                        Object info;
                        try {
                            info = call(fml, null, "versionInfo"); // NeoForge for 1.21.x
                        } catch (NoSuchMethodException newer) {
                            Object current = call(fml, null, "getCurrent"); // NeoForge for 26.x
                            info = call(current.getClass(), current, "getVersionInfo");
                        }
                        yield (String) call(info.getClass(), info, "mcVersion");
                    }
                    default -> {
                        Object info = call(Class.forName("net.minecraftforge.fml.loading.FMLLoader"), null, "versionInfo");
                        yield (String) call(info.getClass(), info, "mcVersion");
                    }
                };
            } catch (ReflectiveOperationException | RuntimeException exception) {
                throw new IllegalStateException("OdieCraft could not read the Minecraft version from " + loader(), exception);
            }
        }
        return minecraftVersion;
    }

    /** The build of the mods for this loader and Minecraft version. */
    public static synchronized Properties node() {
        if (node == null) {
            String version = minecraftVersion();
            for (String token : read("odiecraft/nodes.txt").split("\\s+")) {
                if (token.isEmpty()) {
                    continue;
                }
                Properties candidate = new Properties();
                try (Reader reader = new InputStreamReader(open("odiecraft/nodes/" + token + ".properties"), StandardCharsets.UTF_8)) {
                    candidate.load(reader);
                } catch (IOException exception) {
                    throw new IllegalStateException("OdieCraft's jar is missing its build list", exception);
                }
                if (candidate.getProperty("loader").equals(loader())
                        && compare(version, candidate.getProperty("min")) >= 0
                        && compare(version, candidate.getProperty("max")) <= 0) {
                    node = candidate;
                    break;
                }
            }
            if (node == null) {
                throw new IllegalStateException("OdieCraft has no build for " + loader() + " on Minecraft " + version);
            }
        }
        return node;
    }

    public static List<String> list(String key) {
        String value = node().getProperty(key, "");
        return value.isBlank() ? List.of() : Arrays.asList(value.split(","));
    }

    /** Builds a mod's entrypoint from this version's build, handing it whatever the loader gave OdieCraft's. */
    public static Object construct(String modId, Object... available) {
        String className = node().getProperty("entry." + modId);
        if (className == null) {
            throw new IllegalStateException("OdieCraft's " + node().getProperty("name") + " build has no entrypoint for " + modId);
        }
        try {
            Class<?> type = Class.forName(className, true, KitRuntime.class.getClassLoader());
            for (Constructor<?> constructor : type.getConstructors()) {
                Object[] arguments = arguments(constructor.getParameterTypes(), available);
                if (arguments != null) {
                    return constructor.newInstance(arguments);
                }
            }
            throw new IllegalStateException(className + " has no constructor OdieCraft can call");
        } catch (java.lang.reflect.InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("OdieCraft could not start " + modId, exception);
        }
    }

    public static String startMessage() {
        return "OdieCraft " + read("odiecraft/version.txt").trim() + " loaded (" + loader() + " for Minecraft " + minecraftVersion()
                + ", build " + node().getProperty("name") + ")";
    }

    private static Object[] arguments(Class<?>[] types, Object[] available) {
        Object[] arguments = new Object[types.length];
        List<Object> left = new ArrayList<>(Arrays.asList(available));
        for (int i = 0; i < types.length; i++) {
            Object match = null;
            for (Object candidate : left) {
                if (types[i].isInstance(candidate)) {
                    match = candidate;
                    break;
                }
            }
            if (match == null) {
                return null;
            }
            left.remove(match);
            arguments[i] = match;
        }
        return arguments;
    }

    /** Numeric Minecraft version order: 1.21.4 < 1.21.10 < 26.1 < 26.1.2. */
    static int compare(String a, String b) {
        String[] x = a.split("[.\\-+ ]");
        String[] y = b.split("[.\\-+ ]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? number(x[i]) : 0;
            int q = i < y.length ? number(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    private static int number(String part) {
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static Class<?> api(String className) throws ClassNotFoundException {
        return Class.forName(className, false, KitRuntime.class.getClassLoader());
    }

    private static boolean present(String className) {
        try {
            Class.forName(className, false, KitRuntime.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError exception) {
            return false;
        }
    }

    private static Object call(Class<?> type, Object target, String name, Object... arguments) throws ReflectiveOperationException {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                return method.invoke(target, arguments);
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static InputStream open(String resource) throws IOException {
        InputStream in = KitRuntime.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IOException("missing " + resource);
        }
        return in;
    }

    private static String read(String resource) {
        try (InputStream in = open(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("OdieCraft's jar is missing " + resource, exception);
        }
    }
}
