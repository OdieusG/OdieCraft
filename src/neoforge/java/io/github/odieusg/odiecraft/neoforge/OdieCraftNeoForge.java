package io.github.odieusg.odiecraft.neoforge;

import com.mojang.logging.LogUtils;
import io.github.odieusg.odiecraft.BuildInfo;
import io.github.odieusg.odiecraft.core.OdieCraft;
import net.neoforged.fml.common.Mod;

/** OdieCraft's own mod; each bundled feature is its own mod in the same jar, with its usual mod id. */
@Mod(OdieCraft.MOD_ID)
public final class OdieCraftNeoForge {
    public OdieCraftNeoForge() {
        LogUtils.getLogger().info(OdieCraft.loadMessage("NeoForge", BuildInfo.MINECRAFT_VERSION));
    }
}
