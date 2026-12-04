package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.mob.MobModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import java.util.*;

/** Encounter-owned choreography, breakable honey, rebuilding bone knights and the two independent storm partners. */
final class Sovereigns {
    private final WorldBossFight f;
    private final Map<UUID, Knight> knights = new LinkedHashMap<>();
    private final List<Cocoon> cocoons = new ArrayList<>();
    private LivingEntity rider;
    private Body riderBody;
    private double bird = .7, knight = .3;
    private boolean berserk;
    private long morphAt;
    private final Map<org.bukkit.entity.BlockDisplay, Long> armorShards = new HashMap<>();
    private record ForgedBone(Location from, long began) {}
    private final Map<BlockDisplay, ForgedBone> forgedBones = new LinkedHashMap<>();
    private int formation;
    private final double[] formationScore = new double[3];
    private record Cocoon(Player prisoner, Location at, org.bukkit.entity.BlockDisplay shell, Interaction hitbox, long until, int[] hits) {}
    private static final class Knight {
        final LivingEntity mob; final boolean bone; final int group;
        long downUntil; boolean skull;
        Knight(LivingEntity mob, boolean bone, int group) { this.mob = mob; this.bone = bone; this.group = group; }
    }
    static boolean supports(String id) { return Set.of("vespera", "malakar", "shrike_galewing").contains(id); }
    Sovereigns(WorldBossFight fight) { f = fight; }
    boolean owns(Entity e) { return rider != null && rider.equals(e); }
    int displays() { return riderBody == null ? 0 : riderBody.count(); }
    boolean berserk() { return berserk; }
    boolean primaryAlive() { return rider == null || bird > .0000001; }
    Location attackOrigin() { return rider != null && !primaryAlive() ? rider.getLocation() : f.boss().getLocation(); }

    void phase(int phase) {
        for (BlockDisplay bone : forgedBones.keySet()) f.untrack(bone); forgedBones.clear();
        if (f.def.id.equals("malakar") && phase == 4) { f.body().playClip("collapse"); morphAt = f.now()+24; }
        if (f.def.id.equals("vespera") && phase == 3) f.setHover(f.boss().getLocation().add(0, 4, 0));
        if (f.def.id.equals("vespera") && phase == 3) for (int i=0;i<4;i++) {
            var shard = WProps.block(f, f.boss().getLocation().add((i%2==0?-1:1)*1.5,2+i*.2,0),Material.GOLD_BLOCK,.65f);
            if(shard!=null)armorShards.put(shard,f.now()+30);
        }
        if (f.def.id.equals("shrike_galewing") && phase >= 2 && rider == null) {
            rider = f.spawnProxy(f.ground.center().add(4, 0, 0));
            riderBody = Body.of("shrike_rider", f.color); riderBody.spawn(rider.getLocation(), rider);
            f.body().stage(phase);
            // Preserve damage already dealt while mounted, split in the authored 70/30 ratio.
            double fraction = f.health() / f.maxHealth(); bird = .7 * fraction; knight = .3 * fraction;
            f.hint("dismount", "Shrike is unseated! Both partners have their own health. The survivor goes berserk.");
        }
        wave(phase >= 3 ? 4 : 3);
    }

    double damage(Entity proxy, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) return 0;
        if (!f.def.id.equals("shrike_galewing") || rider == null) return amount;
        double pool = owns(proxy) ? knight : bird;
        double given = Math.min(Math.max(0, amount), pool * f.maxHealth());
        if (owns(proxy)) knight = Math.max(0, knight - given / f.maxHealth());
        else bird = Math.max(0, bird - given / f.maxHealth());
        if (!berserk && (bird <= .0000001 || knight <= .0000001)) {
            berserk = true;
            f.actionBar("A storm partner has fallen - the survivor goes BERSERK!", NamedTextColor.RED);
            WFx.sound(f.ground.center(), Sound.ENTITY_ENDER_DRAGON_GROWL, 2f, 1.4f);
            if (bird <= .0000001) { f.body().remove(); f.boss().setAI(false); }
            if (knight <= .0000001) { riderBody.remove(); rider.setAI(false); }
        }
        return given;
    }

    void tick() {
        int hand = 0;
        for (var it = forgedBones.entrySet().iterator(); it.hasNext();) {
            var entry = it.next(); long age = f.now() - entry.getValue().began();
            if (age >= 160) { f.untrack(entry.getKey()); it.remove(); continue; }
            int index = hand++;
            Location grip = f.boss().getLocation().add(new Vector(index % 2 == 0 ? -1.6 : 1.6,
                    1.8 + (index / 2) * 1.1, .7).rotateAroundY(Math.toRadians(-f.boss().getBodyYaw())));
            double u = Math.clamp(age / 32d, 0, 1);
            Location pos = entry.getValue().from().clone().add(grip.toVector().subtract(entry.getValue().from().toVector()).multiply(u));
            pos.add(0, Math.sin(u * Math.PI) * 2.5, 0); entry.getKey().teleport(pos);
            entry.getKey().setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(-.13f,-.7f,-.13f),
                    new org.joml.Quaternionf().rotateZ((index % 2 == 0 ? -1 : 1) * .35f),
                    new org.joml.Vector3f(.26f, 1.4f, .26f), new org.joml.Quaternionf()));
        }
        if (morphAt > 0 && f.now() >= morphAt) { morphAt=0;f.replaceBody("malakar_dragon");f.body().playClip("reassemble"); }
        for (var it=armorShards.entrySet().iterator();it.hasNext();) {
            var e=it.next();if(f.now()>=e.getValue()){f.untrack(e.getKey());it.remove();}
            else e.getKey().teleport(e.getKey().getLocation().add(0,-.08,0));
        }
        for (Iterator<Cocoon> it = cocoons.iterator(); it.hasNext();) {
            Cocoon c = it.next();
            if (f.now() >= c.until || !c.prisoner.isOnline() || c.prisoner.isDead()
                    || !c.prisoner.getWorld().equals(c.at.getWorld()) || c.hits[0] <= 0) {
                remove(c); it.remove(); continue;
            }
            c.prisoner.setVelocity(new Vector());
            c.prisoner.sendActionBar(Component.text("AMBER TRAP - allies hit the honey! " + c.hits[0] + " hits / "
                    + (c.until - f.now() + 19) / 20 + "s", NamedTextColor.GOLD));
        }
        knights.values().removeIf(k -> !k.mob.isValid() || k.mob.isDead());
        for (Knight k : knights.values()) {
            if (k.skull && f.now() >= k.downUntil) {
                k.skull = false; k.mob.setAI(true); k.mob.setHealth(Math.min(35, k.mob.getAttribute(Attribute.MAX_HEALTH).getValue()));
                k.mob.customName(Component.text("Reassembled Bone Knight", NamedTextColor.WHITE)); k.mob.setCustomNameVisible(false);
            }
            if (k.mob.getLocation().distanceSquared(f.ground.center()) > f.ground.radius() * f.ground.radius()) k.mob.teleport(f.ground.center());
            if (f.def.id.equals("vespera") && !k.skull && f.now() % 40 == 0 && k.mob instanceof Mob mob) {
                LivingEntity target = f.nearestTarget();
                if (target != null) {
                    Vector ahead = Attacks.Cast.flat(target.getLocation().toVector().subtract(f.boss().getLocation().toVector()));
                    Vector right = new Vector(-ahead.getZ(), 0, ahead.getX());
                    Location at = f.boss().getLocation().add(ahead.multiply(4 + (formation == 2 ? k.group * 2 : 0)))
                            .add(right.multiply((k.group - 1) * (formation == 1 ? 5 : 2)));
                    if (f.ground.inside(at)) mob.getPathfinder().moveTo(at);
                }
            }
        }
        if (rider != null && rider.isValid()) {
            if (knight > 0) {
                riderBody.follow(rider.getLocation(), rider.getBodyYaw(), f.now());
                if (f.now() % 20 == 0 && rider instanceof Mob mob) mob.setTarget(f.nearestTarget());
                if (f.now() % (berserk ? 60 : 100) == 0) {
                    LivingEntity target = f.nearestTarget();
                    if (target != null) new Strike(f, "shrike_duel", rider.getLocation(), target.getLocation(), 34, berserk ? 32 : 25).start();
                }
            }
            if (bird > 0 && knight > 0 && f.now() % 240 == 0 && rider.getLocation().distanceSquared(f.boss().getLocation()) > 81) {
                f.hint("rescue", "Galewing is rescuing Shrike - leave the blue circle!");
                Location rescue = rider.getLocation();
                new Strike(f, "galewing_rescue", f.boss().getLocation(), rescue, 40, 28).start();
            }
        }
    }

    /** Actual damage on the vanilla minion is intercepted only for its first lethal fall. */
    void minionDamage(EntityDamageEvent e) {
        Knight k = knights.get(e.getEntity().getUniqueId());
        if (k != null && !k.bone && f.def.id.equals("vespera") && formation == 0) {
            Entity attacker = e.getDamageSource().getCausingEntity();
            if (attacker != null && attacker.getWorld().equals(k.mob.getWorld())) {
                Vector incoming = Attacks.Cast.flat(attacker.getLocation().toVector().subtract(k.mob.getLocation().toVector()));
                if (incoming.dot(Attacks.Cast.flat(k.mob.getLocation().getDirection())) > .25) {
                    e.setDamage(e.getDamage() * .5);
                    WFx.sound(k.mob.getLocation(), Sound.ITEM_SHIELD_BLOCK, .8f, 1.1f);
                }
            }
            return;
        }
        if (k == null || !k.bone || k.skull || e.getFinalDamage() < k.mob.getHealth()) return;
        e.setCancelled(true); k.mob.setHealth(1); k.mob.setAI(false); k.skull = true; k.downUntil = f.now() + 80;
        k.mob.customName(Component.text("SMASH THE SKULL! 4s", NamedTextColor.RED)); k.mob.setCustomNameVisible(true);
        k.mob.getWorld().spawnParticle(Particle.BLOCK, k.mob.getLocation(), 12, .4, .3, .4, Material.BONE_BLOCK.createBlockData());
    }

    void minionHit(EntityDamageEvent e) {
        Entity source = e.getDamageSource().getCausingEntity();
        Knight k = source == null ? null : knights.get(source.getUniqueId());
        if (k != null && !k.bone && e.getEntity() instanceof Player) formationScore[k.group] += e.getFinalDamage();
    }

    void conduct() {
        formation = (formation + 1) % 3;
        int winner = 0; for (int i = 1; i < 3; i++) if (formationScore[i] > formationScore[winner]) winner = i;
        for (Knight k : knights.values()) if (k.group == winner) k.mob.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 0));
        f.actionBar("Vespera conducts " + new String[]{"SHIELD WALL", "PINCER", "SPEARHEAD"}[formation]
                + " - winning drones glow gold!", NamedTextColor.GOLD);
        for (Knight k : knights.values()) if (k.group == winner)
            k.mob.getWorld().spawnParticle(Particle.WAX_ON, k.mob.getLocation().add(0, 1, 0), 10, .4, .6, .4);
        wave(3);
    }

    void wave(int count) {
        boolean bone = f.def.id.equals("malakar");
        for (int i = 0; i < count && f.minionCount() < f.def.max_minions; i++) {
            double angle = (i * 2 * Math.PI / Math.max(1, count)) + f.now() * .03;
            Location at = f.ground.center().add(Math.cos(angle) * 8, .1, Math.sin(angle) * 8);
            EntityType type = bone ? EntityType.WITHER_SKELETON : f.def.id.equals("vespera") ? EntityType.HUSK : EntityType.STRAY;
            LivingEntity mob = (LivingEntity) f.world().spawnEntity(at, type);
            MobModule.base(mob, Attribute.MAX_HEALTH, 45); mob.setHealth(45);
            MobModule.base(mob, Attribute.ATTACK_DAMAGE, 5 * f.mult());
            mob.customName(Component.text(bone ? "Ossuary Knight" : f.def.id.equals("vespera") ? "Hive Drone Knight" : "Storm Squire"));
            if (mob.getEquipment() != null) {
                mob.getEquipment().setHelmet(new org.bukkit.inventory.ItemStack(bone ? Material.SKELETON_SKULL : Material.GOLDEN_HELMET));
                mob.getEquipment().setItemInMainHand(new org.bukkit.inventory.ItemStack(bone ? Material.STONE_AXE : Material.IRON_SWORD));
                mob.getEquipment().setItemInOffHand(new org.bukkit.inventory.ItemStack(Material.SHIELD));
                for (org.bukkit.inventory.EquipmentSlot slot : org.bukkit.inventory.EquipmentSlot.values())
                    if (slot != org.bukkit.inventory.EquipmentSlot.BODY && slot != org.bukkit.inventory.EquipmentSlot.SADDLE)
                        mob.getEquipment().setDropChance(slot, 0);
            }
            f.addMinion(mob); knights.put(mob.getUniqueId(), new Knight(mob, bone, i % 3));
        }
    }

    void cocoon(Player p) {
        if (cocoons.size() >= 2 || cocoons.stream().anyMatch(c -> c.prisoner.equals(p))) return;
        Location at = p.getLocation();
        var shell = WProps.block(f, at.clone().add(0, 1, 0), Material.HONEY_BLOCK, 1.7f);
        if (shell == null) return;
        Interaction box = f.world().spawn(at, Interaction.class, e -> {
            e.setPersistent(false); e.addScoreboardTag(WorldBossModule.TAG); e.setInteractionWidth(2f); e.setInteractionHeight(2.2f); e.setResponsive(true);
        });
        cocoons.add(new Cocoon(p, at, shell, box, f.now() + 100, new int[]{3}));
    }
    void forgeBones(Location source) {
        for (BlockDisplay bone : forgedBones.keySet()) f.untrack(bone); forgedBones.clear();
        for (int i = 0; i < 4; i++) {
            Location from = source.clone().add((i % 2 == 0 ? -1 : 1) * 2, .2, (i / 2 == 0 ? -1 : 1) * 2);
            BlockDisplay bone = WProps.block(f, from, Material.BONE_BLOCK, .3f);
            if (bone != null) forgedBones.put(bone, new ForgedBone(from, f.now()));
        }
    }
    boolean smash(Player player, Entity target) {
        for (Cocoon c : cocoons) if (c.hitbox.equals(target) && !c.prisoner.equals(player) && player.getWorld().equals(c.at.getWorld())
                && player.getLocation().distanceSquared(c.at) <= 25) {
            c.hits[0]--; WFx.sound(c.at, Sound.BLOCK_HONEY_BLOCK_BREAK, 1f, 1.3f); return true;
        }
        return false;
    }
    void bound(org.bukkit.event.player.PlayerMoveEvent e) {
        for (Cocoon c : cocoons) if (c.prisoner.equals(e.getPlayer()) && c.hits[0] > 0 && f.now() < c.until) {
            Location to = e.getTo();
            if (to != null && to.getWorld().equals(c.at.getWorld()) && to.distanceSquared(c.at) > .3) {
                Location stay = c.at.clone(); stay.setYaw(to.getYaw()); stay.setPitch(to.getPitch()); e.setTo(stay);
            }
        }
    }
    private void remove(Cocoon c) { f.untrack(c.shell); c.hitbox.remove(); }
    void cleanup() {
        for (BlockDisplay bone : forgedBones.keySet()) f.untrack(bone); forgedBones.clear();
        for (var shard : armorShards.keySet()) f.untrack(shard); armorShards.clear();
        for (Cocoon c : cocoons) remove(c); cocoons.clear();
        if (riderBody != null) riderBody.remove(); if (rider != null) rider.remove();
        knights.clear();
    }

    /** Independent warned rider/rescue strike, ticked by the fight's ordinary attack list. */
    private final class Strike extends SovereignCast {
        Strike(WorldBossFight fight, String id, Location from, Location to, int warning, double damage) {
            super(fight, attack(id, warning, damage), from, to);
        }
        void start() { f.addCast(this); }
    }
    private static WorldBossDef.AttackDef attack(String id, int ticks, double damage) {
        var a = new WorldBossDef.AttackDef(); a.id = id; a.telegraph = ticks;
        a.params = new com.google.gson.JsonObject(); a.params.addProperty("damage", damage); return a;
    }
}
