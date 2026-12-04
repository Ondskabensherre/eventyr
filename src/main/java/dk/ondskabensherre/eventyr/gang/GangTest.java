package dk.ondskabensherre.eventyr.gang;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * /gang test: an unattended check of gangs and pets on sky platforms far from spawn (x/z 2400, chunks held by plugin
 * tickets, blocks restored afterwards). Every gang spawns, fights a target dummy, gets two synthetic participants and
 * is wiped (exactly one charm queued per participant); the escape timer, a lost member and an abandoned gang must end
 * a gang with no reward. Pets use armor-stand stand-ins as owners: summon, follow, catch-up teleport, dismiss and
 * come back (relog), the one-pet rule, death to a mob and to a direct kill, and a 6-pet budget check.
 * One "EVENTYR-GANGTEST" log line per check plus a summary; warnings/exceptions logged meanwhile are counted.
 */
final class GangTest {

    private final GangModule gangs;
    private final CommandSender sender;
    private final Logger log = Eventyr.get().getLogger();
    private final Deque<IntSupplier> steps = new ArrayDeque<>();
    private final Map<Block, BlockData> restore = new LinkedHashMap<>();
    private final List<Entity> temp = new ArrayList<>();
    private final List<org.bukkit.Chunk> tickets = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private int checks, warnings;
    private BukkitTask task;
    private int wait;
    private Handler tap;

    GangTest(GangModule gangs, CommandSender sender) {
        this.gangs = gangs;
        this.sender = sender;
    }

    void start() {
        GangConfig cfg = gangs.config();
        if (cfg == null) {
            say("EVENTYR-GANGTEST FAIL gangs.json not loaded");
            return;
        }
        tap = new Handler() {
            @Override
            public void publish(LogRecord r) {
                String m = r.getMessage() == null ? "" : r.getMessage();
                if (m.startsWith("EVENTYR-GANGTEST")) return;
                if (r.getThrown() != null || r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings++;
                    if (warnings <= 8) failures.add("log: " + m + (r.getThrown() != null ? " " + r.getThrown() : ""));
                }
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Logger.getLogger("").addHandler(tap);
        log.addHandler(tap);
        World over = Bukkit.getWorlds().getFirst();
        World nether = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NETHER).findFirst().orElse(null);
        int i = 0;
        for (GangConfig.GangDef g : cfg.gangMap().values()) {
            World w = "nether".equals(g.dimension) && nether != null ? nether : over;
            Location c = new Location(w, 2400.5 + 96 * i++, w == nether ? 100 : 200, 2400.5);
            gangFight(g, c);
        }
        GangConfig.GangDef first = cfg.gangMap().values().iterator().next();
        Location rules = new Location(over, 2400.5, 200, 2600.5);
        escapeRule(first, rules);
        lostRule(first, rules);
        abandonRule(first, rules);
        siteRules(first, over);
        int k = 0;
        for (GangConfig.PetDef p : cfg.petMap().values()) petBasics(p, new Location(over, 2400.5 + 64 * k++, 200, 2800.5));
        petLimit(cfg, new Location(over, 2400.5, 200, 3000.5));
        petDeathByMob(cfg.petMap().values().iterator().next(), new Location(over, 2464.5, 200, 3000.5));
        petDeathByKill(cfg.petMap().values().iterator().next(), new Location(over, 2528.5, 200, 3000.5));
        petBudget(cfg, new Location(over, 2400.5, 200, 3200.5));
        say("EVENTYR-GANGTEST start: " + cfg.gangMap().size() + " gangs, " + cfg.petMap().size() + " pets");
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangTest").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    private void tick() {
        if (wait > 0) {
            wait--;
            return;
        }
        IntSupplier s = steps.poll();
        if (s == null) {
            finish();
            return;
        }
        try {
            wait = Math.max(0, s.getAsInt());
        } catch (Throwable t) {
            fail("step threw " + t);
            log.log(Level.WARNING, "gang test step failed", t);
        }
    }

    private void step(IntSupplier s) {
        steps.add(s);
    }

    /** A step that polls {@code done} every {@code every} ticks for at most {@code max} ticks. */
    private void waitUntil(java.util.function.BooleanSupplier done, int every, int max) {
        int[] spent = {0};
        IntSupplier[] self = new IntSupplier[1];
        self[0] = () -> {
            if (done.getAsBoolean() || spent[0] >= max) return 0;
            spent[0] += every;
            steps.addFirst(self[0]);
            return every;
        };
        steps.add(self[0]);
    }

    private void finish() {
        task.cancel();
        for (Entity e : temp) if (e.isValid()) e.remove();
        for (Map.Entry<Block, BlockData> en : restore.entrySet()) en.getKey().setBlockData(en.getValue(), false);
        for (org.bukkit.Chunk c : tickets) c.removePluginChunkTicket(Eventyr.get());
        Logger.getLogger("").removeHandler(tap);
        log.removeHandler(tap);
        for (String f : failures) say("EVENTYR-GANGTEST problem: " + f);
        say("EVENTYR-GANGTEST summary: " + (checks - countFails()) + "/" + checks + " checks ok, " + warnings + " warnings/exceptions logged");
    }

    private int countFails() {
        int n = 0;
        for (String f : failures) if (!f.startsWith("log: ")) n++;
        return n;
    }

    private void check(String name, boolean ok, String detail) {
        checks++;
        if (!ok) failures.add(name + " " + detail);
        say("EVENTYR-GANGTEST " + (ok ? "ok   " : "FAIL ") + name + " " + detail);
    }

    private void fail(String what) {
        checks++;
        failures.add(what);
        say("EVENTYR-GANGTEST FAIL " + what);
    }

    private void say(String msg) {
        log.info(msg);
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender)) sender.sendMessage(msg);
    }

    // ------------------------------------------------------------------ arena helpers

    private void platform(Location c, int r) {
        World w = c.getWorld();
        for (int dx = -r - 1; dx <= r + 1; dx++) for (int dz = -r - 1; dz <= r + 1; dz++) {
            org.bukkit.Chunk ch = w.getChunkAt((c.getBlockX() + dx) >> 4, (c.getBlockZ() + dz) >> 4);
            if (!tickets.contains(ch)) {
                ch.addPluginChunkTicket(Eventyr.get());
                tickets.add(ch);
            }
            for (int dy = -1; dy <= 4; dy++) {
                Block b = w.getBlockAt(c.getBlockX() + dx, c.getBlockY() + dy, c.getBlockZ() + dz);
                restore.putIfAbsent(b, b.getBlockData());
                boolean wall = Math.abs(dx) == r + 1 || Math.abs(dz) == r + 1;
                b.setType(dy == -1 ? Material.SMOOTH_STONE : wall && dy <= 1 ? Material.GLASS : Material.AIR, false);
            }
        }
    }

    private LivingEntity dummy(Location at) {
        Husk h = at.getWorld().spawn(at, Husk.class, e -> {
            e.setAI(false);
            e.setPersistent(false);
            e.setSilent(true);
            e.getPersistentDataContainer().set(MobModule.DUMMY, PersistentDataType.BYTE, (byte) 1);
            MobModule.base(e, Attribute.MAX_HEALTH, 1000);
            e.setHealth(1000);
        });
        temp.add(h);
        return h;
    }

    private ArmorStand anchor(Location at) {
        ArmorStand a = at.getWorld().spawn(at, ArmorStand.class, e -> {
            e.setPersistent(false);
            e.setInvulnerable(true);
            e.setGravity(true);
        });
        temp.add(a);
        return a;
    }

    /** Display entities the rig on {@code base} uses when shown (-1 = no rig). Displays only exist near players. */
    private static int displays(Entity base) {
        Rig r = RigModule.get() == null ? null : RigModule.get().of(base);
        return r == null ? -1 : r.capacity();
    }

    // ------------------------------------------------------------------ gangs

    private void gangFight(GangConfig.GangDef g, Location c) {
        GangModule.Run[] run = new GangModule.Run[1];
        LivingEntity[] dummy = new LivingEntity[1];
        UUID a = UUID.nameUUIDFromBytes(("gangtest-a-" + g.id).getBytes()), b = UUID.nameUUIDFromBytes(("gangtest-b-" + g.id).getBytes());
        int[] spears0 = new int[1];
        step(() -> {
            platform(c, 9);
            spears0[0] = gangs.spearsThrown;
            dummy[0] = dummy(c.clone().add(0, 0, 6));
            run[0] = gangs.spawn(g, c);
            if (run[0] == null) {
                fail("spawn " + g.id + " returned null");
                return 0;
            }
            int rigs = 0, disp = 0;
            for (LivingEntity e : run[0].alive()) {
                int d = displays(e);
                if (d >= 0) rigs++;
                disp += Math.max(0, d);
                if (e instanceof Mob m) m.setTarget(dummy[0]);
            }
            check("spawn " + g.id, run[0].left() == g.size() && rigs == g.size(),
                    "members=" + run[0].left() + "/" + g.size() + " rigged=" + rigs + " displays~" + disp + " (rigs spawn displays near players only)");
            return 220; // let them fight the dummy (abilities, rig clips, gang_spear)
        });
        step(() -> {
            if (run[0] == null) return 0;
            double dealt = 1000 - dummy[0].getHealth();
            check("fight " + g.id, run[0].left() == g.size() && !run[0].over && dealt > 0, "dummyDamage=" + Math.round(dealt) + " spearsThrown="
                    + (gangs.spearsThrown - spears0[0]) + " still " + run[0].left() + " members");
            run[0].participants.add(a);
            run[0].participants.add(b);
            run[0].participants.add(a);
            gangs.rewardLog.clear();
            int n = 0;
            for (LivingEntity e : run[0].alive()) {
                LivingEntity victim = e;
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.GangTest").runTaskLater(Eventyr.get(), () -> { if (victim.isValid()) victim.damage(100000); }, 3L * n++);
            }
            return 3 * n + 50;
        });
        step(() -> {
            if (run[0] == null) return 0;
            long rewards = gangs.rewardLog.stream().filter(s -> s.endsWith(":" + g.pet)).count();
            List<String> pa = gangs.pendingFor(a), pb = gangs.pendingFor(b);
            check("wipe " + g.id, "wiped".equals(run[0].outcome) && rewards == 2 && pa.equals(List.of(g.pet)) && pb.equals(List.of(g.pet)),
                    "outcome=" + run[0].outcome + " rewards=" + rewards + " pendingA=" + pa + " pendingB=" + pb);
            gangs.clearPending(a);
            gangs.clearPending(b);
            check("cleanup " + g.id, !gangs.runs().containsKey(run[0].id) && strays(c) == 0, "strays=" + strays(c));
            return 60;
        });
    }

    private int strays(Location c) {
        int n = 0;
        for (Entity e : c.getWorld().getNearbyEntities(c, 24, 24, 24)) {
            if (e.getScoreboardTags().contains(GangModule.MEMBER_TAG) && gangs.isMember(e)) continue;
            if (e.getScoreboardTags().contains(GangModule.MEMBER_TAG) && e.isValid() && !((LivingEntity) e).isDead()) n++;
        }
        return n;
    }

    private void escapeRule(GangConfig.GangDef g, Location c) {
        GangModule.Run[] run = new GangModule.Run[1];
        step(() -> {
            platform(c, 9);
            run[0] = gangs.spawn(g, c);
            run[0].participants.add(UUID.nameUUIDFromBytes("gangtest-escape".getBytes()));
            run[0].alive().getFirst().damage(100000);
            return 5;
        });
        step(() -> {
            run[0].firstKill = gangs.ticks() - (gangs.config().settings.wipe_seconds + 1) * 20L;
            gangs.rewardLog.clear();
            return 30;
        });
        step(() -> {
            check("rule escape-timer", "escaped".equals(run[0].outcome) && gangs.rewardLog.isEmpty() && run[0].alive().isEmpty(),
                    "outcome=" + run[0].outcome + " rewards=" + gangs.rewardLog.size() + " left=" + run[0].alive().size());
            return 20;
        });
    }

    private void lostRule(GangConfig.GangDef g, Location c) {
        GangModule.Run[] run = new GangModule.Run[1];
        step(() -> {
            run[0] = gangs.spawn(g, c);
            gangs.rewardLog.clear();
            run[0].alive().getFirst().remove();
            return 10;
        });
        step(() -> {
            check("rule lost-member", "lost".equals(run[0].outcome) && gangs.rewardLog.isEmpty() && run[0].alive().isEmpty(),
                    "outcome=" + run[0].outcome + " rewards=" + gangs.rewardLog.size() + " left=" + run[0].alive().size());
            return 20;
        });
    }

    private void abandonRule(GangConfig.GangDef g, Location c) {
        GangModule.Run[] run = new GangModule.Run[1];
        step(() -> {
            run[0] = gangs.spawn(g, c);
            run[0].nobodyNear = gangs.config().settings.abandon_seconds * 20L;
            return 30;
        });
        step(() -> {
            check("rule abandoned", "left".equals(run[0].outcome) && run[0].alive().isEmpty(), "outcome=" + run[0].outcome);
            return 20;
        });
    }

    private void siteRules(GangConfig.GangDef g, World w) {
        step(() -> {
            GangConfig.GangDef any = new GangConfig.GangDef();
            any.id = g.id;
            any.biomes = List.of("*");
            Location spawn = w.getSpawnLocation();
            boolean nearSpawn = gangs.siteOk(any, spawn);
            Location far = new Location(w, 2400.5, 201, 2400.5);
            boolean farOk = gangs.siteOk(any, far);
            double half = w.getWorldBorder().getSize() / 2;
            Location edge = w.getWorldBorder().getCenter().clone().add(half - 10, 0, 0);
            edge.setY(100);
            boolean atBorder = gangs.siteOk(any, edge);
            check("rule sites", !nearSpawn && !atBorder && farOk, "nearSpawnAllowed=" + nearSpawn + " nearBorderAllowed=" + atBorder + " farAllowed=" + farOk
                    + " border=" + Math.round(w.getWorldBorder().getSize()));
            return 1;
        });
    }

    // ------------------------------------------------------------------ pets

    private void petBasics(GangConfig.PetDef def, Location c) {
        PetModule pets = PetModule.get();
        ArmorStand[] owner = new ArmorStand[1];
        String bond = UUID.randomUUID().toString();
        step(() -> {
            platform(c, 14);
            owner[0] = anchor(c.clone());
            pets.bondWith(owner[0], def.id, bond);
            boolean out = pets.summon(owner[0], true);
            PetModule.Pet p = pets.pet(owner[0].getUniqueId());
            check("pet summon " + def.id, out && p != null && p.base.isValid() && p.rig != null && p.rig.valid() && p.base.getHealth() == def.health,
                    "out=" + out + " hp=" + (p == null ? "-" : p.base.getHealth()) + " rig=" + (p != null && p.rig != null && p.rig.valid())
                            + " collidable=" + (p != null && p.base.isCollidable()) + " persistent=" + (p != null && p.base.isPersistent()));
            return 40;
        });
        step(() -> {
            PetModule.Pet p = pets.pet(owner[0].getUniqueId());
            int d = displays(p.base);
            check("pet displays " + def.id, d >= 1 && d <= 6, "displays=" + d);
            owner[0].teleport(c.clone().add(8, 0, 4));
            return 80;
        });
        step(() -> {
            PetModule.Pet p = pets.pet(owner[0].getUniqueId());
            double dist = p.base.getLocation().distance(owner[0].getLocation());
            check("pet follow " + def.id, dist < 4.6, String.format("dist=%.1f", dist));
            owner[0].teleport(c.clone().add(-10, 0, -12).add(0, 0, 0));
            owner[0].teleport(new Location(c.getWorld(), c.getX() + 40, c.getY(), c.getZ()));
            platform(new Location(c.getWorld(), c.getX() + 40, c.getY(), c.getZ()), 3);
            return 15;
        });
        step(() -> {
            PetModule.Pet p = pets.pet(owner[0].getUniqueId());
            double dist = p.base.getLocation().distance(owner[0].getLocation());
            check("pet catch-up " + def.id, dist < 5, String.format("dist=%.1f", dist));
            org.bukkit.entity.Pig base = p.base;
            pets.despawn(p, true, true); // logout: away but still "out"
            boolean gone = !base.isValid() && pets.pet(owner[0].getUniqueId()) == null;
            boolean flag = owner[0].getPersistentDataContainer().has(PetModule.OUT);
            boolean back = pets.summon(owner[0], false); // login
            check("pet relog " + def.id, gone && flag && back && pets.pet(owner[0].getUniqueId()).base.isValid(), "gone=" + gone + " outFlag=" + flag + " back=" + back);
            pets.despawn(pets.pet(owner[0].getUniqueId()), true, false); // dismiss
            check("pet dismiss " + def.id, pets.pet(owner[0].getUniqueId()) == null && !owner[0].getPersistentDataContainer().has(PetModule.OUT), "");
            return 5;
        });
    }

    private void petLimit(GangConfig cfg, Location c) {
        PetModule pets = PetModule.get();
        step(() -> {
            platform(c, 6);
            ArmorStand o = anchor(c);
            List<GangConfig.PetDef> defs = new ArrayList<>(cfg.petMap().values());
            String b1 = UUID.randomUUID().toString(), b2 = UUID.randomUUID().toString();
            boolean fresh = PetModule.decide(o, o.getUniqueId(), b1) == PetModule.Use.BOND;
            pets.bondWith(o, defs.get(0).id, b1);
            boolean toggle = PetModule.decide(o, o.getUniqueId(), b1) == PetModule.Use.TOGGLE;
            boolean replace = PetModule.decide(o, o.getUniqueId(), b2) == PetModule.Use.REPLACE;
            boolean foreign = PetModule.decide(o, UUID.randomUUID(), b2) == PetModule.Use.FOREIGN;
            pets.summon(o, false);
            pets.release(o);
            boolean released = PetModule.bond(o) == null && pets.pet(o.getUniqueId()) == null;
            boolean stale = PetModule.decide(o, o.getUniqueId(), b1) == PetModule.Use.RETIRED;
            boolean free = PetModule.decide(o, o.getUniqueId(), b2) == PetModule.Use.BOND;
            check("pet one-per-player", fresh && toggle && replace && foreign && released && stale && free,
                    "fresh=" + fresh + " toggle=" + toggle + " secondAsksReplace=" + replace + " foreign=" + foreign + " released=" + released
                            + " oldCharmDead=" + stale + " slotFree=" + free);
            return 5;
        });
    }

    private void petDeathByMob(GangConfig.PetDef def, Location c) {
        PetModule pets = PetModule.get();
        ArmorStand[] owner = new ArmorStand[1];
        String bond = UUID.randomUUID().toString();
        step(() -> {
            platform(c, 6);
            owner[0] = anchor(c);
            pets.bondWith(owner[0], def.id, bond);
            pets.summon(owner[0], false);
            Zombie z = c.getWorld().spawn(c.clone().add(3, 0, 3), Zombie.class, e -> {
                e.setPersistent(false);
                e.setAdult();
                e.setShouldBurnInDay(false);
                MobModule.base(e, Attribute.ATTACK_DAMAGE, 3);
            });
            temp.add(z);
            boolean targeted = pets.forceTarget(z, owner[0].getUniqueId());
            check("pet targeted by mob", targeted, "zombie target=" + (z.getTarget() != null ? z.getTarget().getType() : null));
            return 20;
        });
        waitUntil(() -> pets.pet(owner[0].getUniqueId()) == null, 20, 400);
        step(() -> {
            boolean dead = pets.pet(owner[0].getUniqueId()) == null;
            boolean bondGone = PetModule.bond(owner[0]) == null;
            boolean stale = PetModule.decide(owner[0], owner[0].getUniqueId(), bond) == PetModule.Use.RETIRED;
            check("pet killed by mob", dead && bondGone && stale, "dead=" + dead + " bondCleared=" + bondGone + " charmDead=" + stale);
            return 5;
        });
    }

    private void petDeathByKill(GangConfig.PetDef def, Location c) {
        PetModule pets = PetModule.get();
        ArmorStand[] owner = new ArmorStand[1];
        String bond = UUID.randomUUID().toString();
        step(() -> {
            platform(c, 6);
            owner[0] = anchor(c);
            pets.bondWith(owner[0], def.id, bond);
            pets.summon(owner[0], false);
            PetModule.Pet p = pets.pet(owner[0].getUniqueId());
            p.base.damage(3); // a hit it survives
            boolean alive = p.base.isValid() && !p.base.isDead() && p.base.getHealth() < def.health;
            p.base.setNoDamageTicks(0);
            p.base.damage(1000); // /pet kill
            check("pet hurt+kill", alive && pets.pet(owner[0].getUniqueId()) == null && PetModule.bond(owner[0]) == null, "survivedFirstHit=" + alive);
            return 90;
        });
        step(() -> {
            int left = 0;
            for (Entity e : c.getWorld().getNearbyEntities(c, 10, 10, 10)) {
                if (e.getScoreboardTags().contains(PetModule.TAG) || (e instanceof ItemDisplay d && d.getScoreboardTags().contains(Rig.TAG))) left++;
            }
            check("pet death cleanup", left == 0, "leftovers=" + left);
            return 5;
        });
    }

    private void petBudget(GangConfig cfg, Location c) {
        PetModule pets = PetModule.get();
        List<ArmorStand> owners = new ArrayList<>();
        double[] before = new double[1];
        int[] rigs0 = new int[2];
        step(() -> {
            platform(c, 16);
            int[] s = RigModule.get().stats();
            rigs0[0] = s[0];
            rigs0[1] = s[1];
            List<GangConfig.PetDef> defs = new ArrayList<>(cfg.petMap().values());
            for (int i = 0; i < 6; i++) {
                ArmorStand o = anchor(c.clone().add(-10 + i * 4, 0, 0));
                owners.add(o);
                pets.bondWith(o, defs.get(i % defs.size()).id, UUID.randomUUID().toString());
                pets.summon(o, false);
            }
            before[0] = Bukkit.getServer().getAverageTickTime();
            return 20;
        });
        for (int k = 0; k < 10; k++) {
            int kk = k;
            step(() -> {
                for (int i = 0; i < owners.size(); i++) {
                    ArmorStand o = owners.get(i);
                    o.teleport(c.clone().add(-10 + i * 4, 0, (kk % 2 == 0 ? 8 : -8)));
                }
                return 20;
            });
        }
        step(() -> {
            int[] s = RigModule.get().stats();
            double mspt = Bukkit.getServer().getAverageTickTime();
            int live = 0, cap = 0;
            double worst = 0;
            for (ArmorStand o : owners) {
                PetModule.Pet p = pets.pet(o.getUniqueId());
                if (p != null && p.base.isValid()) live++;
                if (p != null) cap += Math.max(0, displays(p.base));
                if (p != null) worst = Math.max(worst, p.base.getLocation().distance(o.getLocation()));
            }
            check("pet budget x6", live == 6 && cap <= 36 && mspt < 30,
                    String.format("live=%d rigs+%d displays=%d (max 36) mspt %.2f -> %.2f worstFollowDist=%.1f", live, s[0] - rigs0[0], cap,
                            before[0], mspt, worst));
            for (ArmorStand o : owners) {
                PetModule.Pet p = pets.pet(o.getUniqueId());
                if (p != null) pets.despawn(p, false, false);
            }
            return 5;
        });
    }
}
