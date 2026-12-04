package dk.ondskabensherre.eventyr.immortal;

import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The Axiom's real 3D prism, floating over the holder's hand for everyone to see: a glowing crystal core inside a
 * shell of six tilted glass panes that turns slowly on two axes, bobs, and runs through the seven prism colours, with
 * the three ward shards circling it. 10 displays. It bursts apart for Fold and opens into a cube for ASCENSION.
 */
final class Prism {

    private static final int PANES = 6;
    private static final int STEP = 3;      // ticks between shape updates (interpolated over the same time)

    private final Player p;
    private final ItemDisplay core;
    private final BlockDisplay[] panes = new BlockDisplay[PANES];
    private final ItemDisplay[] shards = new ItemDisplay[3];
    private int age;
    private int burstUntil;
    private boolean cube;
    private float spinA, spinB;

    static ItemStack model(String id, Material base) {
        ItemStack s = ItemStack.of(base);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, id));
        return s;
    }

    Prism(Player p) {
        this.p = p;
        Location at = anchor();
        core = Fx.item(at, model("axiom_core", Material.AMETHYST_SHARD), 0.42f);
        core.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
        core.setGlowing(true);
        core.setGlowColorOverride(Color.fromRGB(Fx.prism(0)));
        for (int i = 0; i < PANES; i++) {
            panes[i] = Fx.block(at, Fx.GLASS[i], 0.01f, 0.01f, 0.01f, -1);
            panes[i].setInterpolationDuration(STEP);
        }
        for (int i = 0; i < 3; i++) {
            shards[i] = Fx.item(at, model("axiom_orbit", Material.AMETHYST_SHARD), 0.2f);
            shards[i].setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
        }
        for (Display d : all()) d.setTeleportDuration(2);
    }

    private Display[] all() {
        Display[] out = new Display[1 + PANES + 3];
        out[0] = core;
        System.arraycopy(panes, 0, out, 1, PANES);
        System.arraycopy(shards, 0, out, 1 + PANES, 3);
        return out;
    }

    boolean valid() {
        return core.isValid();
    }

    /** Above and a little in front of the staff head. */
    Location anchor() {
        Location h = Fx.hand(p);
        Vector f = Fx.flat(p.getLocation().getDirection());
        return h.add(f.multiply(0.2)).add(Fx.right(p.getLocation()).multiply(0.25)).add(0, 0.95 + Math.sin(age * 0.09) * 0.07, 0);
    }

    /** Spin fast and split apart for {@code ticks} (Fold). */
    void burst(int ticks) {
        burstUntil = age + ticks;
    }

    /** Opens into a cube (ASCENSION) or folds back into the crystal. */
    void cube(boolean on) {
        cube = on;
    }

    Location where() {
        return core.getLocation();
    }

    void tick(boolean[] ready) {
        age++;
        Location at = anchor();
        for (Display d : all()) if (d.isValid()) d.teleport(at);
        boolean burst = age < burstUntil;
        spinA += burst ? 0.55f : cube ? 0.05f : 0.09f;
        spinB += burst ? 0.31f : cube ? 0.03f : 0.05f;
        if (age % STEP != 0) return;
        Quaternionf whole = new Quaternionf().rotateY(spinA).rotateX((float) Math.sin(spinB) * 0.6f);
        float coreScale = cube ? 1.0f : burst ? 0.5f : 0.75f + (float) Math.sin(age * 0.2) * 0.05f;
        Fx.shape(core, new Vector3f(), new Quaternionf(whole).rotateZ(spinB), new Vector3f(coreScale, coreScale, coreScale), STEP);
        for (int i = 0; i < PANES; i++) {
            float az, el, r, w, h;
            if (cube) {                                  // six faces of an open cube
                az = i < 4 ? i * 90f : 0f;
                el = i == 4 ? 90f : i == 5 ? -90f : 0f;
                r = 0.75f;
                w = 1.5f;
                h = 1.5f;
            } else {                                     // a trigonal crystal: three panes up, three down
                boolean up = i < 3;
                az = (up ? i * 120f : i * 120f + 60f);
                el = up ? 38f : -38f;
                r = burst ? 0.9f : 0.24f;
                w = 0.34f;
                h = 0.46f;
            }
            Quaternionf q = new Quaternionf(whole).rotateY((float) Math.toRadians(az)).rotateX((float) Math.toRadians(-el));
            Vector3f centre = q.transform(new Vector3f(0, 0, r));
            Fx.box(panes[i], centre, q, new Vector3f(w, h, 0.03f), STEP);
        }
        if (age % (STEP * 3) == 0) {
            int phase = age / (STEP * 3);
            for (int i = 0; i < PANES; i++) panes[i].setBlock(Fx.GLASS[(i + phase) % Fx.GLASS.length].createBlockData());
            core.setGlowColorOverride(Color.fromRGB(Fx.prism(phase)));
        }
        for (int i = 0; i < 3; i++) {
            double a = age * 0.16 + i * Math.PI * 2 / 3;
            float rr = cube ? 1.35f : 0.62f;
            Vector3f pos = new Vector3f((float) Math.cos(a) * rr, (float) Math.sin(a * 2) * 0.12f, (float) Math.sin(a) * rr);
            new Quaternionf().rotateX(0.35f).transform(pos);
            float s = ready == null || ready[i] ? 0.45f : 0.18f;
            Fx.shape(shards[i], pos, new Quaternionf().rotateY((float) a * 2).rotateZ(0.6f), new Vector3f(s, s, s), STEP);
        }
    }

    /** A shard flares where it caught a projectile. */
    Location shard(int i) {
        return shards[i].getLocation().add(shards[i].getTransformation().getTranslation().x,
                shards[i].getTransformation().getTranslation().y, shards[i].getTransformation().getTranslation().z);
    }

    void remove() {
        for (Display d : all()) Fx.remove(d);
    }
}
