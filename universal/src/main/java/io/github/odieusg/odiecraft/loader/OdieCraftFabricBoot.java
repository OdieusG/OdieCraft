package io.github.odieusg.odiecraft.loader;

import net.fabricmc.api.ModInitializer;
import org.slf4j.LoggerFactory;

/** Fabric entrypoint of the one OdieCraft jar: starts each feature from the build for this Minecraft version. */
public final class OdieCraftFabricBoot implements ModInitializer {
    @Override
    public void onInitialize() {
        LoggerFactory.getLogger("OdieCraft").info(KitRuntime.startMessage());
        for (String className : KitRuntime.list("fabric.main")) {
            try {
                ((ModInitializer) Class.forName(className, true, OdieCraftFabricBoot.class.getClassLoader())
                        .getDeclaredConstructor().newInstance()).onInitialize();
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("OdieCraft could not start " + className, exception);
            }
        }
    }
}
