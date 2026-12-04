package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * The legendary weapons added on 2026-11-03: twelve signatures, one per element and weapon type, each built as a
 * small scene (telegraph, impact, aftermath). Registers the handlers with the ability module and owns cleanup:
 * every display entity, timer and crowd-control effect they start is undone in {@link #disable()}.
 */
public final class LegendModule implements Module, Listener {

    @Override
    public void enable() {
        AbilityModule m = AbilityModule.get();
        if (m == null) {
            Eventyr.get().getLogger().warning("Legendaries: ability module missing, signatures not registered");
            return;
        }
        m.registerSignature("nine_pillars", NinePillars::run);
        m.registerSignature("phantom_colossus", PhantomColossus::run);
        m.registerSignature("reaping_gather", ReapingGather::run);
        m.registerSignature("stormbell_toll", StormbellToll::run);
        m.registerSignature("aftershock", Aftershock::run);
        m.registerSignature("marionette_slam", Marionette::run);
        m.registerSignature("arrowfall_rift", ArrowfallRift::run);
        m.registerSignature("winterline", Winterline::run);
        m.registerSignature("drowning_spiral", Maelstrom::run);
        m.registerSignature("grasping_grove", GraspingGrove::run);
        m.registerSignature("star_lattice", StarLattice::run);
        m.registerSignature("shattered_hour", ShatteredHour::run);
    }

    @Override
    public void disable() {
        LHold.shutdown();
        Aftershock.shutdown();
        LFx.shutdown();
    }

    /** A mob that unloaded while held by a legendary gets its AI back. */
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof LivingEntity le && !LHold.held(le)
                    && le.getPersistentDataContainer().has(LHold.MARK, PersistentDataType.BYTE)) {
                le.getPersistentDataContainer().remove(LHold.MARK);
                le.setAI(true);
            }
        }
    }

    /** A pinned player who dies must lose the pin modifiers, or he respawns unable to walk or jump. */
    @EventHandler
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        LHold.release(e.getPlayer());
    }

    /** Early detonation of Aftershock: any melee punch on a primed foe sets it off (the signature itself is on cooldown). */
    @EventHandler(ignoreCancelled = true)
    public void onPunch(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (e.getCause() == org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK) Aftershock.poke(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        LHold.release(e.getPlayer());
    }
}
