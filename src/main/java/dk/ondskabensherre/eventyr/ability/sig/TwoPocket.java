package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Reality Splitter (pocket_arena): tears a rift and pulls everyone nearby into a small arena in the void world
 * "eventyr_pocket" for a few seconds, then returns every survivor to the exact spot it left. While a player is
 * inside, their return point is stored in PDC "pocket_return" ("world,x,y,z") so the corpse module places their
 * corpse back home; mobs that die inside drop their loot back home as well.
 */
final class TwoPocket implements Listener {

    static final String WORLD = "eventyr_pocket";
    private static final NamespacedKey RETURN = Keys.key("pocket_return");
    private static final int ARENA_R = 13;
    private static final int Y = 100;
    private static final Color RIFT = Color.fromRGB(0xB03BFF);
    private static final Color DEEP = Color.fromRGB(0x1A0430);

    private static final class Session {
        final int slot;
        final UUID caster;
        final Map<UUID, Location> origin = new LinkedHashMap<>();
        final Map<UUID, Entity> members = new LinkedHashMap<>();
        BossBar bar;
        boolean closed;

        Session(int slot, UUID caster) { this.slot = slot; this.caster = caster; }
    }

    private static final Map<Integer, Session> SESSIONS = new HashMap<>();
    /** Entity uuid -> session it was pulled into. */
    private static final Map<UUID, Session> INSIDE = new HashMap<>();

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoPocket(), Eventyr.get());
        TwoFx.onShutdown(TwoPocket::shutdown);
        m.registerSignature("pocket_arena", TwoPocket::rift);
    }

    // ------------------------------------------------------------------ world

    /** Generates nothing at all: the pocket is pure void. */
    private static final class Void extends ChunkGenerator {
        @Override public boolean shouldGenerateNoise() { return false; }
        @Override public boolean shouldGenerateSurface() { return false; }
        @Override public boolean shouldGenerateCaves() { return false; }
        @Override public boolean shouldGenerateDecorations() { return false; }
        @Override public boolean shouldGenerateMobs() { return false; }
        @Override public boolean shouldGenerateStructures() { return false; }
        @Override public boolean shouldGenerateBedrock() { return false; }
    }

    private static World world() {
        World w = Bukkit.getWorld(WORLD);
        if (w != null) return w;
        w = new WorldCreator(WORLD).generator(new Void()).environment(World.Environment.NORMAL)
                .generateStructures(false).createWorld();
        if (w == null) return null;
        w.setGameRule(GameRules.ADVANCE_TIME, false);
        w.setGameRule(GameRules.ADVANCE_WEATHER, false);
        w.setGameRule(GameRules.SPAWN_MOBS, false);
        w.setGameRule(GameRules.SPAWN_MONSTERS, false);
        w.setGameRule(GameRules.SPAWN_PATROLS, false);
        w.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        w.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        w.setTime(18000);
        w.setStorm(false);
        return w;
    }

    private static Location centre(World w, int slot) {
        return new Location(w, slot * 1024 + 0.5, Y, 0.5);
    }

    /** Builds the arena of a slot once (a marker block tells whether it exists). */
    private static void build(World w, int slot) {
        Location c = centre(w, slot);
        int cx = c.getBlockX(), cz = c.getBlockZ();
        w.getChunkAt(cx >> 4, cz >> 4).addPluginChunkTicket(Eventyr.get());
        if (w.getBlockAt(cx, Y - 3, cz).getType() == Material.CRYING_OBSIDIAN) return;
        int r = ARENA_R;
        for (int dx = -r - 1; dx <= r + 1; dx++) {
            for (int dz = -r - 1; dz <= r + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > r + 1.2) continue;
                Material floor;
                if (d > r) floor = Material.OBSIDIAN;
                else if (Math.abs(d - r * 0.55) < 0.6) floor = Material.PURPUR_BLOCK;
                else if (d < 1.5) floor = Material.CRYING_OBSIDIAN;
                else floor = (dx + dz & 3) == 0 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.DEEPSLATE_TILES;
                w.getBlockAt(cx + dx, Y - 1, cz + dz).setType(floor, false);
                w.getBlockAt(cx + dx, Y - 2, cz + dz).setType(Material.OBSIDIAN, false);
                if (d > r + 0.2) {
                    for (int y = 0; y < 7; y++) w.getBlockAt(cx + dx, Y + y, cz + dz).setType(Material.BARRIER, false);
                }
            }
        }
        for (int i = 0; i < 6; i++) {
            double a = Math.PI * 2 * i / 6;
            int px = cx + (int) Math.round(Math.cos(a) * (r - 1.5)), pz = cz + (int) Math.round(Math.sin(a) * (r - 1.5));
            for (int y = 0; y < 4; y++) w.getBlockAt(px, Y + y, pz).setType(y == 3 ? Material.AMETHYST_BLOCK : Material.CRYING_OBSIDIAN, false);
            w.getBlockAt(px, Y + 4, pz).setType(Material.AMETHYST_CLUSTER, false);
        }
        w.getBlockAt(cx, Y - 3, cz).setType(Material.CRYING_OBSIDIAN, false);
    }

    // ------------------------------------------------------------------ ability

    private static boolean rift(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (c.getWorld().getName().equals(WORLD) || INSIDE.containsKey(c.getUniqueId())) {
            TwoFx.bar(ctx.player(), "Reality is already split here", 0xB03BFF);
            return false;
        }
        double radius = ctx.num("radius", 15);
        int duration = (int) ctx.num("duration", 100);
        List<Entity> pulled = new ArrayList<>();
        pulled.add(c);
        for (LivingEntity e : TwoFx.near(c, c.getLocation(), radius)) {
            if (pulled.size() >= 24) break;
            if (TwoFx.isBoss(e) || INSIDE.containsKey(e.getUniqueId()) || TwoHold.held(e) && e instanceof Player) continue;
            pulled.add(e);
        }
        if (c instanceof Player cp) {
            for (Player o : c.getWorld().getNearbyPlayers(c.getLocation(), radius)) {
                if (o.equals(cp) || pulled.contains(o) || !Targets.teammates(cp, o) || o.isSneaking() || o.isDead()) continue;
                if (o.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
                pulled.add(o);
            }
        }
        if (pulled.size() < 2) {
            TwoFx.bar(ctx.player(), "Nobody to pull through the rift", 0xB03BFF);
            return false;
        }
        World pw = world();
        if (pw == null) return false;
        int slot = 0;
        while (SESSIONS.containsKey(slot)) slot++;
        build(pw, slot);
        Session s = new Session(slot, c.getUniqueId());
        SESSIONS.put(slot, s);
        for (Entity e : pulled) {
            s.origin.put(e.getUniqueId(), e.getLocation().clone());
            s.members.put(e.getUniqueId(), e);
            INSIDE.put(e.getUniqueId(), s);
            if (e instanceof Player p) p.getPersistentDataContainer().set(RETURN, PersistentDataType.STRING, encode(e.getLocation()));
        }
        Location here = c.getLocation();
        tear(c, here);
        TwoFx.later(10, () -> enter(s, pw, duration));
        return true;
    }

    /** The rift opening in front of the caster: a black-violet tear that widens, particles stream into it. */
    private static void tear(LivingEntity c, Location at) {
        Vector f = TwoFx.flat(c);
        Location mid = at.clone().add(f.clone().multiply(1.5)).add(0, 1.4, 0);
        mid.setDirection(f);
        BlockDisplay core = TwoFx.blockDisplay(mid, Material.BLACK_CONCRETE.createBlockData(), new Vector3f(0.05f, 0.1f, 0.05f));
        BlockDisplay glow = TwoFx.blockDisplay(mid, Material.MAGENTA_STAINED_GLASS.createBlockData(), new Vector3f(0.05f, 0.1f, 0.05f));
        core.setRotation(mid.getYaw(), 0);
        glow.setRotation(mid.getYaw(), 0);
        glow.setGlowing(true);
        glow.setGlowColorOverride(RIFT);
        TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(0.5f, 3.2f, 0.04f), 4);
        TwoFx.morphCentered(glow, new Quaternionf(), new Vector3f(0.8f, 3.5f, 0.06f), 4);
        TwoFx.later(5, () -> {
            TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(1.6f, 3.4f, 0.04f), 5);
            TwoFx.morphCentered(glow, new Quaternionf(), new Vector3f(2.1f, 3.8f, 0.06f), 5);
        });
        TwoFx.sound(at, Sound.BLOCK_END_PORTAL_SPAWN, 0.8f, 1.4f);
        TwoFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, 0.5f);
        TwoFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 0.4f, 0.6f);
        TwoFx.loop(0, 1, t -> {
            if (t > 12) return false;
            for (int k = 0; k < 8; k++) {
                Location from = mid.clone().add(TwoFx.rnd().nextGaussian() * 4, TwoFx.rnd().nextGaussian() * 2, TwoFx.rnd().nextGaussian() * 4);
                TwoFx.trail(from, mid.clone().add(0, TwoFx.rnd().nextGaussian() * 1.2, 0), k % 2 == 0 ? RIFT : DEEP, 8);
            }
            TwoFx.p(mid, Particle.REVERSE_PORTAL, 10, 0.3, 1.2, 0.3, 0.05);
            TwoFx.p(mid, Particle.PORTAL, 12, 0.4, 1.4, 0.4, 0.4);
            return true;
        }, () -> {
            TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(0.02f, 3.4f, 0.02f), 4);
            TwoFx.morphCentered(glow, new Quaternionf(), new Vector3f(0.02f, 3.8f, 0.02f), 4);
            TwoFx.later(5, () -> { TwoFx.kill(core); TwoFx.kill(glow); });
        });
    }

    private static void enter(Session s, World pw, int duration) {
        Location c = centre(pw, s.slot);
        List<Entity> list = new ArrayList<>(s.members.values());
        Entity caster = s.members.get(s.caster);
        int others = Math.max(1, list.size() - 1);
        int i = 0;
        for (Entity e : list) {
            if (!e.isValid() || (e instanceof Player p && (!p.isOnline() || p.isDead()))) {
                forget(s, e);
                continue;
            }
            Location from = e.getLocation();
            TwoFx.p(from.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 40, 0.3, 0.6, 0.3, 0.1);
            TwoFx.fade(from.clone().add(0, 1, 0), RIFT, DEEP, 1.6f, 12, 0.4);
            Location dest;
            if (e.equals(caster)) {
                dest = c.clone().add(-6, 0, 0);
                dest.setDirection(new Vector(1, 0, 0));
            } else {
                double a = Math.PI * (0.55 + 0.9 * (i++ / (double) others));
                dest = c.clone().add(-Math.cos(a) * 6, 0, Math.sin(a) * 6);
                dest.setDirection(c.toVector().subtract(dest.toVector()));
            }
            e.eject();
            e.leaveVehicle();
            e.setFallDistance(0);
            if (e instanceof LivingEntity le && TwoHold.held(le)) TwoHold.release(le);
            if (!e.teleport(dest)) {
                forget(s, e);
                continue;
            }
            UUID id = e.getUniqueId();
            TwoFx.later(1, () -> {
                Entity now = live(s, id);
                if (now == null || !now.isValid()) return;
                Location l = now.getLocation().add(0, 1, 0);
                TwoFx.p(l, Particle.REVERSE_PORTAL, 30, 0.3, 0.6, 0.3, 0.08);
                TwoFx.flash(l, RIFT);
            });
            if (e instanceof Player p) {
                p.playSound(dest, Sound.BLOCK_PORTAL_TRAVEL, 0.25f, 1.6f);
                p.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
                TwoFx.title(p, "Reality Splitter", 0xC77DFF, "survive the pocket", 0x8A6AA8, 4, 30, 10);
            }
        }
        if (s.members.size() < 2 && !s.members.containsKey(s.caster)) {
            close(s);
            return;
        }
        s.bar = BossBar.bossBar(Component.text("Pocket collapses", TextColor.color(0xC77DFF)), 1f, BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_10);
        for (Entity e : s.members.values()) if (e instanceof Player p) p.showBossBar(s.bar);
        TwoFx.loop(1, 1, t -> {
            if (s.closed) return false;
            if (t >= duration) return false;
            s.bar.progress(Math.max(0, 1f - t / (float) duration));
            if (t % 20 == 0) {
                int left = (duration - t) / 20;
                s.bar.name(Component.text("Pocket collapses in " + left + "s", TextColor.color(0xC77DFF)));
                TwoFx.sound(c, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.2f, 0.5f + (t / (float) duration));
            }
            if (t % 2 == 0) {
                TwoFx.ring(c.clone().add(0, 0.1, 0), ARENA_R - 0.3, 24, l -> TwoFx.dust(l, RIFT, 1.4f, 1, 0));
                TwoFx.p(c.clone().add(0, 6, 0), Particle.REVERSE_PORTAL, 6, 6, 2, 6, 0.02);
            }
            // anyone who slips off the edge is pulled back to the centre
            for (UUID id : new ArrayList<>(s.members.keySet())) {
                Entity e = live(s, id);
                if (e == null || !e.isValid()) continue;
                if (!e.getWorld().equals(pw)) { forget(s, e); continue; }
                if (e.getLocation().getY() < Y - 8) {
                    e.teleport(c.clone().add(0, 1, 0));
                    e.setFallDistance(0);
                }
            }
            return true;
        }, () -> close(s));
    }

    /** Fresh handle of a member (a cross-world teleport may replace the entity object). */
    private static Entity live(Session s, UUID id) {
        Entity e = Bukkit.getEntity(id);
        if (e != null) s.members.put(id, e);
        else e = s.members.get(id);
        return e;
    }

    private static void forget(Session s, Entity e) {
        s.members.remove(e.getUniqueId());
        s.origin.remove(e.getUniqueId());
        INSIDE.remove(e.getUniqueId(), s);
        if (e instanceof Player p) {
            p.getPersistentDataContainer().remove(RETURN);
            if (s.bar != null) p.hideBossBar(s.bar);
        }
    }

    /** Returns every survivor to their exact origin and clears the arena. */
    private static void close(Session s) {
        if (s.closed) return;
        s.closed = true;
        World pw = Bukkit.getWorld(WORLD);
        Location casterHome = s.origin.get(s.caster);
        for (Map.Entry<UUID, Location> en : new ArrayList<>(s.origin.entrySet())) {
            Entity e = live(s, en.getKey());
            Location home = en.getValue();
            INSIDE.remove(en.getKey(), s);
            if (e instanceof Player p) {
                p.getPersistentDataContainer().remove(RETURN);
                if (s.bar != null) p.hideBossBar(s.bar);
                if (!p.isOnline() || p.isDead()) continue;
            }
            if (e == null || !e.isValid() || (e instanceof LivingEntity le && le.isDead())) continue;
            if (pw != null && !e.getWorld().equals(pw)) continue;
            e.eject();
            e.leaveVehicle();
            e.setFallDistance(0);
            if (e instanceof LivingEntity le && TwoHold.held(le)) TwoHold.release(le);
            Location out = e.getLocation().add(0, 1, 0);
            TwoFx.p(out, Particle.REVERSE_PORTAL, 25, 0.3, 0.6, 0.3, 0.08);
            e.teleport(home);
            TwoFx.later(1, () -> TwoFx.p(home.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 30, 0.3, 0.6, 0.3, 0.1));
            if (e instanceof Player p) {
                p.playSound(home, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.2f);
                p.playSound(home, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.7f, 1.4f);
            }
        }
        if (casterHome != null) TwoFx.sound(casterHome, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.4f, 0.6f);
        if (pw != null) {
            Location c = centre(pw, s.slot);
            Location dropAt = casterHome != null ? casterHome : null;
            for (Entity e : pw.getNearbyEntities(c, ARENA_R + 4, 24, ARENA_R + 4)) {
                if (e instanceof Player) continue;
                if (e instanceof Item it && dropAt != null) {
                    ItemStack st = it.getItemStack();
                    it.remove();
                    dropAt.getWorld().dropItemNaturally(dropAt, st);
                } else if (e instanceof ExperienceOrb orb && dropAt != null) {
                    int xp = orb.getExperience();
                    orb.remove();
                    dropAt.getWorld().spawn(dropAt, ExperienceOrb.class, o -> o.setExperience(xp));
                } else if (!(e instanceof LivingEntity) || !INSIDE.containsKey(e.getUniqueId())) {
                    if (!(e instanceof Player)) e.remove();
                }
            }
            pw.getChunkAt(c.getBlockX() >> 4, c.getBlockZ() >> 4).removePluginChunkTicket(Eventyr.get());
        }
        SESSIONS.remove(s.slot, s);
    }

    private static String encode(Location l) {
        return l.getWorld().getName() + "," + String.format(Locale.ROOT, "%.3f,%.3f,%.3f", l.getX(), l.getY(), l.getZ());
    }

    private static Location decode(String raw) {
        String[] p = raw.split(",");
        if (p.length < 4) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void shutdown() {
        for (Session s : new ArrayList<>(SESSIONS.values())) close(s);
        SESSIONS.clear();
        INSIDE.clear();
    }

    // ------------------------------------------------------------------ listeners

    /** Mobs that die inside drop their loot at the spot they were pulled from. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onMobDeath(EntityDeathEvent e) {
        if (e instanceof PlayerDeathEvent) return;
        Session s = INSIDE.get(e.getEntity().getUniqueId());
        if (s == null) return;
        Location home = s.origin.get(e.getEntity().getUniqueId());
        forget(s, e.getEntity());
        if (home == null) return;
        List<ItemStack> drops = new ArrayList<>(e.getDrops());
        e.getDrops().clear();
        int xp = e.getDroppedExp();
        e.setDroppedExp(0);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.TwoPocket").runTask(Eventyr.get(), () -> {
            for (ItemStack st : drops) home.getWorld().dropItemNaturally(home, st);
            if (xp > 0) home.getWorld().spawn(home, ExperienceOrb.class, o -> o.setExperience(xp));
        });
    }

    /** A player who dies inside keeps the PDC return point for the corpse module; we only stop tracking them. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent e) {
        Session s = INSIDE.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        s.members.remove(e.getPlayer().getUniqueId());
        s.origin.remove(e.getPlayer().getUniqueId());
        INSIDE.remove(e.getPlayer().getUniqueId(), s);
        if (s.bar != null) e.getPlayer().hideBossBar(s.bar);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        // the corpse module consumes the key; if it did not run, drop it here so it cannot go stale
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.TwoPocket").runTaskLater(Eventyr.get(), () -> {
            if (p.isOnline() && !INSIDE.containsKey(p.getUniqueId())) p.getPersistentDataContainer().remove(RETURN);
        }, 2);
        if (e.getRespawnLocation().getWorld() != null && e.getRespawnLocation().getWorld().getName().equals(WORLD)) {
            e.setRespawnLocation(Bukkit.getWorlds().getFirst().getSpawnLocation());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Session s = INSIDE.get(p.getUniqueId());
        if (s == null) return;
        Location home = s.origin.get(p.getUniqueId());
        forget(s, p);
        if (home != null) p.teleport(home);
    }

    /** After a crash a player may log in inside the pocket: send them home. */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.getWorld().getName().equals(WORLD) || INSIDE.containsKey(p.getUniqueId())) return;
        String raw = p.getPersistentDataContainer().get(RETURN, PersistentDataType.STRING);
        p.getPersistentDataContainer().remove(RETURN);
        Location home = raw != null ? decode(raw) : null;
        Location dest = home != null ? home : Bukkit.getWorlds().getFirst().getSpawnLocation();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.TwoPocket").runTask(Eventyr.get(), () -> { if (p.isOnline()) p.teleport(dest); });
    }
}
