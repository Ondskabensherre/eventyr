package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;
import org.bukkit.Sound;

/** Court engravings and tarot convergence. Cosmetic timelines only; no combat or display allocations. */
final class JudgementFx {
    private JudgementFx() {}

    static void seal(Cine.Cast cast, Location center, double radius, int color, boolean court) {
        Location fixed = center.clone();
        MFx.start(cast.p, age -> {
            if (cast.cancelled || age >= 14 || !fixed.isChunkLoaded()) return false;
            if (age % 2 != 0) return true;
            double r = radius * (0.35 + age / 14.0);
            // Broken expanding engravings keep the centre and enemy animation clear.
            for (int spoke = 0; spoke < 8; spoke++) {
                double a = spoke * Math.PI / 4 + (court ? 0 : age * .04);
                for (int edge = 0; edge < 3; edge++) {
                    double t = a + edge * .06;
                    Location at = fixed.clone().add(Math.cos(t) * r, .12, Math.sin(t) * r);
                    MFx.dust(at, 0x18131F, .85f, 1, 0);
                    MFx.dust(at.clone().add(0,.025,0), color, .5f, 1, 0);
                }
            }
            if (age == 0) MFx.sound(fixed, court ? Sound.BLOCK_CHISELED_BOOKSHELF_HIT : Sound.BLOCK_AMETHYST_BLOCK_CHIME, .65f, court ? .75f : 1.4f);
            return true;
        });
    }

    static void world(Cine.Cast cast, Location center, int age) {
        if (age % 4 != 0) return;
        double r = age < 168 ? 11 : Math.max(.4, 11 * (180-age)/12.0);
        for (int i=0;i<24;i++) {
            double a=i*Math.PI/12+age*.015;
            Location at=center.clone().add(Math.cos(a)*r,.16,Math.sin(a)*r);
            MFx.dust(at,0x191123,.85f,1,0);
            MFx.dust(at.clone().add(0,.03,0),i%3==0?0xF5E2AE:0xDCB254,.5f,1,0);
        }
        if (age==168) MFx.sound(center,Sound.BLOCK_AMETHYST_BLOCK_RESONATE,1f,1.7f);
    }
}
