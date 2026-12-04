package dk.ondskabensherre.eventyr.ability.sig;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.Cine;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.Particle.DustOptions;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class OneHeliarch implements Listener {
   private static final String SIG = "heliarch_strike";
   private static final String ITEM = "heliarch_uplink";
   private static final NamespacedKey CHARGE = Keys.key("heliarch_charge");
   private static final NamespacedKey SHOTS = Keys.key("heliarch_shots_used");
   private static final NamespacedKey AWAKENED = Keys.key("mythic_awakened");
   private static final int TWIN_TICKS = 60;
   private static final int GRACE = 30;
   private static final int FLUSH = 100;
   private static final int MAX_BLOCKS_PER_TICK = 2000;
   private static final long BORE_BUDGET_NS = 8000000L;
   private static final int MAX_DEBRIS = 12;
   private static final int MAX_POPS = 8;
   private static final int TRAVEL_TICKS = 4;
   private static final int FADE_TICKS = 10;
   private static final float[] BEAM_WIDTHS = new float[]{0.55F, 1.1F, 1.85F, 0.45F, 0.45F};
   private static final double[] BEAM_ROTATIONS = new double[]{0.0, Math.PI / 4, 0.0, 0.0, Math.PI / 4};
   private static final Color RED = Color.fromRGB(16722474);
   private static final Color GREY = Color.fromRGB(9079434);
   private static final TextColor LIGHT = TextColor.color(14220543);
   private static final TextColor ORANGE = TextColor.color(16757575);
   private static final Map<UUID, OneHeliarch.Scope> SCOPES = new HashMap<>();
   private static final Map<UUID, Integer> SKY = new HashMap<>();
   private static final Map<UUID, OneHeliarch.Strike> STRIKES = new HashMap<>();
   private static final Set<OneHeliarch.Strike> AFTERMATHS = new HashSet<>();
   private static final Map<UUID, UUID> DARKENED = new HashMap<>();
   private static final Map<UUID, Long> RECHARGE_ASKED = new HashMap<>();
   private static final long RECHARGE_WINDOW = 160L;

   private OneHeliarch() {
   }

   static void register(AbilityModule m) {
      Bukkit.getPluginManager().registerEvents(new OneHeliarch(), OneFx.pl());
      m.registerSignature("heliarch_strike", OneHeliarch::scopeAbility);
      OneFx.loop(20L, 20L, t -> {
         chargeTick(t);
         return true;
      }, null);
      CommandHub.register(
         Commands.literal("eventyr")
            .then(
               Commands.literal("heliarch")
                  .requires(s -> s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin"))
                  .then(
                     Commands.literal("test")
                        .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer()).executes(c -> {
                           int x = IntegerArgumentType.getInteger(c, "x");
                           int z = IntegerArgumentType.getInteger(c, "z");
                           String msg = testStrike(Bukkit.getWorlds().get(0), x, z);
                           c.getSource().getSender().sendMessage(Component.text(msg));
                           return 1;
                        })))
                  )
                  .then(
                     Commands.literal("reset")
                        .then(
                           Commands.argument("player", StringArgumentType.word())
                              .suggests((c, b) -> {
                                 for (Player p : Bukkit.getOnlinePlayers()) {
                                    b.suggest(p.getName());
                                 }

                                 return b.buildFuture();
                              })
                              .executes(
                                 c -> {
                                    Player p = Bukkit.getPlayerExact(StringArgumentType.getString(c, "player"));
                                    if (p == null) {
                                       c.getSource().getSender().sendMessage(Component.text("That player is not online.", NamedTextColor.RED));
                                       return 0;
                                    } else {
                                       p.getPersistentDataContainer().remove(SHOTS);
                                       c.getSource()
                                          .getSender()
                                          .sendMessage(
                                             Component.text(
                                                "Heliarch shots of " + p.getName() + " reset (" + maxShots() + "/" + maxShots() + ").", NamedTextColor.GREEN
                                             )
                                          );
                                       return 1;
                                    }
                                 }
                              )
                        )
                  )
            ),
         "Eventyr admin commands"
      );
      OneFx.onDisable(() -> {
         for (Player p : Bukkit.getOnlinePlayers()) {
            flush(p);
         }

         for (OneHeliarch.Strike s : new ArrayList<>(STRIKES.values())) {
            s.shutdown();
         }

         for (OneHeliarch.Strike s : new ArrayList<>(AFTERMATHS)) {
            s.shutdown();
         }

         STRIKES.clear();

         for (UUID u : new ArrayList<>(DARKENED.keySet())) {
            undarken(u);
         }

         for (Player p : Bukkit.getOnlinePlayers()) {
            stopScope(p);
         }

         SCOPES.clear();
         RECHARGE_ASKED.clear();
         SKY.clear();
      });
   }

   private static double param(String key, double fallback) {
      return OneFx.param("heliarch_strike", key, fallback);
   }

   private static int maxShots() {
      return (int)param("shots_per_player", OneFx.pl().getConfig().getInt("mythics.heliarch_shots_per_player", 3));
   }

   private static int chargeTicks() {
      SignatureDef s = OneFx.pl().content().signatures.get("heliarch_strike");
      return s != null && s.cooldown > 0 ? s.cooldown : 12000;
   }

   private static int shotsUsed(Player p) {
      return PracticeRules.inside(p) ? 0 : p.getPersistentDataContainer().getOrDefault(SHOTS, PersistentDataType.INTEGER, 0);
   }

   private static void setShotsUsed(Player p, int n) {
      if (!PracticeRules.inside(p)) {
         p.getPersistentDataContainer().set(SHOTS, PersistentDataType.INTEGER, Math.max(0, n));
      }
   }

   static void practiceCharge(Player p, boolean fill) {
      SKY.remove(p.getUniqueId());
      if (!fill) {
         for (OneHeliarch.Strike strike : new ArrayList<>(STRIKES.values())) {
            if (strike.shooter.equals(p.getUniqueId()) && PracticeRules.owns(strike.w)) {
               strike.shutdown();
            }
         }
      }

      for (ItemStack item : p.getInventory().getContents()) {
         if (isUplink(item)) {
            item.editPersistentDataContainer(data -> data.set(CHARGE, PersistentDataType.DOUBLE, fill ? 1.0 : 0.0));
         }
      }
   }

   private static boolean isUplink(ItemStack s) {
      return "heliarch_uplink".equals(ItemModule.idOf(s));
   }

   private static double charge(ItemStack s) {
      return s != null && s.hasItemMeta() ? s.getPersistentDataContainer().getOrDefault(CHARGE, PersistentDataType.DOUBLE, 0.0) : 0.0;
   }

   private static boolean holding(Player p) {
      ItemStack hand = p.getInventory().getItemInMainHand();
      return isUplink(hand) && MythicModule.canUse(p, hand);
   }

   private static boolean aiming(Player p) {
      return p.isHandRaised() && isUplink(p.getActiveItem()) && MythicModule.canUse(p, p.getActiveItem());
   }

   private static double shownCharge(Player p, ItemStack s) {
      return Math.min(1.0, charge(s) + (double)SKY.getOrDefault(p.getUniqueId(), 0).intValue() / chargeTicks());
   }

   private static Component shotsLine(Player p) {
      int total = maxShots();
      int left = Math.max(0, total - shotsUsed(p));
      return shotHud(left, total, rechargeCost());
   }

   private static Component shotHud(int left, int total, int cost) {
      String pips = total <= 6 ? "●".repeat(Math.max(0, left)) + "○".repeat(Math.max(0, total - left)) + " " : "";
      Component line = Component.text("STRIKE " + pips + left + "/" + total, left > 0 ? ORANGE : TextColor.color(16739170));
      if (left == 0) {
         line = line.append((Component)Component.text(" · /recharge " + cost + " diamonds", ORANGE));
      }

      return line;
   }

   private static Component energyLine(Player p, ItemStack item, boolean sky) {
      double energy = shownCharge(p, item);
      int pct = (int)Math.floor(energy * 100.0);
      int seconds = (int)Math.ceil((1.0 - energy) * chargeTicks() / 20.0);
      String state = pct >= 100 ? "READY" : (!sky ? "SKY BLOCKED" : seconds / 60 + "m " + seconds % 60 + "s");
      return Component.text("SKY " + pct + "% · " + state, (TextColor)(pct >= 100 ? LIGHT : NamedTextColor.GRAY));
   }

   private static void chargeTick(int t) {
      for (Player p : Bukkit.getOnlinePlayers()) {
         PlayerInventory inv = p.getInventory();
         boolean has = false;

         for (ItemStack s : inv.getContents()) {
            if (isUplink(s) && MythicModule.canUse(p, s)) {
               has = true;
               break;
            }
         }

         if (!has) {
            SKY.remove(p.getUniqueId());
         } else {
            boolean sky = p.getEyeLocation().getBlock().getLightFromSky() >= 15;
            if (sky) {
               SKY.merge(p.getUniqueId(), 20, Integer::sum);
            }

            if (SKY.getOrDefault(p.getUniqueId(), 0) >= 100 && !aiming(p)) {
               flush(p);
            }

            ItemStack hand = inv.getItemInMainHand();
            if (isUplink(hand) && !SCOPES.containsKey(p.getUniqueId())) {
               ActionBar.hud(p, energyLine(p, hand, sky).append((Component)Component.text("  ·  ", NamedTextColor.DARK_GRAY)).append(shotsLine(p)));
            }
         }
      }
   }

   private static void flush(Player p) {
      Integer pending = SKY.remove(p.getUniqueId());
      if (pending != null && pending > 0) {
         double add = (double)pending.intValue() / chargeTicks();
         Inventory inv = p.getInventory();

         for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (isUplink(s)) {
               double c = charge(s);
               if (!(c >= 1.0)) {
                  double next = Math.min(1.0, c + add);
                  s.editPersistentDataContainer(pdc -> pdc.set(CHARGE, PersistentDataType.DOUBLE, next));
                  inv.setItem(i, s);
                  if (next >= 1.0) {
                     ActionBar.message(p, Component.text("HELIARCH 100% · the uplink is charged", NamedTextColor.AQUA));
                     p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.8F, 1.6F);
                  }
               }
            }
         }
      }
   }

   private static void setCharge(Player p, ItemStack s, double v, int slot) {
      s.editPersistentDataContainer(pdc -> pdc.set(CHARGE, PersistentDataType.DOUBLE, v));
      p.getInventory().setItem(slot, s);
   }

   private static boolean scopeProtected(OneHeliarch.Scope s) {
      if (s.target == null) {
         return false;
      } else {
         if (s.protectedX != s.target.getBlockX()
            || s.protectedY != s.target.getBlockY()
            || s.protectedZ != s.target.getBlockZ()
            || OneFx.now() >= s.protectedUntil) {
            s.protectedX = s.target.getBlockX();
            s.protectedY = s.target.getBlockY();
            s.protectedZ = s.target.getBlockZ();
            s.protectedTarget = protectedSpot(s.target);
            s.protectedUntil = OneFx.now() + 10L;
         }

         return s.protectedTarget;
      }
   }

   private static void stopScope(Player p) {
      OneHeliarch.Scope s = SCOPES.remove(p.getUniqueId());
      if (s != null) {
         OneFx.cancel(s.task);
         p.clearTitle();
      }
   }

   private static boolean scopeAbility(AbilityContext ctx) {
      Player p = ctx.player();
      if (p != null && !p.isSneaking()) {
         startScope(p);
      }

      return false;
   }

   private static void startScope(Player p) {
      UUID u = p.getUniqueId();
      OneHeliarch.Scope existing = SCOPES.get(u);
      if (existing != null) {
         existing.lastAim = OneFx.now();
      } else {
         OneHeliarch.Scope s = new OneHeliarch.Scope();
         s.lastAim = OneFx.now();
         s.world = p.getWorld();
         SCOPES.put(u, s);
         p.playSound(p.getLocation(), Sound.ITEM_SPYGLASS_USE, SoundCategory.PLAYERS, 1.0F, 0.6F);
         p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.PLAYERS, 0.5F, 1.8F);
         double range = param("max_range", 300.0);
         double radius = param("crater_radius", 32.0);
         s.task = OneFx.loop(
            1L,
            1L,
            t -> {
               if (SCOPES.get(u) == s && p.isOnline() && !p.isDead() && p.getWorld() == s.world && holding(p)) {
                  long now = OneFx.now();
                  boolean aim = aiming(p);
                  if (aim) {
                     s.lastAim = now;
                  } else if (now - s.lastAim > 30L) {
                     return false;
                  }

                  if (t % 2 == 0) {
                     s.target = aimTarget(p, range);
                     if (aim) {
                        showReticle(p, s);
                     } else {
                        ActionBar.hud(
                           p,
                           Component.text("Scope lowered · left-click to fire", NamedTextColor.RED)
                              .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                              .append(shotsLine(p))
                        );
                     }
                  }

                  if (aim && t % 6 == 0 && s.target != null) {
                     drawRing(p, s, radius, t);
                  }

                  return true;
               } else {
                  return false;
               }
            },
            () -> {
               if (SCOPES.get(u) == s) {
                  SCOPES.remove(u);
                  p.clearTitle();
               }
            }
         );
      }
   }

   private static Location aimTarget(Player p, double range) {
      Location eye = p.getEyeLocation();
      World w = eye.getWorld();
      Vector dir = eye.getDirection().normalize();
      int x = eye.getBlockX();
      int y = eye.getBlockY();
      int z = eye.getBlockZ();
      int sx = dir.getX() > 0.0 ? 1 : -1;
      int sy = dir.getY() > 0.0 ? 1 : -1;
      int sz = dir.getZ() > 0.0 ? 1 : -1;
      double dx = Math.abs(1.0 / dir.getX());
      double dy = Math.abs(1.0 / dir.getY());
      double dz = Math.abs(1.0 / dir.getZ());
      double tx = boundary(eye.getX(), x, dir.getX());
      double ty = boundary(eye.getY(), y, dir.getY());
      double tz = boundary(eye.getZ(), z, dir.getZ());
      double travelled = 0.0;

      while (travelled <= range) {
         if (!w.isChunkLoaded(x >> 4, z >> 4)) {
            return null;
         }

         if (y >= w.getMinHeight() && y < w.getMaxHeight()) {
            Block b = w.getBlockAt(x, y, z);
            if (!b.isPassable() && !b.isLiquid()) {
               RayTraceResult hit = b.rayTrace(eye, dir, range, FluidCollisionMode.NEVER);
               if (hit != null) {
                  return b.getLocation();
               }
            }
         }

         if (tx <= ty && tx <= tz) {
            travelled = tx;
            tx += dx;
            x += sx;
         } else if (ty <= tz) {
            travelled = ty;
            ty += dy;
            y += sy;
         } else {
            travelled = tz;
            tz += dz;
            z += sz;
         }
      }

      return null;
   }

   private static double boundary(double origin, int block, double direction) {
      return direction == 0.0 ? Double.POSITIVE_INFINITY : (block + (direction > 0.0 ? 1 : 0) - origin) / direction;
   }

   private static boolean protectedSpot(Location target) {
      double prot = OneFx.pl().getConfig().getDouble("mythics.heliarch_protected_radius", 64.0) + param("crater_radius", 32.0);
      Location spawn = target.getWorld().getSpawnLocation();
      double dx = spawn.getX() - target.getX();
      double dz = spawn.getZ() - target.getZ();
      if (dx * dx + dz * dz < prot * prot) {
         return true;
      } else {
         double r = param("crater_radius", 32.0);

         for (int ring = 0; ring <= 2; ring++) {
            double rr = r * ring / 2.0;
            int points = ring == 0 ? 1 : 16 * ring;

            for (int i = 0; i < points; i++) {
               double a = (Math.PI * 2) * i / points;

               for (int y = 180; y <= 300; y += 8) {
                  Location l = new Location(target.getWorld(), target.getX() + Math.cos(a) * rr, y, target.getZ() + Math.sin(a) * rr);
                  if (ColosseumModule.protects(l)) {
                     return true;
                  }
               }
            }
         }

         return false;
      }
   }

   private static void showReticle(Player p, OneHeliarch.Scope s) {
      int pct = (int)Math.floor(shownCharge(p, p.getInventory().getItemInMainHand()) * 100.0);
      Component sub;
      if (s.target == null) {
         sub = Component.text("NO LOCK · HELIARCH " + pct + "%", NamedTextColor.GRAY);
      } else {
         int dist = (int)Math.round(s.target.clone().add(0.5, 0.5, 0.5).distance(p.getEyeLocation()));
         boolean prot = scopeProtected(s);
         sub = Component.text(
            dist + "m · HELIARCH " + pct + "%" + (prot ? " · PROTECTED" : ""),
            (TextColor)(prot ? NamedTextColor.GRAY : (pct >= 100 ? NamedTextColor.RED : TextColor.color(16747146)))
         );
      }

      p.showTitle(
         Title.title(
            Component.text("\ue200").font(Key.key("eventyr", "hud")), sub, Times.times(Duration.ZERO, Duration.ofMillis(300L), Duration.ofMillis(200L))
         )
      );
      boolean spent = shotsUsed(p) >= maxShots();
      boolean ready = !spent && pct >= 100 && s.target != null && !scopeProtected(s);
      String prompt = spent
         ? "REFILL"
         : (s.target == null ? "NO TARGET" : (scopeProtected(s) ? "PROTECTED" : (pct >= 100 ? "LOCKED - left-click / F" : "CHARGING - sky required")));
      ActionBar.hud(
         p,
         Component.text(prompt, ready ? NamedTextColor.RED : NamedTextColor.GRAY)
            .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
            .append(shotsLine(p))
      );
   }

   private static void drawRing(Player p, OneHeliarch.Scope s, double radius, int t) {
      World w = s.target.getWorld();
      int bx = s.target.getBlockX();
      int bz = s.target.getBlockZ();
      int points = 64;
      if (s.ringX != bx || s.ringZ != bz || s.ringY == null) {
         s.ringX = bx;
         s.ringZ = bz;
         s.ringY = new double[points];

         for (int i = 0; i < points; i++) {
            double a = (Math.PI * 2) * i / points;
            int x = (int)Math.floor(bx + 0.5 + Math.cos(a) * radius);
            int z = (int)Math.floor(bz + 0.5 + Math.sin(a) * radius);
            s.ringY[i] = w.isChunkLoaded(x >> 4, z >> 4) ? w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING) + 1.2 : Double.NaN;
         }
      }

      boolean prot = scopeProtected(s);
      float size = (float)(2.4 + Math.sin(t * 0.35) * 0.9);
      DustOptions dust = new DustOptions(prot ? GREY : RED, size);

      for (int i = 0; i < points; i++) {
         if (!Double.isNaN(s.ringY[i])) {
            double a = (Math.PI * 2) * i / points;
            p.spawnParticle(Particle.DUST, bx + 0.5 + Math.cos(a) * radius, s.ringY[i], bz + 0.5 + Math.sin(a) * radius, 1, 0.0, 0.0, 0.0, 0.0, dust, true);
         }
      }

      Location c = s.target.clone().add(0.5, 1.3, 0.5);

      for (int ix = -3; ix <= 3; ix++) {
         p.spawnParticle(Particle.DUST, c.getX() + ix * 1.5, c.getY(), c.getZ(), 1, 0.0, 0.0, 0.0, 0.0, dust, true);
         p.spawnParticle(Particle.DUST, c.getX(), c.getY(), c.getZ() + ix * 1.5, 1, 0.0, 0.0, 0.0, 0.0, dust, true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void onRightClick(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND) {
         if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (isUplink(e.getItem())) {
               if (e.getPlayer().isSneaking()) {
                  e.setUseItemInHand(Result.DENY);
               } else {
                  OneHeliarch.Scope s = SCOPES.get(e.getPlayer().getUniqueId());
                  if (s != null && s.lastAim == OneFx.now() && !Input.blockFirst(e)) {
                     e.setUseItemInHand(Result.DEFAULT);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void onSwing(PlayerAnimationEvent e) {
      if (e.getAnimationType() == PlayerAnimationType.ARM_SWING) {
         Player p = e.getPlayer();
         if (!Input.skip(p) && SCOPES.containsKey(p.getUniqueId()) && holding(p)) {
            Input.claim(p);
            tryFire(p);
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOW
   )
   public void onSwap(PlayerSwapHandItemsEvent e) {
      Player p = e.getPlayer();
      if (!p.isSneaking() && holding(p) && SCOPES.containsKey(p.getUniqueId()) && aiming(p)) {
         e.setCancelled(true);
         tryFire(p);
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      flush(e.getPlayer());
      stopOwned(e.getPlayer());
   }

   @EventHandler
   public void onDeath(PlayerDeathEvent e) {
      stopOwned(e.getEntity());
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent e) {
      stopOwned(e.getPlayer());
   }

   private static void stopOwned(Player p) {
      UUID id = p.getUniqueId();
      stopScope(p);
      RECHARGE_ASKED.remove(id);
      undarken(id);
      Set<OneHeliarch.Strike> owned = new HashSet<>(STRIKES.values());
      owned.addAll(AFTERMATHS);

      for (OneHeliarch.Strike s : owned) {
         if (s.shooter.equals(id)) {
            s.shutdown();
         }
      }
   }

   private static void dry(Player p, Component msg) {
      ActionBar.message(p, msg);
      p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, SoundCategory.PLAYERS, 0.8F, 0.6F);
      p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.PLAYERS, 0.4F, 1.8F);
   }

   private static int rechargeCost() {
      return Math.max(0, OneFx.pl().getConfig().getInt("mythics.heliarch_recharge_diamonds", 60));
   }

   private static int diamonds(Player p) {
      int n = 0;

      for (ItemStack s : p.getInventory().getStorageContents()) {
         if (s != null && s.getType() == Material.DIAMOND && !RecipeModule.isEventyr(s)) {
            n += s.getAmount();
         }
      }

      return n;
   }

   private static void takeDiamonds(Player p, int amount) {
      ItemStack[] inv = p.getInventory().getStorageContents();

      for (int i = 0; i < inv.length && amount > 0; i++) {
         ItemStack s = inv[i];
         if (s != null && s.getType() == Material.DIAMOND && !RecipeModule.isEventyr(s)) {
            int take = Math.min(amount, s.getAmount());
            s.setAmount(s.getAmount() - take);
            inv[i] = s.getAmount() <= 0 ? null : s;
            amount -= take;
         }
      }

      p.getInventory().setStorageContents(inv);
   }

   private static void recharge(Player p, long now) {
      MythicModule.rechargeOffer(p);
      int cost = rechargeCost();
      int have = diamonds(p);
      if (have < cost) {
         RECHARGE_ASKED.remove(p.getUniqueId());
         dry(p, Component.text("The uplink is spent. Recharging it costs " + cost + " diamonds (you have " + have + ").", NamedTextColor.DARK_RED));
      } else {
         Long asked = RECHARGE_ASKED.get(p.getUniqueId());
         if (asked != null && now - asked <= 160L) {
            RECHARGE_ASKED.remove(p.getUniqueId());
            takeDiamonds(p, cost);
            setShotsUsed(p, 0);
            p.sendMessage(Component.text("Uplink recharged: " + maxShots() + "/" + maxShots() + " shots. " + cost + " diamonds paid.", NamedTextColor.AQUA));
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.9F, 1.4F);
         } else {
            RECHARGE_ASKED.put(p.getUniqueId(), now);
            dry(
               p,
               Component.text("Spent. Click again within 8 seconds to pay " + cost + " diamonds and recharge " + maxShots() + " shots.", NamedTextColor.GOLD)
            );
         }
      }
   }

   private static void tryFire(Player p) {
      OneHeliarch.Scope s = SCOPES.get(p.getUniqueId());
      if (s != null && holding(p)) {
         long now = OneFx.now();
         if (aiming(p) || now - s.lastAim <= 30L) {
            if (now - s.lastShot >= 10L) {
               s.lastShot = now;
               int used = shotsUsed(p);
               int max = maxShots();
               if (used >= max) {
                  recharge(p, now);
               } else {
                  flush(p);
                  int slot = p.getInventory().getHeldItemSlot();
                  ItemStack item = p.getInventory().getItem(slot);
                  if (isUplink(item) && MythicModule.canUse(p, item)) {
                     double charge = charge(item);
                     if (charge < 1.0) {
                        dry(p, Component.text("HELIARCH " + (int)Math.floor(charge * 100.0) + "% · not charged", NamedTextColor.GRAY));
                     } else {
                        World w = p.getWorld();
                        if (STRIKES.containsKey(w.getUID())) {
                           dry(p, Component.text("Another strike is already in flight over this world.", NamedTextColor.RED));
                        } else {
                           Location target = aimTarget(p, param("max_range", 300.0));
                           if (target == null || !w.isChunkLoaded(target.getBlockX() >> 4, target.getBlockZ() >> 4)) {
                              dry(p, Component.text("No target lock.", NamedTextColor.GRAY));
                           } else if (protectedSpot(target)) {
                              dry(p, Component.text("Protected zone · the uplink refuses this target.", NamedTextColor.GRAY));
                           } else {
                              boolean awakened = item.getPersistentDataContainer().getOrDefault(AWAKENED, PersistentDataType.BYTE, (byte)0) == 1;
                              setCharge(p, item, 0.0, slot);
                              setShotsUsed(p, used + 1);
                              if (used + 1 >= max) {
                                 MythicModule.rechargeOffer(p);
                              }

                              AdvancementModule.event(p, "heliarch_fire");
                              p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.2F, 0.5F);
                              p.playSound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, SoundCategory.PLAYERS, 1.0F, 0.5F);
                              ActionBar.message(p, Component.text("TARGET LOCKED · ALIGNING", NamedTextColor.RED, TextDecoration.BOLD));
                              OneHeliarch.Strike strike = new OneHeliarch.Strike(p, target, slot, awakened);
                              STRIKES.put(w.getUID(), strike);
                              strike.start();
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   static String testStrike(World w, int x, int z) {
      if (STRIKES.containsKey(w.getUID())) {
         return "A strike is already in flight.";
      } else if (!w.isChunkLoaded(x >> 4, z >> 4)) {
         return "Target chunk is not loaded.";
      } else {
         Location target = new Location(w, x, w.getHighestBlockYAt(x, z), z);
         if (protectedSpot(target)) {
            return "Protected zone.";
         } else {
            OneHeliarch.Strike strike = new OneHeliarch.Strike(UUID.randomUUID(), "Stress test", target, -1, false);
            STRIKES.put(w.getUID(), strike);
            strike.start();
            OneFx.pl().getLogger().info("EVENTYR-HELIARCH test strike started at " + x + " " + target.getBlockY() + " " + z);
            return "Heliarch test strike started at " + x + ", " + z + ".";
         }
      }
   }

   private static void darken(Player p, UUID strikeWorld) {
      if (!DARKENED.containsKey(p.getUniqueId())) {
         DARKENED.put(p.getUniqueId(), strikeWorld);
         p.setPlayerWeather(WeatherType.DOWNFALL);
         p.showTitle(
            Title.title(
               Component.text("ORBITAL STRIKE INBOUND", NamedTextColor.RED, TextDecoration.BOLD),
               Component.text("Get clear of the red light", TextColor.color(16747146)),
               Times.times(Duration.ofMillis(250L), Duration.ofMillis(2500L), Duration.ofMillis(750L))
            )
         );
         p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 0.9F, 0.6F);
      }
   }

   private static void tint(Player p, double strength) {
      WorldBorder wb = Bukkit.createWorldBorder();
      Location l = p.getLocation();
      wb.setCenter(l.getX(), l.getZ());
      wb.setSize(3000.0);
      wb.setWarningDistance((int)(1500.0 / Math.max(0.05, 1.0 - strength)));
      p.setWorldBorder(wb);
   }

   private static void undarken(UUID u) {
      if (DARKENED.remove(u) != null) {
         Player p = Bukkit.getPlayer(u);
         if (p != null) {
            p.resetPlayerTime();
            p.resetPlayerWeather();
            p.setWorldBorder(null);
         }
      }
   }

   private static final class Scope {
      long lastAim;
      long lastShot = -100L;
      Location target;
      int ringX = Integer.MIN_VALUE;
      int ringZ;
      double[] ringY;
      World world;
      BukkitTask task;
      int protectedX = Integer.MIN_VALUE;
      int protectedY;
      int protectedZ;
      long protectedUntil;
      boolean protectedTarget;
   }

   private static final class Strike {
      final UUID shooter;
      final String shooterName;
      final int slot;
      final World w;
      final int cx;
      final int cz;
      final int surface;
      final int radius;
      final int shockRadius;
      final int align;
      final int beamTicks;
      final int perTick;
      final int floorY;
      final int maxY;
      final double outer;
      final double bossPct;
      final double warning;
      final Cine.Cast damage;
      final Cine.Cast visualBudget;
      final Set<Display> displays = new HashSet<>();
      final List<BukkitTask> feedback = new ArrayList<>();
      final Location centre;
      final int[] colX;
      final int[] colZ;
      final int[] rimX;
      final int[] rimZ;
      final int[] colTop;
      final int[] rimTop;
      final double[] rimD;
      final Set<Long> chunks = new HashSet<>();
      final Set<UUID> bossesHit = new HashSet<>();
      final List<TextDisplay> rings = new ArrayList<>();
      final List<Long> ringBorn = new ArrayList<>();
      final List<BlockDisplay> beam = new ArrayList<>();
      final List<OneHeliarch.Strike.Debris> debris = new ArrayList<>();
      final List<OneHeliarch.Strike.Pop> pops = new ArrayList<>();
      BukkitTask task;
      int phase;
      final boolean awakened;
      final int twinRadius;
      double twinX;
      double twinZ;
      int twinStart;
      final ArrayDeque<Long> trench = new ArrayDeque<>();
      final Set<Long> carved = new HashSet<>();
      long trenchCol = Long.MIN_VALUE;
      int trenchY;
      int boreY;
      int idx;
      int topY;
      int boreStart;
      int shockStart;
      boolean boreDone;
      boolean closed;
      boolean skyRestored;
      int fireStart;
      int smokeStart;
      int flareTicks;
      int cutBlocks;
      BlockData cutData;
      Location cutAt;
      double shock;
      List<Entity> shockQueue;
      private Location beamHead;

      Strike(Player p, Location target, int slot, boolean awakened) {
         this(p.getUniqueId(), p.getName(), target, slot, awakened);
      }

      Strike(UUID shooterId, String name, Location target, int slot, boolean awakened) {
         this.awakened = awakened;
         this.shooter = shooterId;
         Player caster = shooterId == null ? null : Bukkit.getPlayer(shooterId);
         this.damage = caster == null ? null : new Cine.Cast(caster, true);
         this.visualBudget = this.damage != null ? this.damage : new Cine.Cast(null, true);
         this.shooterName = name;
         this.slot = slot;
         this.w = target.getWorld();
         this.cx = target.getBlockX();
         this.cz = target.getBlockZ();
         this.surface = target.getBlockY();
         this.radius = (int)Math.max(4.0, OneHeliarch.param("crater_radius", 32.0));
         this.shockRadius = (int)Math.max((double)(this.radius + 4), OneHeliarch.param("shockwave_radius", 64.0));
         this.align = (int)Math.max(20.0, OneHeliarch.param("align_ticks", 30.0));
         this.beamTicks = (int)Math.max(20.0, OneHeliarch.param("beam_ticks", 40.0));
         this.perTick = (int)Math.max(200.0, Math.min(2000.0, OneHeliarch.param("bore_blocks_per_tick", 7000.0)));
         this.outer = OneHeliarch.param("outer_damage", 40.0);
         this.twinRadius = (int)Math.max(3.0, OneHeliarch.param("twin_radius", Math.max(4.0, this.radius / 4.0)));
         this.bossPct = OneHeliarch.param("boss_damage_pct", 0.5);
         this.warning = OneHeliarch.param("warning_radius", 160.0);
         this.floorY = this.w.getMinHeight();
         this.maxY = this.w.getMaxHeight() - 1;
         this.centre = new Location(this.w, this.cx + 0.5, this.surface + 1, this.cz + 0.5);
         List<int[]> cols = new ArrayList<>();
         List<int[]> rim = new ArrayList<>();
         int r3 = this.radius + 3;

         for (int dx = -r3; dx <= r3; dx++) {
            for (int dz = -r3; dz <= r3; dz++) {
               double d = Math.sqrt(dx * dx + dz * dz);
               if (d <= this.radius) {
                  cols.add(new int[]{dx, dz});
               } else if (d <= r3) {
                  rim.add(new int[]{dx, dz, (int)Math.round(d * 100.0)});
               }
            }
         }

         this.colX = new int[cols.size()];
         this.colZ = new int[cols.size()];
         this.colTop = new int[cols.size()];

         for (int i = 0; i < cols.size(); i++) {
            this.colX[i] = this.cx + cols.get(i)[0];
            this.colZ[i] = this.cz + cols.get(i)[1];
         }

         this.rimX = new int[rim.size()];
         this.rimZ = new int[rim.size()];
         this.rimTop = new int[rim.size()];
         this.rimD = new double[rim.size()];

         for (int i = 0; i < rim.size(); i++) {
            this.rimX[i] = this.cx + rim.get(i)[0];
            this.rimZ[i] = this.cz + rim.get(i)[1];
            this.rimD[i] = rim.get(i)[2] / 100.0;
         }

         for (int x = this.cx - this.radius - 4 >> 4; x <= this.cx + this.radius + 4 >> 4; x++) {
            for (int z = this.cz - this.radius - 4 >> 4; z <= this.cz + this.radius + 4 >> 4; z++) {
               this.chunks.add((long)x << 32 | z & 4294967295L);
            }
         }
      }

      Player shooterPlayer() {
         return Bukkit.getPlayer(this.shooter);
      }

      void start() {
         if (!this.loaded()) {
            this.refund();
         } else {
            this.task = OneFx.loop(
               0L,
               1L,
               TimeStopWorld.projectile(
                  this.shooter,
                  () -> this.phase == 4 ? this.beamHead : (this.phase == 3 ? new Location(this.w, this.twinX, this.surface + 1, this.twinZ) : null),
                  this::tick
               ),
               this::shutdown
            );
         }
      }

      boolean loaded() {
         for (long c : this.chunks) {
            if (!this.w.isChunkLoaded((int)(c >> 32), (int)c)) {
               return false;
            }
         }

         return true;
      }

      void shutdown() {
         if (!this.closed) {
            this.closed = true;
            OneFx.cancel(this.task);

            for (BukkitTask f : this.feedback) {
               OneFx.cancel(f);
            }

            this.feedback.clear();

            for (Display d : new ArrayList<>(this.displays)) {
               this.removeDisplay(d);
            }

            this.rings.clear();
            this.ringBorn.clear();
            this.beam.clear();
            this.debris.clear();
            this.pops.clear();
            this.trench.clear();
            this.carved.clear();
            if (this.shockQueue != null) {
               this.shockQueue.clear();
            }

            this.restoreSky();
            OneHeliarch.AFTERMATHS.remove(this);
            if (OneHeliarch.STRIKES.get(this.w.getUID()) == this) {
               OneHeliarch.STRIKES.remove(this.w.getUID());
            }
         }
      }

      void restoreSky() {
         if (!this.skyRestored) {
            this.skyRestored = true;

            for (Entry<UUID, UUID> en : new ArrayList<>(OneHeliarch.DARKENED.entrySet())) {
               if (en.getValue().equals(this.w.getUID())) {
                  OneHeliarch.undarken(en.getKey());
               }
            }
         }
      }

      void removeDisplay(Display d) {
         OneFx.kill(d);
         if (this.displays.remove(d)) {
            this.visualBudget.releaseDisplay();
         }
      }

      BlockDisplay blockDisplay(Location at, BlockData data, float x, float y, float z) {
         if (!this.closed && at.isChunkLoaded() && this.visualBudget.reserveDisplay()) {
            try {
               BlockDisplay d = OneFx.block(at, data, x, y, z);
               this.displays.add(d);
               return d;
            } catch (RuntimeException var7) {
               this.visualBudget.releaseDisplay();
               throw var7;
            }
         } else {
            return null;
         }
      }

      TextDisplay ringDisplay(Location at, TextColor color, float diameter) {
         if (!this.closed && at.isChunkLoaded() && this.visualBudget.reserveDisplay()) {
            try {
               TextDisplay d = OneFx.halo(at, color, diameter);
               d.setTeleportDuration(2);
               this.displays.add(d);
               return d;
            } catch (RuntimeException var5) {
               this.visualBudget.releaseDisplay();
               throw var5;
            }
         } else {
            return null;
         }
      }

      void refund() {
         Player p = this.shooterPlayer();
         if (p != null) {
            OneHeliarch.setShotsUsed(p, OneHeliarch.shotsUsed(p) - 1);
            ItemStack s = p.getInventory().getItem(this.slot);
            int at = OneHeliarch.isUplink(s) ? this.slot : -1;

            for (int i = 0; at < 0 && i < p.getInventory().getSize(); i++) {
               if (OneHeliarch.isUplink(p.getInventory().getItem(i))) {
                  at = i;
               }
            }

            if (at >= 0) {
               OneHeliarch.setCharge(p, p.getInventory().getItem(at), 1.0, at);
            }

            p.sendMessage(Component.text("The Heliarch lost its lock. Your shot and charge were returned.", NamedTextColor.GRAY));
         }

         this.shutdown();
      }

      boolean tick(int t) {
         if (this.closed) {
            return false;
         } else {
            Player owner = this.shooterPlayer();
            if (this.slot < 0 || owner != null && owner.isOnline() && !owner.isDead() && owner.getWorld().equals(this.w)) {
               for (UUID id : new ArrayList<>(OneHeliarch.DARKENED.keySet())) {
                  if (this.w.getUID().equals(OneHeliarch.DARKENED.get(id))) {
                     Player viewer = Bukkit.getPlayer(id);
                     if (viewer == null || !viewer.getWorld().equals(this.w)) {
                        OneHeliarch.undarken(id);
                     }
                  }
               }

               if (this.phase == 5) {
                  return this.smokeTick(t - this.smokeStart);
               } else if (this.loaded()) {
                  if (this.phase == 0) {
                     if (t <= this.align) {
                        this.alignTick(t);
                        this.buildupTick(t);
                     }

                     if (t >= this.align) {
                        this.fireStart = t;
                        this.phase = 4;
                        this.beamHead = new Location(this.w, this.centre.getX(), this.maxY + 1, this.centre.getZ());
                        this.spawnBeam();
                     }

                     return true;
                  } else if (this.phase == 4) {
                     int age = t - this.fireStart;
                     double bottom = this.maxY + 1 - (this.maxY - this.surface) * Math.min(1.0, age / 4.0);
                     double fall = Math.max(0.0, this.beamHead.getY() - bottom);
                     bottom = this.beamHead.getY() - TimeStopWorld.travel(this.beamHead, new Vector(0, -1, 0), fall, this.shooter);
                     this.beamHead.setY(bottom);
                     this.updateBeam((float)(0.65 + age * 0.35 / 4.0), bottom, 1);
                     if (age >= 4 && !TimeStopWorld.frozen(this.beamHead, this.shooter)) {
                        this.impact(t);
                     }

                     return true;
                  } else if (this.phase == 1) {
                     this.boreTick(t);
                     return true;
                  } else if (this.phase == 3) {
                     this.twinTick(t);
                     return true;
                  } else {
                     return this.shockTick(t);
                  }
               } else {
                  if (this.phase == 0 || this.phase == 4) {
                     this.refund();
                  }

                  return false;
               }
            } else {
               return false;
            }
         }
      }

      List<Player> within(double r) {
         List<Player> out = new ArrayList<>();

         for (Player p : this.w.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - this.centre.getX();
            double dz = l.getZ() - this.centre.getZ();
            if (dx * dx + dz * dz <= r * r) {
               out.add(p);
            }
         }

         return out;
      }

      void alignTick(int t) {
         double u = (double)t / this.align;
         if (t % 10 == 0) {
            for (Player p : this.within(this.warning)) {
               OneHeliarch.darken(p, this.w.getUID());
               OneHeliarch.tint(p, 0.25 + 0.45 * (t % 20 == 0 ? 1.0 : 0.3) * (0.4 + 0.6 * u));
            }

            for (Player p : this.within(256.0)) {
               Location at = this.toward(p, 10.0);
               p.playSound(at, Sound.BLOCK_BEACON_AMBIENT, SoundCategory.MASTER, 1.2F, (float)(0.5 + u * 1.4));
               if (t % 20 == 0) {
                  p.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.MASTER, 1.0F, (float)(0.5 + u * 1.5));
               }

               if (t == this.align - 30) {
                  p.playSound(at, Sound.ENTITY_WARDEN_SONIC_CHARGE, SoundCategory.MASTER, 2.0F, 0.5F);
               }
            }
         }

         if (t % 8 == 0 && this.rings.size() < 4 && t < this.align - 4) {
            TextDisplay ring = this.ringDisplay(
               new Location(this.w, this.centre.getX(), this.maxY - 4, this.centre.getZ()), OneHeliarch.LIGHT, this.radius * 4.5F
            );
            if (ring == null) {
               return;
            }

            ring.setViewRange(12.0F);
            ring.setDisplayWidth(this.radius * 5.0F);
            ring.setDisplayHeight(this.radius * 5.0F);
            this.rings.add(ring);
            this.ringBorn.add((long)t);
            OneFx.snd(this.centre, Sound.BLOCK_BEACON_POWER_SELECT, 4.0F, 0.5F);
         }

         if (t % 2 == 0) {
            for (int i = 0; i < this.rings.size(); i++) {
               long born = this.ringBorn.get(i);
               double k = Math.min(1.0, (double)(t + 2 - born) / (this.align - born));
               double drop = (this.maxY - 4 - (this.surface + 1.5)) * k * k;
               float diam = (float)(this.radius * (4.5 - 2.5 * k));
               this.rings.get(i).teleport(new Location(this.w, this.centre.getX(), this.maxY - 4 - drop, this.centre.getZ()));
               this.animateRing(this.rings.get(i), diam, 0.0, (t + i * 37) * 0.06, 2);
            }
         }

         if (t % 2 == 0) {
            for (int i = 0; i < 24; i++) {
               double y = this.surface + 1 + (this.maxY - this.surface) * OneFx.rnd().nextDouble();
               this.w.spawnParticle(Particle.END_ROD, this.centre.getX(), y, this.centre.getZ(), 1, 0.4, 0.4, 0.4, 0.0, null, true);
            }
         }

         if (t % 4 == 0) {
            DustOptions d = new DustOptions(Color.fromRGB(16724016), 3.0F);

            for (int i = 0; i < 48; i++) {
               double a = (Math.PI * 2) * i / 48.0 + t * 0.01;
               double x = this.centre.getX() + Math.cos(a) * this.radius;
               double z = this.centre.getZ() + Math.sin(a) * this.radius;
               int bx = (int)Math.floor(x);
               int bz = (int)Math.floor(z);
               if (this.w.isChunkLoaded(bx >> 4, bz >> 4)) {
                  this.w.spawnParticle(Particle.DUST, x, this.w.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING) + 1.3, z, 1, 0.0, 0.0, 0.0, 0.0, d, true);
               }
            }
         }

         if (t % 20 == 10) {
            double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
            int bx = (int)Math.floor(this.centre.getX() + Math.cos(a) * this.radius);
            int bz = (int)Math.floor(this.centre.getZ() + Math.sin(a) * this.radius);
            if (this.w.isChunkLoaded(bx >> 4, bz >> 4)) {
               this.w.strikeLightningEffect(new Location(this.w, bx + 0.5, this.w.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING) + 1, bz + 0.5));
            }
         }
      }

      void buildupTick(int t) {
         double u = (double)t / this.align;
         Player p = this.shooterPlayer();
         if (p != null && p.isOnline() && p.getWorld().equals(this.w)) {
            Location eye = p.getEyeLocation();
            Vector dir = eye.getDirection();
            Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
            if (right.lengthSquared() < 1.0E-4) {
               right = new Vector(1, 0, 0);
            }

            right.normalize();
            Location muzzle = eye.clone().add(dir.clone().multiply(1.1)).add(right.clone().multiply(0.35)).add(0.0, -0.3, 0.0);
            double r = 1.4 * (1.0 - u) + 0.15;
            int arms = 2 + (int)(u * 3.0);

            for (int i = 0; i < arms; i++) {
               double a = t * 0.45 + (Math.PI * 2) * i / arms;
               Vector off = right.clone().multiply(Math.cos(a) * r).add(new Vector(0.0, Math.sin(a) * r, 0.0));
               this.w
                  .spawnParticle(
                     Particle.DUST, muzzle.clone().add(off), 1, 0.0, 0.0, 0.0, 0.0, new DustOptions(u > 0.8 ? Color.WHITE : OneHeliarch.RED, 1.1F), true
                  );
            }

            if (t % 2 == 0) {
               this.w.spawnParticle(Particle.ELECTRIC_SPARK, muzzle, 1 + (int)(u * 4.0), 0.08, 0.08, 0.08, 0.02, null, true);
            }

            if (t % 4 == 0) {
               this.w.spawnParticle(Particle.END_ROD, muzzle, 1, 0.05, 0.05, 0.05, 0.0, null, true);
            }

            if (t % 5 == 0) {
               float pitch = (float)(0.5 + 1.5 * u);
               p.playSound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, SoundCategory.PLAYERS, 0.5F, pitch);
               p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.PLAYERS, 0.9F, pitch);
            }

            if (t % 10 == 0) {
               double top = Math.min((double)this.maxY, muzzle.getY() + 60.0);
               DustOptions th = new DustOptions(OneHeliarch.RED, 0.8F);

               for (double y = muzzle.getY() + 1.0; y < top; y += 2.5) {
                  this.w.spawnParticle(Particle.DUST, muzzle.getX(), y, muzzle.getZ(), 1, 0.0, 0.0, 0.0, 0.0, th, true);
               }
            }

            if (t == this.align - 20) {
               p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 1.2F, 2.0F);
               p.playSound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, SoundCategory.PLAYERS, 1.0F, 0.6F);
               this.w.spawnParticle(Particle.FLASH, muzzle, 1, 0.0, 0.0, 0.0, 0.0, Color.WHITE, true);
            }
         }

         if (this.w.isChunkLoaded(this.cx >> 4, this.cz >> 4)) {
            double gy = this.surface + 1.2;
            double rr = this.radius * (1.0 - 0.85 * u);

            for (int arm = 0; arm < 3; arm++) {
               for (int k = 0; k < 4; k++) {
                  double f = (k + t % 4 / 4.0) / 4.0;
                  double rad = rr * (1.0 - f);
                  double a = t * 0.12 + arm * Math.PI * 2.0 / 3.0 + f * 2.2;
                  this.w
                     .spawnParticle(
                        Particle.DUST,
                        this.centre.getX() + Math.cos(a) * rad,
                        gy + f * 0.6,
                        this.centre.getZ() + Math.sin(a) * rad,
                        1,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        new DustOptions(u > 0.8 ? Color.WHITE : OneHeliarch.RED, 2.2F),
                        true
                     );
               }
            }

            if (t > this.align - 20 && t % 2 == 0) {
               this.w
                  .spawnParticle(
                     Particle.END_ROD, this.centre.getX(), gy, this.centre.getZ(), 10, this.radius * 0.15, 0.2, this.radius * 0.15, 0.08, null, true
                  );
               this.w.spawnParticle(Particle.ELECTRIC_SPARK, this.centre.getX(), gy, this.centre.getZ(), 8, 1.5, 0.5, 1.5, 0.3, null, true);
            }

            if (t > this.align - 40 && t % 8 == 0) {
               for (Player pl : this.within(256.0)) {
                  pl.playSound(this.toward(pl, 10.0), Sound.BLOCK_CONDUIT_ACTIVATE, SoundCategory.MASTER, 1.4F, (float)(0.5 + (t - this.align + 40) / 40.0));
               }
            }
         }
      }

      Location toward(Player p, double dist) {
         Location l = p.getEyeLocation();
         Vector d = this.centre.toVector().subtract(l.toVector());
         return d.lengthSquared() < dist * dist ? this.centre.clone() : l.add(d.normalize().multiply(dist));
      }

      void animateRing(TextDisplay d, float diameter, double drop, double spin, int ticks) {
         if (d.isValid()) {
            Transformation base = OneFx.haloTransform(diameter / 0.2F, spin);
            Vector3f tr = new Vector3f(base.getTranslation()).add(0.0F, (float)(-drop), 0.0F);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformation(new Transformation(tr, base.getLeftRotation(), base.getScale(), base.getRightRotation()));
         }
      }

      void impact(int t) {
         this.phase = 1;
         this.boreStart = t;

         for (TextDisplay d : this.rings) {
            this.removeDisplay(d);
         }

         this.rings.clear();
         this.ringBorn.clear();
         int top = this.surface;

         for (int i = 0; i < this.colX.length; i++) {
            this.colTop[i] = this.w.getHighestBlockYAt(this.colX[i], this.colZ[i], HeightMap.WORLD_SURFACE);
            top = Math.max(top, this.colTop[i]);
         }

         for (int i = 0; i < this.rimX.length; i++) {
            this.rimTop[i] = this.w.getHighestBlockYAt(this.rimX[i], this.rimZ[i], HeightMap.WORLD_SURFACE);
         }

         this.topY = Math.min(this.maxY, top + 1);
         this.boreY = this.topY;
         this.rescueMythics();

         for (int i = 0; i < 6; i++) {
            this.w
               .spawnParticle(
                  Particle.EXPLOSION_EMITTER,
                  this.centre.getX() + OneFx.rnd().nextGaussian() * this.radius * 0.4,
                  this.surface + 2,
                  this.centre.getZ() + OneFx.rnd().nextGaussian() * this.radius * 0.4,
                  1,
                  0.0,
                  0.0,
                  0.0,
                  0.0,
                  null,
                  true
               );
         }

         this.w.spawnParticle(Particle.FLASH, this.centre, 4, 2.0, 2.0, 2.0, 0.0, Color.WHITE, true);

         for (Player p : this.w.getPlayers()) {
            Location at = this.toward(p, 14.0);
            p.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 4.0F, 0.5F);
            p.playSound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.MASTER, 3.0F, 0.55F);
            p.playSound(at, Sound.ITEM_TRIDENT_THUNDER, SoundCategory.MASTER, 4.0F, 0.5F);
            p.playSound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.MASTER, 3.0F, 0.6F);
         }

         for (Player p : this.within(256.0)) {
            this.flash(p);
         }

         for (Player p : this.within(128.0)) {
            this.jolt(p);
         }

         this.flareTicks = 8;
         this.updateBeam(1.4F, this.boreY + 1, 1);

         for (int i = 0; i < 4; i++) {
            TextDisplay ring = this.ringDisplay(
               new Location(this.w, this.centre.getX(), this.maxY, this.centre.getZ()), TextColor.color(i % 2 == 0 ? 11074303 : 16766840), this.radius * 2.1F
            );
            if (ring != null) {
               ring.setViewRange(12.0F);
               ring.setDisplayWidth(this.radius * 3.0F);
               ring.setDisplayHeight(this.radius * 3.0F);
               this.rings.add(ring);
            }
         }

         this.killInside();
         if (!this.closed) {
            this.boreDone = this.bore();
            if (this.boreDone) {
               this.finishCrater();
            }
         }
      }

      void flash(Player p) {
         this.feedback.add(OneFx.loop(0L, 2L, k -> {
            if (!this.closed && p.isOnline() && !p.isDead() && p.getWorld().equals(this.w) && k <= 30) {
               int alpha = (int)(255.0 * (1.0 - k / 32.0));
               Location eye = p.getEyeLocation();
               Location front = eye.add(eye.getDirection().multiply(1.2));
               if (this.w.getUID().equals(OneHeliarch.DARKENED.get(p.getUniqueId())) && k != 0 && k == 4) {
               }

               p.spawnParticle(Particle.FLASH, front, 2, 0.05, 0.05, 0.05, 0.0, Color.fromARGB(alpha, 255, 255, 255), true);
               return true;
            } else {
               return false;
            }
         }, null));
      }

      void jolt(Player p) {
         this.feedback.add(OneFx.loop(0L, 3L, k -> {
            if (!this.closed && p.isOnline() && !p.isDead() && p.getWorld().equals(this.w) && k <= 40) {
               p.sendHurtAnimation((float)(OneFx.rnd().nextDouble() * 360.0));
               return true;
            } else {
               return false;
            }
         }, null));
      }

      void rescueMythics() {
         this.rescueMythics(this.centre.getX(), this.centre.getZ(), this.radius + 0.5, this.chunks);
      }

      void rescueMythics(double x0, double z0, double r, Set<Long> chunkKeys) {
         Location rim = this.rimPoint(OneFx.rnd().nextDouble() * Math.PI * 2.0, this.radius + 4);

         for (long c : chunkKeys) {
            int chx = (int)(c >> 32);
            int chz = (int)c;
            if (this.w.isChunkLoaded(chx, chz)) {
               for (BlockState bs : this.w.getChunkAt(chx, chz).getTileEntities()) {
                  double dx = bs.getX() + 0.5 - x0;
                  double dz = bs.getZ() + 0.5 - z0;
                  if (bs instanceof Container ct && !(dx * dx + dz * dz > r * r)) {
                     Inventory inv = ct.getInventory();

                     for (int i = 0; i < inv.getSize(); i++) {
                        ItemStack s = inv.getItem(i);
                        if (s != null && s.hasItemMeta() && s.getPersistentDataContainer().has(Keys.MYTHIC_SERIAL)) {
                           inv.setItem(i, null);
                           this.w.dropItem(rim, s);
                        }
                     }
                  }
               }
            }
         }
      }

      boolean inside(double x, double z) {
         double dx = x - this.centre.getX();
         double dz = z - this.centre.getZ();
         return dx * dx + dz * dz <= (this.radius + 0.5) * (this.radius + 0.5);
      }

      Location rimPoint(double angle, double dist) {
         int x = (int)Math.floor(this.centre.getX() + Math.cos(angle) * dist);
         int z = (int)Math.floor(this.centre.getZ() + Math.sin(angle) * dist);
         int y = this.w.isChunkLoaded(x >> 4, z >> 4) ? this.w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING) + 1 : this.surface + 1;
         return new Location(this.w, x + 0.5, y, z + 0.5);
      }

      void killInside() {
         this.killIn(this.centre.getX(), this.centre.getZ(), this.radius + 0.5);
      }

      void killIn(double x0, double z0, double r) {
         Player p = this.shooterPlayer();
         BoundingBox box = new BoundingBox(x0 - r, this.floorY, z0 - r, x0 + r, this.maxY + 1, z0 + r);

         for (Entity e : this.w.getNearbyEntities(box)) {
            if (this.closed) {
               return;
            }

            double ex = e.getLocation().getX() - x0;
            double ez = e.getLocation().getZ() - z0;
            if (!(ex * ex + ez * ez > r * r)) {
               if (e instanceof Item it && it.getItemStack().hasItemMeta() && it.getItemStack().getPersistentDataContainer().has(Keys.MYTHIC_SERIAL)) {
                  it.teleport(this.rimPoint(OneFx.rnd().nextDouble() * Math.PI * 2.0, this.radius + 4));
               } else if (e instanceof LivingEntity le && !e.getUniqueId().equals(this.shooter) && (p != null ? OneFx.foe(p, le) : le instanceof Enemy)) {
                  if (OneFx.isBoss(le)) {
                     if (this.bossesHit.add(le.getUniqueId())) {
                        this.hurt(p, le, Math.min(OneFx.maxHealth(le) * this.bossPct, 400.0 * Cine.power("heliarch_uplink")));
                     }
                  } else {
                     this.hurt(p, le, 1000000.0);
                  }
               }
            }
         }
      }

      void hurt(Player p, LivingEntity e, double amount) {
         if (p != null && p.isValid() && this.damage != null) {
            this.damage.hit(e, amount);
         } else {
            e.damage(amount);
         }

         if (!this.closed && (this.phase == 1 || this.phase == 3)) {
            this.flareTicks = 8;
            Location hit = e.getLocation().add(0.0, e.getHeight() * 0.5, 0.0);
            this.w.spawnParticle(Particle.ELECTRIC_SPARK, hit, 8, 0.6, 0.6, 0.6, 0.12, null, true);
         }
      }

      void spawnBeam() {
         Location base = new Location(this.w, this.centre.getX(), this.floorY, this.centre.getZ());
         Material[] layers = new Material[]{
            Material.BLACK_CONCRETE, Material.YELLOW_STAINED_GLASS, Material.CYAN_STAINED_GLASS, Material.WHITE_CONCRETE, Material.WHITE_CONCRETE
         };

         for (int i = 0; i < layers.length; i++) {
            BlockDisplay d = this.blockDisplay(base, layers[i].createBlockData(), 1.0F, 1.0F, 1.0F);
            if (d == null) {
               break;
            }

            d.setBillboard(Billboard.FIXED);
            d.setRotation(0.0F, 0.0F);
            d.setTeleportDuration(1);
            d.setViewRange(12.0F);
            d.setDisplayWidth(this.radius * 4.0F);
            d.setDisplayHeight((this.maxY - this.floorY + 1) * 2.0F);
            if (i == 0) {
               d.setBrightness(new Brightness(0, 0));
            }

            d.setTransformation(this.layerTransform(i, 0.1F, this.maxY + 0.9));
            this.beam.add(d);
         }
      }

      static Transformation beamTransform(float width, float height, float bottom, double rot) {
         Quaternionf q = new Quaternionf().rotateY((float)rot);
         Vector3f t = q.transform(new Vector3f(-width / 2.0F, 0.0F, -width / 2.0F)).add(0.0F, bottom, 0.0F);
         return new Transformation(t, q, new Vector3f(width, height, width), new Quaternionf());
      }

      Transformation layerTransform(int layer, float pulse, double bottom) {
         float r = this.phase == 3 ? this.twinRadius : this.radius;
         Transformation tr = beamTransform(
            r * OneHeliarch.BEAM_WIDTHS[layer] * pulse,
            (float)Math.max(0.1, this.maxY + 1 - bottom),
            (float)(bottom - this.floorY),
            OneHeliarch.BEAM_ROTATIONS[layer]
         );
         if (layer == 0) {
            tr.getTranslation().add(r * 0.65F * pulse, 0.0F, r * 0.65F * pulse);
         }

         return tr;
      }

      void updateBeam(float widthScale, double bottom, int ticks) {
         for (int i = 0; i < this.beam.size(); i++) {
            BlockDisplay d = this.beam.get(i);
            if (d.isValid()) {
               d.setInterpolationDelay(0);
               d.setInterpolationDuration(ticks);
               d.setTransformation(this.layerTransform(i, widthScale, bottom));
            }
         }
      }

      double cutFront() {
         return Math.max((double)(this.floorY + 1), this.boreY + 1 - (double)this.idx / (this.colX.length + this.rimX.length));
      }

      void animateBeam(int k) {
         if (this.flareTicks > 0) {
            this.flareTicks--;
         }

         if (k % 2 == 0) {
            double bottom = this.phase == 3 ? this.floorY + 1 : this.cutFront();
            float pulse = (float)(1.0 + Math.sin(k * 0.65) * 0.14 + this.flareTicks * 0.045);
            this.updateBeam(pulse, bottom, 2);
            double x = this.phase == 3 ? this.twinX : this.centre.getX();
            double z = this.phase == 3 ? this.twinZ : this.centre.getZ();
            float r = this.phase == 3 ? this.twinRadius : this.radius;

            for (int i = 0; i < this.rings.size(); i++) {
               TextDisplay ring = this.rings.get(i);
               double progress = (k + i * 6) % 24 / 24.0;
               Location at = new Location(this.w, x, this.maxY - (this.maxY - bottom) * progress, z);
               if (at.isChunkLoaded()) {
                  ring.setTeleportDuration(progress == 0.0 ? 0 : 2);
                  ring.teleport(at);
                  this.animateRing(ring, r * (2.15F + pulse * 0.15F), 0.0, k * 0.07 + i, 2);
               }
            }

            if (this.cutBlocks > 0 && this.cutAt != null) {
               this.w.spawnParticle(Particle.BLOCK, this.cutAt, 8, 1.0, 0.4, 1.0, 0.1, this.cutData, true);
               this.w.spawnParticle(Particle.ELECTRIC_SPARK, this.cutAt, 6, 1.2, 0.3, 1.2, 0.15, null, true);
            }

            if (k % 4 == 0) {
               DustOptions molten = new DustOptions(Color.fromRGB(16760133), 2.4F);

               for (int ix = 0; ix < 24; ix++) {
                  double a = (Math.PI * 2) * ix / 24.0 + k * 0.03;
                  this.w.spawnParticle(Particle.DUST, x + Math.cos(a) * r, bottom + 0.5, z + Math.sin(a) * r, 1, 0.0, 0.0, 0.0, 0.0, molten, true);
               }
            }

            if (k % 12 == 0) {
               for (Player p : this.within(160.0)) {
                  p.playSound(this.toward(p, 10.0), Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.MASTER, 0.6F, 0.5F);
                  p.playSound(this.toward(p, 10.0), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.MASTER, 1.3F, 0.6F);
               }
            }

            this.cutBlocks = 0;
         }
      }

      void boreTick(int t) {
         int k = t - this.boreStart;
         if (!this.boreDone) {
            if (this.loaded()) {
               this.boreDone = this.bore();
               if (this.boreDone) {
                  this.finishCrater();
               }
            }

            if (k % 10 == 0) {
               this.killInside();
            }
         }

         if (!this.closed) {
            this.animateBeam(k);
            this.beamParticles(k);
            this.stepDebris();
            if (this.boreDone && k >= this.beamTicks) {
               if (this.awakened) {
                  this.startTwin(t);
               } else {
                  this.endBeam(t);
               }
            }
         }
      }

      void endBeam(int t) {
         this.updateBeam(0.01F, this.phase == 3 ? this.floorY + 1 : this.cutFront(), 10);

         for (TextDisplay ring : this.rings) {
            ring.setInterpolationDelay(0);
            ring.setInterpolationDuration(10);
            Transformation tr = ring.getTransformation();
            tr.getScale().mul(0.01F);
            ring.setTransformation(tr);
         }

         for (Player p : this.within(160.0)) {
            p.playSound(this.toward(p, 10.0), Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.MASTER, 1.5F, 0.65F);
            p.playSound(this.toward(p, 10.0), Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.MASTER, 1.0F, 0.7F);
         }

         this.phase = 2;
         this.shockStart = t;
         this.shock = this.radius;
         this.startShockwave();
      }

      void startTwin(int t) {
         this.phase = 3;
         this.twinStart = t;
         this.twinX = this.centre.getX();
         this.twinZ = this.centre.getZ();
         this.updateBeam(1.0F, this.floorY + 1, 4);
         Player p = this.shooterPlayer();
         if (p != null) {
            p.sendActionBar(Component.text("TWIN PLATFORMS · steer the beam with your crosshair", NamedTextColor.AQUA, TextDecoration.BOLD));
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.MASTER, 1.5F, 0.5F);
         }

         for (Player o : this.within(256.0)) {
            o.playSound(this.toward(o, 12.0), Sound.ENTITY_WARDEN_SONIC_CHARGE, SoundCategory.MASTER, 2.0F, 0.7F);
         }
      }

      boolean protectedXZ(double x, double z) {
         return OneHeliarch.protectedSpot(new Location(this.w, x, this.surface, z));
      }

      void twinTick(int t) {
         int k = t - this.twinStart;
         if (k < 60) {
            Player p = this.shooterPlayer();
            if (p != null && p.getWorld().equals(this.w)) {
               Location aim = OneHeliarch.aimTarget(p, OneHeliarch.param("max_range", 300.0));
               if (aim != null) {
                  double dx = aim.getX() + 0.5 - this.twinX;
                  double dz = aim.getZ() + 0.5 - this.twinZ;
                  double d = Math.sqrt(dx * dx + dz * dz);
                  if (d > 0.001) {
                     double step = Math.min(d, 1.6);
                     double nx = this.twinX + dx / d * step;
                     double nz = this.twinZ + dz / d * step;
                     if (this.w.isChunkLoaded((int)Math.floor(nx) >> 4, (int)Math.floor(nz) >> 4) && !this.protectedXZ(nx, nz)) {
                        this.twinX = nx;
                        this.twinZ = nz;
                     }
                  }
               }
            }

            if (k % 5 == 0) {
               Set<Long> near = new HashSet<>();
               int r = this.twinRadius + 2;

               for (int x = (int)Math.floor(this.twinX) - r >> 4; x <= (int)Math.floor(this.twinX) + r >> 4; x++) {
                  for (int z = (int)Math.floor(this.twinZ) - r >> 4; z <= (int)Math.floor(this.twinZ) + r >> 4; z++) {
                     near.add((long)x << 32 | z & 4294967295L);
                  }
               }

               this.rescueMythics(this.twinX, this.twinZ, r, near);
            }

            this.enqueueTrench();
            if (k % 2 == 0) {
               Location at = new Location(this.w, this.twinX, this.floorY, this.twinZ);

               for (BlockDisplay d : this.beam) {
                  if (d.isValid()) {
                     d.teleport(at);
                  }
               }
            }

            this.twinParticles(k);
            if (k % 10 == 0) {
               this.killIn(this.twinX, this.twinZ, this.twinRadius + 0.5);
            }
         }

         if (!this.closed) {
            this.carveTrench();
            this.animateBeam(k);
            this.stepDebris();
            boolean idle = this.trench.isEmpty() && this.trenchCol == Long.MIN_VALUE;
            if (k >= 60 && idle || k > 660) {
               this.endBeam(t);
            }
         }
      }

      void enqueueTrench() {
         int bx = (int)Math.floor(this.twinX);
         int bz = (int)Math.floor(this.twinZ);

         for (int dx = -this.twinRadius; dx <= this.twinRadius; dx++) {
            for (int dz = -this.twinRadius; dz <= this.twinRadius; dz++) {
               if (dx * dx + dz * dz <= this.twinRadius * this.twinRadius) {
                  int x = bx + dx;
                  int z = bz + dz;
                  long key = (long)x << 32 | z & 4294967295L;
                  if (this.carved.add(key) && !this.inside(x + 0.5, z + 0.5) && this.w.isChunkLoaded(x >> 4, z >> 4) && !this.protectedXZ(x + 0.5, z + 0.5)) {
                     this.trench.add(key);
                  }
               }
            }
         }
      }

      void carveTrench() {
         long deadline = System.nanoTime() + 8000000L;
         int removed = 0;

         while (removed < this.perTick && System.nanoTime() < deadline) {
            if (this.trenchCol == Long.MIN_VALUE) {
               Long next = this.trench.poll();
               if (next == null) {
                  return;
               }

               this.trenchCol = next;
               int x = (int)(this.trenchCol >> 32);
               int z = (int)this.trenchCol;
               if (!this.w.isChunkLoaded(x >> 4, z >> 4)) {
                  this.trenchCol = Long.MIN_VALUE;
                  continue;
               }

               this.trenchY = this.w.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
            }

            int x = (int)(this.trenchCol >> 32);
            int z = (int)this.trenchCol;
            if (!this.w.isChunkLoaded(x >> 4, z >> 4)) {
               this.trenchCol = Long.MIN_VALUE;
            } else {
               while (this.trenchY > this.floorY && removed < this.perTick) {
                  if ((this.trenchY & 15) == 0 && System.nanoTime() > deadline) {
                     return;
                  }

                  Block b = this.w.getBlockAt(x, this.trenchY--, z);
                  Material m = b.getType();
                  if (!m.isAir() && m != Material.BEDROCK) {
                     this.recordCut(b);
                     if (!PracticeRules.owns(b.getLocation())) {
                        b.setType(Material.AIR, false);
                     }

                     removed++;
                  }
               }

               if (this.trenchY <= this.floorY) {
                  this.trenchCol = Long.MIN_VALUE;
               }
            }
         }
      }

      void twinParticles(int k) {
         double top = Math.min(this.maxY, this.surface + 50);

         for (int i = 0; i < 16; i++) {
            double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
            double r = Math.sqrt(OneFx.rnd().nextDouble()) * this.twinRadius;
            this.w
               .spawnParticle(
                  Particle.END_ROD,
                  this.twinX + Math.cos(a) * r,
                  this.surface + (top - this.surface) * OneFx.rnd().nextDouble(),
                  this.twinZ + Math.sin(a) * r,
                  1,
                  0.0,
                  0.6,
                  0.0,
                  0.05,
                  null,
                  true
               );
         }

         this.w.spawnParticle(Particle.LAVA, this.twinX, this.surface + 1, this.twinZ, 6, this.twinRadius * 0.5, 0.3, this.twinRadius * 0.5, 0.0, null, true);
         this.w
            .spawnParticle(
               Particle.CAMPFIRE_COSY_SMOKE, this.twinX, this.surface + 1, this.twinZ, 10, this.twinRadius * 0.6, 0.3, this.twinRadius * 0.6, 0.03, null, true
            );
         if (k % 3 == 0) {
            this.w.spawnParticle(Particle.FLASH, this.twinX, this.surface + 2, this.twinZ, 1, 0.5, 0.5, 0.5, 0.0, Color.fromRGB(12121855), true);
         }

         if (k % 10 == 0) {
            Location at = new Location(this.w, this.twinX, this.surface + 1, this.twinZ);
            this.w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 5.0F, 0.5F);
            this.w.playSound(at, Sound.BLOCK_BEACON_AMBIENT, SoundCategory.MASTER, 5.0F, 0.7F);
         }
      }

      boolean bore() {
         long deadline = System.nanoTime() + 8000000L;
         int removed = 0;
         int launched = 0;

         for (int total = this.colX.length + this.rimX.length; this.boreY > this.floorY; this.boreY--) {
            while (this.idx < total) {
               if ((this.idx & 63) == 0 && System.nanoTime() > deadline) {
                  return false;
               }

               if (removed >= this.perTick) {
                  return false;
               }

               int i = this.idx++;
               if (i < this.colX.length) {
                  if (this.boreY > this.colTop[i]) {
                     this.colTop[i] = this.w.getHighestBlockYAt(this.colX[i], this.colZ[i], HeightMap.WORLD_SURFACE);
                     if (this.boreY > this.colTop[i]) {
                        continue;
                     }
                  }

                  Block b = this.w.getBlockAt(this.colX[i], this.boreY, this.colZ[i]);
                  Material m = b.getType();
                  if (!m.isAir() && m != Material.BEDROCK) {
                     this.recordCut(b);
                     if (!PracticeRules.owns(b.getLocation())) {
                        b.setType(Material.AIR, false);
                     }

                     removed++;
                     if (launched < 2 && this.debris.size() < 12 && m.isSolid() && OneFx.rnd().nextInt(200) == 0) {
                        this.launchDebris(m);
                        launched++;
                     }
                  }
               } else {
                  int j = i - this.colX.length;
                  if (this.boreY > this.rimTop[j]) {
                     this.rimTop[j] = this.w.getHighestBlockYAt(this.rimX[j], this.rimZ[j], HeightMap.WORLD_SURFACE);
                     if (this.boreY > this.rimTop[j]) {
                        continue;
                     }
                  }

                  Block b = this.w.getBlockAt(this.rimX[j], this.boreY, this.rimZ[j]);
                  Material m = b.getType();
                  if (!m.isAir() && m != Material.BEDROCK && (m.isSolid() || b.isLiquid())) {
                     double d = this.rimD[j] - this.radius;
                     if ((!(d > 1.0) || !(OneFx.rnd().nextDouble() > (d > 2.0 ? 0.25 : 0.6))) && !(b.getState(false) instanceof TileState)) {
                        double roll = OneFx.rnd().nextDouble();
                        Material scorch = !b.isLiquid() && !(roll < 0.5) ? (roll < 0.8 ? Material.BASALT : Material.MAGMA_BLOCK) : Material.BLACKSTONE;
                        if (!PracticeRules.owns(b.getLocation())) {
                           b.setType(scorch, false);
                        }

                        removed++;
                     }
                  }
               }
            }

            this.idx = 0;
         }

         return true;
      }

      void finishCrater() {
         for (int i = 0; i < 12; i++) {
            double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
            double r = OneFx.rnd().nextDouble() * (this.radius - 3);
            int x = (int)Math.floor(this.centre.getX() + Math.cos(a) * r);
            int z = (int)Math.floor(this.centre.getZ() + Math.sin(a) * r);

            for (int y = this.floorY; y < this.floorY + 8; y++) {
               Block b = this.w.getBlockAt(x, y, z);
               if (b.getType().isAir() && b.getRelative(0, -1, 0).getType().isSolid()) {
                  if (!PracticeRules.owns(b.getLocation())) {
                     b.setType(Material.LAVA, true);
                  }
                  break;
               }
            }
         }

         for (int i = 0; i < 48; i++) {
            Location l = this.rimPoint(OneFx.rnd().nextDouble() * Math.PI * 2.0, this.radius + 1 + OneFx.rnd().nextDouble() * 3.0);
            Block b = l.getBlock();
            if (b.getType().isAir() && b.getRelative(0, -1, 0).getType().isSolid() && !PracticeRules.owns(b.getLocation())) {
               b.setType(Material.FIRE, true);
            }
         }
      }

      void recordCut(Block b) {
         if (this.cutBlocks++ == 0) {
            this.cutAt = b.getLocation().add(0.5, 0.8, 0.5);
            this.cutData = b.getBlockData();
         }

         this.flareTicks = Math.max(this.flareTicks, 4);
      }

      void beamParticles(int k) {
         double top = Math.min(this.maxY, this.surface + 60);

         for (int i = 0; i < 20; i++) {
            double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
            double r = Math.sqrt(OneFx.rnd().nextDouble()) * this.radius;
            double y = this.surface + (top - this.surface) * OneFx.rnd().nextDouble();
            this.w
               .spawnParticle(
                  Particle.END_ROD, this.centre.getX() + Math.cos(a) * r, y, this.centre.getZ() + Math.sin(a) * r, 1, 0.0, 0.6, 0.0, 0.05, null, true
               );
         }

         if (!this.boreDone) {
            double by = this.boreY + 1.5;
            this.w.spawnParticle(Particle.FLAME, this.centre.getX(), by, this.centre.getZ(), 12, this.radius * 0.4, 0.5, this.radius * 0.4, 0.08, null, true);
            this.w.spawnParticle(Particle.LAVA, this.centre.getX(), by, this.centre.getZ(), 6, this.radius * 0.4, 0.3, this.radius * 0.4, 0.0, null, true);
            if (k % 3 == 0) {
               this.w
                  .spawnParticle(
                     Particle.FLASH,
                     this.centre.getX(),
                     by,
                     this.centre.getZ(),
                     2,
                     this.radius * 0.3,
                     0.5,
                     this.radius * 0.3,
                     0.0,
                     Color.fromRGB(12121855),
                     true
                  );
            }

            if (k % 20 == 0) {
               Location deep = new Location(this.w, this.centre.getX(), by, this.centre.getZ());
               this.w.playSound(deep, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 6.0F, 0.4F);
               this.w.playSound(this.centre, Sound.BLOCK_BEACON_AMBIENT, SoundCategory.MASTER, 6.0F, 0.5F);
            }
         }

         if (k % 10 == 0) {
            for (int i = 0; i < 12; i++) {
               double a = (Math.PI * 2) * i / 12.0 + k * 0.05;
               this.w
                  .spawnParticle(
                     Particle.SONIC_BOOM,
                     this.centre.getX() + Math.cos(a) * this.radius * 0.6,
                     this.surface + 2 + k % 40 * 0.5,
                     this.centre.getZ() + Math.sin(a) * this.radius * 0.6,
                     1,
                     0.0,
                     0.0,
                     0.0,
                     0.0,
                     null,
                     true
                  );
            }
         }

         if (k % 4 == 0) {
            for (int i = 0; i < 20; i++) {
               double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
               this.w
                  .spawnParticle(
                     Particle.CAMPFIRE_COSY_SMOKE,
                     this.centre.getX() + Math.cos(a) * (this.radius + 1),
                     this.surface + 1,
                     this.centre.getZ() + Math.sin(a) * (this.radius + 1),
                     1,
                     0.5,
                     0.3,
                     0.5,
                     0.03,
                     null,
                     true
                  );
            }
         }
      }

      void launchDebris(Material m) {
         double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
         Location from = new Location(
            this.w, this.centre.getX() + Math.cos(a) * this.radius * 0.85, this.surface + 2, this.centre.getZ() + Math.sin(a) * this.radius * 0.85
         );
         Location to = this.rimPoint(a + (OneFx.rnd().nextDouble() - 0.5) * 0.6, this.radius + 4 + OneFx.rnd().nextDouble() * Math.max(4, 60 - this.radius - 4));
         OneHeliarch.Strike.Debris d = new OneHeliarch.Strike.Debris();
         d.material = m;
         d.from = from;
         d.to = to;
         d.life = 30 + OneFx.rnd().nextInt(16);
         d.peak = 18.0 + OneFx.rnd().nextDouble() * 22.0;
         float s = 0.8F + (float)OneFx.rnd().nextDouble() * 0.6F;
         BlockDisplay bd = this.blockDisplay(from, m.createBlockData(), s, s, s);
         if (bd != null) {
            bd.setTeleportDuration(2);
            bd.setViewRange(6.0F);
            bd.setTransformation(
               new Transformation(
                  new Vector3f(-s / 2.0F, -s / 2.0F, -s / 2.0F),
                  new Quaternionf().rotateXYZ((float)OneFx.rnd().nextDouble() * 6.0F, (float)OneFx.rnd().nextDouble() * 6.0F, 0.0F),
                  new Vector3f(s),
                  new Quaternionf()
               )
            );
            d.display = bd;
            this.debris.add(d);
         }
      }

      void stepDebris() {
         Iterator<OneHeliarch.Strike.Debris> it = this.debris.iterator();

         while (it.hasNext()) {
            OneHeliarch.Strike.Debris d = it.next();
            if (!TimeStopWorld.frozen(d.display.getLocation(), this.shooter)) {
               d.age++;
               if (!d.display.isValid()) {
                  this.removeDisplay(d.display);
                  it.remove();
               } else if (d.age >= d.life) {
                  this.land(d);
                  this.removeDisplay(d.display);
                  it.remove();
               } else if (d.age % 2 == 0) {
                  double u = (double)d.age / d.life;
                  Location l = d.from.clone().add(d.to.clone().subtract(d.from).toVector().multiply(u));
                  l.add(0.0, 4.0 * d.peak * u * (1.0 - u), 0.0);
                  if (!l.isChunkLoaded()) {
                     this.removeDisplay(d.display);
                     it.remove();
                  } else {
                     d.display.teleport(l);
                     if (d.age % 4 == 0) {
                        this.w.spawnParticle(Particle.SMOKE, l, 2, 0.2, 0.2, 0.2, 0.01, null, true);
                     }
                  }
               }
            }
         }
      }

      void land(OneHeliarch.Strike.Debris d) {
         if (d.to.isChunkLoaded() && !OneHeliarch.protectedSpot(d.to)) {
            Block b = d.to.getBlock();
            BlockData dust = d.material.createBlockData();
            this.w.spawnParticle(Particle.BLOCK, d.to, 16, 0.4, 0.2, 0.4, 0.1, dust, true);
            this.w.playSound(d.to, Sound.BLOCK_STONE_BREAK, SoundCategory.BLOCKS, 1.5F, 0.6F);
            if (b.getType().isAir() && b.getRelative(0, -1, 0).getType().isSolid()) {
               Material rubble = d.material.isOccluding() && !d.material.hasGravity() ? d.material : Material.COBBLESTONE;
               if (!PracticeRules.owns(b.getLocation())) {
                  b.setType(rubble, false);
               }
            }
         }
      }

      void startShockwave() {
         List<Entity> list = new ArrayList<>(
            this.w
               .getNearbyEntities(
                  this.centre, this.shockRadius, 48.0, this.shockRadius, e -> e instanceof LivingEntity && !e.getUniqueId().equals(this.shooter)
               )
         );
         list.sort((a, b) -> Double.compare(this.flatDist(a), this.flatDist(b)));
         this.shockQueue = list;

         for (Player p : this.within(this.shockRadius + 64)) {
            p.playSound(this.toward(p, 8.0), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER, 3.0F, 0.7F);
            p.playSound(this.toward(p, 8.0), Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.MASTER, 3.0F, 0.5F);
         }
      }

      double flatDist(Entity e) {
         double dx = e.getLocation().getX() - this.centre.getX();
         double dz = e.getLocation().getZ() - this.centre.getZ();
         return Math.sqrt(dx * dx + dz * dz);
      }

      boolean shockTick(int t) {
         int age = t - this.shockStart;
         if (age >= 10 && !this.beam.isEmpty()) {
            for (BlockDisplay d : this.beam) {
               this.removeDisplay(d);
            }

            for (TextDisplay d : this.rings) {
               this.removeDisplay(d);
            }

            this.beam.clear();
            this.rings.clear();
         }

         if (age <= 30 && age % 3 == 0) {
            this.w.spawnParticle(Particle.END_ROD, this.centre, 12, this.radius * 0.3, 1.0, this.radius * 0.3, 0.015, null, true);
            this.w
               .spawnParticle(
                  Particle.DUST,
                  this.centre,
                  12,
                  this.radius * 0.4,
                  0.3,
                  this.radius * 0.4,
                  0.0,
                  new DustOptions(Color.fromRGB(16762730), (float)(2.5 * (1.0 - age / 36.0))),
                  true
               );
         }

         this.stepDebris();
         this.stepPops();
         if (!(this.shock <= this.shockRadius)) {
            if (age >= 30 && this.pops.isEmpty() && this.debris.isEmpty()) {
               this.aftermath();
               this.phase = 5;
               this.smokeStart = t;
               return true;
            } else {
               return true;
            }
         } else {
            this.shock++;
            int n = 64;

            for (int i = 0; i < n; i++) {
               double a = (Math.PI * 2) * i / n;
               double x = this.centre.getX() + Math.cos(a) * this.shock;
               double z = this.centre.getZ() + Math.sin(a) * this.shock;
               int bx = (int)Math.floor(x);
               int bz = (int)Math.floor(z);
               if (this.w.isChunkLoaded(bx >> 4, bz >> 4)) {
                  int y = this.w.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING);
                  this.w.spawnParticle(Particle.CLOUD, x, y + 1.2, z, 1, 0.2, 0.2, 0.2, 0.05, null, true);
                  if (i % 2 == 0) {
                     this.w.spawnParticle(Particle.BLOCK, x, y + 1, z, 2, 0.4, 0.2, 0.4, 0.1, this.w.getBlockAt(bx, y, bz).getBlockData(), true);
                  }

                  if (i % 16 == 0) {
                     this.w.spawnParticle(Particle.EXPLOSION, x, y + 1.5, z, 1, 0.0, 0.0, 0.0, 0.0, null, true);
                  }
               }
            }

            if (this.pops.size() < 8) {
               this.pop(OneFx.rnd().nextDouble() * Math.PI * 2.0);
            }

            Player p = this.shooterPlayer();

            while (!this.shockQueue.isEmpty() && this.flatDist(this.shockQueue.getFirst()) <= this.shock) {
               Entity e = this.shockQueue.removeFirst();
               if (e instanceof LivingEntity le && le.isValid() && !le.isDead()) {
                  boolean foe = p != null ? OneFx.foe(p, le) : le instanceof Enemy;
                  if (foe) {
                     this.hurt(p, le, this.outer);
                     if (this.closed) {
                        return false;
                     }

                     le.setFireTicks(Math.max(le.getFireTicks(), 160));
                     if (!OneFx.isBoss(le)) {
                        Vector out = le.getLocation().toVector().subtract(this.centre.toVector()).setY(0);
                        if (out.lengthSquared() < 0.001) {
                           out = new Vector(1, 0, 0);
                        }

                        double f = 1.0 - 0.5 * this.flatDist(le) / this.shockRadius;
                        le.setVelocity(out.normalize().multiply(1.8 * f).setY(0.9 + 0.4 * f));
                     }
                  }
               }
            }

            return true;
         }
      }

      void pop(double angle) {
         Location l = this.rimPoint(angle, this.shock);
         if (l.isChunkLoaded()) {
            BlockData data = l.clone().add(0.0, -1.0, 0.0).getBlock().getBlockData();
            if (!data.getMaterial().isAir()) {
               BlockDisplay d = this.blockDisplay(l.clone().add(0.0, -1.0, 0.0), data, 1.6F, 1.0F, 1.6F);
               if (d != null) {
                  d.setViewRange(4.0F);
                  OneFx.animate(d, new Vector3f(-0.8F, 1.4F, -0.8F), new Quaternionf().rotateXYZ(0.3F, (float)angle, 0.2F), new Vector3f(1.6F, 1.0F, 1.6F), 4);
                  OneHeliarch.Strike.Pop pp = new OneHeliarch.Strike.Pop();
                  pp.display = d;
                  this.pops.add(pp);
               }
            }
         }
      }

      void stepPops() {
         Iterator<OneHeliarch.Strike.Pop> it = this.pops.iterator();

         while (it.hasNext()) {
            OneHeliarch.Strike.Pop pp = it.next();
            pp.age++;
            if (pp.age == 4) {
               OneFx.animate(pp.display, new Vector3f(-0.8F, 0.0F, -0.8F), new Quaternionf(), new Vector3f(1.6F, 1.0F, 1.6F), 5);
            }

            if (pp.age >= 10) {
               this.removeDisplay(pp.display);
               it.remove();
            }
         }
      }

      void aftermath() {
         this.restoreSky();
         if (OneHeliarch.STRIKES.get(this.w.getUID()) == this) {
            OneHeliarch.STRIKES.remove(this.w.getUID());
         }

         OneHeliarch.AFTERMATHS.add(this);
         Player p = this.shooterPlayer();
         int left = p == null ? -1 : Math.max(0, OneHeliarch.maxShots() - OneHeliarch.shotsUsed(p));
         Bukkit.broadcast(
            Component.text(this.shooterName, NamedTextColor.GOLD)
               .append(Component.text(" called down the Heliarch.", TextColor.color(16738893)))
               .append(Component.text(left >= 0 ? " Shots left: " + left + "/" + OneHeliarch.maxShots() + "." : "", NamedTextColor.GRAY))
         );
      }

      boolean smokeTick(int k) {
         if (k > 2400 || !this.w.isChunkLoaded(this.cx >> 4, this.cz >> 4)) {
            return false;
         } else if (k % 10 != 0) {
            return true;
         } else {
            for (int i = 0; i < 10; i++) {
               double a = OneFx.rnd().nextDouble() * Math.PI * 2.0;
               double r = Math.sqrt(OneFx.rnd().nextDouble()) * this.radius * 0.6;
               this.w
                  .spawnParticle(
                     Particle.CAMPFIRE_SIGNAL_SMOKE,
                     this.centre.getX() + Math.cos(a) * r,
                     this.surface - 4,
                     this.centre.getZ() + Math.sin(a) * r,
                     0,
                     0.0,
                     1.0,
                     0.0,
                     0.12,
                     null,
                     true
                  );
            }

            this.w.spawnParticle(Particle.ASH, this.centre.getX(), this.surface + 16, this.centre.getZ(), 60, 32.0, 10.0, 32.0, 0.0, null, true);
            this.w.spawnParticle(Particle.WHITE_ASH, this.centre.getX(), this.surface + 12, this.centre.getZ(), 30, 28.0, 8.0, 28.0, 0.0, null, true);
            return true;
         }
      }

      final class Debris {
         BlockDisplay display;
         Location from;
         Location to;
         Material material;
         int age;
         int life;
         double peak;

         Debris() {
            Objects.requireNonNull(Strike.this);
            super();
         }
      }

      final class Pop {
         BlockDisplay display;
         int age;

         Pop() {
            Objects.requireNonNull(Strike.this);
            super();
         }
      }
   }
}
