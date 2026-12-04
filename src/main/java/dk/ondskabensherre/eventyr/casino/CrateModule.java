package dk.ondskabensherre.eventyr.casino;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.boss.BossDef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.end.HydraRewards;
import dk.ondskabensherre.eventyr.forge.BossGear;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.loot.LootPolicy;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.worldboss.WorldBossDef;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class CrateModule implements Module, Listener {
   static final NamespacedKey PLACED = Keys.key("placed_crate");
   private final Map<UUID, CrateModule.Box> boxes = new LinkedHashMap<>();
   private final Map<UUID, CrateModule.Payment> pending = new LinkedHashMap<>();
   private final Set<String> eventReceipts = new HashSet<>();
   private final Set<String> hydraDefeated = new HashSet<>();
   private String firstHydraKill;
   private final Map<UUID, List<Entity>> models = new HashMap<>();
   private final Map<String, WorldBossDef> bosses = new LinkedHashMap<>();
   private final Map<UUID, Integer> catchup = new HashMap<>();
   private final List<CrateScene> scenes = new ArrayList<>();
   private Path file;
   private boolean writable = true;
   private BukkitTask task;

   @Override
   public void enable() {
      this.file = Eventyr.get().getDataPath().resolve("placed-crates.yml");
      this.reload();
      this.load();
      this.boxes.values().forEach(this::spawn);
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.casino.CrateModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
      CommandHub.register(
         Commands.literal("crates")
            .requires(s -> s.getSender().hasPermission("eventyr.admin"))
            .then(Commands.literal("give").then(Commands.argument("id", StringArgumentType.word()).suggests((ctx, b) -> {
               for (String id : this.ids()) {
                  b.suggest(id);
               }

               return b.buildFuture();
            }).executes(ctx -> {
               if (ctx.getSource().getSender() instanceof Player p) {
                  String var4 = StringArgumentType.getString(ctx, "id");
                  if (!this.ids().contains(var4)) {
                     p.sendMessage(Component.text("Unknown crate id.", NamedTextColor.RED));
                     return 0;
                  } else {
                     return this.queue(p.getUniqueId(), List.of(ItemModule.get().create(var4, 1))) ? 1 : 0;
                  }
               } else {
                  return 0;
               }
            })))
            .then(Commands.literal("claim").executes(ctx -> {
               if (ctx.getSource().getSender() instanceof Player p) {
                  this.deliver(p);
               }

               return 1;
            })),
         "Give a themed crate (admin); rewards also arrive automatically when inventory space is free"
      );
   }

   @Override
   public void reload() {
      try {
         WorldBossDef.File defs = new Gson().fromJson(Files.readString(Eventyr.get().contentDir().resolve("worldbosses.json")), WorldBossDef.File.class);
         Map<String, WorldBossDef> next = new LinkedHashMap<>();

         for (WorldBossDef boss : defs.bosses) {
            next.put(CrateLoot.bossId(boss.id), boss);
         }

         next.put(CrateLoot.bossId("hydra"), HydraRewards.theme());

         for (BossDef boss : Eventyr.get().content().parse("bosses", BossDef.class)) {
            if (boss.enabled) {
               next.put(CrateLoot.bossId(boss.id), BossGear.theme(boss));
            }
         }

         this.bosses.clear();
         this.bosses.putAll(next);
      } catch (RuntimeException | IOException var5) {
         Eventyr.get().getLogger().log(Level.WARNING, "Crate boss themes could not reload; keeping previous themes", (Throwable)var5);
      }
   }

   @Override
   public void disable() {
      if (this.task != null) {
         this.task.cancel();
      }

      for (CrateScene scene : this.scenes) {
         scene.clear();
      }

      this.scenes.clear();

      for (UUID id : new ArrayList<>(this.models.keySet())) {
         this.despawn(id);
      }
   }

   public static boolean awardEvent(UUID player, String event) {
      CrateModule module = Eventyr.get().module(CrateModule.class);
      String id = eventCrateId(event);
      if (module != null && id != null) {
         ItemStack crate = ItemModule.get().create(id, 1);
         return crate != null && module.queue(player, List.of(crate));
      } else {
         return false;
      }
   }

   public static boolean awardEvent(UUID player, String event, String receipt) {
      CrateModule module = Eventyr.get().module(CrateModule.class);
      if (module == null || receipt == null || !module.writable) {
         return false;
      } else if (module.eventReceipts.contains(receipt)) {
         return true;
      } else {
         String id = eventCrateId(event);
         if (id == null) {
            return false;
         } else {
            ItemStack crate = ItemModule.get().create(id, 1);
            if (crate == null) {
               return false;
            } else if (!module.queueEvent(player, crate, receipt)) {
               return false;
            } else {
               Player online = Bukkit.getPlayer(player);
               if (online != null) {
                  module.deliver(online);
               }

               return true;
            }
         }
      }
   }

   private boolean queueEvent(UUID player, ItemStack crate, String receipt) {
      if (!this.writable) {
         return false;
      } else if (this.eventReceipts.contains(receipt)) {
         return true;
      } else {
         UUID payment = UUID.randomUUID();
         this.eventReceipts.add(receipt);
         this.pending.put(payment, new CrateModule.Payment(player, new ArrayList<>(List.of(crate))));
         if (!this.save()) {
            this.eventReceipts.remove(receipt);
            this.pending.remove(payment);
            return false;
         } else {
            return true;
         }
      }
   }

   public static String eventCrateId(String event) {
      if ("starfall".equals(event)) {
         event = "meteor_shower";
      }

      for (CrateLoot.Theme theme : CrateLoot.EVENTS) {
         if (theme.id().equals(event)) {
            return CrateLoot.eventId(event);
         }
      }

      return null;
   }

   public static String bossCrateId(String boss) {
      return CrateLoot.bossId(boss);
   }

   public static boolean awardStructure(Player p, String boss, boolean ascended, String receipt) {
      CrateModule m = Eventyr.get().module(CrateModule.class);
      if (m != null && m.writable) {
         String token = "structure:" + receipt + ":" + p.getUniqueId();
         if (m.eventReceipts.contains(token)) {
            return true;
         } else {
            ItemStack crate = ItemModule.get().create(bossCrateId(boss), 1);
            if (crate == null) {
               return false;
            } else {
               if (ascended) {
                  crate.editPersistentDataContainer(c -> c.set(Keys.key("ascended_crate"), PersistentDataType.BYTE, (byte)1));
                  crate.setData(DataComponentTypes.CUSTOM_NAME, Component.text("Ascended ", NamedTextColor.GOLD).append(crate.effectiveName()));
               }

               if (!m.queueEvent(p.getUniqueId(), crate, token)) {
                  return false;
               } else {
                  m.deliver(p);
                  return true;
               }
            }
         }
      } else {
         return false;
      }
   }

   public static boolean awardHydra(UUID player, String receipt) {
      return player != null && receipt != null && receipt.endsWith(":" + player)
         ? awardHydra(List.of(player), receipt.substring(0, receipt.lastIndexOf(58)))
         : false;
   }

   public static boolean awardHydra(Collection<UUID> contributors, String encounter) {
      CrateModule module = Eventyr.get().module(CrateModule.class);
      return module != null && module.writable && encounter != null && !encounter.isBlank()
         ? module.queueHydra(new LinkedHashSet<>(contributors), encounter)
         : false;
   }

   private boolean queueHydra(Set<UUID> contributors, String encounter) {
      if (contributors.contains(null)) {
         return false;
      } else {
         String previous = this.firstHydraKill;
         Map<UUID, CrateModule.Payment> payments = new LinkedHashMap<>();
         Set<String> receipts = new HashSet<>();
         Set<String> victories = new HashSet<>();

         for (UUID player : contributors) {
            String receipt = encounter + ":" + player;
            if (!this.eventReceipts.contains(receipt)) {
               ItemStack crate = ItemModule.get().create(bossCrateId("hydra"), 1);
               if (crate == null) {
                  return false;
               }

               List<ItemStack> rewards = new ArrayList<>(List.of(crate));
               ItemStack stone = ItemModule.get().create("awakening_stone", 1);
               if (stone == null) {
                  return false;
               }

               rewards.add(stone);
               ItemStack shard = ItemModule.get().create("titan_seal_shard", 1);
               if (shard == null) {
                  return false;
               }

               rewards.add(shard);
               // Godmetal is a private definition: template deliberately permits preparation while Pantheon is closed.
               ItemStack metal = ItemModule.get().template("godmetal", 4);
               ItemStack fragments = ItemModule.get().create("star_fragment", 8);
               if (metal == null || fragments == null) return false;
               rewards.add(metal); rewards.add(fragments);
               ItemStack share = new ItemStack(Material.PURPLE_SHULKER_BOX);
               org.bukkit.inventory.meta.BlockStateMeta meta = (org.bukkit.inventory.meta.BlockStateMeta) share.getItemMeta();
               org.bukkit.block.ShulkerBox box = (org.bukkit.block.ShulkerBox) meta.getBlockState();
               for (int slot = 0; slot < rewards.size(); slot++) box.getInventory().setItem(slot, rewards.get(slot));
               meta.setBlockState(box);
               meta.displayName(Component.text("Hydra - Pantheon provisions", NamedTextColor.LIGHT_PURPLE));
               meta.lore(List.of(Component.text("Your personal share. Four Godmetal + eight Star Fragments forge one T9 piece.", NamedTextColor.GRAY)));
               share.setItemMeta(meta);
               payments.put(UUID.randomUUID(), new CrateModule.Payment(player, List.of(share)));
               receipts.add(receipt);
               if (!this.hydraDefeated.contains(player.toString())) {
                  victories.add(player.toString());
               }
            }
         }

         if (payments.isEmpty()) {
            return true;
         } else {
            if (this.firstHydraKill == null) {
               this.firstHydraKill = encounter;
            }

            this.eventReceipts.addAll(receipts);
            this.hydraDefeated.addAll(victories);
            this.pending.putAll(payments);
            if (!this.save()) {
               this.firstHydraKill = previous;
               this.eventReceipts.removeAll(receipts);
               this.hydraDefeated.removeAll(victories);
               payments.keySet().forEach(this.pending::remove);
               return false;
            } else {
               for (UUID playerx : contributors) {
                  Player online = Bukkit.getPlayer(playerx);
                  if (online != null) {
                     this.deliver(online);
                  }
               }

               return true;
            }
         }
      }
   }

   /** Queue an externally built reward exactly once, even if its source retries after a crash. */
   public static boolean queueItems(UUID player, String receipt, List<ItemStack> items) {
      CrateModule m = Eventyr.get().module(CrateModule.class);
      if (m == null || !m.writable || player == null || receipt == null || items.isEmpty()) return false;
      if (m.eventReceipts.contains(receipt)) return true;
      UUID payment = UUID.randomUUID();
      m.eventReceipts.add(receipt);
      m.pending.put(payment, new Payment(player, new ArrayList<>(items.stream().map(ItemStack::clone).toList())));
      if (!m.save()) { m.eventReceipts.remove(receipt); m.pending.remove(payment); return false; }
      return true;
   }

   /** End expedition rewards use the durable, receipt-checked offline queue. */
   public static boolean awardEnd(UUID player, String receipt, Map<String,Integer> drops) {
      if (player == null || receipt == null) return false;
      return queueEnd(Map.of(player, receipt), drops);
   }

   /** Commit every contributor's obligation together, before a guardian is allowed to die or be cleaned up. */
   public static boolean awardEnd(Collection<UUID> players, String encounter, Map<String,Integer> drops) {
      if (players == null || players.isEmpty() || encounter == null) return false;
      Map<UUID,String> receipts = new LinkedHashMap<>();
      for (UUID player : players) receipts.put(player, encounter + ":" + player);
      return queueEnd(receipts, drops);
   }

   private static boolean queueEnd(Map<UUID,String> recipients, Map<String,Integer> drops) {
      CrateModule m=Eventyr.get().module(CrateModule.class);
      if(m==null||!m.writable||drops.isEmpty())return false;
      Map<UUID,Payment> payments = new LinkedHashMap<>();
      Set<String> receipts = new HashSet<>();
      for (var recipient : recipients.entrySet()) {
         if (m.eventReceipts.contains(recipient.getValue())) continue;
         List<ItemStack> items=new ArrayList<>();
         for(var drop:drops.entrySet()) {
            ItemStack item=ItemModule.get().create(drop.getKey(),drop.getValue());
            if(item==null)return false;
            items.add(item);
         }
         payments.put(UUID.randomUUID(), new Payment(recipient.getKey(), items));
         receipts.add(recipient.getValue());
      }
      if (payments.isEmpty()) return true;
      m.eventReceipts.addAll(receipts); m.pending.putAll(payments);
      if(!m.save()) { m.eventReceipts.removeAll(receipts); payments.keySet().forEach(m.pending::remove); return false; }
      // Delivery happens on the normal crate tick/join, independently of the guardian body.
      return true;
   }

   public static boolean defeatedHydra(UUID player) {
      CrateModule m = Eventyr.get().module(CrateModule.class);
      return m != null && m.hydraDefeated.contains(player.toString());
   }

   public static void showMythic(Location at, Inventory reel, List<ItemStack> pool, ItemStack winner) {
      CrateModule module = Eventyr.get().module(CrateModule.class);
      if (module != null && module.scenes.size() < 6) {
         CrateScene scene = new CrateScene(
            at, new CrateModule.Look("Mythic Crate", CrateLoot.Tier.MYTHIC, CrateLoot.Tier.MYTHIC.color, pool), winner, reel, () -> {}
         );
         scene.external = true;
         if (!reel.getViewers().isEmpty()) {
            scene.owner = reel.getViewers().getFirst().getUniqueId();
         }

         module.scenes.add(scene);
      }
   }

   private List<String> ids() {
      List<String> out = new ArrayList<>(List.of(CasinoModule.CRATES));
      out.add("mythic_crate");
      out.addAll(this.bosses.keySet());

      for (CrateLoot.Theme theme : CrateLoot.EVENTS) {
         out.add(CrateLoot.eventId(theme.id()));
      }

      return out;
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void place(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
         Player p = e.getPlayer();
         ItemStack held = p.getInventory().getItemInMainHand();
         String id = ItemModule.idOf(held);
         if (this.ids().contains(id) && !Input.skip(p) && !Input.blockFirst(e) && e.useInteractedBlock() != Result.DENY) {
            e.setCancelled(true);
            Input.claim(p);
            Location at = e.getClickedBlock().getRelative(e.getBlockFace()).getLocation();
            if (at.getBlock().getType().isAir()
               && at.getWorld().getWorldBorder().isInside(at)
               && !(at.getY() < at.getWorld().getMinHeight())
               && !(at.getY() >= at.getWorld().getMaxHeight())) {
               if (this.boxes.size() >= 128 || this.boxes.values().stream().filter(b -> b.owner().equals(p.getUniqueId())).count() >= 4L) {
                  p.sendMessage(Component.text("Open or collect your placed crates first (four per player).", NamedTextColor.YELLOW));
               } else if (!this.boxes.values().stream().anyMatch(b -> b.at().equals(at))) {
                  ItemStack token = held.clone();
                  token.setAmount(1);
                  CrateModule.Box box = new CrateModule.Box(UUID.randomUUID(), p.getUniqueId(), at, token);
                  this.boxes.put(box.id(), box);
                  if (!this.save()) {
                     this.boxes.remove(box.id());
                     this.storageError(p);
                  } else {
                     held.setAmount(held.getAmount() - 1);
                     this.spawn(box);
                     at.getWorld().playSound(at, Sound.BLOCK_CHEST_CLOSE, 0.6F, 1.2F);
                     p.sendMessage(Component.text("Crate placed. Right-click to open; sneak-right-click to collect. No key needed.", NamedTextColor.GOLD));
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void interact(PlayerInteractEntityEvent e) {
      String value = e.getRightClicked().getPersistentDataContainer().get(PLACED, PersistentDataType.STRING);
      if (value != null) {
         e.setCancelled(true);
         Player p = e.getPlayer();
         if (e.getHand() == EquipmentSlot.HAND && !Input.skip(p)) {
            Input.claim(p);
            CrateModule.Box box = this.boxes.get(UUID.fromString(value));
            if (box != null) {
               if (!this.writable) {
                  this.storageError(p);
               } else if (!box.owner().equals(p.getUniqueId())) {
                  p.sendActionBar(Component.text("This crate belongs to another player.", NamedTextColor.RED));
               } else if (!(p.getLocation().distanceSquared(box.at()) > 36.0)) {
                  if (p.isSneaking()) {
                     if (!this.spend(box, List.of(box.item()))) {
                        this.storageError(p);
                     } else {
                        this.deliver(p);
                     }
                  } else if (this.scenes.size() >= 6) {
                     p.sendActionBar(Component.text("Wait for a nearby opening to finish.", NamedTextColor.YELLOW));
                  } else {
                     CrateModule.Look look = this.look(ItemModule.idOf(box.item()));
                     if (look != null && !look.pool().isEmpty()) {
                        if ("mythic_crate".equals(ItemModule.idOf(box.item()))) {
                           if (MythicModule.openPlacedCrate(p, box.item().clone(), box.at().clone().add(0.5, 0.5, 0.5), box.id())
                              && !this.spend(box, List.of())) {
                              this.storageError(p);
                           }
                        } else {
                           List<ItemStack> rewards = this.roll(ItemModule.idOf(box.item()));
                           if (box.item().getPersistentDataContainer().has(Keys.key("ascended_crate"))) {
                              for (ItemStack reward : rewards) {
                                 if (ItemModule.defOf(reward) == null) {
                                    reward.setAmount(Math.min(reward.getMaxStackSize(), (int)Math.ceil(reward.getAmount() * 1.4)));
                                 }
                              }
                           }

                           WorldBossDef theme = this.bosses.get(ItemModule.idOf(box.item()));
                           if (!rewards.isEmpty() && this.spendBoss(box, rewards, theme)) {
                              List<ItemStack> pool = new ArrayList<>(look.pool());
                              pool.addAll(rewards);
                              look = new CrateModule.Look(look.name(), look.tier(), look.color(), pool);
                              CrateModule.Reel reel = new CrateModule.Reel();
                              reel.inv = Bukkit.createInventory(reel, 27, Component.text(look.name()));
                              ItemStack pane = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
                              pane.editMeta(m -> m.displayName(Component.text(" ")));

                              for (int i = 0; i < 27; i++) {
                                 reel.inv.setItem(i, pane);
                              }

                              ItemStack marker = new ItemStack(Material.HOPPER);
                              marker.editMeta(m -> m.displayName(Component.text("Your bonus prize", NamedTextColor.GOLD)));
                              reel.inv.setItem(4, marker);
                              reel.inv.setItem(22, marker);
                              p.openInventory(reel.inv);
                              ItemStack winner = rewards.getLast();
                              CrateScene scene = new CrateScene(box.at().clone().add(0.5, 0.5, 0.5), look, winner, reel.inv, () -> {
                                 Player online = Bukkit.getPlayer(box.owner());
                                 if (online != null) {
                                    this.deliver(online);
                                 }
                              });
                              scene.payment = box.id();
                              scene.owner = box.owner();
                              this.scenes.add(scene);
                           } else {
                              this.storageError(p);
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void hit(EntityDamageByEntityEvent e) {
      if (e.getEntity().getPersistentDataContainer().has(PLACED)) {
         e.setCancelled(true);
      }
   }

   private boolean spendBoss(CrateModule.Box box, List<ItemStack> rewards, WorldBossDef theme) {
      int previous = this.catchup.getOrDefault(box.owner(), 0);
      boolean gearRoll = theme != null && theme.gear != null;
      if (gearRoll) {
         int rolls = previous < 2 ? 3 : (box.item().getPersistentDataContainer().has(Keys.key("ascended_crate")) ? 2 : 1);
         rewards.addAll(BossGear.roll(theme.gear, rolls, ThreadLocalRandom.current()));
         this.catchup.put(box.owner(), Math.min(2, previous + 1));
      }

      if (theme != null) for (ItemStack reward : rewards) dk.ondskabensherre.eventyr.loot.BossLoot.armor(reward, theme.loot_armor_tier);

      if (this.spend(box, rewards)) {
         return true;
      } else {
         if (gearRoll) {
            if (previous == 0) {
               this.catchup.remove(box.owner());
            } else {
               this.catchup.put(box.owner(), previous);
            }
         }

         return false;
      }
   }

   private boolean spend(CrateModule.Box box, List<ItemStack> items) {
      this.boxes.remove(box.id());
      if (!items.isEmpty()) {
         this.pending.put(box.id(), new CrateModule.Payment(box.owner(), new ArrayList<>(items)));
      }

      if (!this.save()) {
         this.boxes.put(box.id(), box);
         this.pending.remove(box.id());
         return false;
      } else {
         this.despawn(box.id());
         return true;
      }
   }

   /**
    * Journals items for a player through the crate-claim queue (saved to placed-crates.yml before this returns true);
    * they arrive as soon as the player has a free slot, or with /crates claim. Used by the Emerald Shop for
    * purchases that do not fit. False if the queue cannot be written; nothing is queued then.
    */
   public static boolean queueItems(UUID owner, List<ItemStack> items) {
      CrateModule m = Eventyr.get().module(CrateModule.class);
      if (m == null || !m.writable || owner == null || items == null || items.isEmpty()) {
         return false;
      }
      List<ItemStack> copy = new ArrayList<>();
      for (ItemStack s : items) {
         if (s != null && !s.getType().isAir()) {
            copy.add(s.clone());
         }
      }
      return !copy.isEmpty() && m.queue(owner, copy);
   }

   private boolean queue(UUID owner, List<ItemStack> items) {
      UUID id = UUID.randomUUID();
      this.pending.put(id, new CrateModule.Payment(owner, new ArrayList<>(items)));
      if (!this.save()) {
         this.pending.remove(id);
         return false;
      } else {
         Player p = Bukkit.getPlayer(owner);
         if (p != null) {
            this.deliver(p);
         }

         return true;
      }
   }

   private void tick() {
      for (CrateScene scene : new ArrayList<>(this.scenes)) {
         boolean keep;
         try {
            keep = scene.tick();
         } catch (RuntimeException var5) {
            Eventyr.get().getLogger().log(Level.WARNING, "Crate animation ended early; journaled rewards remain payable", (Throwable)var5);
            keep = false;
         }

         if (!keep) {
            this.scenes.remove(scene);
            scene.clear();
            scene.done.run();
         }
      }

      if (Bukkit.getCurrentTick() % 100 == 0) {
         for (Player p : Bukkit.getOnlinePlayers()) {
            this.deliver(p);
         }
      }
   }

   private void deliver(Player p) {
      if (this.writable && !p.isDead() && !dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(p)) {
         for (Entry<UUID, CrateModule.Payment> entry : new ArrayList<>(this.pending.entrySet())) {
            if (entry.getValue().owner().equals(p.getUniqueId()) && !this.scenes.stream().anyMatch(s -> entry.getKey().equals(s.payment))) {
               List<ItemStack> items = entry.getValue().items();

               while (!items.isEmpty()) {
                  int slot = p.getInventory().firstEmpty();
                  if (slot < 0) {
                     p.sendActionBar(Component.text("Free inventory space: your crate rewards are waiting.", NamedTextColor.YELLOW));
                     return;
                  }

                  ItemStack item = items.removeFirst();
                  if (items.isEmpty()) {
                     this.pending.remove(entry.getKey());
                  }

                  if (!this.save()) {
                     items.addFirst(item);
                     this.pending.put(entry.getKey(), entry.getValue());
                     this.storageError(p);
                     return;
                  }

                  p.getInventory().setItem(slot, item);
                  p.sendMessage(
                     Component.text("Crate reward: ", NamedTextColor.GOLD)
                        .append(item.effectiveName())
                        .append(Component.text(" x" + item.getAmount(), NamedTextColor.GRAY))
                  );
               }
            }
         }
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent e) {
      dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.casino.CrateModule").runTask(Eventyr.get(), () -> this.deliver(e.getPlayer()));
   }

   @EventHandler
   public void quit(PlayerQuitEvent e) {
      this.closeScenes(s -> e.getPlayer().getUniqueId().equals(s.owner));
   }

   @EventHandler
   public void changeWorld(PlayerChangedWorldEvent e) {
      this.closeScenes(s -> e.getPlayer().getUniqueId().equals(s.owner));
   }

   private void closeScenes(Predicate<CrateScene> predicate) {
      for (CrateScene scene : new ArrayList<>(this.scenes)) {
         if (predicate.test(scene)) {
            this.scenes.remove(scene);
            scene.clear();
         }
      }
   }

   @EventHandler
   public void loadChunk(ChunkLoadEvent e) {
      for (Entity entity : e.getChunk().getEntities()) {
         if (entity.getPersistentDataContainer().has(PLACED)) {
            entity.remove();
         }
      }

      for (CrateModule.Box box : this.boxes.values()) {
         if (box.at().getWorld().equals(e.getWorld()) && box.at().getBlockX() >> 4 == e.getChunk().getX() && box.at().getBlockZ() >> 4 == e.getChunk().getZ()) {
            this.despawn(box.id());
            this.spawn(box);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void unloadChunk(ChunkUnloadEvent e) {
      this.closeScenes(s -> s.inChunk(e.getChunk()));

      for (CrateModule.Box box : this.boxes.values()) {
         if (box.at().getWorld().equals(e.getWorld()) && box.at().getBlockX() >> 4 == e.getChunk().getX() && box.at().getBlockZ() >> 4 == e.getChunk().getZ()) {
            this.despawn(box.id());
         }
      }
   }

   private void spawn(CrateModule.Box box) {
      Location at = box.at();
      if (!this.models.containsKey(box.id()) && at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
         CrateModule.Look look = this.look(ItemModule.idOf(box.item()));
         if (look != null) {
            List<Entity> entities = new ArrayList<>();
            this.models.put(box.id(), entities);
            entities.add(at.getWorld().spawn(at, BlockDisplay.class, d -> {
               init(d, box);
               d.setBlock(Material.BARREL.createBlockData());
               d.setGlowColorOverride(Color.fromRGB(look.color()));
               d.setGlowing(true);
            }));
            entities.add(at.getWorld().spawn(at.clone().add(0.5, 0.0, 0.5), Interaction.class, d -> {
               init(d, box);
               d.setInteractionWidth(1.0F);
               d.setInteractionHeight(1.0F);
               d.setResponsive(true);
            }));
            entities.add(
               at.getWorld()
                  .spawn(
                     at.clone().add(0.5, 1.35, 0.5),
                     TextDisplay.class,
                     d -> {
                        init(d, box);
                        d.setBillboard(Billboard.CENTER);
                        d.text(
                           Component.text(look.name(), TextColor.color(look.color()))
                              .append(Component.newline())
                              .append(Component.text(look.tier().label() + " | Right-click - no key", NamedTextColor.GRAY))
                        );
                     }
                  )
            );
         }
      }
   }

   private static void init(Entity entity, CrateModule.Box box) {
      entity.setPersistent(false);
      entity.getPersistentDataContainer().set(PLACED, PersistentDataType.STRING, box.id().toString());
   }

   private void despawn(UUID id) {
      List<Entity> entities = this.models.remove(id);
      if (entities != null) {
         entities.forEach(Entity::remove);
      }
   }

   private CrateModule.Look look(String id) {
      if (id == null) {
         return null;
      } else {
         int tier = CasinoModule.crateTier(id);
         if (tier >= 0) {
            return new CrateModule.Look(
               CrateLoot.Tier.values()[tier].label() + " Loot Crate",
               CrateLoot.Tier.values()[tier],
               CrateLoot.Tier.values()[tier].color,
               List.of(new ItemStack(Material.EMERALD), new ItemStack(Material.DIAMOND), new ItemStack(Material.EXPERIENCE_BOTTLE))
            );
         } else if (id.equals("mythic_crate")) {
            return new CrateModule.Look("Mythic Crate", CrateLoot.Tier.MYTHIC, CrateLoot.Tier.MYTHIC.color, List.of(new ItemStack(Material.NETHER_STAR)));
         } else {
            WorldBossDef boss = this.bosses.get(id);
            if (boss != null) {
               List<ItemStack> pool = new ArrayList<>();

               for (WorldBossDef.Stack s : boss.rewards.materials) {
                  add(pool, s.item, 1);
               }

               for (WorldBossDef.Stack s : boss.rewards.bonus) {
                  add(pool, s.item, 1);
               }

               for (String ref : boss.rewards.exclusives) {
                  add(pool, ref, 1);
               }

               if (boss.rewards.signature != null) {
                  add(pool, boss.rewards.signature, 1);
               }
               if (boss.rewards.rare_signature != null) for (String signature : boss.rewards.rare_signature) add(pool, signature, 1);

               TextColor color = TextColor.fromHexString(boss.color);
               return new CrateModule.Look(boss.displayName() + " Boss Crate", CrateLoot.Tier.LEGENDARY, color == null ? 16755234 : color.value(), pool);
            } else {
               for (CrateLoot.Theme theme : CrateLoot.EVENTS) {
                  if (CrateLoot.eventId(theme.id()).equals(id)) {
                     List<ItemStack> pool = new ArrayList<>();

                     for (String ref : theme.rewards()) {
                        add(pool, ref, 1);
                     }

                     return new CrateModule.Look(theme.name() + " Event Crate", CrateLoot.Tier.EPIC, theme.color(), pool);
                  }
               }

               return null;
            }
         }
      }
   }

   private List<ItemStack> roll(String id) {
      int tier = CasinoModule.crateTier(id);
      if (tier >= 0) {
         return Eventyr.get().module(CasinoModule.class).rollLoot(tier);
      } else {
         List<CrateLoot.Prize> refs = this.bosses.containsKey(id) ? CrateLoot.boss(this.bosses.get(id), ThreadLocalRandom.current()) : List.of();

         for (CrateLoot.Theme theme : CrateLoot.EVENTS) {
            if (CrateLoot.eventId(theme.id()).equals(id)) {
               refs = CrateLoot.event(theme, ThreadLocalRandom.current());
            }
         }

         List<ItemStack> out = new ArrayList<>();

         for (CrateLoot.Prize prize : refs) {
            add(out, prize.ref(), prize.amount());
         }

         return out;
      }
   }

   private static void add(List<ItemStack> out, String ref, int amount) {
      if (LootPolicy.allows(ref)) {
         ItemDef def = ref != null && ref.startsWith("eventyr:") ? Eventyr.get().content().items.get(ref.substring(8)) : null;
         if (def == null || !def.isMythic() && !def.isAscended() && !"secret".equals(def.rarity) && !"immortal".equals(def.rarity)) {
            ItemStack item = ItemModule.get().resolve(ref, 1);
            if (item != null) {
               int left = amount;

               while (left > 0) {
                  ItemStack stack = item.clone();
                  stack.setAmount(Math.min(left, item.getMaxStackSize()));
                  out.add(stack);
                  left -= stack.getAmount();
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void click(InventoryClickEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof CrateModule.Reel) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void drag(InventoryDragEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof CrateModule.Reel) {
         e.setCancelled(true);
      }
   }

   private void storageError(Player p) {
      p.sendMessage(Component.text("Crate storage is unavailable. Your unspent crate/rewards are kept; ask an admin.", NamedTextColor.RED));
   }

   private boolean save() {
      long perfStart = System.nanoTime();
      try {
         if (!this.writable) {
            return false;
         } else {
            YamlConfiguration y = new YamlConfiguration();
            y.set("event-receipts", new ArrayList<>(this.eventReceipts));
            y.set("hydra-defeated", new ArrayList<>(this.hydraDefeated));
            y.set("hydra-first-kill", this.firstHydraKill);
            this.catchup.forEach((id, count) -> y.set("gear-catchup." + id, count));

            for (CrateModule.Box box : this.boxes.values()) {
               String path = "boxes." + box.id();
               y.set(path + ".owner", box.owner().toString());
               y.set(path + ".at", box.at());
               y.set(path + ".item", box.item());
            }

            for (Entry<UUID, CrateModule.Payment> entry : this.pending.entrySet()) {
               String path = "pending." + entry.getKey();
               y.set(path + ".owner", entry.getValue().owner().toString());
               y.set(path + ".items", entry.getValue().items());
            }

            try {
               Path tmp = this.file.resolveSibling(this.file.getFileName() + ".tmp");
               Files.createDirectories(this.file.getParent());
               Files.writeString(tmp, y.saveToString());
               try (var channel = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE)) { channel.force(true); }
               Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
               return true;
            } catch (RuntimeException | IOException var5) {
               this.writable = false;
               Eventyr.get().getLogger().log(Level.SEVERE, "Crate journal write failed; crate transactions disabled until reload", (Throwable)var5);
               return false;
            }
         }
      } finally { dk.ondskabensherre.eventyr.Perf.counter("io/Crate/journal").add(System.nanoTime() - perfStart); }
    }

   private void load() {
      if (Files.exists(this.file)) {
         try {
            YamlConfiguration y = new YamlConfiguration();
            y.load(this.file.toFile());
            this.eventReceipts.addAll(y.getStringList("event-receipts"));
            this.hydraDefeated.addAll(y.getStringList("hydra-defeated"));
            this.firstHydraKill = y.getString("hydra-first-kill");
            if (this.firstHydraKill == null && !this.hydraDefeated.isEmpty()) {
               this.firstHydraKill = "legacy-completed";
            }

            ConfigurationSection boosts = y.getConfigurationSection("gear-catchup");
            if (boosts != null) {
               for (String id : boosts.getKeys(false)) {
                  this.catchup.put(UUID.fromString(id), Math.clamp((long)boosts.getInt(id), 0, 2));
               }
            }

            ConfigurationSection placed = y.getConfigurationSection("boxes");
            if (placed != null) {
               for (String key : placed.getKeys(false)) {
                  String path = "boxes." + key;
                  UUID id = UUID.fromString(key);
                  UUID owner = UUID.fromString(y.getString(path + ".owner"));
                  Location at = y.getLocation(path + ".at");
                  ItemStack item = y.getItemStack(path + ".item");
                  if (at == null || at.getWorld() == null || item == null) {
                     throw new IOException("Invalid placed crate " + key);
                  }

                  this.boxes.put(id, new CrateModule.Box(id, owner, at, item));
               }
            }

            java.io.File purgeMark = new java.io.File(Eventyr.get().getDataFolder(), "hydra-share-purge-20261106.done");
            boolean purgeStuckHydraShares = !purgeMark.exists(), purged = false;
            ConfigurationSection owed = y.getConfigurationSection("pending");
            if (owed != null) {
               for (String key : owed.getKeys(false)) {
                  String path = "pending." + key;
                  List<ItemStack> items = new ArrayList<>();

                  for (Object item : y.getList(path + ".items", List.of())) {
                     if (!(item instanceof ItemStack stack)) {
                        throw new IOException("Invalid crate payment " + key);
                     }

                     items.add(stack);
                  }

                  // One-time purge (2026-11-06): the five stuck Hydra shares of the first kill were handed out manually by
                  // the owner; drop them so nobody receives them twice. Guarded by a marker file.
                  if (purgeStuckHydraShares && items.stream().anyMatch(CrateModule::isHydraShare)) { purged = true; continue; }
                  this.pending.put(UUID.fromString(key), new CrateModule.Payment(UUID.fromString(y.getString(path + ".owner")), items));
               }
            }
            if (purgeStuckHydraShares) { try { purgeMark.createNewFile(); } catch (java.io.IOException ignored) { } if (purged) Eventyr.get().getLogger().info("Purged the stuck first-kill Hydra shares (given manually)."); }
         } catch (Exception var12) {
            this.boxes.clear();
            this.pending.clear();
            this.writable = false;
            Eventyr.get().getLogger().log(Level.SEVERE, "Crate journal unreadable; refusing to overwrite it", (Throwable)var12);
         }
      }
   }

   record Box(UUID id, UUID owner, Location at, ItemStack item) {
   }

   static boolean isHydraShare(ItemStack s) {
      if (s == null || !s.hasItemMeta() || s.getItemMeta().lore() == null) return false;
      for (var line : s.getItemMeta().lore())
         if (net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line).startsWith("Your personal share. Four Godmetal")) return true;
      return false;
   }

   record Look(String name, CrateLoot.Tier tier, int color, List<ItemStack> pool) {
   }

   record Payment(UUID owner, List<ItemStack> items) {
      // 2026-11-06: Hydra share payments were built with List.of(...); deliver() removes from the list and crashed
      // ("Hydra tick failed; restoring dragon"). Every payment now owns a mutable copy.
      Payment {
         items = new java.util.ArrayList<>(items);
      }
   }

   static final class Reel implements InventoryHolder {
      Inventory inv;

      @Override
      public Inventory getInventory() {
         return this.inv;
      }
   }
}
