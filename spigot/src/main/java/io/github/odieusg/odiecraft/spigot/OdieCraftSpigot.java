package io.github.odieusg.odiecraft.spigot;

import io.github.odieusg.odiecraft.core.OdieCraft;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.Recipe;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.logging.Level;

/**
 * The OdieCraft plugin. Each bundled feature runs inside it under its own name, with the same data folder,
 * config, command and permissions as its standalone plugin. One feature failing to start leaves the others
 * running, as separate plugins would.
 */
public final class OdieCraftSpigot extends JavaPlugin {
    private final List<FeaturePlugin> features = new ArrayList<>();

    private boolean newDataPacks;

    @Override
    public void onLoad() {
        // Paper runs these bootstrappers before the worlds load (Swiftstring's data pack); Spigot has none, so
        // they run here. Spigot reads data packs before plugins load, so a pack written the first time is
        // loaded with a data reload once the server is up.
        java.io.File datapacks = worldFolder().toPath().resolve("datapacks").toFile();
        int before = count(datapacks);
        for (KitSpigotFeatures.Feature feature : KitSpigotFeatures.ALL) {
            if (feature.bootstrapper() == null) {
                continue;
            }
            try {
                Object bootstrapper = Class.forName(feature.bootstrapper()).getDeclaredConstructor().newInstance();
                bootstrapper.getClass().getMethod("bootstrap", SpigotCompat.BootstrapContext.class)
                        .invoke(bootstrapper, new SpigotCompat.BootstrapContext(getLogger()));
            } catch (Throwable exception) {
                getLogger().log(Level.SEVERE, feature.name() + " could not run its start-up step", exception);
            }
        }
        newDataPacks = count(datapacks) > before;
        for (KitSpigotFeatures.Feature feature : KitSpigotFeatures.ALL) {
            try {
                FeaturePlugin plugin = (FeaturePlugin) Class.forName(feature.entrypoint()).getDeclaredConstructor().newInstance();
                plugin.attach(this, feature.descriptor());
                plugin.onLoad();
                features.add(plugin);
            } catch (Throwable exception) {
                getLogger().log(Level.SEVERE, feature.name() + " could not load; the other features still run", exception);
            }
        }
    }

    @Override
    public void onEnable() {
        getLogger().info(OdieCraft.loadMessage("Spigot", SpigotCompat.minecraftVersion()));
        org.bukkit.event.Listener hosts = SpigotCompat.hostListener();
        if (hosts != null) {
            getServer().getPluginManager().registerEvents(hosts, this);
        }
        for (FeaturePlugin feature : features) {
            feature.setEnabledState(true);
            try {
                feature.onEnable();
            } catch (Throwable exception) {
                getLogger().log(Level.SEVERE, feature.getName() + " could not start; the other features still run", exception);
                stop(feature, false);
            }
        }
        if (newDataPacks) {
            getLogger().info("Loading the data pack a feature just added (first start only)");
            // Paper drops recipes added by plugins when it reloads data (Spigot keeps them), so the features'
            // recipes are put back afterwards, once it has settled.
            List<Recipe> recipes = featureRecipes();
            getServer().getScheduler().runTask(this, () -> {
                getServer().reloadData();
                restore(recipes);
                getServer().getScheduler().runTaskLater(this, () -> restore(recipes), 20L);
            });
        }
    }

    /** The recipes the features added (any not in Minecraft's own namespace). */
    private static List<Recipe> featureRecipes() {
        List<Recipe> recipes = new ArrayList<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            Recipe recipe = it.next();
            if (recipe instanceof Keyed keyed && !NamespacedKey.MINECRAFT.equals(keyed.getKey().getNamespace())) {
                recipes.add(recipe);
            }
        }
        return recipes;
    }

    private void restore(List<Recipe> recipes) {
        int restored = 0;
        for (Recipe recipe : recipes) {
            if (Bukkit.getRecipe(((Keyed) recipe).getKey()) == null && Bukkit.addRecipe(recipe)) {
                restored++;
            }
        }
        if (restored > 0) {
            getLogger().info("Put back " + restored + " recipes the data reload removed");
        }
    }

    private static int count(java.io.File folder) {
        String[] names = folder.list();
        return names == null ? 0 : names.length;
    }

    /** The main world's folder: server.properties level-name inside the world container. */
    private java.io.File worldFolder() {
        String level = "world";
        java.io.File properties = new java.io.File("server.properties");
        if (properties.isFile()) {
            java.util.Properties values = new java.util.Properties();
            try (java.io.Reader reader = new java.io.FileReader(properties, java.nio.charset.StandardCharsets.UTF_8)) {
                values.load(reader);
                level = values.getProperty("level-name", level).trim();
            } catch (java.io.IOException ignored) {
                // the default name
            }
        }
        return new java.io.File(getServer().getWorldContainer(), level);
    }

    @Override
    public void onDisable() {
        for (int i = features.size() - 1; i >= 0; i--) {
            FeaturePlugin feature = features.get(i);
            if (feature.isEnabled()) {
                stop(feature, true);
            }
        }
    }

    private void stop(FeaturePlugin feature, boolean callOnDisable) {
        if (callOnDisable) {
            try {
                feature.onDisable();
            } catch (Throwable exception) {
                getLogger().log(Level.SEVERE, feature.getName() + " failed while stopping", exception);
            }
        }
        feature.setEnabledState(false);
        getServer().getScheduler().cancelTasks(feature);
        HandlerList.unregisterAll(feature);
    }
}
