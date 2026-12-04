package dk.ondskabensherre.eventyr.worldboss;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.mythic.ShadowArmy;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

public final class ShadowBoss implements AutoCloseable {
   private final WorldBossFight fight;

   private ShadowBoss(WorldBossFight fight) {
      this.fight = fight;
   }

   public static WorldBossDef.File definitions() {
      WorldBossModule module = WorldBossModule.get();
      if (module != null) {
         return module.shadowDefinitions();
      } else {
         try {
            return new Gson().fromJson(Files.readString(Eventyr.get().contentDir().resolve("worldbosses.json")), WorldBossDef.File.class);
         } catch (IOException var2) {
            throw new IllegalStateException("World-boss definitions unavailable", var2);
         }
      }
   }

   public static ShadowBoss attach(final LivingEntity entity, final Player owner, String id, String snapshot) {
      WorldBossDef.File file = snapshot == null ? definitions() : new WorldBossDef.File();
      if (snapshot != null) {
         file.bosses = List.of(new Gson().fromJson(snapshot, WorldBossDef.class));
      }

      for (WorldBossDef def : file.bosses) {
         if (def.id.equals(id)) {
            def.prepare();
            WorldBossFight fight = new WorldBossFight(
               def,
               file.scaling,
               new Ground() {
                  @Override
                  public World world() {
                     return entity.getWorld();
                  }

                  @Override
                  public Location center() {
                     return owner.getLocation();
                  }

                  @Override
                  public int radius() {
                     return 20;
                  }

                  @Override
                  public Location stand(int x, int z) {
                     Location at = this.center().add(x, 0.0, z);
                     if (at.isChunkLoaded() && ShadowArmy.allowedPosition(owner, at)) {
                        for (int y = 3; y >= -4; y--) {
                           Location test = at.clone().add(0.0, y, 0.0);
                           if (test.clone().subtract(0.0, 1.0, 0.0).getBlock().getType().isSolid()
                              && test.getBlock().isPassable()
                              && test.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()) {
                              return test;
                           }
                        }

                        return null;
                     } else {
                        return null;
                     }
                  }
               },
               false,
               false,
               (f, won, killer) -> {}
            );
            fight.attachShadow(entity, owner);
            return new ShadowBoss(fight);
         }
      }

      return null;
   }

   public void tick() {
      this.fight.shadowTick();
   }

   public void idle() {
      this.fight.shadowIdle();
   }

   public boolean defend(EntityDamageEvent event) {
      return this.fight.shadowDefend(event);
   }

   public void hurt(double fraction) {
      this.fight.shadowHurt(fraction);
   }

   @Override
   public void close() {
      this.fight.cleanup();
   }
}
