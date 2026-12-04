package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The Last Judge: stacking sentences, a sealed trial, full parries and a court with player-chosen punishments. */
final class Gavel implements Moveset, Listener {
    static final String ID = "gavel_of_the_last_judge";
    private static final int STONE = GavelFx.GOLD;
    private final Map<UUID, Sentence> sentences = new HashMap<>();
    private final Map<UUID, TextDisplay> scales = new HashMap<>();
    private final Map<UUID, Trial> trials = new HashMap<>();
    private final Map<UUID, Court> courts = new HashMap<>();

    private static double pw() { return Power.of(ID); }
    @Override public boolean melee() { return true; }
    @Override public int color() { return STONE; }
    @Override public String glyph() { return "\u2696"; }

    private static final class Sentence {
        final LivingEntity victim;
        final UUID owner;
        int stacks;
        long until;
        TextDisplay sign;

        Sentence(Player p, LivingEntity victim) {
            this.owner = p.getUniqueId();
            this.victim = victim;
        }
    }

    @Override
    public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        if (!Targets.canHit(p, victim)) return;
        Sentence mark = sentences.get(victim.getUniqueId());
        if (mark == null || !mark.owner.equals(p.getUniqueId()) || mark.until <= Bukkit.getCurrentTick()) {
            if (mark != null) MFx.remove(mark.sign);
            mark = new Sentence(p, victim);
            sentences.put(victim.getUniqueId(), mark);
        }
        mark.stacks = Math.min(3, mark.stacks + 1);
        mark.until = Bukkit.getCurrentTick() + 160L;
        if (mark.sign == null && sentences.size() <= 12) mark.sign = MFx.own(p, label(victim.getLocation(), "⚖", STONE));
        if (mark.sign != null) mark.sign.text(Component.text("\u2696 ".repeat(mark.stacks) + new String[]{"Guilty", "Condemned", "Doomed"}[mark.stacks - 1], TextColor.color(STONE)));
        MFx.dust(MFx.hand(p), GavelFx.WHITE, .9f, 2, .04);
    }

    void tick(long now) {
        sentences.values().removeIf(m -> {
            Player owner = Bukkit.getPlayer(m.owner);
            if (m.until <= now || owner == null || owner.isDead() || !m.victim.isValid() || m.victim.isDead()) { MFx.remove(m.sign); return true; }
            if (now % 4 == 0 && m.sign != null) {
                m.sign.teleport(m.victim.getLocation().add(0, m.victim.getHeight() + 0.5, 0));
                MFx.shape(m.sign, new Vector3f(), new Quaternionf().rotateZ((m.stacks - 2) * 0.18f), new Vector3f(0.65f), 4);
            }
            return false;
        });
    }

    @Override
    public void guard(Player p, PState s, EntityDamageEvent e) {
        LivingEntity attacker = MythicLocks.source(e);
        Sentence m = attacker == null ? null : sentences.get(attacker.getUniqueId());
        double multiplier = m != null && m.owner.equals(p.getUniqueId()) && m.until > Bukkit.getCurrentTick() ? 0.85 : 1;
        e.setDamage(e.getDamage() * multiplier);
        if (multiplier < 1) GavelFx.stamp(new Cine.Cast(p, false), p.getLocation(), .7, "DUE PROCESS");
    }

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        if (hit != null) hit.setCancelled(true);
        MFx.sound(MFx.hand(p), Sound.ENTITY_PLAYER_ATTACK_SWEEP, .5f, step == 3 ? .7f : 1.25f);
        Cine.windup(c, () -> MFx.hand(p), step == 3 ? 8 : 3, STONE, Particle.CRIT, Sound.BLOCK_STONE_HIT, 0.6f, 1.2f,
                1.2, null, false, () -> {
                    if (step < 3) {
                        List<LivingEntity> victims = Moves.arc(p, 4, 100, direct);
                        for (LivingEntity v : victims) c.hit(v, pw() * (step == 1 ? 25 : 29));
                        Location impact = victims.isEmpty() ? p.getLocation().add(p.getLocation().getDirection().setY(0).multiply(2)) : victims.getFirst().getLocation();
                        GavelFx.strike(c, impact, step);
                        if (!victims.isEmpty()) MFx.quake(p.getLocation(), 6, 1);
                    } else {
                        int stacks = sentences.values().stream().filter(m -> m.owner.equals(p.getUniqueId())
                                && m.victim.getWorld().equals(p.getWorld()) && m.victim.getLocation().distanceSquared(p.getLocation()) <= 64)
                                .mapToInt(m -> m.stacks).sum();
                        double radius = Math.min(8, 4 + stacks * 0.4);
                        c.blast(Targets.near(p, p.getLocation(), radius), p.getLocation(), pw() * 44, 1.0, 0.4);
                        GavelFx.strike(c, p.getLocation(), 3);
                        GavelFx.stamp(c, p.getLocation(), radius, "SENTENCE SEALED");
                    }
                });
    }

    boolean order(Player p) {
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.telegraph(p.getLocation(), 5, 10, STONE, Particle.CRIT);
        Cine.windup(c, () -> MFx.hand(p).add(0, 0.7, 0), 10, STONE, Particle.CRIT, Sound.BLOCK_ANVIL_HIT,
                1.5f, 0.6f, 2, null, false, () -> {
                    for (LivingEntity v : Targets.near(p, p.getLocation(), 5)) {
                        c.hit(v, pw() * 60);
                        Cine.knock(v, p.getLocation(), 1.2, 0.35);
                        if (Moves.isBoss(v)) MythicControl.freeze(v, 8);
                        else MythicLocks.lock(v, 40);
                    }
                    bang(c, p.getLocation(), 5);
                });
        return true;
    }

    private static void bang(Cine.Cast c, Location at, double radius) {
        GavelFx.order(c, at, radius);
        MFx.sound(at, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.2f, .6f);
        MFx.ring(at.clone().add(0, .15, 0), radius, 24, l -> MFx.dust(l, GavelFx.WHITE, 1.1f, 1, 0));
    }

    @Override
    public void skill3(Player p, PState s, ItemDef def) {
        if (!Moves.ready(p, "objection", "Objection")) return;
        Moves.cooldown(p, "objection", 400);
        MythicLocks.reflect(p, 20);
        p.sendActionBar(Component.text("OBJECTION active - incoming damage will be blocked", TextColor.color(STONE)));
        MythicModule.pauseHud(p, 20);
        Cine.Cast objection = new Cine.Cast(p, false);
        GavelFx.objection(objection);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1f, .7f);
    }

    @Override
    public void sneakUse(Player p, PState s) {
        if (!Moves.ready(p, "trial", "Trial")) return;
        LivingEntity target = trialTarget(p);
        if (target == null) { p.sendActionBar(Component.text("No target within 12 blocks", TextColor.color(0xFF7777))); MythicModule.pauseHud(p, 40); return; }
        if (trialOf(p) != null || trialOf(target) != null) { p.sendActionBar(Component.text("A Trial is already active", TextColor.color(STONE))); MythicModule.pauseHud(p, 40); return; }
        Moves.cooldown(p, "trial", 600);
        Trial trial = new Trial(p, target);
        trials.put(p.getUniqueId(), trial);
        MFx.start(p, trial);
    }

    private Trial trialOf(LivingEntity e) {
        for (Trial t : trials.values()) if (t.participant(e)) return t;
        return null;
    }

    private LivingEntity trialTarget(Player p) {
        LivingEntity aimed = Targets.looking(p, 12);
        if (aimed != null && trialOf(aimed) == null) return aimed;
        return Targets.near(p, p.getLocation(), 12).stream().filter(v -> trialOf(v) == null && p.hasLineOfSight(v))
                .min(java.util.Comparator.comparingDouble(v -> v.getLocation().distanceSquared(p.getLocation()))).orElse(null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void isolate(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player victim) {
            Trial trial = trialOf(victim);
            if (trial != null && trial.owner.equals(victim) && trial.inside(victim.getLocation())) dk.ondskabensherre.eventyr.util.Damage.reduce(e, 0.3);
        }
        LivingEntity source = MythicLocks.source(e);
        if (source == null || !(e.getEntity() instanceof LivingEntity victim)) return;
        for (Trial t : trials.values()) if (t.participant(source) != t.participant(victim)) { e.setCancelled(true); return; }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void boundary(PlayerMoveEvent e) {
        if (e.getTo() == null) return;
        for (Trial t : trials.values()) {
            boolean from = t.inside(e.getFrom()), to = t.inside(e.getTo());
            if ((t.participant(e.getPlayer()) && !to) || (!t.participant(e.getPlayer()) && to)) {
                // Players already inside when the ring rose are expelled by the field's first tick.
                if (!t.participant(e.getPlayer()) && from) continue;
                Location back = e.getFrom().clone();
                back.setYaw(e.getTo().getYaw()); back.setPitch(e.getTo().getPitch());
                e.setTo(back);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void teleport(org.bukkit.event.player.PlayerTeleportEvent e) { boundary(e); }

    private final class Trial implements MFx.Effect {
        final Player owner;
        final LivingEntity target;
        final Location center;
        final double radius;
        final List<Display> walls;
        final Map<UUID, Location> pins = new HashMap<>();

        Trial(Player owner, LivingEntity target) {
            this.owner = owner; this.target = target;
            center = owner.getLocation().add(target.getLocation()).multiply(0.5);
            radius = Math.max(4, owner.getLocation().distance(target.getLocation()) / 2 + 2);
            pins.put(owner.getUniqueId(), owner.getLocation()); pins.put(target.getUniqueId(), target.getLocation());
            Cine.Cast trialCast = new Cine.Cast(owner, false);
            walls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                double a = i * Math.PI / 3;
                var arch = GavelFx.model(trialCast, center.clone().add(Math.cos(a)*radius, 2.8, Math.sin(a)*radius), "court_arch", 2);
                GavelFx.pose(arch, center.clone().add(Math.cos(a)*radius, 2.8, Math.sin(a)*radius), 2, (float)(-a), 0, 10);
                if (arch != null) walls.add(arch);
            }
            var seal = GavelFx.model(trialCast, center.clone().add(0,.08,0), "court_seal", (float)(radius/1.3));
            if (seal != null) walls.add(seal);
            GavelFx.stamp(trialCast, center, radius, "TRIAL | TWO ENTER");
            Cine.telegraph(center, radius, 10, STONE, Particle.ASH);
            MFx.sound(center, Sound.BLOCK_GRINDSTONE_USE, 1.2f, 0.5f);

        }

        boolean participant(LivingEntity e) { return e.equals(owner) || e.equals(target); }
        boolean inside(Location l) {
            if (!l.getWorld().equals(center.getWorld())) return false;
            return Math.abs(l.getY() - center.getY()) <= 5 && flatDistance(l, center) < radius;
        }

        @Override public boolean tick(int age) {
            if (age >= 200 || !owner.isOnline() || owner.isDead() || !target.isValid() || target.isDead()
                    || !owner.getWorld().equals(center.getWorld()) || !target.getWorld().equals(center.getWorld())) return false;
            for (LivingEntity e : List.of(owner, target)) {
                if (!inside(e.getLocation())) e.teleport(pins.get(e.getUniqueId()));
                else pins.put(e.getUniqueId(), e.getLocation());
            }
            if (age % 2 == 0) {
                for (org.bukkit.entity.Entity e : center.getWorld().getNearbyEntities(center, radius + 1, 5, radius + 1)) {
                    if (!(e instanceof LivingEntity le) || participant(le) || !inside(le.getLocation()) || MFx.isFx(le)
                            || !(le instanceof Player) && !Targets.canHit(owner, le)) continue;
                    expel(le, center, radius + 1);
                }
            }
            if (age % 8 == 0) MFx.ring(center.clone().add(0, 0.15, 0), radius, 24, l -> MFx.dust(l, STONE, 0.8f, 1, 0));
            if (age % 20 == 0) {
                owner.sendActionBar(Component.text("Trial · " + target.getName() + " · " + Math.max(0, (200-age+19)/20) + "s", TextColor.color(STONE)));
                MythicModule.pauseHud(owner, 22);
            }
            return true;
        }

        @Override public void end() {
            trials.remove(owner.getUniqueId(), this);
            walls.forEach(MFx::remove);
        }
    }

    private static double flatDistance(Location a, Location b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }

    private static void expel(LivingEntity e, Location center, double radius) {
        Vector dir = MFx.flat(e.getLocation().toVector().subtract(center.toVector()));
        for (int i = 0; i < 12; i++) {
            Vector v = dir.clone().rotateAroundY(i * Math.PI / 6).multiply(radius);
            Location to = center.clone().add(v);
            if (!to.isChunkLoaded()) continue;
            to = Cine.groundUnder(to.clone().add(0, 2, 0));
            if (to.getBlock().isPassable() && to.clone().add(0, 1, 0).getBlock().isPassable()
                    && to.clone().subtract(0, 0.1, 0).getBlock().isSolid()) {
                to.setDirection(e.getLocation().getDirection()); e.teleport(to); return;
            }
        }
        e.setVelocity(dir.multiply(0.8));
    }

    static TextDisplay label(Location at, String text, int color) {
        return MFx.spawn(at, TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setSeeThrough(false);
            d.text(Component.text(text, TextColor.color(color)));
            d.setTeleportDuration(2);
        });
    }

    @Override
    public void held(Player p, PState s, long now) {
        JudgeGuide.firstUse(p);
        if (p.isSneaking() && now % 4 == 0) {
            LivingEntity preview = trialTarget(p);
            if (preview != null) {
                // A red outline visible only to the Judge; never mutates a target's real glow/team.
                var box = preview.getBoundingBox();
                for (double y = box.getMinY(); y <= box.getMaxY(); y += .35)
                    for (double x : new double[]{box.getMinX(), box.getMaxX()})
                        for (double z : new double[]{box.getMinZ(), box.getMaxZ()})
                            p.spawnParticle(Particle.DUST, new Location(p.getWorld(), x, y, z), 1,
                                    new Particle.DustOptions(Color.RED, .8f));
            }
        }
        TextDisplay scale = scales.get(p.getUniqueId());
        if (scale == null || !scale.isValid()) {
            scale = MFx.own(p, label(MFx.hand(p), "⚖", STONE)); scales.put(p.getUniqueId(), scale);
        }
        if (now % 2 == 0) {
            scale.teleport(MFx.hand(p).add(MFx.right(p.getLocation()).multiply(0.25)).add(0, 0.12, 0));
            MFx.shape(scale, new Vector3f(), new Quaternionf(), new Vector3f(0.4f), 2);
        }
        if (now % 6 == 0) {
            boolean active = sentences.values().stream().anyMatch(m -> m.owner.equals(p.getUniqueId()));
            MFx.ring(MFx.hand(p), 0.22, 6, l -> MFx.dust(l, active || s.meter >= 100 ? GavelFx.GOLD : 0x777777, 0.55f, 1, 0));
        }
        if (now % 12 == 0) MFx.ring(p.getLocation().add(0, 0.08, 0), 0.65, 6, l -> MFx.dust(l, STONE, 0.45f, 1, 0));
    }

    @Override public void unheld(Player p, PState s) {
        MFx.remove(scales.remove(p.getUniqueId()));
    }
    @Override public String hud(Player p, PState s, long now) {
        long marked = sentences.values().stream().filter(m -> m.owner.equals(p.getUniqueId()) && m.until > now).count();
        var am = dk.ondskabensherre.eventyr.ability.AbilityModule.get();
        long left = am == null ? 0 : am.cooldownLeft(p, "mythic:objection");
        return "[LMB] combo [F] Objection [Sneak+RMB] Trial [Sneak+F] Verdict | OBJECTION "
                + (MythicLocks.reflecting(p) ? "active" : left <= 0 ? "ready" : (left + 19) / 20 + "s")
                + (marked > 0 ? " | " + marked + " accused" : "");
    }
    @Override public void killed(Player p, PState s, LivingEntity dead) {
        GavelFx.stamp(new Cine.Cast(p, false), dead.getLocation(), 1.5, "SENTENCED");
    }

    boolean choose(Player p, boolean prison) {
        Court court = courts.get(p.getUniqueId());
        return court != null && court.choose(prison);
    }

    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        if (courts.containsKey(p.getUniqueId())) { s.ultimateFailure = "Final Verdict already active"; return false; }
        int cx=p.getLocation().getBlockX()>>4,cz=p.getLocation().getBlockZ()>>4;
        for(int x=cx-1;x<=cx+1;x++) for(int z=cz-1;z<=cz+1;z++) if(!p.getWorld().isChunkLoaded(x,z)) {
            s.ultimateFailure = "The court cannot form here - wait for the area to load";
            return false;
        }
        List<LivingEntity> victims = new ArrayList<>(Targets.near(p, p.getLocation(), 14));
        if (victims.isEmpty()) { s.ultimateFailure = "No target in range (14 blocks)"; return false; }
        Court court = new Court(p, s, victims);
        courts.put(p.getUniqueId(), court);
        s.ultUntil = Bukkit.getCurrentTick() + court.duration + 30;
        MFx.start(p, court);
        return true;
    }

    private final class Court implements MFx.Effect {
        final Player owner;
        final PState state;
        final List<LivingEntity> victims;
        final List<LivingEntity> accused;
        final Map<UUID, Boolean> prison = new HashMap<>();
        final Map<UUID, TextDisplay> signs = new HashMap<>();
        final Map<UUID, Component> oldNames = new HashMap<>();
        final Map<UUID, Boolean> nameVisibility = new HashMap<>();
        final List<Display> props = new ArrayList<>();
        final Location center;
        final int duration;
        final Cine.Cast cast;
        final GavelFx.Courtroom scenery;
        final Runnable closeSky;
        final Map<UUID, Location> lifted = new HashMap<>();
        final VerdictScene verdict;
        int cageSlots;
        int choice, deadline = 100, lastChoice = -100, sentencingAt;
        boolean deciding;

        Court(Player p, PState state, List<LivingEntity> victims) {
            owner = p; this.state = state; this.victims = victims; center = p.getLocation();
            // Owner 2026-11-06: the DEATH / PRISON choice also appears for bosses and world bosses (players first).
            accused = victims.stream().filter(v -> v instanceof Player && !Moves.isBoss(v) || Moves.isBoss(v)).limit(8).toList();
            duration = 60 + accused.size() * 60 + 60;
            sentencingAt = duration - 60;
            cast = new Cine.Cast(p, true);
            verdict = new VerdictScene(cast);
            cageSlots = Math.min(6, accused.size());
            cast.room(cageSlots * 2);
            closeSky = MythicSky.open(cast, center, 48, duration, 16000);
            scenery = new GavelFx.Courtroom(cast, center);
            // Players receive displays first. Dense mob packs use temporary name signs once the cast budget is full.
            List<LivingEntity> signed = new ArrayList<>(victims);
            signed.sort(java.util.Comparator.comparing(e -> !(e instanceof Player)));
            for (LivingEntity v : signed) {
                if (cast.room(1)) {
                    TextDisplay sign = MFx.own(p, label(v.getLocation().add(0, v.getHeight() + 0.7, 0), "ACCUSED: " + v.getName(), STONE));
                    props.add(sign); signs.put(v.getUniqueId(), sign);
                } else {
                    oldNames.put(v.getUniqueId(), v.customName()); nameVisibility.put(v.getUniqueId(), v.isCustomNameVisible());
                    v.customName(Component.text("⚖ ACCUSED: " + v.getName(), TextColor.color(STONE))); v.setCustomNameVisible(true);
                }
                if (!Moves.isBoss(v)) MythicControl.freeze(v, duration);
            }
            VerdictScene.announce(center, "THE COURT RISES", STONE);
            MFx.sound(center, Sound.BLOCK_END_PORTAL_SPAWN, 1.5f, 0.5f);
            MFx.sound(center, Sound.BLOCK_BELL_RESONATE, 2, 0.5f);
            MFx.sound(center, Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.6f);
        }

        boolean choose(boolean cell) {
            if (!deciding) return false;
            if (choice >= accused.size() || Bukkit.getCurrentTick() - lastChoice < 5) return true;
            lastChoice = Bukkit.getCurrentTick();
            LivingEntity target = accused.get(choice++);
            prison.put(target.getUniqueId(), cell);
            verdict.choose(target, cell, Bukkit.getCurrentTick() - started);
            TextDisplay sign = signs.get(target.getUniqueId());
            if (sign != null) sign.text(Component.text(target.getName() + " · " + (cell ? "PRISON" : "DEATH"), TextColor.color(cell ? 0xB3CAFF : 0xF18D9D)));
            deadline = Math.max(40, Bukkit.getCurrentTick() - started) + 60;
            MFx.sound(owner.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, cell ? 0.7f : 1.5f);
            return true;
        }

        int started;
        @Override public boolean tick(int age) {
            if (!owner.isOnline() || owner.isDead() || !owner.getWorld().equals(center.getWorld()) || !center.isChunkLoaded()) return false;
            if (age == 0) started = Bukkit.getCurrentTick();
            if (age % 4 == 0) for (LivingEntity victim : victims) {
                TextDisplay sign=signs.get(victim.getUniqueId());
                if(sign==null)continue;
                if(!victim.isValid() || victim.isDead() || !victim.getWorld().equals(center.getWorld())) {
                    MFx.remove(sign);signs.remove(victim.getUniqueId());
                } else if(victim.getLocation().isChunkLoaded()) sign.teleport(victim.getLocation().add(0,victim.getHeight()+.7,0));
            }
            LivingEntity focus = choice < accused.size() ? accused.get(choice) : victims.getFirst();
            Location dock = focus.isValid() && focus.getWorld().equals(center.getWorld()) ? focus.getLocation() : center;
            scenery.tick(age, dock);
            if (age >= 24 && age < sentencingAt) verdict.spot(dock);
            if (age == 30) for (LivingEntity v : victims.stream().limit(6).toList()) {
                if (Moves.isBoss(v) || !v.isValid() || !v.getWorld().equals(center.getWorld())) continue;
                Location original = v.getLocation();
                if (MythicControl.lift(v, 1.2)) lifted.put(v.getUniqueId(), original);
            }
            deciding = age >= 40 && age < sentencingAt;
            if (deciding && choice < accused.size()) {
                if (age >= deadline || !accused.get(choice).isValid() || accused.get(choice).isDead()
                        || !accused.get(choice).getWorld().equals(center.getWorld())) choose(false);
                if (choice < accused.size() && age % 10 == 0) {
                    owner.sendActionBar(Component.text("⚖ " + accused.get(choice).getName() + " · LEFT: Death · RIGHT: Prison · "
                            + Math.max(0, (deadline - age + 19) / 20) + "s", TextColor.color(STONE)));
                    MythicModule.pauseHud(owner, 12);
                    owner.showTitle(net.kyori.adventure.title.Title.title(
                            Component.text("LEFT = DEATH / RIGHT = PRISON", TextColor.color(0xFFE2A0)),
                            Component.text(accused.get(choice).getName() + " - " + Math.max(0, (deadline - age + 19) / 20)
                                    + "s (defaults to DEATH)", TextColor.color(STONE)),
                            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO,
                                    java.time.Duration.ofMillis(600), java.time.Duration.ZERO)));
                }
                if(choice<accused.size() && age%2==0) verdict.choice(accused.get(choice),Math.max(0,deadline-age),age);
            }
            if (choice >= accused.size()) {
                sentencingAt = Math.min(sentencingAt, Math.max(60, age + 16));
                if (age >= sentencingAt) verdict.hide();
            }
            if (age >= sentencingAt && age < sentencingAt + 60) verdict.fall(dock, age - sentencingAt);
            if (age >= sentencingAt + 60) {
                VerdictScene.announce(dock, "FINAL VERDICT", STONE);
                for (LivingEntity v : victims) {
                    if (!v.isValid() || v.isDead() || !Targets.canHit(owner, v)) continue;
                    if (Moves.isBoss(v)) {
                        if (prison.getOrDefault(v.getUniqueId(), false)) {
                            // PRISON for a boss: chained in place for 5 s and a heavy sentence.
                            VerdictScene.announce(v.getLocation(), "PRISON SENTENCE", 0xB3CAFF);
                            MythicControl.freeze(v, 100);
                            cast.hit(v, pw() * 300);
                        } else {
                            // DEATH for a boss: the full execution burst.
                            verdict.execute(v);
                            VerdictScene.announce(v.getLocation(), "DEATH SENTENCE", STONE);
                            cast.hit(v, pw() * 520);
                        }
                        continue;
                    }
                    lower(v);
                    MythicControl.release(v);
                    if (v instanceof Player player && prison.getOrDefault(v.getUniqueId(), false)) {
                        VerdictScene.prison(player, cageSlots-- > 0);
                    }
                    else {
                        verdict.execute(v);
                        VerdictScene.announce(v.getLocation(), "DEATH SENTENCE", STONE);
                        if (v instanceof Player) cast.trueHit(v, Cine.maxHp(v) * 0.8);
                        else { Damage.deal(owner, v, Math.max(v.getHealth(), Cine.maxHp(v)) * 10 * pw(), DamageType.GENERIC_KILL); }
                    }
                }
                return false;
            }
            return true;
        }

        private void lower(LivingEntity v) {
            Location original = lifted.remove(v.getUniqueId());
            if (original != null && v.isValid() && !v.isDead() && v.getWorld().equals(original.getWorld())) {
                MythicControl.stage(v, original);
                v.setFallDistance(0);
            }
        }

        @Override public void end() {
            courts.remove(owner.getUniqueId(), this);
            closeSky.run(); scenery.close();
            state.ultUntil = Math.min(state.ultUntil, Bukkit.getCurrentTick());
            props.forEach(MFx::remove);
            verdict.close();
            for (LivingEntity v : victims) {
                lower(v);
                MythicControl.release(v);
                if (oldNames.containsKey(v.getUniqueId())) {
                    v.customName(oldNames.get(v.getUniqueId())); v.setCustomNameVisible(nameVisibility.get(v.getUniqueId()));
                }
            }
        }
    }

    void clear() {
        sentences.values().forEach(m -> MFx.remove(m.sign)); sentences.clear();
        scales.values().forEach(MFx::remove); scales.clear();
        trials.clear(); courts.clear();
    }
}
