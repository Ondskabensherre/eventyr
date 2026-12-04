package dk.ondskabensherre.eventyr.fishing;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/** Bounded bursts only: no tasks, displays or persistent entities per cast. */
final class PeakFishingFx {
    private PeakFishingFx() {}
    private static Color color(Angler.Stats s) {
        return Color.fromRGB(s.luck >= 120 ? 0xD2A2FF : s.luck >= 110 ? 0xFFD875 : s.luck >= 95 ? 0x59D7FF : 0x64FFB2);
    }
    static void cast(Player p, Location hook, Angler.Stats s) {
        if (!s.has("peak")) return;
        var dust = new Particle.DustOptions(color(s), .8f);
        var from = p.getEyeLocation();
        var direction = from.getDirection();
        for (int i=0;i<12;i++) p.getWorld().spawnParticle(Particle.DUST,from.clone().add(direction.clone().multiply(i*.24)),1,.02,.02,.02,0,dust);
        p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.7f,1.0f);
    }
    static void reel(Player p, Location at, Angler.Stats s, int count) {
        if (!s.has("peak")) return;
        var dust = new Particle.DustOptions(color(s),1.1f);
        for (int i=0;i<28;i++) {
            double a=i*Math.PI*2/28;
            p.getWorld().spawnParticle(Particle.DUST,at.clone().add(Math.cos(a)*1.1,.4+Math.sin(a*3)*.15,Math.sin(a)*1.1),1,0,0,0,0,dust);
        }
        p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_CHIME,.8f,count==3 ? 1.7f : 1.25f);
        p.sendActionBar(net.kyori.adventure.text.Component.text(count==3 ? "TRIPLE CATCH!" : count==2 ? "DOUBLE CATCH!" : "Peak line landed",net.kyori.adventure.text.format.NamedTextColor.AQUA));
    }
}
