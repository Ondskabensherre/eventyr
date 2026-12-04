package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** TASK80 art only. Every weapon prop reserves the existing cast allowance. */
final class Mythic80Fx {
    private Mythic80Fx() {}

    static ItemDisplay prop(Player owner, Location at, String name) {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                new NamespacedKey("eventyr", "mythic80_" + name));
        ItemDisplay d = MFx.own(owner, MFx.item(MFx.flat0(at), stack, 1));
        d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        d.setBrightness(new Display.Brightness(8, 8));
        d.setViewRange(4);
        d.setDisplayWidth(80);
        d.setDisplayHeight(80);
        d.setShadowRadius(0);
        d.setShadowStrength(0);
        shape(d, .01f,.01f,.01f, new Quaternionf(),0);
        return d;
    }

    static ItemDisplay prop(Cine.Cast c, Location at, String name) {
        return !c.cancelled && c.room(1) ? prop(c.p, at, name) : null;
    }

    static void shape(Display d, float x, float y, float z, Quaternionf q, int ticks) {
        if (d == null || !d.isValid()) return;
        Vector3f offset = q.transform(new Vector3f(-x/2,-y/2,-z/2));
        MFx.shape(d,offset,q,new Vector3f(x,y,z),ticks);
    }

    static Display pillar(Cine.Cast c, Location at, float width, float height, int grow) {
        Display d = prop(c, at, "verdict_column");
        MFx.pillarTo(d,width,height,grow);
        return d;
    }

    /** A finite visual crater decal: never edits terrain, creates fire or deals damage. */
    static void crater(Cine.Cast c, Location impact, float diameter) {
        Location ground = Cine.groundUnder(impact.clone().add(0,.3,0)).add(0,.055,0);
        Display d = prop(c,ground,"solar_crater");
        if (d == null) return;
        MFx.start(c.p,new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (c.cancelled || age>=26 || !ground.isChunkLoaded() || !d.isValid()) return false;
                float size=diameter*Math.min(1,(age+1)/3f)*(age<18?1:(26-age)/8f);
                shape(d,size,.8f,size,new Quaternionf(),1);
                return true;
            }
            @Override public void end() { MFx.remove(d);c.releaseDisplay(); }
        });
    }
}
