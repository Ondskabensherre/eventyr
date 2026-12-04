package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Animated anatomy for the older kits. Existing motion, controls and target geometry stay authoritative. */
final class Mythic77Fx {
    private Mythic77Fx() {}

    static boolean polished(String id) {
        return id != null && switch (id) {
            case "astraeons_verdict", "serpentcoil_whip", "eclipse_tome", "skyfire_scepter",
                 "collapsing_star", "whisperwind", "the_fools_deck", "world_tree_branch",
                 "gjallar_horn_of_ending" -> true;
            default -> false;
        };
    }

    static String theme(String id) {
        return switch(id) {
            case "astraeons_verdict" -> "verdict";
            case "serpentcoil_whip" -> "serpent";
            case "eclipse_tome" -> "eclipse";
            case "skyfire_scepter" -> "solar";
            case "collapsing_star" -> "star";
            case "whisperwind" -> "wind";
            case "the_fools_deck" -> "fate";
            case "world_tree_branch" -> "bloom";
            case "gjallar_horn_of_ending" -> "ruin";
            default -> throw new IllegalArgumentException(id);
        };
    }

    static void beat(Cine.Cast c, String text, int rgb) {
        if (!c.cancelled && c.p.isOnline() && !c.p.isDead()) {
            c.p.sendActionBar(net.kyori.adventure.text.Component.text(text,
                    net.kyori.adventure.text.format.TextColor.color(rgb)));
            MythicModule.pauseHud(c.p, 24);
        }
    }

    private static String part(String theme, Material material) {
        return switch (theme) {
            case "verdict" -> material == Material.GOLD_BLOCK ? "blade" : "spear";
            case "serpent" -> material == Material.CRYING_OBSIDIAN ? "head" : "body";
            case "eclipse" -> material == Material.WHITE_CONCRETE ? "corona" : "moon";
            case "solar" -> "meteor";
            case "star" -> "core";
            case "wind" -> material == Material.LIGHT_GRAY_STAINED_GLASS ? "feather" : "vortex";
            case "fate" -> "shard";
            case "bloom" -> material == Material.AZALEA_LEAVES || material == Material.OAK_LEAVES || material == Material.FLOWERING_AZALEA_LEAVES ? "crown"
                    : material == Material.MANGROVE_ROOTS ? "root" : "bark";
            case "ruin" -> "armor";
            default -> throw new IllegalArgumentException(theme);
        };
    }

    static ItemDisplay prop(Player owner, Location at, String theme, String part, float sx, float sy, float sz) {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                new NamespacedKey("eventyr", "mythic77_" + theme + "_" + part));
        ItemDisplay d = MFx.item(MFx.flat0(at), stack, 1);
        d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        d.setViewRange(3);
        // Texture seams emit light; the base anatomy keeps its dark contrast without a glowing outline.
        d.setBrightness(new Display.Brightness(8, 8));
        MFx.shape(d, new Vector3f(-sx/2, -sy/2, -sz/2), new Quaternionf(), new Vector3f(sx,sy,sz), 0);
        return owner == null ? d : MFx.own(owner, d);
    }

    static ItemDisplay block(String theme, Location at, Material m, float sx, float sy, float sz, Color ignored) {
        return prop(null, at, theme, part(theme,m), sx,sy,sz);
    }

    static ItemDisplay block(String theme, Player p, Location at, Material m, float sx, float sy, float sz, Color ignored) {
        return prop(p, at, theme, part(theme,m), sx,sy,sz);
    }

    static ItemDisplay orb(String theme, Cine.Cast c, Location at, Material m, float size, int rgb) {
        if (!c.room(1)) return null;
        String part = theme.equals("ruin") ? "meteor" : part(theme,m);
        return prop(c.p, at, theme, part, size,size,size);
    }

    static ItemDisplay beam(String theme, Cine.Cast c, Location a, Location b, float thick, Material m, int rgb, int life) {
        if (!c.room(1)) return null;
        ItemDisplay d = prop(c.p, a, theme, switch(theme) {
            case "eclipse" -> "crescent";
            case "star" -> "lens";
            case "fate" -> "shard";
            default -> part(theme,m);
        }, thick,thick,.1f);
        MFx.stretch(d,a,b,thick,2);
        MFx.later(c.p,life,()->Cine.fadeOut(d,4));
        return d;
    }

    static ItemDisplay pillar(String theme, Location at, float width, float height, int grow, int rgb) {
        ItemDisplay d = block(theme, MFx.flat0(at), Material.WHITE_CONCRETE, width,.01f,width,null);
        MFx.shape(d,new Vector3f(-width/2,0,-width/2),new Quaternionf(),new Vector3f(width,height,width),grow);
        return d;
    }

    static void pillar(String theme, Cine.Cast c, Location at, float width, float height, int rgb, int grow, int hold) {
        if (!c.room(1)) return;
        ItemDisplay d = MFx.own(c.p,pillar(theme,at,Math.min(.65f,width),height,grow,rgb));
        MythicVisuals.column(c,at,Math.min(2.2,width),height,grow+hold+6,rgb);
        MFx.later(c.p,grow+hold,()->Cine.fadeOut(d,6));
    }

    /** One carved orbit replaces six plain bars and leaves allowance for the ultimate's main silhouette. */
    static Runnable halo(String theme, Cine.Cast c, Location at, double radius, int life,
                         MythicVisuals.Theme sound, int ignored) {
        if (!c.room(1)) return () -> {};
        String part = switch(theme) { case "bloom" -> "crown"; case "ruin" -> "sword"; default -> "rune"; };
        ItemDisplay d = prop(c.p,at,theme,part,1,1,1);
        boolean[] active={true};
        MFx.start(c.p,new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!active[0] || c.cancelled || age>=life || !at.isChunkLoaded()) return false;
                if (age%3==0) {
                    float scale=(float)(radius*2*Math.min(1,(age+1)/24.0));
                    Quaternionf q=new Quaternionf().rotateY(age*.012f);
                    Vector3f off=q.transform(new Vector3f(-scale/2,-.15f,-scale/2));
                    MFx.shape(d,off,q,new Vector3f(scale,.3f,scale),3);
                }
                return d.isValid();
            }
            @Override public void end() { MFx.remove(d); }
        });
        return () -> {active[0]=false;MFx.remove(d);};
    }

    /** Contact keeps the original three sound layers; custom flying shards replace block debris. */
    static void impact(String theme, Cine.Cast c, Location at, double radius, int rgb, Particle element,
                       Material material, int count, Sound a, float pa, Sound b, float pb, Sound z, float pz) {
        Cine.impact(c,at,radius,rgb,element,null,0,a,pa,b,pb,z,pz);
        shards(theme,c,at,material,count);
    }

    static void shards(String theme, Cine.Cast c, Location at, Material material, int count) {
        for (int i=0;i<Math.min(3,count) && c.room(1);i++) {
            ItemDisplay d=block(theme,c.p,at,material,.2f,.2f,.2f,null);
            double angle=i*Math.PI*2/3;
            MFx.start(c.p,new MFx.Effect() {
                @Override public boolean tick(int age) {
                    if (c.cancelled || age>=16 || !at.isChunkLoaded()) return false;
                    d.teleport(MFx.flat0(at).add(Math.cos(angle)*age*.12,age*.10-age*age*.008,Math.sin(angle)*age*.12));
                    Cine.size(d,.3f*(1-age/16f),age*.2f,age*.13f,1);
                    return d.isValid();
                }
                @Override public void end() { MFx.remove(d); }
            });
        }
    }
}
