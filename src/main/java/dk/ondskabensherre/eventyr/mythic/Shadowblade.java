package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class Shadowblade implements Moveset {
   static final String ID = "shadowblade_of_the_monarch";
   private static final int PURPLE = 11358975;
   final ShadowArmy army = new ShadowArmy();
   final ShadowTravel travel = new ShadowTravel();

   private static double pw() {
      return Power.of("shadowblade_of_the_monarch");
   }

   @Override
   public boolean melee() {
      return true;
   }

   @Override
   public int color() {
      return 11358975;
   }

   @Override
   public String glyph() {
      return "â™›";
   }

   @Override
   public void held(Player p, PState s, long now) {
      MonarchGuide.firstUse(p);
      MythicVisuals.idle(p, now, MythicVisuals.Theme.MONARCH, s.meter >= MythicModule.rules().ultimate_meter.max);
   }

   @Override
   public void killed(Player p, PState s, LivingEntity dead) {
      MFx.fx(Particle.SOUL_FIRE_FLAME, dead.getLocation().add(0.0, 0.5, 0.0), 12, 0.3, 0.02);
      MFx.sound(dead.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.8F, 0.5F);
      MythicVisuals.contact(new Cine.Cast(p, false), dead.getLocation(), 1.0, MythicVisuals.Theme.MONARCH, false);
   }

   @Override
   public String hud(Player p, PState s, long now) {
      double mult = ShadowArmy.damageMult(p);
      return "Vault: " + this.army.vaultName(p) + " " + this.army.storedSlots(p) + "/200 · Field " + this.army.fieldCount(p)
         + (mult == 1.0 ? "" : " · Dmg x" + (mult >= 100 ? String.valueOf(Math.round(mult)) : String.valueOf(Math.round(mult * 100) / 100.0)))
         + " · [F] shadow form";
   }

   @Override
   public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
      if (hit != null) {
         hit.setCancelled(true);
      }

      Cine.Cast c = new Cine.Cast(p, false);
      Cine.windup(c, () -> MFx.hand(p), step == 3 ? 8 : 3, 11358975, Particle.SMOKE, Sound.ENTITY_PHANTOM_FLAP, 0.6F, 1.4F, 1.5, null, false, () -> {
         List<LivingEntity> victims = Moves.arc(p, 4.2, 120.0, direct);

         for (LivingEntity v : victims) {
            c.hit(v, pw() * (step == 3 ? 38 : 27));
         }

         Moves.slash(p, 3.8, step == 2 ? -70.0 : 70.0, step == 2 ? 70.0 : -70.0, 65.0, !victims.isEmpty(), 11358975, Particle.SMOKE);
         if (step == 3) {
            MythicVisuals.contact(c, MFx.hand(p), 2.0, MythicVisuals.Theme.MONARCH, false);
         } else {
            MFx.fx(Particle.SMOKE, MFx.hand(p), 4, 0.15, 0.02);
         }

         if (step == 3) {
            Bolt crescent = new Bolt(p, p.getEyeLocation(), p.getEyeLocation().getDirection().multiply(1.2));
            crescent.range = 22.0;
            crescent.pierce = true;
            crescent.trail = at -> {
               Vector right = MFx.right(at);

               for (int i = -3; i <= 3; i++) {
                  Location arc = at.clone().add(right.clone().multiply(i * 0.35)).add(0.0, 0.5 - Math.abs(i) * 0.2, 0.0);
                  MFx.dust(arc, i % 2 == 0 ? 1445666 : 11358975, 1.2F, 1, 0.0);
               }
            };
            crescent.onHit = (vx, at) -> {
               c.hit(vx, pw() * 42.0);
               MythicVisuals.contact(c, at, 1.5, MythicVisuals.Theme.MONARCH, false);
            };
            crescent.fire();
         }
      });
   }

   boolean arise(Player p) {
      return this.army.arise(p);
   }

   @Override
   public void sneakUse(Player p, PState s) {
      Cine.Cast command = new Cine.Cast(p, false);
      MythicVisuals.awaken(command, p.getLocation(), 1.1, 5, MythicVisuals.Theme.MONARCH);
      this.army.menu(p);
   }

   @Override
   public void skill3(Player p, PState s, ItemDef def) {
      this.travel.use(p);
   }

   @Override
   public boolean ultimate(Player p, PState s, ItemDef def) {
      Cine.Cast c = new Cine.Cast(p, true);
      Location at = Cine.groundUnder(p.getLocation());
      s.ultUntil = Bukkit.getCurrentTick() + 340L;
      Cine.ultFlash(p, 11358975, "â™›");
      MythicSky.open(c, at, 52.0, 340, 18000L);
      MythicVisuals.halo(c, at.clone().add(0.0, 15.0, 0.0), 13.0, 338, MythicVisuals.Theme.MONARCH, 8);
      Cine.telegraph(at, 18.0, 40, 11358975, Particle.SOUL_FIRE_FLAME);
      Cine.windup(
         c,
         at.clone().add(0.0, 3.0, 0.0),
         40,
         11358975,
         Particle.REVERSE_PORTAL,
         Sound.ENTITY_WARDEN_EMERGE,
         0.4F,
         0.8F,
         5.0,
         null,
         true,
         () -> {
            final List<BlockDisplay> ground = new ArrayList<>();

            for (int i = 0; i < 8; i++) {
               if (c.room(1)) {
                  double a = i * Math.PI / 4.0;
                  BlockDisplay spire = MFx.block(
                     p, at.clone().add(Math.cos(a) * 17.0, 0.0, Math.sin(a) * 17.0), Material.CRYING_OBSIDIAN, 0.01F, 0.01F, 0.01F, Color.fromRGB(11358975)
                  );
                  MFx.shape(spire, new Vector3f(-0.11F, 0.0F, -0.11F), new Quaternionf(), new Vector3f(0.22F, 7.0F, 0.22F), 20);
                  ground.add(spire);
               }
            }

            this.army.domain(p, c);
            c.blast(Targets.near(p, at, 18.0), at, pw() * 130.0, 0.6, 0.4);
            Cine.impact(
               c,
               at,
               18.0,
               11358975,
               Particle.SOUL_FIRE_FLAME,
               Material.CRYING_OBSIDIAN,
               4,
               Sound.ENTITY_WITHER_SPAWN,
               0.5F,
               Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE,
               0.5F,
               Sound.ENTITY_WARDEN_ROAR,
               0.5F
            );
            MFx.start(p, new MFx.Effect() {
               {
                  Objects.requireNonNull(Shadowblade.this);
               }

               @Override
               public boolean tick(int age) {
                  if (age < 300 && p.isOnline() && !p.isDead() && p.getWorld() == at.getWorld()) {
                     if (age % 20 == 0) {
                        for (LivingEntity v : Targets.near(p, at, 18.0)) {
                           c.hit(v, Shadowblade.pw() * 6.0);
                        }

                        MFx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 2.0F, 0.5F);
                        Cine.shake(at, 30.0, 1);
                     }

                     if (age % 5 == 0) {
                        MFx.ring(at.clone().add(0.0, 0.2, 0.0), 17.0, 30, l -> MFx.dust(l, 11358975, 1.6F, 1, 0.0));
                        double tide = 17.0 - age % 40 * 0.25;
                        MythicVisuals.orbit(at.clone().add(0.0, 0.08, 0.0), tide, 0.0, age * 0.012, 2692157, 24);
                     }

                     return true;
                  } else {
                     return false;
                  }
               }

               @Override
               public void end() {
                  ground.forEach(d -> Cine.fadeOut(d, 12));
                  MythicVisuals.aftermath(c, at, 17.0, 36, MythicVisuals.Theme.MONARCH, 0);
               }
            });
         }
      );
      return true;
   }
}
