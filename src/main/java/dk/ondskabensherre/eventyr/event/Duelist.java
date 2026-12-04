package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Lost Duelist: a lone figure on a hilltop on a clear night. It bows when a player comes close; bowing back
 * (sneak twice within 3 s) starts a one-on-one melee duel. Only the challenger can hurt it and it only hurts the
 * challenger. Moves by short teleports (a mannequin has no AI): approach, circle, a telegraphed lunge and a sidestep.
 * Winning leaves a {@link TornMap}. It fades at dawn, when the challenger dies or flees, or after three minutes.
 */
final class Duelist {

    static final NamespacedKey KEY = Keys.key("lost_duelist");
    private static final TextColor PALE = TextColor.color(0xC9D6E3);
    private static final int MAX_HEALTH = 160;
    private static final int FIGHT_TICKS = 20 * 180;

    enum State { WAITING, COUNTDOWN, FIGHTING, DONE }

    private final WorldEventModule module;
    final Mannequin entity;
    private final Location post;
    private final BukkitTask task;
    State state = State.WAITING;
    UUID challenger;
    private int ticks;
    private int stateTicks;
    private int attackCooldown = 20;
    private int lungeCooldown = 120;
    private int lungeWindup;
    private int lungeTicks;
    private Vector lungeDir;
    private int lastBow = -200;
    private int strafeSign = 1;

    private Duelist(WorldEventModule module, Location post) {
        this.module = module;
        this.post = post.clone();
        this.entity = post.getWorld().spawn(post, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setGravity(false);
            m.setPersistent(false);
            m.customName(Component.text("The Lost Duelist", PALE));
            m.setCustomNameVisible(true);
            m.setDescription(Component.text("waits for a fair fight", TextColor.color(0x6F7F8F)));
            AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) hp.setBaseValue(MAX_HEALTH);
            m.setHealth(MAX_HEALTH);
            ItemStack blade = blade();
            if (blade != null) m.getEquipment().setItemInMainHand(blade);
            m.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
        });
        this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.event.Duelist").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    /** Spawns the duelist on the highest natural ground 20–40 blocks from {@code near}, or returns null. */
    static Duelist spawnNear(WorldEventModule module, Player near) {
        World w = near.getWorld();
        Location best = null;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 16; i++) {
            double a = r.nextDouble(Math.PI * 2), d = r.nextDouble(20, 40);
            int x = (int) Math.floor(near.getX() + Math.cos(a) * d), z = (int) Math.floor(near.getZ() + Math.sin(a) * d);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Material m = top.getType();
            if (top.isLiquid() || Tag.LEAVES.isTagged(m) || !m.isSolid()) continue;
            if (!top.getRelative(0, 1, 0).isPassable() || !top.getRelative(0, 2, 0).isPassable()) continue;
            if (best == null || top.getY() + 1 > best.getY()) best = new Location(w, x + 0.5, top.getY() + 1, z + 0.5);
        }
        if (best == null) return null;
        Vector look = near.getLocation().toVector().subtract(best.toVector());
        best.setYaw((float) Math.toDegrees(Math.atan2(-look.getX(), look.getZ())));
        return new Duelist(module, best);
    }

    private static ItemStack blade() {
        ItemDef pick = null;
        for (ItemDef d : Eventyr.get().content().items.values()) {
            if (!"sword".equals(d.type) || d.isMythic() || d.isAscended() || "secret".equals(d.rarity)) continue;
            if ("epic".equals(d.rarity)) { pick = d; break; }
            if (pick == null) pick = d;
        }
        return pick == null ? null : ItemModule.get().create(pick.id, 1);
    }

    boolean valid() {
        return state != State.DONE && entity.isValid();
    }

    /** A sneak by {@code p}; two within 3 s while it waits starts the duel. */
    void bowedBack(Player p) {
        if (state != State.WAITING) return;
        if (p.getLocation().distanceSquared(entity.getLocation()) > 100) return;
        state = State.COUNTDOWN;
        stateTicks = 0;
        challenger = p.getUniqueId();
        bow(true);
        p.showTitle(Title.title(Component.text("The Lost Duelist", PALE), Component.text("accepts.", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(1500), Duration.ofMillis(300))));
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1f, 0.7f);
    }

    private void tick() {
        if (!entity.isValid() || entity.isDead()) {
            if (state != State.DONE) finish();
            return;
        }
        ticks++;
        stateTicks++;
        switch (state) {
            case WAITING -> waiting();
            case COUNTDOWN -> countdown();
            case FIGHTING -> fighting();
            default -> { }
        }
    }

    private void waiting() {
        World w = entity.getWorld();
        long time = w.getTime();
        if (time < 13000 || time >= 23000) { fade("The figure on the hill is gone with the dark."); return; }
        if (ticks % 4 != 0) return;
        Player near = null;
        double best = 144;
        for (Player p : w.getNearbyPlayers(entity.getLocation(), 12)) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            double d = p.getLocation().distanceSquared(entity.getLocation());
            if (d < best) { best = d; near = p; }
        }
        if (near == null) {
            if (entity.getPose() != Pose.STANDING) entity.setPose(Pose.STANDING, true);
            return;
        }
        face(near.getLocation());
        if (best < 64 && ticks - lastBow > 120) {
            lastBow = ticks;
            bow(false);
            near.sendActionBar(Component.text("The figure bows to you.", PALE));
        }
        if (ticks - lastBow == 16) entity.setPose(Pose.STANDING, true);
    }

    private void bow(boolean sound) {
        entity.setPose(Pose.SNEAKING, true);
        if (sound) entity.getWorld().playSound(entity.getLocation(), Sound.ITEM_ARMOR_EQUIP_CHAIN, 1f, 0.6f);
    }

    private void countdown() {
        Player p = challenger();
        if (p == null) { fade(null); return; }
        face(p.getLocation());
        if (stateTicks == 16) entity.setPose(Pose.STANDING, true);
        if ((stateTicks - 1) % 20 != 0) return;
        int step = (stateTicks - 1) / 20;
        boolean go = step >= 3;
        p.showTitle(Title.title(Component.text(go ? "Fight!" : String.valueOf(3 - step), go ? NamedTextColor.RED : NamedTextColor.WHITE),
                Component.empty(), Title.Times.times(Duration.ZERO, Duration.ofMillis(800), Duration.ofMillis(200))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, go ? 0.5f : 1.2f);
        if (go) {
            state = State.FIGHTING;
            stateTicks = 0;
            entity.getWorld().playSound(entity.getLocation(), Sound.ITEM_TRIDENT_RETURN, 1f, 0.6f);
        }
    }

    private void fighting() {
        Player p = challenger();
        if (p == null || p.isDead()) { fade("The duelist bows over you and walks into the night."); return; }
        Location at = entity.getLocation();
        double dist = at.distance(p.getLocation());
        if (dist > 30 || stateTicks > FIGHT_TICKS) { fade("The duelist bows. Perhaps another night."); return; }
        if (attackCooldown > 0) attackCooldown--;
        if (lungeCooldown > 0) lungeCooldown--;

        if (lungeTicks > 0) {
            lungeTicks--;
            move(at.clone().add(lungeDir.clone().multiply(1.3)), 1.3);
            if (entity.getLocation().distance(p.getLocation()) < 1.6) {
                hit(p, 10, 0.9);
                lungeTicks = 0;
            }
            return;
        }
        if (lungeWindup > 0) {
            lungeWindup--;
            face(p.getLocation());
            if (lungeWindup % 3 == 0) entity.getWorld().spawnParticle(Particle.CRIT, at.clone().add(0, 1, 0), 6, 0.3, 0.4, 0.3, 0.1);
            if (lungeWindup == 0) {
                entity.setPose(Pose.STANDING, true);
                lungeDir = p.getLocation().toVector().subtract(at.toVector()).setY(0).normalize();
                lungeTicks = 5;
                entity.getWorld().playSound(at, Sound.ITEM_TRIDENT_RIPTIDE_1, 1f, 1.4f);
            }
            return;
        }
        if (lungeCooldown == 0 && dist > 3 && dist < 8) {
            lungeWindup = 12;
            lungeCooldown = 100 + ThreadLocalRandom.current().nextInt(60);
            entity.setPose(Pose.SNEAKING, true);
            entity.getWorld().playSound(at, Sound.ITEM_CROSSBOW_LOADING_MIDDLE, 1f, 0.6f);
            return;
        }
        if (dist < 2.6) {
            face(p.getLocation());
            if (attackCooldown == 0) {
                attackCooldown = 20;
                hit(p, 8, 0.45);
            } else if (ticks % 2 == 0) {
                Vector side = p.getLocation().toVector().subtract(at.toVector()).setY(0).normalize()
                        .crossProduct(new Vector(0, 1, 0)).multiply(strafeSign * 0.18);
                if (!move(at.clone().add(side), 0.18)) strafeSign = -strafeSign;
                face(p.getLocation());
            }
        } else {
            move(p.getLocation(), 0.27);
        }
    }

    private void hit(Player p, double damage, double knock) {
        entity.swingMainHand();
        Damage.deal(entity, p, damage);
        Damage.knock(p, entity.getLocation(), knock, 0.2);
        World w = p.getWorld();
        w.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.8f);
        w.spawnParticle(Particle.SWEEP_ATTACK, p.getLocation().add(0, 1, 0), 1);
    }

    /** Called when the challenger hits it: sometimes it steps aside. */
    void onHurt(Player by) {
        if (state != State.FIGHTING || ThreadLocalRandom.current().nextDouble() > 0.2) return;
        Location at = entity.getLocation();
        Vector side = by.getLocation().toVector().subtract(at.toVector()).setY(0).normalize()
                .crossProduct(new Vector(0, 1, 0)).multiply(ThreadLocalRandom.current().nextBoolean() ? 2.2 : -2.2);
        if (move(at.clone().add(side), 2.2)) {
            entity.getWorld().playSound(at, Sound.ENTITY_BREEZE_JUMP, 0.8f, 1.4f);
            entity.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 0.2, 0), 8, 0.3, 0.1, 0.3, 0.02);
        }
    }

    /** It lost: the duelist kneels and leaves a torn map for the challenger. */
    void defeated() {
        Player p = challenger();
        Location at = entity.getLocation();
        World w = at.getWorld();
        w.spawnParticle(Particle.SOUL, at.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.03);
        w.playSound(at, Sound.ENTITY_ALLAY_DEATH, 1f, 0.5f);
        if (p != null) {
            Item map = w.dropItem(at.clone().add(0, 0.5, 0), TornMap.create(p));
            map.setOwner(p.getUniqueId());
            map.setGlowing(true);
            AdvancementModule.discover(p, "lost_duelist");
            p.showTitle(Title.title(Component.text("A fair fight", PALE), Component.text("The duelist leaves a torn map.", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(800))));
        }
        finish();
    }

    private Player challenger() {
        Player p = challenger == null ? null : Bukkit.getPlayer(challenger);
        return p != null && p.getWorld().equals(entity.getWorld()) ? p : null;
    }

    private void fade(String message) {
        Player p = challenger();
        if (p != null && message != null) p.sendMessage(Component.text(message, PALE));
        if (entity.isValid()) {
            Location at = entity.getLocation().add(0, 1, 0);
            at.getWorld().spawnParticle(Particle.LARGE_SMOKE, at, 20, 0.3, 0.6, 0.3, 0.01);
            at.getWorld().playSound(at, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1f, 0.7f);
            entity.remove();
        }
        finish();
    }

    void finish() {
        state = State.DONE;
        task.cancel();
        if (entity.isValid() && !entity.isDead()) entity.remove();
        module.duelistGone(this);
    }

    /** Moves toward {@code to} by up to {@code speed} blocks along the ground; false if blocked. */
    private boolean move(Location to, double speed) {
        Location at = entity.getLocation();
        Vector dir = to.toVector().subtract(at.toVector()).setY(0);
        if (dir.lengthSquared() < 1e-4) return true;
        Location next = at.clone().add(dir.normalize().multiply(Math.min(speed, to.toVector().setY(0).distance(at.toVector().setY(0)))));
        Location g = ground(next);
        if (g == null || Math.abs(g.getY() - at.getY()) > 1.1 || g.distanceSquared(post) > 40 * 40) return false;
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        g.setYaw(yaw);
        entity.teleport(g);
        entity.setBodyYaw(yaw);
        return true;
    }

    private void face(Location target) {
        Vector dir = target.toVector().subtract(entity.getLocation().toVector());
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        entity.setRotation(yaw, 0);
        entity.setBodyYaw(yaw);
    }

    private static Location ground(Location l) {
        World w = l.getWorld();
        int x = l.getBlockX(), z = l.getBlockZ();
        for (int y = l.getBlockY() + 1; y >= l.getBlockY() - 2; y--) {
            Block feet = w.getBlockAt(x, y, z);
            if (w.getBlockAt(x, y - 1, z).getType().isSolid() && feet.isPassable() && !feet.isLiquid()
                    && w.getBlockAt(x, y + 1, z).isPassable()) {
                return new Location(w, l.getX(), y, l.getZ(), l.getYaw(), 0);
            }
        }
        return null;
    }
}
