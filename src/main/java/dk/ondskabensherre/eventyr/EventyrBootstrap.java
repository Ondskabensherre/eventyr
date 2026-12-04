package dk.ondskabensherre.eventyr;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

import java.net.URI;
import java.util.Objects;

/** Registers the datapack bundled in the jar (advancements) before worlds load. */
public final class EventyrBootstrap implements PluginBootstrap {

    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY.newHandler(event -> {
            try {
                URI uri = Objects.requireNonNull(getClass().getResource("/eventyr_dp")).toURI();
                event.registrar().discoverPack(uri, "advancements");
            } catch (Exception e) {
                context.getLogger().error("Could not register the Eventyr datapack", e);
            }
        }));
    }
}
