package dk.ondskabensherre.eventyr.testing;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.forge.ArmorStats;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Wall;
import org.bukkit.block.data.type.Wall.Height;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.persistence.PersistentDataType;

final class PracticeWorld {
   static final NamespacedKey DUMMY = Keys.key("practice_dummy_tier");
   World world;
   private final Set<Chunk> tickets = new HashSet<>();
   private final Map<UUID, TextDisplay> boards = new HashMap<>();
   private final Map<UUID, DamageWindow> boardWindows = new HashMap<>();
   private final Map<UUID, Integer> boardTiers = new HashMap<>();
   private int ambientAge;

   World prepare() {
      if (this.world != null) {
         return this.world;
      } else {
         this.world = Bukkit.getWorld("eventyr_testing");
         if (this.world == null) {
            this.world = new WorldCreator("eventyr_testing").generateStructures(false).generator(new ChunkGenerator() {
               {
                  Objects.requireNonNull(PracticeWorld.this);
               }

               @Override
               public boolean shouldGenerateNoise() {
                  return false;
               }

               @Override
               public boolean shouldGenerateSurface() {
                  return false;
               }

               @Override
               public boolean shouldGenerateCaves() {
                  return false;
               }

               @Override
               public boolean shouldGenerateDecorations() {
                  return false;
               }

               @Override
               public boolean shouldGenerateMobs() {
                  return false;
               }

               @Override
               public boolean shouldGenerateStructures() {
                  return false;
               }
            }).createWorld();
         }

         if (this.world == null) {
            throw new IllegalStateException("Cannot create practice world");
         } else {
            this.world.setPVP(true);
            this.world.setAutoSave(false);
            this.world.setTime(18000L);
            this.world.setStorm(false);
            this.world.setGameRule(GameRule.KEEP_INVENTORY, true);
            this.world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            this.world.setGameRule(GameRule.DO_MOB_LOOT, false);
            this.world.setGameRule(GameRule.DO_TILE_DROPS, false);
            this.world.setGameRule(GameRule.DO_ENTITY_DROPS, false);
            this.world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            this.world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            this.world.setGameRule(GameRule.DO_FIRE_TICK, false);
            this.world.setGameRule(GameRule.MOB_GRIEFING, false);
            this.world.setSpawnLocation(0, 97, -16);

            for (Entity e : this.world.getEntities()) {
               if (!(e instanceof Player)) {
                  e.remove();
               }
            }

            Map<ArenaBuild.Pos, Material> geometry = ArenaBuild.geometry();
            Set<Long> chunks = new HashSet<>();

            for (ArenaBuild.Pos pos : geometry.keySet()) {
               chunks.add((long)(pos.x() >> 4) << 32 | pos.z() >> 4 & 4294967295L);
            }

            for (long packed : chunks) {
               Chunk chunk = this.world.getChunkAt((int)(packed >> 32), (int)packed);
               chunk.addPluginChunkTicket(Eventyr.get());
               this.tickets.add(chunk);
            }

            for (Entry<ArenaBuild.Pos, Material> entry : geometry.entrySet()) {
               ArenaBuild.Pos p = entry.getKey();
               this.world.getBlockAt(p.x(), p.y(), p.z()).setType(entry.getValue(), false);
            }

            for (Entry<ArenaBuild.Pos, Material> entry : geometry.entrySet()) {
               if (entry.getValue() == Material.STONE_BRICK_WALL || entry.getValue() == Material.IRON_BARS) {
                  ArenaBuild.Pos p = entry.getKey();
                  Block b = this.world.getBlockAt(p.x(), p.y(), p.z());
                  BlockData data = b.getBlockData();

                  for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                     Material neighbour = b.getRelative(face).getType();
                     boolean connect = neighbour.isSolid() || neighbour == entry.getValue();
                     if (data instanceof Wall wall) {
                        wall.setHeight(face, connect ? Height.LOW : Height.NONE);
                     }

                     if (data instanceof MultipleFacing bars && bars.getAllowedFaces().contains(face)) {
                        bars.setFace(face, connect);
                     }
                  }

                  b.setBlockData(data, false);
               }
            }

            for (ArenaBuild.Inscription label : ArenaBuild.INSCRIPTIONS) {
               this.world.spawn(new Location(this.world, label.x() + 0.5, label.y() + 0.3, label.z() - 0.06), TextDisplay.class, d -> {
                  d.text(Component.text(label.text(), NamedTextColor.DARK_GRAY));
                  d.setBillboard(Billboard.FIXED);
                  d.setShadowed(false);
                  d.setDefaultBackground(false);
                  d.setPersistent(false);
                  d.setLineWidth(300);
               });
            }

            for (ArenaBuild.Label label : ArenaBuild.LABELS) {
               if (label.x() != 0 || label.z() != -5) {
                  Block b = this.world.getBlockAt(label.x(), 97, label.z());
                  b.setType(Material.OAK_SIGN, false);
                  if (b.getState() instanceof Sign sign) {
                     String[] lines = label.text().split("\n");

                     for (int i = 0; i < Math.min(4, lines.length); i++) {
                        sign.getSide(Side.FRONT).line(i, Component.text(lines[i]));
                     }

                     sign.setWaxed(true);
                     sign.update(true, false);
                  }
               }
            }

            for (ArenaBuild.Label labelx : ArenaBuild.LABELS) {
               this.world.spawn(new Location(this.world, labelx.x() + 0.5, 99.5, labelx.z() + 0.5), TextDisplay.class, d -> {
                  d.text(Component.text(labelx.text(), NamedTextColor.GOLD));
                  d.setBillboard(Billboard.CENTER);
                  d.setPersistent(false);
               });
            }

            for (int i = 0; i < 3; i++) {
               this.dummy(-140 + i * 12, new int[]{0, 5, 8}[i]);
            }

            return this.world;
         }
      }
   }

   void board(Player player, int tier, DamageWindow window) {
      this.boardWindows.put(player.getUniqueId(), window);
      this.boardTiers.put(player.getUniqueId(), tier);
      TextDisplay display = this.boards.get(player.getUniqueId());
      if (display == null) {
         display = this.world.spawn(new Location(this.world, -127.5, 102.8, 13.9), TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setBillboard(Billboard.FIXED);
            d.setLineWidth(300);
            d.setBrightness(new Brightness(15, 15));
         });
         this.boards.put(player.getUniqueId(), display);
         player.showEntity(Eventyr.get(), display);
      }

      display.text(
         Component.text(String.format(Locale.ROOT, "T%d  |  %.1f DPS\nYOUR LAST 10 SECONDS", tier, window.dps(System.currentTimeMillis())), NamedTextColor.GOLD)
      );
   }

   void forget(Player p) {
      TextDisplay d = this.boards.remove(p.getUniqueId());
      if (d != null) {
         d.remove();
      }

      this.boardWindows.remove(p.getUniqueId());
      this.boardTiers.remove(p.getUniqueId());
   }

   void ambient() {
      if (this.world != null) {
         this.ambientAge++;

         for (Entry<UUID, TextDisplay> entry : this.boards.entrySet()) {
            entry.getValue()
               .text(
                  Component.text(
                     String.format(
                        Locale.ROOT,
                        "T%d  |  %.1f DPS\nYOUR LAST 10 SECONDS",
                        this.boardTiers.get(entry.getKey()),
                        this.boardWindows.get(entry.getKey()).dps(System.currentTimeMillis())
                     ),
                     NamedTextColor.GOLD
                  )
               );
         }

         for (Player p : this.world.getPlayers()) {
            Location at = p.getLocation();
            p.spawnParticle(Particle.WHITE_ASH, at.clone().add(0.0, 3.0, 0.0), 2, 3.0, 1.0, 3.0, 0.005);
            if (this.ambientAge % 12 == 0) {
               p.playSound(at, Sound.BLOCK_CHAIN_STEP, 0.12F, 0.6F);
            }
         }
      }
   }

   Location lobby() {
      return new Location(this.world, 0.5, 97.0, -16.5);
   }

   Location pit(int index) {
      return new Location(this.world, PracticeRules.PITS[index][0] + 0.5, 97.0, PracticeRules.PITS[index][1] + 0.5);
   }

   Location gate(int index) {
      return this.pit(index).add(0.0, 0.0, -32.0);
   }

   private void dummy(int x, int tier) {
      this.world.spawn(new Location(this.world, x + 0.5, 97.0, 5.5, 180.0F, 0.0F), Mannequin.class, m -> {
         m.getPersistentDataContainer().set(DUMMY, PersistentDataType.INTEGER, tier);
         m.setImmovable(true);
         m.setSilent(true);
         m.setPersistent(false);
         m.setRemoveWhenFarAway(false);
         m.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024.0);
         m.setHealth(1024.0);
         m.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
         double armor = ArmorStats.SLOTS.stream().mapToDouble(slot -> ArmorStats.armor(tier, slot)).sum();
         m.getAttribute(Attribute.ARMOR).setBaseValue(armor);
         m.getAttribute(Attribute.ARMOR_TOUGHNESS).setBaseValue(4.0 * ArmorStats.toughness(tier));
         m.customName(Component.text("T" + tier + " Dummy · " + (int)(400.0 * ArmorStats.ward(tier)) + "% Ward", NamedTextColor.AQUA));
         m.setCustomNameVisible(true);
         m.setDescription(Component.text("Hit me · personal DPS / 10s", NamedTextColor.GRAY));
      });
   }

   void unload() {
      if (this.world != null && this.world.getPlayers().isEmpty()) {
         for (Entity e : this.world.getEntities()) {
            e.remove();
         }

         this.boards.clear();
         this.boardWindows.clear();
         this.boardTiers.clear();
         this.tickets.forEach(c -> c.removePluginChunkTicket(Eventyr.get()));
         this.tickets.clear();
         if (Bukkit.unloadWorld(this.world, false)) {
            this.world = null;
         }
      }
   }
}
