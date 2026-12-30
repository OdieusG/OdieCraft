package io.github.odieusg.odiecraft.spigot;

import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginBase;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginLoader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * The Spigot copy of the Paper FeaturePlugin. Stands in for JavaPlugin under each bundled feature's Paper
 * entrypoint, so the feature runs inside the one
 * OdieCraft plugin exactly as it does on its own: same name (and so the same item and data keys), same
 * plugins/&lt;Name&gt; data folder and config.toml, same /command and permissions. The kit build compiles each
 * feature's PaperEntrypoint with "extends JavaPlugin" swapped for this class; nothing else in it changes.
 * Anything a feature registers (listeners, tasks, commands) is registered for this feature, on the server's
 * own systems, and runs while OdieCraft is enabled. PluginBase (the server's own base class for plugins) gives
 * it the name-based equals and hashCode the server expects of a plugin.
 */
public abstract class FeaturePlugin extends PluginBase {
    private Plugin kit;
    private PluginDescriptionFile description;
    private YamlConfiguration descriptor;
    private File dataFolder;
    private Logger logger;
    private boolean enabled;
    private boolean naggable = true;
    private FileConfiguration config;
    private final Map<String, PluginCommand> commands = new HashMap<>();

    /** Called by OdieCraft before the feature loads; {@code descriptor} is the feature's own plugin.yml. */
    final void attach(Plugin kit, String descriptorResource) throws IOException {
        this.kit = kit;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(descriptorResource)) {
            if (in == null) {
                throw new IOException("missing " + descriptorResource + " in the OdieCraft jar");
            }
            byte[] bytes = in.readAllBytes();
            try (Reader reader = new InputStreamReader(new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
                description = new PluginDescriptionFile(reader);
            } catch (org.bukkit.plugin.InvalidDescriptionException exception) {
                throw new IOException(descriptorResource + ": " + exception.getMessage(), exception);
            }
            descriptor = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
        }
        // plugins/<Name>, next to OdieCraft's own folder: where the standalone plugin keeps its files.
        dataFolder = new File(kit.getDataFolder().getParentFile(), description.getName());
        // Named after the feature, so its console lines read [BottledWisdom] ... as from the standalone plugin.
        logger = Logger.getLogger(description.getName());
    }

    final void setEnabledState(boolean enabled) {
        this.enabled = enabled;
    }

    /** The feature's command from its plugin.yml, registered under the feature's name as standalone. */
    public PluginCommand getCommand(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        PluginCommand existing = commands.get(key);
        if (existing != null) {
            return existing;
        }
        ConfigurationSection section = descriptor.getConfigurationSection("commands." + name);
        if (section == null) {
            return null;
        }
        PluginCommand command;
        try {
            Constructor<PluginCommand> constructor = PluginCommand.class.getDeclaredConstructor(String.class, Plugin.class);
            constructor.setAccessible(true);
            command = constructor.newInstance(name, this);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not create the /" + name + " command", exception);
        }
        if (section.isString("description")) {
            command.setDescription(section.getString("description"));
        }
        if (section.isString("usage")) {
            command.setUsage(section.getString("usage"));
        }
        if (section.isString("permission")) {
            command.setPermission(section.getString("permission"));
        }
        if (section.isString("permission-message")) {
            command.setPermissionMessage(section.getString("permission-message"));
        }
        List<String> aliases = section.isList("aliases") ? section.getStringList("aliases")
                : section.isString("aliases") ? List.of(section.getString("aliases")) : List.of();
        command.setAliases(aliases);
        SpigotCompat.commandMap().register(description.getName().toLowerCase(Locale.ROOT), command);
        commands.put(key, command);
        return command;
    }

    @Override
    public File getDataFolder() {
        return dataFolder;
    }

    @Override
    public PluginDescriptionFile getDescription() {
        return description;
    }

    /**
     * Paper runs Spigot plugins too, and its Plugin interface has two more methods that PluginBase calls (getName
     * goes through getPluginMeta). This class is compiled against Spigot, so it declares them itself, with Paper's
     * types (compile-time stand-ins, never shipped). Spigot never calls them. On Paper the description is the
     * plugin's PluginMeta, and lifecycle events are OdieCraft's own.
     */
    public io.papermc.paper.plugin.configuration.PluginMeta getPluginMeta() {
        return (io.papermc.paper.plugin.configuration.PluginMeta) (Object) description;
    }

    @SuppressWarnings("unchecked")
    public io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager<Plugin> getLifecycleManager() {
        try {
            return (io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager<Plugin>)
                    kit.getClass().getMethod("getLifecycleManager").invoke(kit);
        } catch (ReflectiveOperationException exception) {
            throw new UnsupportedOperationException("Lifecycle events are a Paper feature", exception);
        }
    }

    @Override
    public FileConfiguration getConfig() {
        if (config == null) {
            reloadConfig();
        }
        return config;
    }

    @Override
    public InputStream getResource(String filename) {
        return getClass().getClassLoader().getResourceAsStream(filename);
    }

    @Override
    public void saveConfig() {
        try {
            getConfig().save(new File(dataFolder, "config.yml"));
        } catch (IOException exception) {
            logger.severe("Could not save config.yml: " + exception.getMessage());
        }
    }

    @Override
    public void saveDefaultConfig() {
        if (!new File(dataFolder, "config.yml").exists()) {
            saveResource("config.yml", false);
        }
    }

    @Override
    public void saveResource(String resourcePath, boolean replace) {
        File target = new File(dataFolder, resourcePath);
        if (target.exists() && !replace) {
            return;
        }
        try (InputStream in = getResource(resourcePath)) {
            if (in == null) {
                throw new IllegalArgumentException("The embedded resource '" + resourcePath + "' cannot be found");
            }
            target.getParentFile().mkdirs();
            java.nio.file.Files.copy(in, target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            logger.severe("Could not save " + resourcePath + ": " + exception.getMessage());
        }
    }

    @Override
    public void reloadConfig() {
        config = YamlConfiguration.loadConfiguration(new File(dataFolder, "config.yml"));
    }

    @Override
    @SuppressWarnings("deprecation")
    public PluginLoader getPluginLoader() {
        return kit.getPluginLoader();
    }

    @Override
    public Server getServer() {
        return kit.getServer();
    }

    @Override
    public boolean isEnabled() {
        return enabled && kit.isEnabled();
    }

    @Override
    public void onDisable() {
    }

    @Override
    public void onLoad() {
    }

    @Override
    public void onEnable() {
    }

    @Override
    public boolean isNaggable() {
        return naggable;
    }

    @Override
    public void setNaggable(boolean canNag) {
        naggable = canNag;
    }

    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        return null;
    }

    @Override
    public BiomeProvider getDefaultBiomeProvider(String worldName, String id) {
        return null;
    }

    @Override
    public Logger getLogger() {
        return logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return null;
    }

    @Override
    public String toString() {
        return description == null ? getClass().getName() : description.getFullName();
    }
}
