package io.github.odieusg.odiecraft.forge;

import com.mojang.logging.LogUtils;
import io.github.odieusg.odiecraft.BuildInfo;
import io.github.odieusg.odiecraft.core.OdieCraft;
import net.minecraftforge.fml.common.Mod;

/** OdieCraft's own mod; each bundled feature is its own mod in the same jar, with its usual mod id. */
@Mod(OdieCraft.MOD_ID)
public final class OdieCraftForge {
    public OdieCraftForge() {
        LogUtils.getLogger().info(OdieCraft.loadMessage("Forge", BuildInfo.MINECRAFT_VERSION));
    }
}
