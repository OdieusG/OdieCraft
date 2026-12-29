package io.github.odieusg.odiecraft.fabric;

import com.mojang.logging.LogUtils;
import io.github.odieusg.odiecraft.BuildInfo;
import io.github.odieusg.odiecraft.core.OdieCraft;
import net.fabricmc.api.ModInitializer;

/** OdieCraft's own entrypoint; each bundled feature has its own entrypoint next to this one. */
public final class OdieCraftFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        LogUtils.getLogger().info(OdieCraft.loadMessage("Fabric", BuildInfo.MINECRAFT_VERSION));
    }
}
