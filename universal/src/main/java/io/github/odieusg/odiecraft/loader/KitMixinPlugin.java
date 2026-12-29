package io.github.odieusg.odiecraft.loader;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Hands Mixin the mixins of the one build that matches the running loader and Minecraft version (all builds'
 * mixins sit in the jar, each under its own package). One config per loader; a config for another loader
 * gets no mixins.
 */
public abstract class KitMixinPlugin implements IMixinConfigPlugin {
    private final String configLoader;

    protected KitMixinPlugin(String configLoader) {
        this.configLoader = configLoader;
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        if (!configLoader.equals(KitRuntime.loader())) {
            return List.of();
        }
        List<String> mixins = new ArrayList<>(KitRuntime.list("mixins"));
        if (MixinEnvironment.getCurrentEnvironment().getSide() == MixinEnvironment.Side.CLIENT) {
            mixins.addAll(KitRuntime.list("client"));
        }
        return mixins;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    public static final class Fabric extends KitMixinPlugin {
        public Fabric() {
            super("fabric");
        }
    }

    public static final class NeoForge extends KitMixinPlugin {
        public NeoForge() {
            super("neoforge");
        }
    }

    public static final class Forge extends KitMixinPlugin {
        public Forge() {
            super("forge");
        }
    }
}
