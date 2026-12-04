package dk.ondskabensherre.eventyr.ability.sig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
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
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Protective and holy signatures of part one: dome_of_hush (silence + dead projectiles), halo_of_judgement
 * (retaliating halo), lattice_ward (orbiting shards that swallow hits), first_light (dawn zone) and final_verdict
 * (a marching line of executing light).
 */
final class OneWards implements Listener {

    private static final Color GOLD = Color.fromRGB(0xF5D06A);
    private static final TextColor GOLD_TEXT = TextColor.color(0xF5D06A);

    private record Halo(long until, double radius, double damage, Map<UUID, Long> lastFire, TextDisplay display) {}
    private record Ward(List<ItemDisplay> shards, long until, double retort) {}

    private static final Map<UUID, Halo> HALOS = new HashMap<>();
    private static final Map<UUID, Ward> WARDS = new HashMap<>();
    private static Content mobContent;
    private static Map<String, Set<String>> mobAbilities = Map.of();

    private OneWards() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneWards(), OneFx.pl());
        m.registerSignature("dome_of_hush", OneWards::domeOfHush);
        m.registerSignature("halo_of_judgement", OneWards::haloOfJudgement);
        m.registerSignature("lattice_ward", OneWards::latticeWard);
        m.registerSignature("first_light", OneWards::firstLight);
        m.registerSignature("final_verdict", OneWards::finalVerdict);
        OneFx.onDisable(() -> {
            HALOS.clear();
            WARDS.clear();
        });
    }

    private static Entity source(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile p && p.getShooter() instanceof Entity s) return s;
        return d;
    }

    // ------------------------------------------------------------------ dome_of_hush

    /** Ability ids of an Eventyr mob/boss (any "abilities" list in its definition), cached per content snapshot. */
    private static Set<String> abilitiesOf(String mobId) {
        Content c = OneFx.pl().content();
        if (c != mobContent) {
            Map<String, Set<String>> map = new HashMap<>();
            for (String file : new String[]{"mobs", "bosses"}) {
                JsonElement raw = c.raw(file);
                if (raw == null || !raw.isJsonArray()) continue;
                for (JsonElement el : raw.getAsJsonArray()) {
                    if (!el.isJsonObject() || !el.getAsJsonObject().has("id")) continue;
                    Set<String> ids = new HashSet<>();
                    collect(el, ids);
                    map.put(el.getAsJsonObject().get("id").getAsString(), ids);
                }
            }
            mobAbilities = map;
            mobContent = c;
        }
        return mobAbilities.getOrDefault(mobId, Set.of());
    }

    private static void collect(JsonElement el, Set<String> out) {
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            for (Map.Entry<String, JsonElement> en : o.entrySet()) {
                if (en.getKey().equals("abilities") && en.getValue().isJsonArray()) {
                    for (JsonElement a : en.getValue().getAsJsonArray()) {
                        if (a.isJsonObject() && a.getAsJsonObject().has("id")) out.add(a.getAsJsonObject().get("id").getAsString());
                    }
                } else {
                    collect(en.getValue(), out);
                }
            }
        } else if (el.isJsonArray()) {
            for (JsonElement a : (JsonArray) el) collect(a, out);
        }
    }

    /** Keeps every Eventyr ability of {@code e} on a short cooldown (never shortens a longer one). */
    private static void silence(AbilityModule m, LivingEntity e, int ticks) {
        List<String> keys = new ArrayList<>();
        if (e instanceof Player p) {
            List<ItemStack> items = new ArrayList<>(AbilityModule.equipped(p));
            for (int i = 0; i < 9; i++) items.add(p.getInventory().getItem(i));
            for (ItemStack s : items) {
                ItemDef def = ItemModule.defOf(s);
                if (def == null) continue;
                for (AbilityRef a : def.abilities) keys.add(def.id + ":" + a.id);
            }
        } else {
            String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
            if (id != null) for (String a : abilitiesOf(id)) keys.add("_:" + a);
        }
        for (String k : keys) if (m.cooldownLeft(e, k) < ticks) m.setCooldown(e, k, ticks);
    }

    private static boolean domeOfHush(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6);
        int duration = (int) ctx.num("duration", 100);
        Location centre = c.getLocation().add(0, 0.2, 0);
        Set<UUID> hushed = new HashSet<>();
        OneFx.snd(centre, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 1.2f, 0.5f);
        OneFx.snd(centre, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.6f, 0.5f);
        OneFx.fx(centre, Particle.SCULK_CHARGE_POP, 60, radius * 0.5, 0.05);
        Particle.DustOptions dark = new Particle.DustOptions(Color.fromRGB(0x0F2A33), 1.6f);
        OneFx.loop(0, 1, t -> {
            if (t >= duration || !centre.isChunkLoaded()) return false;
            if (t % 2 == 0) {
                for (int i = 0; i < 22; i++) {
                    double u = OneFx.rnd().nextDouble() * 2 - 1, a = OneFx.rnd().nextDouble() * Math.PI * 2;
                    double s = Math.sqrt(1 - u * u);
                    Location l = centre.clone().add(Math.cos(a) * s * radius, Math.abs(u) * radius, Math.sin(a) * s * radius);
                    l.getWorld().spawnParticle(Particle.SCULK_CHARGE, l, 1, 0, 0, 0, 0, (float) a, true);
                }
            }
            if (t % 10 == 0) OneFx.ring(centre, radius, 40, Particle.DUST, dark);
            for (Projectile p : centre.getWorld().getNearbyEntitiesByType(Projectile.class, centre, radius)) {
                if (p.getLocation().distanceSquared(centre) > radius * radius || !hushed.add(p.getUniqueId())) continue;
                if (p.getShooter() instanceof LivingEntity s && (s.equals(c) || !OneFx.foe(c, s))) continue;
                OneFx.fx(p.getLocation(), Particle.SCULK_CHARGE_POP, 6, 0.1, 0.02);
                if (p instanceof Fireball) {
                    OneFx.fx(p.getLocation(), Particle.SMOKE, 10, 0.2, 0.02);
                    p.remove();
                } else {
                    p.setVelocity(new Vector(0, 0, 0));
                }
            }
            if (t % 5 == 0) {
                AbilityModule m = AbilityModule.get();
                for (LivingEntity e : OneFx.near(c, centre, radius)) {
                    if (m != null) silence(m, e, 12);
                    if (t % 20 == 0) {
                        OneFx.fx(e.getEyeLocation().add(0, 0.5, 0), Particle.SCULK_SOUL, 2, 0.1, 0.01);
                        if (e instanceof Player p) p.sendActionBar(Component.text("Silenced", TextColor.color(0x3FA7B5)));
                    }
                }
            }
            return true;
        }, () -> {
            OneFx.snd(centre, Sound.BLOCK_SCULK_CATALYST_BLOOM, 1.2f, 0.7f);
            OneFx.fx(centre, Particle.SCULK_CHARGE_POP, 40, radius * 0.5, 0.05);
        });
        return true;
    }

    // ------------------------------------------------------------------ halo_of_judgement

    private static boolean haloOfJudgement(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        UUID u = c.getUniqueId();
        Halo old = HALOS.remove(u);
        if (old != null) OneFx.kill(old.display());
        int duration = (int) ctx.num("duration", 160);
        TextDisplay ring = OneFx.halo(OneFx.level(c.getEyeLocation().add(0, 0.55, 0)), GOLD_TEXT, 0.9f);
        ring.setTeleportDuration(2);
        Halo h = new Halo(OneFx.now() + duration, ctx.num("radius", 10), ctx.num("damage", 6), new HashMap<>(), ring);
        HALOS.put(u, h);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BELL_RESONATE, 1f, 1.6f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.7f, 1.8f);
        OneFx.fx(c.getEyeLocation().add(0, 0.6, 0), Particle.END_ROD, 20, 0.3, 0.05);
        OneFx.loop(0, 2, t -> {
            if (HALOS.get(u) != h || OneFx.now() > h.until() || !c.isValid() || c.isDead()) return false;
            ring.teleport(OneFx.level(c.getEyeLocation().add(0, 0.55, 0)));
            if (t % 10 == 0) {
                ring.setInterpolationDelay(0);
                ring.setInterpolationDuration(10);
                ring.setTransformation(OneFx.haloTransform(0.9f / 0.2f, t * 0.12));
            }
            if (t % 6 == 0) OneFx.dust(c.getEyeLocation().add(0, 0.55, 0), GOLD, 0.8f, 2, 0.25);
            return true;
        }, () -> {
            if (HALOS.get(u) == h) HALOS.remove(u);
            OneFx.kill(ring);
            if (c.isValid()) OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 1.6f);
        });
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProtectedHurt(EntityDamageByEntityEvent e) {
        if (HALOS.isEmpty() || !(e.getEntity() instanceof LivingEntity victim) || !(source(e) instanceof LivingEntity attacker)) return;
        long now = OneFx.now();
        for (Map.Entry<UUID, Halo> en : new ArrayList<>(HALOS.entrySet())) {
            Entity oe = Bukkit.getEntity(en.getKey());
            if (!(oe instanceof LivingEntity owner) || !owner.getWorld().equals(victim.getWorld())) continue;
            Halo h = en.getValue();
            boolean guarded = victim.equals(owner) || owner instanceof Player op && victim instanceof Player vp && Targets.teammates(op, vp);
            if (!guarded || owner.getLocation().distanceSquared(victim.getLocation()) > h.radius() * h.radius()) continue;
            if (!OneFx.foe(owner, attacker)) continue;
            Long last = h.lastFire().get(attacker.getUniqueId());
            if (last != null && now - last < 10) continue;
            h.lastFire().put(attacker.getUniqueId(), now);
            Location from = owner.getEyeLocation().add(0, 0.55, 0);
            Location to = OneFx.center(attacker);
            OneFx.line(from, to, 0.35, Particle.END_ROD, null);
            OneFx.line(from, to, 0.7, Particle.DUST, new Particle.DustOptions(GOLD, 1.2f));
            to.getWorld().spawnParticle(Particle.FLASH, to, 1, 0, 0, 0, 0, Color.fromARGB(200, 255, 220, 120), true);
            OneFx.snd(from, Sound.BLOCK_BELL_USE, 1.2f, 1.4f);
            OneFx.snd(to, Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.3f, 2f);
            Damage.deal(owner, attacker, h.damage());
        }
    }

    // ------------------------------------------------------------------ lattice_ward

    private static boolean latticeWard(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        UUID u = c.getUniqueId();
        Ward old = WARDS.remove(u);
        if (old != null) OneFx.killAll(old.shards());
        int n = (int) ctx.num("shards", 6);
        int duration = (int) ctx.num("duration", 200);
        List<ItemDisplay> shards = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ItemDisplay d = OneFx.item(c.getLocation().add(0, 1.2, 0), ItemStack.of(Material.AMETHYST_SHARD), 0.55f);
            d.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            shards.add(d);
        }
        Ward w = new Ward(shards, OneFx.now() + duration, ctx.num("retort_damage", 4));
        WARDS.put(u, w);
        OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_CLUSTER_PLACE, 1.2f, 0.8f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.2f);
        OneFx.loop(0, 2, t -> {
            if (WARDS.get(u) != w || OneFx.now() > w.until() || !c.isValid() || c.isDead() || w.shards().isEmpty()) return false;
            Location base = OneFx.level(c.getLocation());
            List<ItemDisplay> list = w.shards();
            for (int i = 0; i < list.size(); i++) {
                double a = Math.PI * 2 * (t / 40.0 + i / (double) list.size());
                Location l = base.clone().add(Math.cos(a) * 1.2, 1.2 + Math.sin(a * 2) * 0.08, Math.sin(a) * 1.2);
                l.setYaw((float) Math.toDegrees(-a));
                list.get(i).teleport(l);
                if (t % 8 == i % 4) OneFx.fx(l, Particle.WAX_OFF, 1, 0.05, 0);
            }
            return true;
        }, () -> {
            if (WARDS.get(u) == w) WARDS.remove(u);
            for (ItemDisplay d : w.shards()) {
                if (d.isValid()) {
                    OneFx.fx(d.getLocation(), Particle.BLOCK, 6, 0.1, 0.05, Material.AMETHYST_BLOCK.createBlockData());
                }
            }
            if (!w.shards().isEmpty() && c.isValid()) OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 1f);
            OneFx.killAll(w.shards());
        });
        return true;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onWardedHit(EntityDamageByEntityEvent e) {
        if (WARDS.isEmpty() || Damage.isAbilityDamage()) return;
        Ward w = WARDS.get(e.getEntity().getUniqueId());
        if (w == null || w.shards().isEmpty() || !(e.getEntity() instanceof LivingEntity owner)) return;
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK && cause != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                && cause != EntityDamageEvent.DamageCause.PROJECTILE) return;
        if (!(source(e) instanceof LivingEntity attacker) || !OneFx.foe(owner, attacker)) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Projectile p) p.remove();
        ItemDisplay shard = w.shards().removeLast();
        Location from = shard.getLocation();
        OneFx.snd(from, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1.4f, 1.5f);
        OneFx.snd(from, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.8f, 1.4f);
        OneFx.fx(from, Particle.BLOCK, 10, 0.15, 0.05, Material.AMETHYST_BLOCK.createBlockData());
        Vector dir = OneFx.center(attacker).toVector().subtract(from.toVector());
        double dmg = w.retort();
        new OneMissile(owner, from, dir).speed(1.4).range(32).width(0.4).homing(attacker, 0.35).visual(shard)
                .trail(l -> OneFx.dust(l, Color.fromRGB(0xB57EDC), 0.9f, 1, 0.02))
                .impact((l, v) -> {
                    OneFx.fx(l, Particle.BLOCK, 14, 0.2, 0.1, Material.AMETHYST_CLUSTER.createBlockData());
                    OneFx.snd(l, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1f, 1.1f);
                    if (v != null) Damage.deal(owner, v, dmg);
                }).launch();
    }

    // ------------------------------------------------------------------ first_light

    private static boolean firstLight(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6);
        int duration = (int) ctx.num("duration", 200);
        double heal = ctx.num("ally_heal", 2), undeadDmg = ctx.num("undead_damage", 3);
        Location centre = OneFx.level(OneFx.ground(c.getLocation(), 4).add(0, 0.1, 0));
        ItemDisplay censer = OneFx.item(centre.clone().add(0, 1.4, 0), OneFx.shown(ctx.item(), Material.LANTERN), 0.7f);
        OneFx.snd(centre, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.6f);
        OneFx.snd(centre, Sound.BLOCK_BELL_RESONATE, 0.8f, 1.2f);
        OneFx.fx(centre.clone().add(0, 1, 0), Particle.END_ROD, 30, radius * 0.3, 0.05);
        OneFx.loop(0, 2, t -> {
            if (t >= duration || !centre.isChunkLoaded() || !c.isValid() || c.isDead()) return false;
            censer.teleport(centre.clone().add(0, 1.4 + Math.sin(t * 0.08) * 0.15, 0));
            for (int i = 0; i < 10; i++) {
                double a = OneFx.rnd().nextDouble() * Math.PI * 2, r = Math.sqrt(OneFx.rnd().nextDouble()) * radius;
                OneFx.fx(centre.clone().add(Math.cos(a) * r, 0.3 + OneFx.rnd().nextDouble() * 2.2, Math.sin(a) * r), Particle.WHITE_ASH, 1, 0, 0);
            }
            OneFx.fx(centre.clone().add(0, 1.6, 0), Particle.END_ROD, 2, 0.2, 0.02);
            if (t % 10 == 0) OneFx.dustRing(centre, radius, 36, GOLD, 1.1f);
            if (t % 40 == 0) {
                OneFx.snd(centre, Sound.BLOCK_BEACON_AMBIENT, 0.6f, 1.8f);
                for (Player p : centre.getWorld().getPlayers()) {
                    if (p.getLocation().distanceSquared(centre) > radius * radius) continue;
                    boolean ally = p.equals(c) || c instanceof Player cp && Targets.teammates(cp, p);
                    if (!ally || p.isDead()) continue;
                    OneFx.heal(p, heal);
                    OneFx.fx(p.getEyeLocation().add(0, 0.4, 0), Particle.HEART, 2, 0.3, 0);
                }
                if (!(c instanceof Player) && c.getLocation().distanceSquared(centre) <= radius * radius) OneFx.heal(c, heal);
            }
            if (t % 20 == 0) {
                for (LivingEntity e : OneFx.near(c, centre, radius)) {
                    if (!OneFx.isUndead(e)) continue;
                    Damage.deal(c, e, undeadDmg, org.bukkit.damage.DamageType.ON_FIRE);
                    e.setFireTicks(Math.max(e.getFireTicks(), 160));
                    OneFx.fx(OneFx.center(e), Particle.FLAME, 8, 0.3, 0.02);
                    OneFx.fx(OneFx.center(e), Particle.END_ROD, 4, 0.3, 0.02);
                }
            }
            return true;
        }, () -> {
            OneFx.kill(censer);
            OneFx.snd(centre, Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 1.6f);
        });
        return true;
    }

    // ------------------------------------------------------------------ final_verdict

    private static boolean finalVerdict(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        var cinematic = dk.ondskabensherre.eventyr.mythic.Cine.skillCast(ctx);
        int windup = (int) ctx.num("windup", 30);
        int length = (int) ctx.num("length", 24);
        // the mythic's finisher hits far harder than its listed numbers: a wider, deadlier line
        double width = ctx.num("width", 4) + 1, dmg = ctx.num("damage", 22) * 1.6, execute = Math.max(0.4, ctx.num("execute_below", 0.3));
        int step = (int) Math.max(1, ctx.num("step_ticks", 2));
        OneFx.root(c, windup);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.2f, 0.8f);
        OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 1f, 0.6f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.8f, 0.9f);
        if (c instanceof Player p) p.sendActionBar(Component.text("The heavens weigh the guilty…", GOLD_TEXT));
        // the raised blade becomes a pillar of light that grows to the sky over the windup (1 display)
        Location base = c.getEyeLocation().add(0, 0.6, 0);
        base.setYaw(0);
        base.setPitch(0);
        BlockDisplay pillar = cinematic == null || cinematic.reserveDisplay()
                ? OneFx.block(base, Material.GOLD_BLOCK.createBlockData(), 0.3f, 0.01f, 0.3f) : null;
        if (pillar != null) {
            pillar.setViewRange(4f);
            pillar.setGlowing(true);
            pillar.setGlowColorOverride(Color.fromRGB(0xFFD25A));
        }
        OneFx.later(1, () -> OneFx.animate(pillar, new Vector3f(-0.2f, 0, -0.2f), new Quaternionf(), new Vector3f(0.4f, 26f, 0.4f), Math.max(2, windup - 2)));
        boolean[] released = {false};
        OneFx.loop(0, 2, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Location hand = c.getEyeLocation().add(0, 0.6, 0);
            OneFx.line(hand, hand.clone().add(0, 26, 0), 0.9, Particle.END_ROD, null);
            // light streams in to the blade from all around, and a gold ring tightens on the ground
            for (int i = 0; i < 6; i++) {
                double u = OneFx.rnd().nextDouble() * Math.PI * 2, y = OneFx.rnd().nextDouble(-1, 1.5);
                Location from = hand.clone().add(Math.cos(u) * 3.2, y, Math.sin(u) * 3.2);
                Vector to = hand.toVector().subtract(from.toVector());
                hand.getWorld().spawnParticle(Particle.END_ROD, from, 0, to.getX(), to.getY(), to.getZ(), 0.1, null, true);
            }
            double r = Math.max(0.6, 4.5 * (1 - t / (double) Math.max(1, windup)));
            OneFx.dustRing(OneFx.level(c.getLocation()).add(0, 0.15, 0), r, 18, Color.fromRGB(0xFFD25A), 1.3f);
            if (t % 6 == 0) OneFx.snd(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f, (float) (0.6 + t / (double) windup));
            if (t % 8 == 4) OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, (float) (0.7 + 1.1 * t / (double) windup));
            // the sky darkens around the raised blade, and the world holds its breath halfway through
            for (int i = 0; i < 6; i++) {
                double u = OneFx.rnd().nextDouble() * Math.PI * 2, y = OneFx.rnd().nextDouble(0, 10);
                hand.getWorld().spawnParticle(Particle.DUST, hand.clone().add(Math.cos(u) * 9, y, Math.sin(u) * 9), 1, 0, 0, 0, 0,
                        new Particle.DustOptions(Color.fromRGB(0x0B0B1E), 2.4f), true);
            }
            if (t == (windup / 4) * 2) {
                OneFx.snd(c.getLocation(), Sound.BLOCK_BELL_USE, 1.2f, 0.5f);
                OneFx.snd(c.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.8f, 1.3f);
                shake(c.getLocation(), 10);
            }
            if (t < windup) return true;
            released[0] = true;
            // the blade falls: a flash, a thunder-crack and a camera kick, then the line of judgement marches out
            Location at = c.getLocation();
            dk.ondskabensherre.eventyr.mythic.Cine.glint(hand, 0xFFD25A);
            OneFx.fx(hand, Particle.END_ROD, 8, 0.2, 0.12);
            OneFx.snd(at, Sound.ITEM_TRIDENT_THUNDER, 1f, 1.2f);
            OneFx.snd(at, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.6f);
            OneFx.snd(at, Sound.BLOCK_BELL_USE, 1f, 0.8f);
            OneFx.snd(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.6f);
            OneFx.snd(at, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1f, 0.7f);
            OneFx.snd(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 1.5f);
            OneFx.fx(at.clone().add(0, 0.3, 0), Particle.EXPLOSION, 1, 0, 0);
            for (int k = 1; k <= 3; k++) OneFx.dustRing(OneFx.level(at).add(0, 0.15, 0), k * 1.6, 14 + k * 8, Color.fromRGB(0xFFE9A0), 1.6f);
            shake(at, 14);
            OneFx.later(4, () -> shake(at, 14));
            OneFx.animate(pillar, new Vector3f(-0.2f, 0, -0.2f), new Quaternionf(), new Vector3f(0.4f, 26f, 0.4f), 1);
            OneFx.later(3, () -> OneFx.kill(pillar));
            Vector dir = c.getLocation().getDirection().setY(0);
            if (dir.lengthSquared() < 1e-4) dir = new Vector(1, 0, 0);
            march(c, OneFx.level(c.getLocation()), dir.normalize(), length, width, dmg, execute, step, damageHit, cinematic);
            return false;
        }, () -> {
            if (!released[0]) OneFx.kill(pillar);
        });
        return true;
    }

    /** Camera kick: the damage-free hurt tilt for players near {@code at}, left then right, reading as a short shake. */
    private static void shake(Location at, double radius) {
        List<Player> near = new ArrayList<>();
        for (Player o : at.getWorld().getPlayers()) if (o.getLocation().distanceSquared(at) <= radius * radius) near.add(o);
        if (near.isEmpty()) return;
        for (Player o : near) o.sendHurtAnimation(90f);
        OneFx.later(2, () -> {
            for (Player o : near) if (o.isOnline()) o.sendHurtAnimation(270f);
        });
    }

    private static void march(LivingEntity c, Location origin, Vector dir, int length, double width, double dmg, double execute, int step, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit, dk.ondskabensherre.eventyr.mythic.Cine.Cast cinematic) {
        Set<UUID> hit = new HashSet<>();
        float yaw = (float) Math.atan2(dir.getX(), dir.getZ());
        int[] shown = {0};
        OneFx.loop(0, step, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(), age -> OneFx.ground(origin.clone().add(dir.clone().multiply(age / step + 1)).add(0, 3, 0), 7), t -> {
            int i = t / step + 1;
            if (i > length || !c.isValid()) return false;
            Location at = OneFx.ground(origin.clone().add(dir.clone().multiply(i)).add(0, 3, 0), 7);
            if (i % 3 == 0) shake(at, 5);
            if (i == length) {
            dk.ondskabensherre.eventyr.mythic.Cine.glint(at.clone().add(0, 1, 0), 0xFFD25A);
                OneFx.fx(at.clone().add(0, 0.5, 0), Particle.FIREWORK, 30, 0.6, 0.25);
                OneFx.snd(at, Sound.BLOCK_BEACON_DEACTIVATE, 1.2f, 1.5f);
                OneFx.snd(at, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.8f, 1.4f);
                verdictBlast(c, at, dmg, damageHit);
            }
            // at most 23 columns (+ the windup pillar = 24 displays per cast); beyond that the line is light alone
            if (shown[0]++ >= 23 || cinematic != null && !cinematic.reserveDisplay()) {
                OneFx.line(at, at.clone().add(0, 9, 0), 0.5, Particle.END_ROD, null);
            } else spawnColumn(at, width, yaw);
            OneFx.fx(at.clone().add(0, 0.2, 0), Particle.END_ROD, 10, width / 3, 0.2, 0.3, 0.02);
            dk.ondskabensherre.eventyr.mythic.Cine.glint(at.clone().add(0, 0.5, 0), 0xFFD25A);
            OneFx.snd(at, Sound.BLOCK_BEACON_POWER_SELECT, 0.9f, 1.4f + (i % 4) * 0.1f);
            for (LivingEntity e : OneFx.near(c, at, width + 1.5)) {
                if (hit.contains(e.getUniqueId())) continue;
                Vector rel = e.getLocation().toVector().subtract(origin.toVector()).setY(0);
                double along = rel.dot(dir);
                double lateral = rel.clone().subtract(dir.clone().multiply(along)).length();
                if (along < i - 1.2 || along > i + 0.5 || lateral > width / 2 + e.getWidth() / 2) continue;
                hit.add(e.getUniqueId());
                if (!OneFx.isBoss(e) && e.getHealth() / OneFx.maxHealth(e) < execute) {
                    OneFx.snd(e.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.8f, 1.6f);
                    OneFx.fx(OneFx.center(e), Particle.END_ROD, 30, 0.3, 0.3);
                    damageHit.accept(e, e.getHealth() + e.getAbsorptionAmount() + 1000);
                } else {
                    damageHit.accept(e, dmg);
                    OneFx.fx(OneFx.center(e), Particle.CRIT, 12, 0.3, 0.2);
                    if (e.isValid() && !e.isDead()) Damage.knock(e, at, OneFx.isBoss(e) ? 0.08 : 0.6, OneFx.isBoss(e) ? 0.08 : 0.75);
            dk.ondskabensherre.eventyr.mythic.Cine.glint(OneFx.center(e), 0xFFD25A);
                }
            }
            return true;
        }), null);
    }

    /**
     * The end of the line: a dome of light bursts where the last column fell, blasting everything within 5 blocks,
     * then embers of light rain over the spot for a second and a half.
     */
    private static void verdictBlast(LivingEntity c, Location at, double dmg, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        Location g = OneFx.level(at).add(0, 0.2, 0);
        OneFx.fx(g.clone().add(0, 0.5, 0), Particle.EXPLOSION, 1, 0, 0);
        OneFx.fx(g.clone().add(0, 1, 0), Particle.END_ROD, 10, 0.3, 0.12);
        OneFx.snd(g, Sound.ENTITY_GENERIC_EXPLODE, 1.3f, 0.6f);
        OneFx.snd(g, Sound.ITEM_TRIDENT_THUNDER, 1f, 0.8f);
        OneFx.snd(g, Sound.BLOCK_BELL_USE, 1.2f, 0.5f);
        shake(g, 16);
        OneFx.later(3, () -> shake(g, 16));
        for (LivingEntity e : OneFx.near(c, g, 5)) {
            damageHit.accept(e, dmg * 0.7);
            if (e.isValid() && !e.isDead()) Damage.knock(e, g, OneFx.isBoss(e) ? 0.1 : 1.0, OneFx.isBoss(e) ? 0.1 : 0.8);
        }
        OneFx.loop(0, 1, t -> {
            if (t < 6) OneFx.dustRing(g, 1 + t * 0.9, 20 + t * 4, Color.fromRGB(t % 2 == 0 ? 0xFFD25A : 0xFFF2C0), 1.7f);
            if (t % 2 == 0) {
                for (int i = 0; i < 6; i++) {
                    double u = OneFx.rnd().nextDouble() * Math.PI * 2, r = OneFx.rnd().nextDouble() * 4;
                    g.getWorld().spawnParticle(Particle.DUST, g.clone().add(Math.cos(u) * r, 2 + OneFx.rnd().nextDouble() * 4, Math.sin(u) * r),
                            1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(0xFFD25A), 1.0f), true);
                }
                OneFx.fx(g.clone().add(0, 2, 0), Particle.END_ROD, 2, 2.5, 0.01);
            }
            return t < 30;
        }, null);
    }

    /** One narrow golden needle on the line: erupts, then thins to a thread and is gone after 10 ticks. */
    private static void spawnColumn(Location at, double width, float yaw) {
        float visibleWidth = 0.22f;
        BlockDisplay col = OneFx.block(at, Material.GOLD_BLOCK.createBlockData(), visibleWidth, 0.1f, 0.14f);
        col.setViewRange(4f);
        col.setTransformation(new org.bukkit.util.Transformation(new Vector3f(-visibleWidth / 2, 0, -0.07f).rotateY(yaw),
                new Quaternionf().rotateY(yaw), new Vector3f(visibleWidth, 0.1f, 0.14f), new Quaternionf()));
        OneFx.later(1, () -> OneFx.animate(col, new Vector3f(-visibleWidth / 2, 0, -0.07f).rotateY(yaw), new Quaternionf().rotateY(yaw),
                new Vector3f(visibleWidth, 9f, 0.14f), 2));
        OneFx.later(4, () -> OneFx.animate(col, new Vector3f(0, 0, -0.07f).rotateY(yaw), new Quaternionf().rotateY(yaw),
                new Vector3f(0.02f, 12f, 0.14f), 5));
        OneFx.later(10, () -> OneFx.kill(col));
    }
}
