package io.github.odieusg.odiecraft.paper;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;

/** Runs each feature's own Paper bootstrapper (Swiftstring's data pack) before the worlds load. */
public final class OdieCraftBootstrap implements PluginBootstrap {
    @Override
    public void bootstrap(BootstrapContext context) {
        for (KitPaperFeatures.Feature feature : KitPaperFeatures.ALL) {
            if (feature.bootstrapper() == null) {
                continue;
            }
            try {
                ((PluginBootstrap) Class.forName(feature.bootstrapper()).getDeclaredConstructor().newInstance()).bootstrap(context);
            } catch (Throwable exception) {
                context.getLogger().error(feature.name() + " could not run its start-up step: " + exception);
            }
        }
    }
}
