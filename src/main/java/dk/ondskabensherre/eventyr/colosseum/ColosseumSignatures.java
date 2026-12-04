package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Signatures of the Colosseum-exclusive items: last_stand (Bloodsand Gladius), clarion_call (Herald's Clarion),
 * roar_of_the_stands (Crowdroar Greatsword), weighted_net (Netcaster's Spear), thumbs_down (Crowd's Verdict),
 * second_wind (Amulet of the Unbowed) and heavens_ruling (Sovereign's Edict). The listener applies the lasting
 * effects (Ovation stacks, Netted bonus, Verdict bolts).
 */
final class ColosseumSignatures implements Listener {

    private static final NamespacedKey VERDICT = Keys.key("colosseum_verdict");
    private static final Color GOLD = Color.fromRGB(0xFFC94A);
    private static final Color BLOOD = Color.fromRGB(0x9E0B0B);

    private record Ovation(int stacks, long last) {}
    private record Net(UUID owner, long until, double bonus) {}

    private final ColosseumModule mod;
    private final Map<UUID, Ovation> ovations = new HashMap<>();
    private final Map<UUID, Net> nets = new HashMap<>();

    ColosseumSignatures(ColosseumModule mod) {
        this.mod = mod;
    }

    void register(AbilityModule m) {
        m.registerSignature("last_stand", this::lastStand);
        m.registerSignature("clarion_call", this::clarionCall);
        m.registerSignature("roar_of_the_stands", this::roarOfTheStands);
        m.registerSignature("weighted_net", this::weightedNet);
        m.registerSignature("thumbs_down", this::thumbsDown);
        m.registerSignature("second_wind", this::secondWind);
        m.registerSignature("heavens_ruling", this::heavensRuling);
    }

    void clear() {
        ovations.clear();
        nets.clear();
    }

    private static long now() {
        return org.bukkit.Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ last_stand

    private boolean lastStand(AbilityContext ctx) {
        if (!(ctx.event() instanceof EntityDamageByEntityEvent e) || ctx.target() == null || !Targets.canHit(ctx.caster(), ctx.target())) return false;
        LivingEntity c = ctx.caster();
        double frac = c.getHealth() / CFx.maxHealth(c);
        double bonus = ctx.num("max_bonus", 0.6) * (1 - frac);
        e.setDamage(e.getDamage() * (1 + bonus));
        Location hit = CFx.center(ctx.target());
        CFx.dust(hit, BLOOD, 1.0f + (float) bonus * 1.5f, 4 + (int) (bonus * 16), 0.3);
        CFx.sound(hit, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f, 0.8f + (float) bonus);
        if (frac < ctx.num("threshold", 0.35)) {
            CFx.heal(c, e.getFinalDamage() * ctx.num("lifesteal", 0.12));
            CFx.p(c.getLocation().add(0, 0.1, 0), Particle.FALLING_DUST, 8, 0.4, 0.05, 0.4, 0, Material.RED_SAND.createBlockData());
            CFx.dust(CFx.center(c), Color.fromRGB(0xD4302A), 1.1f, 6, 0.35);
        }
        return true;
    }

    // ------------------------------------------------------------------ clarion_call

    private boolean clarionCall(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        double r = ctx.num("radius", 12);
        int dur = (int) ctx.num("duration", 160), weaken = (int) ctx.num("weaken", 120), abs = (int) ctx.num("absorption", 1);
        Location at = p.getLocation();
        CFx.sound(at, Sound.ITEM_GOAT_HORN_SOUND_0, 2f, 1.1f);
        CFx.sound(at, Sound.EVENT_RAID_HORN, 0.6f, 1.6f);
        CFx.loop(0, 2, k -> {
            if (k > 6) return false;
            double rr = r * (k + 1) / 7.0;
            CFx.ring(at.clone().add(0, 0.3 + k * 0.1, 0), rr, (int) Math.min(40, 10 + rr * 2.5), GOLD, 1.4f);
            return true;
        });
        Run run = mod.run();
        for (Player o : at.getNearbyPlayers(r)) {
            boolean ally = o.equals(p) || Targets.teammates(p, o) || (run != null && run.isFighter(p.getUniqueId()) && run.isFighter(o.getUniqueId()));
            if (!ally) continue;
            CFx.effect(o, PotionEffectType.STRENGTH, dur, 0);
            CFx.effect(o, PotionEffectType.SPEED, dur, 0);
            CFx.effect(o, PotionEffectType.ABSORPTION, dur, abs);
            CFx.p(o.getLocation().add(0, 1, 0), Particle.TOTEM_OF_UNDYING, 12, 0.4, 0.2);
        }
        for (LivingEntity foe : Targets.near(p, at, r)) {
            if (foe instanceof Player) continue;
            CFx.effect(foe, PotionEffectType.WEAKNESS, weaken, 0);
            CFx.effect(foe, PotionEffectType.GLOWING, weaken, 0);
        }
        return true;
    }

    // ------------------------------------------------------------------ roar_of_the_stands

    private boolean roarOfTheStands(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.target() == null) return false;
        int max = (int) ctx.num("max_stacks", 8);
        long life = (long) ctx.num("stack_ticks", 200);
        Ovation o = ovations.get(p.getUniqueId());
        int stacks = o == null || now() - o.last() > life ? 1 : o.stacks() + 1;
        CFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 0.6f + stacks * 0.15f);
        if (stacks >= max) {
            ovations.remove(p.getUniqueId());
            standingOvation(p, ctx.num("ovation_radius", 6), ctx.num("ovation_damage", 14));
        } else {
            ovations.put(p.getUniqueId(), new Ovation(stacks, now()));
            p.sendActionBar(ovationBar(stacks, max));
        }
        return true;
    }

    private static Component ovationBar(int stacks, int max) {
        return Component.text("Ovation ", TextColor.color(0xFFC94A))
                .append(Component.text("|".repeat(stacks), TextColor.color(0xFFC94A)))
                .append(Component.text("|".repeat(Math.max(0, max - stacks)), TextColor.color(0x5A4A20)));
    }

    private void standingOvation(Player p, double radius, double damage) {
        Location at = p.getLocation();
        CFx.sound(at, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1.2f);
        CFx.sound(at, Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.7f);
        p.sendActionBar(Component.text("STANDING OVATION!", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD));
        Set<UUID> hit = new HashSet<>();
        CFx.loop(0, 1, k -> {
            if (k > 8 || !p.isOnline()) return false;
            double rr = radius * (k + 1) / 9.0;
            Location c = p.getLocation().add(0, 0.2, 0);
            CFx.ring(c, rr, (int) Math.min(36, 8 + rr * 4), GOLD, 1.6f);
            if (k % 2 == 0) CFx.ringParticle(c.clone().add(0, 0.4, 0), rr, 10, Particle.CRIT);
            for (LivingEntity foe : Targets.near(p, c, rr)) {
                if (!hit.add(foe.getUniqueId())) continue;
                Damage.deal(p, foe, damage);
                Damage.knock(foe, c, 1.2, 0.5);
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ weighted_net

    private boolean weightedNet(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        double range = ctx.num("range", 16), radius = ctx.num("radius", 3.5);
        int root = (int) ctx.num("root_ticks", 50), vul = (int) ctx.num("vulnerable_ticks", 100);
        double bonus = ctx.num("bonus", 0.3);
        Location start = p.getEyeLocation().add(0, -0.3, 0);
        Vector vel = start.getDirection().multiply(1.1);
        ItemDisplay net = CFx.temp(start.getWorld().spawn(start, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(new ItemStack(Material.COBWEB));
            d.setTeleportDuration(1);
            d.setBillboard(Display.Billboard.CENTER);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1.4f, 1.4f, 1.4f), new Quaternionf()));
        }));
        CFx.sound(start, Sound.ENTITY_WITCH_THROW, 1f, 0.7f);
        Location pos = start.clone();
        double[] travelled = {0};
        CFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(p.getUniqueId(), () -> pos, k -> {
            if (!net.isValid()) return false;
            Vector step = vel.clone();
            Location next = pos.clone().add(step);
            boolean land = k > 30 || travelled[0] > range;
            Block b = next.getBlock();
            if (!b.isPassable()) land = true;
            if (!land && !Targets.near(p, next, 1.2).isEmpty()) land = true;
            if (land) {
                CFx.kill(net);
                snare(p, pos, radius, root, vul, bonus);
                return false;
            }
            pos.add(step);
            travelled[0] += step.length();
            vel.setY(vel.getY() - 0.06);
            net.teleport(pos);
            if (k % 2 == 0) CFx.p(pos, Particle.WHITE_ASH, 3, 0.2, 0);
            return true;
        }));
        return true;
    }

    private void snare(Player p, Location at, double radius, int root, int vul, double bonus) {
        CFx.sound(at, Sound.BLOCK_WOOL_PLACE, 1.2f, 0.6f);
        CFx.sound(at, Sound.ENTITY_SPIDER_STEP, 1f, 0.8f);
        CFx.ring(at, radius, 24, Color.WHITE, 1.3f);
        CFx.p(at, Particle.BLOCK, 30, radius * 0.4, 0.2, radius * 0.4, 0.1, Material.COBWEB.createBlockData());
        long until = now() + vul;
        for (LivingEntity foe : Targets.near(p, at, radius)) {
            Vector pull = at.toVector().subtract(foe.getLocation().toVector()).setY(0);
            if (pull.lengthSquared() > 0.5) foe.setVelocity(pull.normalize().multiply(0.6).setY(0.1));
            CFx.effect(foe, PotionEffectType.SLOWNESS, root, 6);
            nets.put(foe.getUniqueId(), new Net(p.getUniqueId(), until, bonus));
            CFx.loop(0, 5, k -> {
                Net n = nets.get(foe.getUniqueId());
                if (n == null || now() > n.until() || !foe.isValid()) return false;
                CFx.ring(foe.getLocation().add(0, 0.2, 0), 0.6, 8, Color.WHITE, 0.8f);
                return true;
            });
        }
    }

    // ------------------------------------------------------------------ thumbs_down

    private boolean thumbsDown(AbilityContext ctx) {
        if (ctx.projectile() == null) return false;
        ctx.projectile().getPersistentDataContainer().set(VERDICT, PersistentDataType.STRING,
                ctx.num("threshold", 0.25) + ";" + ctx.num("boss_bonus", 0.8));
        return true;
    }

    private void verdict(EntityDamageByEntityEvent e, Projectile proj, LivingEntity victim, String data) {
        String[] parts = data.split(";");
        double threshold, bossBonus;
        try {
            threshold = Double.parseDouble(parts[0]);
            bossBonus = Double.parseDouble(parts[1]);
        } catch (RuntimeException ex) {
            return;
        }
        if (!(proj.getShooter() instanceof LivingEntity shooter) || !Targets.canHit(shooter, victim)) return;
        double max = CFx.maxHealth(victim);
        double after = victim.getHealth() + victim.getAbsorptionAmount() - e.getFinalDamage();
        if (after > max * threshold) return;
        Location at = CFx.center(victim);
        if (victim instanceof Player || isBoss(victim)) {
            e.setDamage(e.getDamage() * (1 + bossBonus));
            CFx.dust(at, BLOOD, 1.6f, 10, 0.4);
            CFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.5f);
            return;
        }
        e.setDamage(e.getDamage() + victim.getHealth() + victim.getAbsorptionAmount() + 1);
        CFx.p(at, Particle.TOTEM_OF_UNDYING, 30, 0.4, 0.3);
        CFx.dust(at, BLOOD, 1.8f, 14, 0.5);
        CFx.sound(at, Sound.ENTITY_EVOKER_CELEBRATE, 1f, 0.8f);
        CFx.sound(at, Sound.EVENT_RAID_HORN, 0.25f, 1.8f);
        var d = at.getWorld().spawn(at.clone().add(0, 0.8, 0), org.bukkit.entity.TextDisplay.class, td -> {
            td.setPersistent(false);
            td.text(Component.text("THUMBS DOWN", TextColor.color(0xFF3B3B)).decorate(TextDecoration.BOLD));
            td.setBillboard(Display.Billboard.CENTER);
            td.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            td.setShadowed(true);
            td.setTeleportDuration(20);
        });
        CFx.temp(d);
        CFx.later(1, () -> { if (d.isValid()) d.teleport(d.getLocation().add(0, 1.0, 0)); });
        CFx.later(24, () -> CFx.kill(d));
    }

    private static boolean isBoss(LivingEntity e) {
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        Content c = Eventyr.get().content();
        com.google.gson.JsonElement raw = c.raw("bosses");
        if (raw == null || !raw.isJsonArray()) return false;
        for (com.google.gson.JsonElement b : raw.getAsJsonArray()) {
            if (b.isJsonObject() && b.getAsJsonObject().has("id") && id.equals(b.getAsJsonObject().get("id").getAsString())) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ second_wind

    private boolean secondWind(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !(ctx.event() instanceof EntityDamageEvent e) || e.isCancelled()) return false;
        double max = CFx.maxHealth(p);
        if (p.getHealth() - e.getFinalDamage() > max * ctx.num("threshold", 0.2)) return false;
        e.setDamage(0);
        CFx.later(1, () -> {
            if (!p.isOnline() || p.isDead()) return;
            CFx.heal(p, max * ctx.num("heal", 0.3));
            CFx.effect(p, PotionEffectType.RESISTANCE, (int) ctx.num("resist_ticks", 40), 3);
        });
        Location at = p.getLocation();
        CFx.p(at.clone().add(0, 1, 0), Particle.TOTEM_OF_UNDYING, 60, 0.5, 0.5);
        for (int i = 0; i < 6; i++) CFx.dust(at.clone().add(0, i * 0.4, 0), GOLD, 1.4f, 3, 0.25);
        CFx.sound(at, Sound.ITEM_TOTEM_USE, 0.5f, 1.3f);
        p.showTitle(Title.title(Component.text("Refuse to Fall", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD),
                Component.text("The crowd will not let you die.", TextColor.color(0xE8D3A0)),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(400))));
        for (LivingEntity foe : Targets.near(p, at, ctx.num("radius", 5))) Damage.knock(foe, at, 1.4, 0.5);
        return true;
    }

    // ------------------------------------------------------------------ heavens_ruling

    private boolean heavensRuling(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        double range = ctx.num("range", 32), radius = ctx.num("radius", 4.5), damage = ctx.num("damage", 26);
        int shards = (int) ctx.num("shard_count", 4), delay = Math.max(6, (int) ctx.num("delay", 24));
        double shardDamage = ctx.num("shard_damage", 10);
        Location ground = Targets.aim(p, range);
        Block below = ground.getBlock();
        for (int i = 0; i < 6 && below.isPassable() && below.getY() > ground.getWorld().getMinHeight(); i++) below = below.getRelative(0, -1, 0);
        ground = new Location(ground.getWorld(), ground.getX(), below.isPassable() ? ground.getY() : below.getY() + 1, ground.getZ());
        Location target = ground;
        ItemDisplay spear = spear(target.clone().add(0, 24, 0), 4.5f);
        spear.setTeleportDuration(1);
        CFx.sound(target, Sound.BLOCK_BEACON_ACTIVATE, 1.2f, 1.6f);
        CFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(p.getUniqueId(), spear::getLocation, k -> {
            if (!spear.isValid()) return false;
            spear.teleport(target.clone().add(0, 24 - 21.8 * Math.min(1, k / (double) delay), 0));
            if (k < delay || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(spear.getLocation(), p.getUniqueId())) {
                CFx.ring(target.clone().add(0, 0.12, 0), radius, (int) Math.min(32, 10 + radius * 4), GOLD, 1.4f);
                if (k % 4 == 0) CFx.sound(target, Sound.BLOCK_BELL_USE, 0.8f, 1.4f + k * 0.04f);
                return true;
            }
            CFx.p(target.clone().add(0, 0.5, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
            CFx.p(target.clone().add(0, 0.5, 0), Particle.END_ROD, 40, radius * 0.4, 0.3, 0.15);
            CFx.sound(target, Sound.ITEM_TRIDENT_THUNDER, 1.4f, 1.1f);
            for (LivingEntity foe : Targets.near(p, target, radius)) {
                Damage.deal(p, foe, damage);
                foe.setVelocity(foe.getVelocity().add(new Vector(0, 0.6, 0)));
            }
            for (int i = 0; i < shards; i++) {
                double a = Math.PI * 2 * i / Math.max(1, shards);
                Location s = target.clone().add(Math.cos(a) * (radius + 2), 0, Math.sin(a) * (radius + 2));
                shard(p, s, shardDamage);
            }
            CFx.later(20, () -> CFx.kill(spear));
            return false;
        }));
        return true;
    }

    private void shard(Player p, Location at, double damage) {
        ItemDisplay s = spear(at.clone().add(0, 12, 0), 1.8f);
        s.setTeleportDuration(1);
        CFx.loop(8, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(p.getUniqueId(), s::getLocation, k -> {
            if (!s.isValid()) return false;
            s.teleport(at.clone().add(0, 12 - 11.1 * Math.min(1, k / 8.0), 0));
            if (k < 8 || dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(s.getLocation(), p.getUniqueId())) {
                CFx.ring(at.clone().add(0, 0.12, 0), 2, 12, GOLD, 1.0f);
                return true;
            }
            CFx.p(at.clone().add(0, 0.3, 0), Particle.CRIT, 20, 0.6, 0.3);
            CFx.sound(at, Sound.ITEM_TRIDENT_HIT_GROUND, 1f, 1.2f);
            for (LivingEntity foe : Targets.near(p, at, 2)) Damage.deal(p, foe, damage);
            CFx.later(20, () -> CFx.kill(s));
            return false;
        }));
    }

    private static ItemDisplay spear(Location at, float scale) {
        ItemStack model = ItemModule.get() == null ? null : ItemModule.get().create("sovereigns_edict", 1);
        ItemStack show = model == null ? new ItemStack(Material.TRIDENT) : model;
        Quaternionf down = new Quaternionf(new AxisAngle4f((float) Math.toRadians(135), 0, 0, 1));
        return CFx.temp(at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(show);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setGlowing(true);
            d.setGlowColorOverride(Color.fromRGB(0xFFE08A));
            d.setTransformation(new Transformation(new Vector3f(), down, new Vector3f(scale, scale, scale), new Quaternionf()));
        }));
    }

    // ------------------------------------------------------------------ listener

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() && !(e.getDamager() instanceof Player)) return;
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        Entity damager = e.getDamager();
        if (damager instanceof Projectile proj) {
            String data = proj.getPersistentDataContainer().get(VERDICT, PersistentDataType.STRING);
            if (data != null) verdict(e, proj, victim, data);
        }
        Player attacker = damager instanceof Player p ? p : damager instanceof Projectile pr && pr.getShooter() instanceof Player sp ? sp : null;
        if (attacker == null) return;
        Net n = nets.get(victim.getUniqueId());
        if (n != null) {
            if (now() > n.until()) nets.remove(victim.getUniqueId());
            else if (n.owner().equals(attacker.getUniqueId())) e.setDamage(e.getDamage() * (1 + n.bonus()));
        }
        if (damager instanceof Player && !Damage.isAbilityDamage()) {
            Ovation o = ovations.get(attacker.getUniqueId());
            if (o != null && "crowdroar_greatsword".equals(ItemModule.idOf(attacker.getInventory().getItemInMainHand()))) {
                var sig = Eventyr.get().content().signatures.get("roar_of_the_stands");
                long life = sig == null ? 200 : (long) num(sig.params, "stack_ticks", 200);
                if (now() - o.last() > life) ovations.remove(attacker.getUniqueId());
                else e.setDamage(e.getDamage() * (1 + o.stacks() * (sig == null ? 0.04 : num(sig.params, "bonus_per_stack", 0.04))));
            }
        }
    }

    private static double num(com.google.gson.JsonObject o, String key, double fallback) {
        return o != null && o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsDouble() : fallback;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        ovations.remove(e.getPlayer().getUniqueId());
    }
}
