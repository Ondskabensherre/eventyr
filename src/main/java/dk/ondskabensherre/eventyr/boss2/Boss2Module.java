package dk.ondskabensherre.eventyr.boss2;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Round-2 arena bosses: the Kraken, King Gristlecrown, Vyrmgale the Sky Tyrant, Old Tock the Clockwork Colossus and
 * Captain Saltgrave. The bosses themselves are ordinary content/bosses.json bosses run by the boss module (bar,
 * phases, telegraphs, rig body, minions, drops); this module adds, without touching the boss module:
 * <ul>
 *   <li>every "b2_*" attack as a library ability (the boss fight fires it after its telegraph; the boss weapons use
 *       the same ids), each with its own second warning and impact ({@link Moves} and the fight classes);</li>
 *   <li>one {@link Fight} director per running boss (found when the boss spawns): arena moments, parts, lines;</li>
 *   <li>the summoning shrines next to tonight's structures ({@link Shrines}).</li>
 * </ul>
 * Admin: /boss2 shrine &lt;boss&gt; (build a shrine where you stand), /boss2 list.
 */
public final class Boss2Module implements Module, Listener {

    static final List<String> BOSSES = List.of("kraken", "goblin_king", "sky_tyrant", "clockwork_colossus", "pirate_captain");
    static final List<String> ABILITIES = List.of(
            "b2_bomb_toss", "b2_throne_ram", "b2_coin_rain", "b2_belly_flop", "b2_tantrum",
            "b2_cutlass_flurry", "b2_flintlock", "b2_grand_thrust", "b2_cannonade", "b2_broadside",
            "b2_tentacle_slam", "b2_ink_cloud", "b2_boat_grab", "b2_whirlpool", "b2_grasping_arms", "b2_crushing_coil",
            "b2_dive_bomb", "b2_feather_barrage", "b2_wind_wall", "b2_gust_roar", "b2_storm_call",
            "b2_gear_saw", "b2_steam_vents", "b2_pendulum", "b2_frozen_seconds", "b2_rewind_bolt", "b2_overclock_burst");
    /** Boss weapon signatures (signatures.json) and the move each one runs ({@link PlayerMoves}). */
    static final Map<String, String> SIGNATURES = Map.of(
            "goblin_bombard", "b2_bomb_toss", "make_it_rain", "b2_coin_rain", "saltgrave_flurry", "b2_cutlass_flurry",
            "fortress_cannonade", "b2_cannonade", "kraken_grasp", "b2_tentacle_slam", "featherstorm", "b2_feather_barrage",
            "talonfall_dive", "talonfall_dive", "stolen_seconds", "b2_frozen_seconds");

    /** On players who stood on the Pirate Captain's ghost deck (see PirateFight). */
    static final org.bukkit.NamespacedKey DECK = Keys.key("boss2_deck");

    private final Map<UUID, Fight> fights = new HashMap<>();
    private final Arena free = new Arena();
    private final Shrines shrines = new Shrines();
    private final TempBlocks temp = new TempBlocks();
    private Map<String, double[]> thresholds = Map.of();
    private BukkitTask task;
    private long ticks;

    public static Boss2Module get() {
        return Eventyr.get().module(Boss2Module.class);
    }

    @Override
    public void enable() {
        reload();
        temp.restoreLeftovers();
        AbilityModule am = AbilityModule.get();
        if (am != null) {
            for (String id : ABILITIES) am.register(id, ctx -> fire(id, ctx));
            for (Map.Entry<String, String> s : SIGNATURES.entrySet()) {
                String move = s.getValue();
                am.registerSignature(s.getKey(), ctx -> PlayerMoves.cast(free, move, ctx));
            }
        }
        for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (Arena.isPart(e)) e.remove();
        shrines.enable();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss2.Boss2Module").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        registerCommand();
        // a code reload keeps running boss fights: pick their bosses up again
        BossModule bm = BossModule.get();
        if (bm != null) for (World w : Bukkit.getWorlds()) for (LivingEntity e : w.getLivingEntities()) if (bm.isBoss(e)) adopt(e);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        for (Fight f : new ArrayList<>(fights.values())) f.end();
        fights.clear();
        free.cleanup();
        shrines.disable();
        temp.flush(false);
    }

    @Override
    public void reload() {
        Map<String, double[]> t = new HashMap<>();
        JsonElement raw = Eventyr.get().content().raw("bosses");
        if (raw != null && raw.isJsonArray()) {
            for (JsonElement el : (JsonArray) raw) {
                if (!el.isJsonObject()) continue;
                JsonObject b = el.getAsJsonObject();
                String id = b.has("id") ? b.get("id").getAsString() : null;
                if (!BOSSES.contains(id) || !b.has("phases")) continue;
                List<Double> hp = new ArrayList<>();
                for (JsonElement p : b.getAsJsonArray("phases")) {
                    if (p.isJsonObject() && p.getAsJsonObject().has("hp_below")) hp.add(p.getAsJsonObject().get("hp_below").getAsDouble());
                }
                hp.sort((x, y) -> Double.compare(y, x));
                double[] arr = new double[Math.max(0, hp.size() - 1)];
                for (int i = 1; i < hp.size(); i++) arr[i - 1] = hp.get(i);
                t.put(id, arr);
            }
        }
        thresholds = t;
    }

    TempBlocks tempBlocks() {
        return temp;
    }

    // ------------------------------------------------------------------ fights

    private void tick() {
        ticks++;
        for (Fight f : new ArrayList<>(fights.values())) {
            try {
                f.tick();
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "boss2 fight tick failed for " + f.id, t);
                f.end();
            }
            if (f.ended()) fights.remove(f.boss.getUniqueId());
        }
        free.tickJobs();
        if (ticks % 40 == 0) {
            free.temps.removeIf(e -> !e.isValid());
            temp.flush(true);
        }
        try {
            shrines.tick();
        } catch (Throwable t) {
            Eventyr.get().getLogger().log(Level.WARNING, "boss2 shrine check failed", t);
        }
    }

    /** Starts the director of a boss of this package (one tick after its spawn, once the boss fight exists). */
    private void adopt(LivingEntity boss) {
        String id = boss.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null || !BOSSES.contains(id) || fights.containsKey(boss.getUniqueId())) return;
        BossModule bm = BossModule.get();
        if (bm == null || !bm.isBoss(boss)) return;
        double[] th = thresholds.getOrDefault(id, new double[]{0.6, 0.3});
        Fight f = switch (id) {
            case "kraken" -> new KrakenFight(this, boss, th);
            case "goblin_king" -> new GoblinKingFight(this, boss, th);
            case "sky_tyrant" -> new SkyTyrantFight(this, boss, th);
            case "clockwork_colossus" -> new ColossusFight(this, boss, th);
            default -> new PirateFight(this, boss, th);
        };
        // picked up again after a code reload: carry on in the phase its health says, without replaying phase moments
        double ratio = f.ratio();
        while (f.phase < th.length && ratio < th[f.phase]) f.phase++;
        fights.put(boss.getUniqueId(), f);
        try {
            f.start();
        } catch (Throwable t) {
            Eventyr.get().getLogger().log(Level.WARNING, "boss2 fight start failed for " + id, t);
            f.end();
            fights.remove(boss.getUniqueId());
        }
    }

    private boolean fire(String id, AbilityContext ctx) {
        Fight f = fights.get(ctx.caster().getUniqueId());
        if (f != null) return f.cast(id, ctx);
        return PlayerMoves.cast(free, id, ctx);
    }

    /** Friendly reuse of the boss's original attacks; ShadowArmy owns its lifetime and reward rules. */
    public void attachShadow(LivingEntity boss, Player owner, String id) {
        if (id == null || !BOSSES.contains(id)) return;
        double[] th = thresholds.getOrDefault(id, new double[]{0.6, 0.3});
        Fight f = switch (id) {
            case "kraken" -> new KrakenFight(this, boss, th);
            case "goblin_king" -> new GoblinKingFight(this, boss, th);
            case "sky_tyrant" -> new SkyTyrantFight(this, boss, th);
            case "clockwork_colossus" -> new ColossusFight(this, boss, th);
            default -> new PirateFight(this, boss, th);
        };
        f.shadowOwner = owner;
        fights.put(boss.getUniqueId(), f);
        f.start();
    }

    public void releaseShadow(LivingEntity entity) {
        Fight f = fights.get(entity.getUniqueId());
        if (f != null && f.shadowOwner != null) { fights.remove(entity.getUniqueId()); f.end(); }
    }

    private Fight fightOf(Entity e) {
        Fight f = fights.get(e.getUniqueId());
        if (f != null) return f;
        if (!Arena.isPart(e)) return null;
        for (Fight g : fights.values()) if (g.owns(e)) return g;
        return null;
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!e.getEntity().getPersistentDataContainer().has(BossModule.BOSS)) return;
        String id = e.getEntity().getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (!BOSSES.contains(id)) return;
        LivingEntity boss = e.getEntity();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss2.Boss2Module").runTask(Eventyr.get(), () -> {
            if (boss.isValid()) adopt(boss);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Fight f = fightOf(e.getEntity());
        if (f == null || !(e.getEntity() instanceof LivingEntity le)) return;
        if (le == f.boss) f.onBossDamaged(e);
        else f.onPartDamaged(le, e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Fight f = fightOf(dead);
        if (f != null) {
            if (dead == f.boss) f.onDeath();
            else f.onPartDeath(dead);
        }
        if (Arena.isPart(dead)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
        if (dead instanceof Player p) Moves.unfreeze(p);   // else they respawn frozen until the freeze job ends
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        if (Arena.isPart(e.getEntity())) e.setCancelled(true);
    }

    /** Parts and displays never belong to a chunk: anything loaded with the tag is a leftover. */
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (!Arena.isPart(en)) continue;
            boolean owned = free.temps.contains(en);
            for (Fight f : fights.values()) owned |= f.owns(en);
            if (!owned) en.remove();
        }
    }

    /** A player who logged out frozen, under the tyrant's storm or on the ghost deck comes back normal (and safe). */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Moves.unfreeze(p);
        p.resetPlayerWeather();
        if (p.getPersistentDataContainer().has(DECK)) {
            boolean deckUp = false;
            for (Fight f : fights.values()) deckUp |= f instanceof PirateFight;
            if (!deckUp) {
                p.getPersistentDataContainer().remove(DECK);
                dk.ondskabensherre.eventyr.util.Travel.guardFall(p);
            }
        }
    }

    // ------------------------------------------------------------------ admin command

    private void registerCommand() {
        CommandHub.register(Commands.literal("boss2")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("list").executes(this::listCmd))
                .then(Commands.literal("shrine")
                        .then(Commands.argument("boss", StringArgumentType.word())
                                .suggests((ctx, b) -> {
                                    for (String id : BOSSES) if (id.startsWith(b.getRemainingLowerCase())) b.suggest(id);
                                    return b.buildFuture();
                                })
                                .executes(this::shrineCmd))), "Round-2 boss shrines (admin)");
    }

    private int listCmd(CommandContext<CommandSourceStack> ctx) {
        var s = ctx.getSource().getSender();
        s.sendMessage(Component.text("Boss2 shrines: " + shrines.count() + ", running fights: " + fights.size(), NamedTextColor.GOLD));
        for (String line : shrines.describe()) s.sendMessage(Component.text(" • " + line, NamedTextColor.GRAY));
        for (Fight f : fights.values()) {
            s.sendMessage(Component.text(" • " + f.id + " phase " + (f.phase + 1) + ", jobs " + f.jobCount()
                    + ", displays " + f.displayCount(), NamedTextColor.YELLOW));
        }
        return 1;
    }

    private int shrineCmd(CommandContext<CommandSourceStack> ctx) {
        String id = StringArgumentType.getString(ctx, "boss");
        var sender = ctx.getSource().getSender();
        if (!BOSSES.contains(id) || !(ctx.getSource().getExecutor() instanceof Player p)) {
            sender.sendMessage(Component.text("Usage (as a player): /boss2 shrine <" + String.join("|", BOSSES) + ">", NamedTextColor.RED));
            return 0;
        }
        Location at = p.getLocation();
        Block altar = shrines.buildAt(id, at);
        if (altar == null) {
            sender.sendMessage(Component.text("No room for that shrine here.", NamedTextColor.RED));
            return 0;
        }
        shrines.register("manual:" + altar.getWorld().getName() + ":" + altar.getX() + ":" + altar.getY() + ":" + altar.getZ(), altar, id);
        sender.sendMessage(Component.text("Shrine of " + id + " built at " + altar.getX() + " " + altar.getY() + " " + altar.getZ() + ".", NamedTextColor.GREEN));
        return 1;
    }
}
