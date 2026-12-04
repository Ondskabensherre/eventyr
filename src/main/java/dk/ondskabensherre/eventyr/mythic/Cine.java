package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Supplier;

/**
 * Cinematic toolkit of the mythic movesets: windups (gathering particles, rising sound, a ground glyph, the caster
 * slowed or lifted), impact frames (flash, layered sound, shock rings, flung shards, camera kick) and aftermaths
 * (lingering embers and a decay sound), all built from particles and display entities that clean themselves up.
 * A {@link Cast} counts the displays of one cast against its budget (24, 40 for ultimates) and caps what a single
 * cast can take from one player, so PvP stays survivable while monsters and bosses take the full numbers.
 */
public final class Cine {
    private Cine() {}

    static final int MOVE_BUDGET = 24, ULT_BUDGET = 40;

    public static double power(String id) { return Power.of(id); }

    /** Shared point of contact for legacy mythic signatures: never a fullscreen FLASH particle. */
    public static void glint(Location at, int rgb) { MFx.flash(at, rgb); }

    public static double powerOf(AbilityContext ctx) {
        return ctx.def() != null && ctx.def().isMythic() ? Power.of(ctx.def().id) : 1;
    }

    // ------------------------------------------------------------------ one cast

    /** One cast of one move: its display budget and the damage it has dealt to each player. */
    public static final class Cast {
        final Player p;
        final String sourceItem;
        private final org.bukkit.inventory.ItemStack sourceStack;
        final boolean ult;
        private final int budget;
        private int displays;
        boolean cancelled;
        private boolean timeDamage;
        Cast timeDamage() { timeDamage = true; return this; }
        private final CastBudget pvp = new CastBudget();
        private final java.util.Set<java.util.UUID> burning = new java.util.HashSet<>();

        public Cast(Player p, boolean ult) {
            this.p = p;
            // Visual-only casts may omit their caster and equipment.
            this.sourceItem = p==null || p.getInventory()==null ? null
                    : dk.ondskabensherre.eventyr.item.ItemModule.idOf(p.getInventory().getItemInMainHand());
            var held = p == null || p.getInventory() == null ? null : p.getInventory().getItemInMainHand();
            this.sourceStack = held == null ? null : held.clone();
            this.ult = ult;
            this.budget = ult && !Mythic77Fx.polished(sourceItem) ? ULT_BUDGET : MOVE_BUDGET;
        }

        /** Reserves {@code n} displays; false (and nothing reserved) when the cast would go over its budget. */
        boolean room(int n) {
            if (displays + n > budget) return false;
            displays += n;
            return true;
        }

        /** Live reusable props outside the mythic package share this cast's display allowance. */
        public boolean reserveDisplay() { return room(1); }

        /** Return a reservation only after removing its prop; the owner must release each prop exactly once. */
        public void releaseDisplay() {
            if (displays > 0) displays--;
        }

        /**
         * Deals {@code amount} through {@link Damage#deal}. Players take 40% of it, and one cast never takes more than
         * 55% of a player's max health (90% for an ultimate): no single move one-shots a full-health player.
         */
        public void hit(LivingEntity t, double amount) {
            hitFrom(p, t, amount);
        }

        /** Summoned mythic attacks share the owner's PvP budget but retain their uncredited damage source. */
        void hitFrom(LivingEntity source, LivingEntity t, double amount) {
            hitFrom(source, t, amount, DamageType.MAGIC);
        }

        void hitType(LivingEntity t, double amount, DamageType type) {
            hitFrom(p, t, amount, type);
        }

        private void hitFrom(LivingEntity source, LivingEntity t, double amount, DamageType type) {
            if (cancelled || !p.isOnline() || p.isDead() || !Double.isFinite(amount) || amount <= 0 || !Targets.canHit(p, t)) return;
            double original = amount;
            // Capture identity at cast creation; swapping equipment cannot change this cast's balance.
            // Keep original unscaled for a deferred time replay, which enters this pipeline once again.
            amount *= Mythic77Balance.scale(sourceItem);
            var def = dk.ondskabensherre.eventyr.item.ItemModule.defOf(sourceStack);
            if (def != null && def.isMythic()) amount *= 1
                    + dk.ondskabensherre.eventyr.reforge.ReforgeModule.mythicDamageBonus(sourceStack)
                    + dk.ondskabensherre.eventyr.enchant.EventyrEnchanting.damageBonus(sourceStack, t);
            // Store the unmultiplied amount when time defers this hit. The final replay applies the live
            // owner multiplier once, before the existing player allowance, rather than amplifying it twice.
            if (timeDamage) amount *= dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timedamage", 1);
            if (t instanceof Player tp) {
                double max = maxHp(tp);
                double cap = max * (ult ? 0.9 : 0.55);
                double give = pvp.take(tp.getUniqueId(), cap, amount * 0.4);
                if (give <= 0.05) return;
                amount = give;
            }
            Pending before = pending;
            pending = new Pending(this, source, t, amount, original);
            try {
                Damage.deal(source, t, amount, type);
                if (sourceStack != null && !sourceStack.getEnchantments().isEmpty()) {
                    int fire = sourceStack.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.FIRE_ASPECT);
                    if (fire > 0 && !(t instanceof Player)) t.setFireTicks(Math.max(t.getFireTicks(), Math.min(2, fire) * 80));
                    else if (fire > 0 && burning.add(t.getUniqueId())) {
                        // Native fire ticks bypass a cast's PvP allowance. Keep those ticks in this same budget.
                        for (int i=1;i<=Math.min(2,fire)*4;i++) MFx.later(p,i*20,()-> {
                            if (!cancelled && t.isValid() && !t.isDead() && t.getWorld().equals(p.getWorld())) {
                                hitType(t,2.5,DamageType.ON_FIRE);
                                t.getWorld().spawnParticle(Particle.FLAME,MFx.center(t),2,.15,.2,.15,.01);
                            }
                        });
                    }
                }
            }
            finally { pending = before; }
        }

        /** Armor-independent execution damage, still inside this cast's player budget. */
        void trueHit(LivingEntity t, double amount) {
            if (cancelled || !p.isOnline() || p.isDead() || !Double.isFinite(amount) || amount <= 0 || !Targets.canHit(p, t)) return;
            if (t instanceof Player) {
                amount = pvp.take(t.getUniqueId(), maxHp(t) * (ult ? 0.9 : 0.55), amount);
                if (amount <= 0) return;
            }
            MythicLocks.exactHit(p, t, amount);
        }

        /** Hits and knocks every target in {@code list} away from {@code from}. */
        void blast(List<LivingEntity> list, Location from, double amount, double knock, double up) {
            for (LivingEntity t : list) {
                hit(t, amount);
                Cine.knock(t, from, knock, up);
            }
        }
    }

    /** Captured cast identity for encounter defenses, even after the caster switches weapons. */
    public static String damageItem() { return pending == null ? null : pending.cast.sourceItem; }

    // Legacy item abilities and their cinematic echoes retain one cast, even through delayed callbacks.
    private static final Map<AbilityContext, Cast> SKILLS = new WeakHashMap<>();
    private static Cast parent;
    private record Pending(Cast cast, LivingEntity source, LivingEntity target, double amount, double original) {}
    private static Pending pending;

    static Cast currentCast() { return pending == null ? null : pending.cast; }

    /** A cancelled time-save hit is scaled for PvP once, when its saved damage actually lands. */
    static double deferredAmount(EntityDamageEvent event) {
        return pending != null && pending.target.equals(event.getEntity()) ? pending.original : event.getDamage();
    }

    public static Cast skillCast(AbilityContext ctx) {
        if (ctx.player() == null || ctx.def() == null || !ctx.def().isMythic()) return null;
        return SKILLS.computeIfAbsent(ctx, key -> parent != null ? parent : new Cast(ctx.player(), false));
    }

    /** Non-mythic users of a library/signature retain their ordinary damage path. */
    public static ObjDoubleConsumer<LivingEntity> damage(AbilityContext ctx) {
        Cast cast = skillCast(ctx);
        return cast == null ? (target, amount) -> Damage.deal(ctx.caster(), target, amount) : cast::hit;
    }

    /** Recording a crowd cannot multiply the replay's damage to a single boss. */
    public static ObjDoubleConsumer<LivingEntity> limitedDamage(AbilityContext ctx, double maximum) {
        Cast cast = skillCast(ctx);
        if (cast == null) return damage(ctx);
        CastBudget budget = new CastBudget();
        return (target, amount) -> cast.hit(target, budget.take(target.getUniqueId(), maximum, amount));
    }

    public static boolean child(AbilityContext ctx, Supplier<Boolean> action) {
        Cast before = parent;
        parent = skillCast(ctx);
        try { return action.get(); }
        finally { parent = before; }
    }

    /** Registered after damage bonuses: Condemn, Umbral and equipment cannot amplify a reserved PvP allowance. */
    static final class Limits implements Listener {
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void beforeDeathSaves(EntityDamageEvent e) { cap(e); }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void cap(EntityDamageEvent e) {
            Pending hit = pending;
            if (hit != null && e.getEntity() instanceof Player && hit.target.equals(e.getEntity())
                    && hit.source.equals(e.getDamageSource().getCausingEntity()) && e.getDamage() > hit.amount) {
                e.setDamage(hit.amount);
            }
        }
    }

    static double maxHp(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    /** Knockback away from {@code from}; bosses only flinch. */
    static void knock(LivingEntity t, Location from, double strength, double up) {
        if (!t.isValid()) return;
        Vector v = t.getLocation().toVector().subtract(from.toVector()).setY(0);
        if (v.lengthSquared() < 1e-4) v = new Vector(Math.random() - 0.5, 0, Math.random() - 0.5);
        v.normalize().multiply(strength).setY(up);
        Moves.push(t, v);
    }

    /** Pulls {@code t} toward {@code to}; bosses only lean. */
    static void pull(LivingEntity t, Location to, double strength) {
        Vector v = to.toVector().subtract(t.getLocation().toVector());
        if (v.lengthSquared() < 0.5) return;
        Moves.push(t, v.normalize().multiply(strength));
    }

    // ------------------------------------------------------------------ item-ability takeover

    /**
     * Runs a mythic's own cinematic version of one of its item abilities in place of the plain one: same cooldown key
     * and length as the item's ability, the click claimed so the generic ability does not fire too. Always returns
     * null (for {@link Moveset#override}).
     */
    static AbilityRef takeOver(Player p, ItemDef def, AbilityRef ref, String name, Runnable move) {
        AbilityModule am = AbilityModule.get();
        Input.claim(p);
        String key = def.id + ":" + ref.id;
        if (am != null) {
            long left = am.cooldownLeft(p, key);
            if (left > 0) {
                p.sendActionBar(Component.text(name + " · " + String.format(Locale.ROOT, "%.1f", left / 20.0) + "s", TextColor.color(0xFF7A7A)));
                MythicModule.pauseHud(p, 20);
                return null;
            }
            am.setCooldown(p, key, ref.cooldown);
        }
        move.run();
        return null;
    }

    static AbilityRef ref(ItemDef def, String id) {
        if (def == null) return null;
        for (AbilityRef r : def.abilities) if (id.equals(r.id)) return r;
        return null;
    }

    static double param(ItemDef def, String ability, String key, double fallback) {
        AbilityRef r = ref(def, ability);
        return r == null ? fallback : r.num(key, fallback);
    }

    // ------------------------------------------------------------------ anticipation

    /**
     * A windup of {@code ticks} ticks at a point that follows {@code at}: dark-edged motes of {@code rgb}
     * gather below the sight line, {@code sound} rises in pitch, and an open ground seal of {@code glyph}
     * grows under the caster (no displays) and the caster is slowed ({@code lift} also floats
     * them). {@code then} runs on the release frame unless the caster died or left.
     */
    static void windup(Cast c, Supplier<Location> at, int ticks, int rgb, Particle accent, Sound sound, float pitch0, float pitch1,
                       double radius, Material glyph, boolean lift, Runnable then) {
        Player p = c.p;
        World w = p.getWorld();
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks + 2, lift ? 3 : 1, false, false, false));
        // The material parameter denotes a ground seal; its outline is particle-only.
        float gr = (float) Math.max(1.6, radius * 1.4);
        MFx.start(c.p, new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (c.cancelled || !p.isOnline() || p.isDead() || !p.getWorld().equals(w)) return false;
                Location l = at.get();
                double f = age / (double) Math.max(1, ticks);
                double r = radius * (1 - f) + 0.25;
                // Gather below the sight line, with open space around the point being aimed at.
                Location focus = l.clone();
                if (focus.distanceSquared(p.getEyeLocation()) < 6.25)
                    focus = MFx.hand(p).add(MFx.flat(p.getLocation().getDirection()).multiply(0.65));
                if (age % 2 == 0) for (int i = 0; i < 4; i++) {
                    double a = age * 0.25 + i * Math.PI / 2;
                    Location mote = focus.clone().add(Math.cos(a) * r, -0.18 + Math.sin(a * 2) * 0.12, Math.sin(a) * r);
                    MFx.dust(mote, 0x16131F, 0.9f, 1, 0);
                    MFx.dust(mote.clone().add(0, 0.04, 0), rgb, 0.5f, 1, 0);
                    if (i == 0 && accent != null) MFx.fx(accent, mote, 1, 0, 0.005);
                }
                if (age % 4 == 0) MFx.sound(l, sound, 0.4f + (float) f * 0.3f, pitch0 + (pitch1 - pitch0) * (float) f);
                if (glyph != null && age % 3 == 0) {
                    Location foot = groundUnder(p.getLocation()).add(0, 0.12, 0);
                    for (int i = 0; i < 8; i++) {
                        double a = age * 0.08 + Math.PI * 2 * i / 8;
                        MFx.dust(foot.clone().add(Math.cos(a) * gr * 0.5, 0, Math.sin(a) * gr * 0.5), rgb, 0.6f, 1, 0);
                    }
                }
                if (lift) {
                    p.setVelocity(new Vector(0, 0.06, 0));
                    p.setFallDistance(0);
                }
                if (age + 1 >= ticks) {
                    then.run();
                    return false;
                }
                return true;
            }

        });
    }

    /** Windup at a fixed point. */
    static void windup(Cast c, Location at, int ticks, int rgb, Particle accent, Sound sound, float pitch0, float pitch1,
                       double radius, Material glyph, boolean lift, Runnable then) {
        Location fixed = at.clone();
        windup(c, () -> fixed, ticks, rgb, accent, sound, pitch0, pitch1, radius, glyph, lift, then);
    }

    /** A ground telegraph at {@code at}: a spinning dust ring of {@code radius} filling inward for {@code ticks}. */
    static void telegraph(Location at, double radius, int ticks, int rgb, Particle accent) {
        Location c = at.clone().add(0, 0.15, 0);
        MFx.start(age -> {
            if (age >= ticks) return false;
            if (age % 2 == 0) {
                double spin = age * 0.12;
                int pts = (int) Math.min(36, 12 + radius * 3);
                for (int i = 0; i < pts; i++) {
                    double a = spin + Math.PI * 2 * i / pts;
                    MFx.dust(c.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius), rgb, 1.3f, 1, 0);
                }
                MFx.ring(c, radius * (age / (double) ticks), 10, l -> MFx.fx(accent, l, 1, 0.02, 0));
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ impact

    /**
     * The hit frame: a split glint, restrained element sparks, layered sounds, an open shock ring
     * (no displays), up to three small flung shards of {@code shard} and a camera kick for players within reach.
     */
    static void impact(Cast c, Location at, double radius, int rgb, Particle element, Material shard, int shards,
                       Sound s1, float p1, Sound s2, float p2, Sound s3, float p3) {
        MFx.flash(at, rgb);
        // Silhouette first, then a few outward element sparks. No white particle cloud at eye height.
        MFx.fx(Particle.SMOKE, at.clone().add(0, -0.15, 0), 3, 0.16, 0.01);
        MFx.fx(element, at, (int) Math.min(12, 4 + radius), Math.min(1.2, radius * 0.18), 0.035);
        MFx.dust(at.clone().add(0, -0.15, 0), rgb, 0.85f, 4, Math.min(0.8, radius * 0.2));
        float vol = (float) Math.min(2.5, 0.9 + radius * 0.12);
        MFx.sound(at, s1, vol, p1);
        MFx.sound(at, s2, vol * 0.8f, p2);
        MFx.sound(at, s3, vol * 0.7f, p3);
        shock(c, at, (float) radius, shard, rgb, 6);
        shards(c, at, Math.min(3, shards), shard, 0.25 + radius * 0.02, 0.18f, 16);
        shake(at, radius * 2.5 + 6, radius >= 5 ? 2 : 1);
    }

    /** Hollow expanding shock front; does not spend any display allowance. */
    static void shock(Cast c, Location at, float radius, Material m, int rgb, int grow) {
        MFx.disc(c.p, groundUnder(at), radius, grow, rgb);
    }

    /** {@code n} small blocks of {@code m} flung outward and up from {@code at}, tumbling, shrinking and gone. */
    static void shards(Cast c, Location at, int n, Material m, double speed, float size, int life) {
        if (m == null || n <= 0) return;
        if (Mythic77Fx.polished(c.sourceItem)) {
            Mythic77Fx.shards(Mythic77Fx.theme(c.sourceItem),c,at,m,n);
            return;
        }
        int k = 0;
        while (k < n && c.room(1)) k++;
        if (k == 0) return;
        List<BlockDisplay> ds = new ArrayList<>(k);
        List<Vector> vel = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            BlockDisplay d = MFx.block(c.p, MFx.flat0(at), m, size, size, size, null);
            d.setTeleportDuration(2);
            ds.add(d);
            double a = Math.PI * 2 * i / k + Math.random() * 0.5;
            vel.add(new Vector(Math.cos(a), 0.6 + Math.random() * 0.7, Math.sin(a)).multiply(speed * (0.7 + Math.random() * 0.6)));
        }
        Location[] pos = new Location[k];
        for (int i = 0; i < k; i++) pos[i] = MFx.flat0(at);
        MFx.start(c.p, new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age >= life) return false;
                if (age % 2 == 0) {
                    for (int i = 0; i < ds.size(); i++) {
                        BlockDisplay d = ds.get(i);
                        if (!d.isValid()) continue;
                        Vector v = vel.get(i);
                        pos[i].add(v.clone().multiply(2));
                        v.setY(v.getY() - 0.09);
                        d.teleport(pos[i]);
                        float s = size * (1 - age / (float) life);
                        MFx.shape(d, new Vector3f(-s / 2, -s / 2, -s / 2), new Quaternionf().rotateXYZ(age * 0.4f + i, age * 0.3f, i), new Vector3f(s, s, s), 2);
                    }
                }
                return true;
            }

            @Override
            public void end() {
                for (BlockDisplay d : ds) MFx.remove(d);
            }
        });
    }

    /**
     * BlockDisplay copies of up to {@code n} real surface blocks around {@code at} (the blocks themselves are never
     * touched). Returned at their block positions; the caller moves and removes them.
     */
    static List<BlockDisplay> debris(Cast c, Location at, double radius, int n) {
        List<BlockDisplay> out = new ArrayList<>();
        World w = at.getWorld();
        for (int tries = 0; tries < n * 4 && out.size() < n; tries++) {
            double a = Math.random() * Math.PI * 2, r = 2 + Math.random() * (radius - 2);
            Location probe = at.clone().add(Math.cos(a) * r, 3, Math.sin(a) * r);
            Block b = probe.getBlock();
            for (int i = 0; i < 8 && b.isPassable(); i++) b = b.getRelative(0, -1, 0);
            if (b.isPassable() || b.getType().isAir() || !b.getType().isSolid()) continue;
            if (!c.room(1)) break;
            BlockData data = b.getBlockData().clone();
            Location l = b.getLocation().add(0.5, 1.0, 0.5);
            BlockDisplay d = MFx.spawn(MFx.flat0(l), BlockDisplay.class, e -> {
                e.setBlock(data);
                e.setTransformation(new Transformation(new Vector3f(-0.35f, -0.35f, -0.35f), new Quaternionf(), new Vector3f(0.7f, 0.7f, 0.7f), new Quaternionf()));
                e.setTeleportDuration(2);
                e.setViewRange(1.5f);
            });
            out.add(d);
        }
        return out;
    }

    /** A glowing bar from {@code a} to {@code b} that stays {@code life} ticks, then thins to nothing. */
    static BlockDisplay beam(Cast c, Location a, Location b, float thick, Material m, int rgb, int life) {
        if (!c.room(1)) return null;
        BlockDisplay d = MFx.block(c.p, MFx.flat0(a), m, thick, thick, 0.1f, Color.fromRGB(rgb));
        d.setViewRange(3f);
        MFx.stretch(d, a, b, thick * 0.3f, 0);
        MFx.later(1, () -> { if (d.isValid()) MFx.stretch(d, a, b, thick, 2); });
        MFx.later(life, () -> { if (d.isValid()) MFx.stretch(d, a, b, 0.01f, 4); });
        MFx.later(life + 5, () -> MFx.remove(d));
        return d;
    }

    /** A column of light on {@code base} that grows, holds for {@code hold} ticks, then narrows away. */
    static void pillar(Cast c, Location base, float width, float height, int rgb, int grow, int hold) {
        if (!c.room(1)) return;
        float coreWidth = Math.min(0.65f, width);
        BlockDisplay d = MFx.own(c.p, MFx.pillar(groundUnder(base), coreWidth, height, grow, rgb));
        MythicVisuals.column(c, base, Math.min(2.2, width), height, grow + hold + 6, rgb);
        MFx.later(grow + hold, () -> MFx.pillarTo(d, 0.01f, height * 1.2f, 6));
        MFx.later(grow + hold + 7, () -> MFx.remove(d));
    }

    /** A cube display centred on {@code at} (scale it with {@link #size}). */
    static BlockDisplay orb(Cast c, Location at, Material m, float size, int rgb) {
        if (!c.room(1)) return null;
        BlockDisplay d = MFx.block(c.p, MFx.flat0(at), m, size, size, size, rgb < 0 ? null : Color.fromRGB(rgb));
        d.setViewRange(3f);
        return d;
    }

    /** Re-sizes a centred cube display, spinning it by {@code yaw}/{@code pitch} radians, over {@code ticks}. */
    static void size(Display d, float s, float yaw, float pitch, int ticks) {
        if (d == null || !d.isValid()) return;
        Quaternionf q = new Quaternionf().rotateY(yaw).rotateX(pitch);
        Vector3f off = new Vector3f(-s / 2, -s / 2, -s / 2);
        q.transform(off);
        MFx.shape(d, off, q, new Vector3f(s, s, s), ticks);
    }

    /** Shrinks a display to nothing over {@code ticks}, then removes it. */
    static void fadeOut(Display d, int ticks) {
        if (d == null || !d.isValid()) return;
        Transformation t = d.getTransformation();
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(t.getTranslation().mul(0.02f), t.getLeftRotation(), new Vector3f(0.001f, 0.001f, 0.001f), t.getRightRotation()));
        MFx.later(ticks + 1, () -> MFx.remove(d));
    }

    /** The first solid ground at or below {@code l} (up to 6 blocks), as the top of that block. */
    static Location groundUnder(Location l) {
        Block b = l.getBlock();
        for (int i = 0; i < 6 && b.isPassable(); i++) b = b.getRelative(0, -1, 0);
        Location out = b.isPassable() ? l.clone() : b.getLocation().add(0.5, 1, 0.5);
        out.setX(l.getX());
        out.setZ(l.getZ());
        return out;
    }

    // ------------------------------------------------------------------ camera and aftermath

    /** Camera-shake substitute: a tiny velocity kick and a hurt-tilt pulse for every player within {@code radius}. */
    static void shake(Location at, double radius, int pulses) {
        for (Player o : at.getWorld().getPlayers()) {
            if (o.getLocation().distanceSquared(at) > radius * radius) continue;
            if (o.getGameMode() == org.bukkit.GameMode.CREATIVE || o.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            o.setVelocity(o.getVelocity().add(new Vector(Math.random() - 0.5, 0.25, Math.random() - 0.5).multiply(0.12)));
        }
        MFx.quake(at, radius, pulses);
    }

    /** Low, open ultimate punctuation; sight and weapon-specific sky rules remain readable. */
    static void ultFlash(Player p, int rgb, String glyph) {
        MFx.disc(p, p.getLocation(), 1.7, 4, rgb);
        MFx.sound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.35f, 0.65f);
    }

    /**
     * Aftermath: {@code ticks} of {@code linger} particles and dust drifting up over {@code radius}, then {@code decay}
     * and a last puff of smoke.
     */
    static void linger(Location at, double radius, int ticks, int rgb, Particle linger, Sound decay, float pitch) {
        Location c = at.clone();
        MFx.start(age -> {
            if (age >= ticks) {
                MFx.sound(c, decay, 0.8f, pitch);
                MFx.fx(Particle.LARGE_SMOKE, c, 6, radius * 0.3, 0.02);
                return false;
            }
            if (age % 3 == 0) {
                c.getWorld().spawnParticle(linger, c, 4, radius * 0.45, 0.4, radius * 0.45, 0.015, null, false);
                if (age % 6 == 0) MFx.dust(c.clone().add(0, 0.3, 0), rgb, 0.9f, 3, radius * 0.4);
            }
            return true;
        });
    }
}
