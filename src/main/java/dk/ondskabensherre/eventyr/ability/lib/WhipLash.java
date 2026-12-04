package dk.ondskabensherre.eventyr.ability.lib;

import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Zombie;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every whip attack lashes out in 3D: a chain of {@code eventyr:<whip>_lash} segments (server-side display entities,
 * so everyone sees it) arcs overhead, unfurls toward the target, cracks at the tip and recoils with a droop.
 * Whips also reach further than a sword: a target 3-{@value #REACH} blocks away is hit when the tip cracks.
 * Visual budget: at most {@value #MAX_SEGMENTS} displays per lash, one lash per player, 9 ticks.
 */
public final class WhipLash implements Module, Listener {

    static final double REACH = 5.0;
    static final double VANILLA_REACH = 3.0;
    static final int MAX_SEGMENTS = 14;
    static final int CRACK = 3;
    static final int LIFE = 9;
    private static final double[] EXTEND = {0.28, 0.5, 0.76, 1.0, 0.96, 0.78, 0.55, 0.34, 0.18};

    private final Map<UUID, Lash> active = new HashMap<>();
    private final Map<UUID, Integer> lastUse = new HashMap<>();
    /** Lashes started since enable (for /eventyr selftest-style checks and the stress report). */
    public static int started;

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("whiptest")
                .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                .executes(this::testCmd), "Lash every whip once on a dummy and check the lash spawns and cleans up (admin)");
    }

    @Override
    public void disable() {
        for (Lash l : new ArrayList<>(active.values())) l.cleanup();
        active.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)
            lastUse.put(e.getPlayer().getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player p = e.getPlayer();
        Integer used = lastUse.get(p.getUniqueId());
        if (used != null && Bukkit.getCurrentTick() - used <= 1) return;     // right-click swing, not an attack
        lash(p, p.getInventory().getItemInMainHand(), true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Lash l = active.remove(e.getPlayer().getUniqueId());
        if (l != null) l.cleanup();
        lastUse.remove(e.getPlayer().getUniqueId());
    }

    /** Starts a lash for whatever whip {@code who} holds. Returns false when it is not a whip. */
    public boolean lash(LivingEntity who, ItemStack stack, boolean reachAttack) {
        ItemDef def = stack == null ? null : ItemModule.defOf(stack);
        if (def == null || !"whip".equals(def.type)) return false;
        Lash old = active.remove(who.getUniqueId());
        if (old != null) old.cleanup();
        Location eye = who.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult hit = who.getWorld().rayTrace(eye, dir, REACH, FluidCollisionMode.NEVER, true, 0.35,
                en -> Targets.canHit(who, en));
        LivingEntity target = hit != null && hit.getHitEntity() instanceof LivingEntity le ? le : null;
        Vector end = hit != null ? hit.getHitPosition() : eye.toVector().add(dir.clone().multiply(REACH - 0.5));
        if (target != null && reachAttack && who instanceof Player p
                && hit.getHitPosition().distance(eye.toVector()) > VANILLA_REACH) {
            p.attack(target);                     // beyond sword reach: the whip still connects (charge counts as usual)
        }
        Lash l = new Lash(who, ItemModule.idOf(stack), end, target);
        active.put(who.getUniqueId(), l);
        started++;
        l.start();
        return true;
    }

    private static Location hand(LivingEntity e) {
        Location eye = e.getEyeLocation();
        if (!(e instanceof Player)) return eye.subtract(0, e.getEyeHeight() * 0.35, 0);
        double yaw = Math.toRadians(eye.getYaw());
        Vector fwd = eye.getDirection();
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        return eye.add(right.multiply(0.36)).add(fwd.multiply(0.3)).subtract(0, 0.45, 0);
    }

    private static Location flat(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    private final class Lash {
        final LivingEntity owner;
        final World world;
        final String whip;
        final Vector end;
        final LivingEntity target;
        final List<ItemDisplay> segs = new ArrayList<>();
        boolean done;

        Lash(LivingEntity owner, String whip, Vector end, LivingEntity target) {
            this.owner = owner;
            this.world = owner.getWorld();
            this.whip = whip;
            this.end = end;
            this.target = target;
        }

        void start() {
            Fx.sound(owner.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.55f, 1.55f);
            Fx.loop(0, 1, this::step, this::cleanup);
        }

        void cleanup() {
            if (done && segs.isEmpty()) return;
            done = true;
            active.remove(owner.getUniqueId(), this);
            for (ItemDisplay d : segs) Fx.kill(d);
            segs.clear();
        }

        private boolean step(int t) {
            if (done || t >= LIFE || !owner.isValid() || owner.isDead() || !owner.getWorld().equals(world)) return false;
            Location h = hand(owner);
            Vector a = h.toVector();
            Vector span = end.clone().subtract(a);
            double full = span.length();
            if (full < 0.3) return false;
            Vector dir = span.clone().multiply(1 / full);
            Vector up = new Vector(0, 1, 0).subtract(dir.clone().multiply(dir.getY()));
            if (up.lengthSquared() < 1e-4) up = new Vector(1, 0, 0);
            up.normalize();
            Vector side = dir.clone().crossProduct(up).normalize();
            double ext = EXTEND[t];
            double len = full * ext;
            int n = Math.max(4, Math.min(MAX_SEGMENTS, (int) Math.round(len / 0.32)));
            if (segs.isEmpty()) {
                ItemStack model = Fx.model(Material.LEAD, whip + "_lash");
                for (int i = 0; i < MAX_SEGMENTS; i++) segs.add(Fx.itemDisplay(h, model, 1f));
            }
            // arc overhead while unfurling, a ripple runs down the lash, droops on the recoil
            double arc = t < CRACK ? 0.85 * (1 - ext) + 0.15 : 0.0;
            double droop = t > CRACK ? 0.45 * (t - CRACK) / (double) (LIFE - CRACK) : 0.0;
            Vector prev = a.clone();
            for (int i = 0; i < MAX_SEGMENTS; i++) {
                ItemDisplay d = segs.get(i);
                if (!d.isValid()) continue;
                if (i >= n) {                                   // spare segments wait, invisible, in the hand
                    d.teleport(flat(h));
                    Fx.morph(d, new Vector3f(), new Quaternionf(), new Vector3f(0f), 1);
                    continue;
                }
                double u = (i + 1) / (double) n;
                double ripple = 0.22 * Math.sin(Math.PI * 2 * (u * 1.4 - t * 0.33)) * u * (t <= CRACK ? 1 : 0.5);
                double sway = 0.12 * Math.sin(Math.PI * (u * 2 + t * 0.5)) * u;
                Vector next = a.clone().add(dir.clone().multiply(len * u))
                        .add(up.clone().multiply(arc * Math.sin(Math.PI * u) * full * 0.35 + ripple - droop * u * u * full * 0.3))
                        .add(side.clone().multiply(sway));
                Vector seg = next.clone().subtract(prev);
                double sl = seg.length();
                Vector mid = prev.clone().add(next).multiply(0.5);
                d.teleport(flat(mid.toLocation(world)));
                Quaternionf q = sl < 1e-4 ? new Quaternionf() : new Quaternionf().rotationTo(new Vector3f(0, 1, 0),
                        new Vector3f((float) (seg.getX() / sl), (float) (seg.getY() / sl), (float) (seg.getZ() / sl)));
                float w = (float) (1.15 - 0.6 * u);                  // tapers toward the tip
                Fx.morph(d, new Vector3f(), q, new Vector3f(w, (float) sl * 1.05f, w), 1);
                prev = next;
            }
            if (t == CRACK) {
                Location tip = prev.toLocation(world);
                Fx.sound(tip, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 1.95f);
                Fx.sound(tip, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.6f, 1.7f);
                Fx.p(tip, Particle.CRIT, 7, 0.08, 0.25);
                Fx.p(tip, Particle.SWEEP_ATTACK, 1, 0, 0);
                if (target != null && target.isValid()) Fx.p(target.getLocation().add(0, target.getHeight() * 0.6, 0),
                        Particle.DAMAGE_INDICATOR, 2, 0.1, 0.05);
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ /whiptest

    private int testCmd(CommandContext<CommandSourceStack> ctx) {
        var sender = ctx.getSource().getSender();
        List<String> whips = new ArrayList<>();
        for (ItemDef d : Eventyr.get().content().items.values()) if ("whip".equals(d.type)) whips.add(d.id);
        World w = Bukkit.getWorlds().get(0);
        Location base = new Location(w, 2300.5, 230, 2300.5);
        w.getChunkAt(base).load(true);
        int[] ok = {0}, idx = {0}, tick = {0};
        Zombie[] dummy = {null};
        List<ItemDisplay> seen = new ArrayList<>();
        Fx.loop(1, 1, t -> {
            if (idx[0] >= whips.size()) return false;
            String id = whips.get(idx[0]);
            int k = tick[0]++;
            if (k == 0) {
                dummy[0] = w.spawn(base.clone().setDirection(new Vector(1, 0.1, 0)), Zombie.class, z -> {
                    z.setAI(false);
                    z.setGravity(false);
                    z.setSilent(true);
                    z.setInvulnerable(true);
                    z.setPersistent(false);
                    z.getEquipment().setItemInMainHand(ItemModule.get().template(id, 1));
                });
                boolean started = lash(dummy[0], dummy[0].getEquipment().getItemInMainHand(), false);
                Lash l = active.get(dummy[0].getUniqueId());
                seen.clear();
                if (!started || l == null) Eventyr.get().getLogger().warning("EVENTYR-WHIPTEST " + id + " did not start");
            } else if (k == CRACK) {
                Lash l = active.get(dummy[0].getUniqueId());
                if (l != null) seen.addAll(l.segs);           // segments are spawned on the lash's first tick
                long live = seen.stream().filter(ItemDisplay::isValid).count();
                Eventyr.get().getLogger().info("EVENTYR-WHIPTEST " + id + " crack segments=" + live
                        + " model=" + (seen.isEmpty() ? "-" : seen.get(0).getItemStack().getData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL)));
                tick[0] = live == MAX_SEGMENTS ? 100 : 200;           // remember the verdict in the counter
            } else if (k == 100 + LIFE || k == 200 + LIFE) {
                long left = seen.stream().filter(ItemDisplay::isValid).count();
                boolean pass = k == 100 + LIFE && left == 0 && !active.containsKey(dummy[0].getUniqueId());
                if (pass) ok[0]++;
                Eventyr.get().getLogger().info("EVENTYR-WHIPTEST " + id + " cleanup left=" + left + " -> " + (pass ? "ok" : "FAIL"));
                dummy[0].remove();
                idx[0]++;
                tick[0] = 0;
            }
            return true;
        }, () -> {
            if (dummy[0] != null && dummy[0].isValid()) dummy[0].remove();
            String line = "EVENTYR-WHIPTEST summary: " + ok[0] + "/" + whips.size() + " whips ok";
            Eventyr.get().getLogger().info(line);
            sender.sendMessage(Component.text(line));
        });
        sender.sendMessage(Component.text("Whip test started: " + whips.size() + " whips"));
        return 1;
    }
}
