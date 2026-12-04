package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Utility mythics keep their equipment/altar controls. These short accents never grant stats, flight or damage. */
final class Mythic77Relics {
    private final Set<UUID> wings = new HashSet<>(), seenConvergence = new HashSet<>();
    private final Map<UUID,Long> healing = new HashMap<>();

    private boolean wearing(Player p,String id) {
        return ArtifactModule.worn(p).stream().anyMatch(s -> id.equals(ItemModule.idOf(s)));
    }

    void tick(Player p,long now) {
        if (now%4!=0 || p.isDead()) return;
        UUID id=p.getUniqueId();
        String held=ItemModule.idOf(p.getInventory().getItemInMainHand());
        if (!"celestial_convergence".equals(held)) seenConvergence.remove(id);
        else if (seenConvergence.add(id)) convergence(p);
        if (p.isFlying() && wearing(p,"wings_of_dawn") && wings.add(id)) wingbeat(p);
    }

    private void wingbeat(Player p) {
        ItemDisplay left=Mythic80Fx.prop(p,p.getLocation(),"dawn_wing");
        ItemDisplay right=Mythic80Fx.prop(p,p.getLocation(),"dawn_wing");
        MFx.sound(p.getLocation(),Sound.ITEM_ELYTRA_FLYING,.35f,1.4f);
        MFx.sound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.12f,1.7f);
        MFx.start(p,new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age>=200 || !p.isFlying() || !left.isValid() || !right.isValid()
                        || !p.getLocation().isChunkLoaded() || age%4==0 && !wearing(p,"wings_of_dawn")) return false;
                if (age%2==0) {
                    Location base=p.getLocation().add(0,1.05,0).subtract(MFx.flat(p.getLocation().getDirection()).multiply(.24));
                    float grow=Math.min(1,(age+1)/8f);
                    for (int sign:new int[]{-1,1}) {
                        ItemDisplay d=sign<0?left:right;
                        d.teleport(MFx.flat0(base));
                        Quaternionf q=new Quaternionf().rotateY((float)Math.toRadians(-base.getYaw())
                                + sign*(.28f+(float)Math.sin(age*.18)*.32f));
                        Vector3f scale=new Vector3f(sign*2.65f*grow,2.5f*grow,.6f*grow);
                        Vector3f off=q.transform(new Vector3f(sign*.10f,-1.0f*grow,0));
                        MFx.shape(d,off,q,scale,2);
                    }
                }
                return true;
            }
            @Override public void end() { MFx.remove(left);MFx.remove(right);wings.remove(p.getUniqueId()); }
        });
    }

    void healed(Player p,long now) {
        if (p.isDead() || now<healing.getOrDefault(p.getUniqueId(),0L) || !wearing(p,"heart_of_the_mountain")) return;
        healing.put(p.getUniqueId(),now+40);
        accent(p,"bloom","heart",0x83E89A,false);
        MFx.sound(p.getLocation(),Sound.BLOCK_STONE_HIT,.12f,.7f);
        MFx.sound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.12f,1.4f);
    }

    private void convergence(Player p) {
        accent(p,"verdict","convergence",0xFFD25A,true);
        MFx.sound(p.getLocation(),Sound.BLOCK_BEACON_ACTIVATE,.3f,1.6f);
        MFx.sound(p.getLocation(),Sound.BLOCK_END_PORTAL_FRAME_FILL,.2f,1.2f);
    }

    private void accent(Player p,String theme,String part,int rgb,boolean held) {
        ItemDisplay d=Mythic80Fx.prop(p,MFx.hand(p),theme+"_"+part);
        MFx.start(p,new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age>=(held?40:36) || !d.isValid() || held && !"celestial_convergence".equals(
                        ItemModule.idOf(p.getInventory().getItemInMainHand()))) return false;
                // 2026-11-06 review: keep accents small and off the face (they covered the head at 0.95/1.25 blocks).
                Location at=held?MFx.hand(p).add(MFx.right(p.getLocation()).multiply(.35)):p.getLocation().add(MFx.right(p.getLocation()).multiply(.75)).add(0,1.35,0);
                d.teleport(MFx.flat0(at).add(0,age*.012,0));
                Cine.size(d,(float)((held?.42:.38)*Math.sin((age+1)*Math.PI/(held?42:38))),age*.07f,.3f,2);
                if (age%6==0) MFx.dust(at,rgb,.65f,3,.20);
                return true;
            }
            @Override public void end() { MFx.remove(d); }
        });
    }

    void quit(Player p) {
        wings.remove(p.getUniqueId());seenConvergence.remove(p.getUniqueId());healing.remove(p.getUniqueId());
    }
    void clear() { wings.clear();seenConvergence.clear();healing.clear(); }
}
