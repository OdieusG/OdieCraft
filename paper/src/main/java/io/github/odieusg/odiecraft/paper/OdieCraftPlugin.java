package io.github.odieusg.odiecraft.paper;

import io.github.odieusg.odiecraft.core.OdieCraft;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/**
 * The OdieCraft plugin. Each bundled feature runs inside it under its own name, with the same data folder,
 * config, command and permissions as its standalone plugin. One feature failing to start leaves the others
 * running, as separate plugins would.
 */
public final class OdieCraftPlugin extends JavaPlugin {
    private final List<FeaturePlugin> features = new ArrayList<>();

    @Override
    public void onLoad() {
        for (KitPaperFeatures.Feature feature : KitPaperFeatures.ALL) {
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
        getLogger().info(OdieCraft.loadMessage("Paper", getServer().getMinecraftVersion()));
        for (FeaturePlugin feature : features) {
            feature.setEnabledState(true);
            try {
                feature.onEnable();
            } catch (Throwable exception) {
                getLogger().log(Level.SEVERE, feature.getName() + " could not start; the other features still run", exception);
                stop(feature, false);
            }
        }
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
