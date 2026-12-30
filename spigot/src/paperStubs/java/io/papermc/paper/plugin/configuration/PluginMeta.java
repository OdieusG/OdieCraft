package io.papermc.paper.plugin.configuration;

/**
 * Compile-time stand-in for Paper's PluginMeta, never shipped. Paper runs Spigot plugins too, and its Plugin
 * interface has this method, so the Spigot FeaturePlugin must have it with this exact type (see there).
 */
public interface PluginMeta {
}
