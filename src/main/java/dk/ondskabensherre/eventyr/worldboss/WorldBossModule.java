package dk.ondskabensherre.eventyr.worldboss;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.mythic.SolarArsenal;
import dk.ondskabensherre.eventyr.testing.PracticeEncounter;
import dk.ondskabensherre.eventyr.testing.PracticeRules;
import dk.ondskabensherre.eventyr.util.Travel;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

public final class WorldBossModule implements Module, Listener {
   public static final String TAG = "eventyr_worldboss";
   public static final NamespacedKey BOSS_KEY = Keys.key("worldboss");
   private static final Gson GSON = new Gson();
   private static final String FILE = "worldbosses.json";
   private volatile WorldBossDef.File file = new WorldBossDef.File();
   private Map<String, WorldBossDef> defs = Map.of();
   private final WbStore store = new WbStore();
   private BukkitTask tickTask;
   private BukkitTask slowTask;
   private WorldBossModule.WbEvent event;
   private final List<WorldBossModule.TestRun> tests = new ArrayList<>();
   private final Map<UUID, Long> tauntCooldown = new LinkedHashMap<>();
   private long ticks;
   private static final NamespacedKey RETURN = Keys.key("worldboss_return");

   WorldBossDef.File shadowDefinitions() {
      return GSON.fromJson(GSON.toJson(this.file), WorldBossDef.File.class);
   }

   public static WorldBossModule get() {
      return Eventyr.get().module(WorldBossModule.class);
   }

   public boolean watcherBlocked() {
      return this.event != null || !this.tests.isEmpty();
   }

   /** Only the live released encounter gets a bounty marker; practice/test fights never do. */
   public Location bountyLocation(String id) {
      if (this.event == null || this.event.practice || !this.event.def.id.equals(id) || this.event.arena == null
              || this.event.state == State.CRUMBLE || !enabled(id)) return null;
      return new Location(overworld(), this.event.arena.cx, this.event.arena.cy, this.event.arena.cz);
   }

   @Override
   public void enable() {
      this.load();
      this.store.load();
      this.recalculateSchedule();
      SkyArena.recover();

      for (World w : Bukkit.getWorlds()) {
         for (Entity e : w.getEntities()) {
            if (e.getScoreboardTags().contains("eventyr_worldboss")) {
               e.remove();
            }
         }
      }

      AbilityModule abilities = AbilityModule.get();
      if (abilities != null) {
         WbSignatures.register(abilities);
      }

      CommandHub.register(this.command(), "World boss events: countdown, status and admin controls");
      this.tickTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.WorldBossModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
      this.slowTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.WorldBossModule").runTaskTimer(Eventyr.get(), this::schedule, 100L, 20L);
   }

   @Override
   public void disable() {
      if (this.tickTask != null) {
         this.tickTask.cancel();
      }

      if (this.slowTask != null) {
         this.slowTask.cancel();
      }

      if (this.event != null) {
         boolean live = this.event.state == WorldBossModule.State.WARNING || this.event.state == WorldBossModule.State.FIGHT;
         this.event.shutdown();
         if (live) {
            this.store.next(System.currentTimeMillis() + 900000L);
         }

         this.event = null;
      }

      for (WorldBossModule.TestRun t : this.tests) {
         t.fight().cleanup();
      }

      this.tests.clear();
      WbSignatures.shutdown();
      Voice.reset();
      this.store.save();
   }

   @Override
   public void reload() {
      this.load();
      if (this.event == null) {
         this.recalculateSchedule();
      }

      Voice.reset();
   }

   private void load() {
      Path path = Eventyr.get().contentDir().resolve("worldbosses.json");

      try {
         if (!Files.exists(path)) {
            Files.createDirectories(path.getParent());

            try (InputStream in = Eventyr.get().getResource("content/worldbosses.json")) {
               if (in != null) {
                  Files.copy(in, path);
               }
            }
         }

         if (!Files.exists(path)) {
            Eventyr.get().getLogger().warning("content/worldbosses.json missing: no world bosses");
            return;
         }

         WorldBossDef.File f = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), WorldBossDef.File.class);
         if (f == null) {
            return;
         }

         if (f.schedule == null) {
            f.schedule = new WorldBossDef.Schedule();
         }

         if (f.scaling == null) {
            f.scaling = new WorldBossDef.Scaling();
         }

         if (f.bosses == null) {
            f.bosses = List.of();
         }

         Map<String, WorldBossDef> m = new LinkedHashMap<>();

         for (WorldBossDef d : f.bosses) {
            if (d.id != null) {
               d.prepare();
               m.put(d.id, d);
            }
         }

         this.file = f;
         this.defs = m;
      } catch (RuntimeException | IOException var8) {
         Eventyr.get().getLogger().warning("content/worldbosses.json could not be read, keeping the old world bosses: " + var8.getMessage());
      }
   }

   private WorldBossDef.Schedule sched() {
      return this.file.schedule;
   }

   private double minHours() {
      return Eventyr.get().getConfig().getDouble("worldboss.min_hours", this.sched().min_hours);
   }

   private double maxHours() {
      return Math.max(this.minHours(), Eventyr.get().getConfig().getDouble("worldboss.max_hours", this.sched().max_hours));
   }

   private long randomGapMillis() {
      double minutes = Eventyr.get().getConfig().getDouble("worldboss.interval_minutes", this.sched().interval_minutes);
      if (!Double.isFinite(minutes) || minutes < 1.0) {
         minutes = 90.0;
      }

      return (long)(Math.min(1440.0, minutes) * 60000.0);
   }

   private void recalculateSchedule() {
      long now = System.currentTimeMillis();
      long gap = this.randomGapMillis();
      if (this.store.next() <= 0L || this.store.interval() != gap) {
         long next = this.store.last() > 0L ? this.store.last() + gap : (this.store.next() > 0L ? Math.min(this.store.next(), now + gap) : now + gap);
         this.store.next(Math.max(now + (long)(this.sched().warning_minutes * 60000.0), next));
         this.store.interval(gap);
      }
   }

   private static World overworld() {
      return Bukkit.getWorlds().getFirst();
   }

   private void schedule() {
      if (this.event == null && !this.defs.isEmpty()) {
         long now = System.currentTimeMillis();
         long warnMs = (long)(this.sched().warning_minutes * 60000.0);
         if (now >= this.store.next() - warnMs) {
            if (Bukkit.getOnlinePlayers().size() >= Math.max(1, this.sched().min_players)) {
               long remaining = this.store.next() - now;
               int warnTicks = (int)((remaining >= 60000L ? remaining : warnMs) / 50L);
               List<WorldBossDef> pool = new ArrayList<>(this.defs.values().stream().filter(d -> this.enabled(d.id))
                  .filter(d -> this.sched().rotation == null || this.sched().rotation.isEmpty() || this.sched().rotation.contains(d.id)).toList());
               if (!pool.isEmpty()) {
                  if (pool.size() > 1) {
                     pool.removeIf(d -> d.id.equals(this.store.lastBoss()));
                  }

                  WorldBossDef def = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                  boolean empowered = ThreadLocalRandom.current().nextDouble() < this.sched().empowered_chance;
                  this.begin(def, warnTicks, empowered);
               }
            }
         }
      }
   }

   private void begin(WorldBossDef def, int warnTicks, boolean empowered) {
      if (this.event == null) {
         this.event = new WorldBossModule.WbEvent(def, warnTicks, empowered);
         this.event.search();
      }
   }

   private void finished(WorldBossModule.WbEvent e, boolean victory) {
      this.store.finished(e.def.id, victory, System.currentTimeMillis() + this.randomGapMillis());
   }

   private void tick() {
      this.ticks++;
      if (this.event != null) {
         try {
            this.event.tick();
         } catch (RuntimeException var4) {
            Eventyr.get().getLogger().log(Level.WARNING, "World boss event failed; cleaning up", (Throwable)var4);
            this.event.shutdown();
            this.event = null;
            this.store.next(System.currentTimeMillis() + 1800000L);
         }
      }

      Iterator<WorldBossModule.TestRun> it = this.tests.iterator();

      while (it.hasNext()) {
         WorldBossModule.TestRun t = it.next();
         WorldBossFight f = t.fight();
         if (!f.over()) {
            f.tick();
         }

         if (this.ticks >= t.until() || f.over()) {
            Eventyr.get()
               .getLogger()
               .info(
                  String.format(
                     Locale.ROOT,
                     "EVENTYR-BOSSTEST worldboss %s phases=%d/%d casts=%d peakDisplays=%d minions=%d seconds=%d %s",
                     f.def.id,
                     f.phaseIndex() + 1,
                     f.def.phases.size(),
                     f.casted,
                     f.peakDisplays,
                     f.minionCount(),
                     t.seconds(),
                     f.peakDisplays <= 24 ? "ok" : "DISPLAYS"
                  )
               );
            f.cleanup();
            it.remove();
         }
      }

      if (this.ticks % 200L == 0L) {
         this.tauntCooldown.values().removeIf(v -> v < this.ticks);
      }
   }

   private static Component prefix() {
      return Component.text("[World Boss] ", TextColor.color(16756800)).decorate(TextDecoration.BOLD);
   }

   private static String clock(long ticks) {
      long s = Math.max(0L, ticks / 20L);
      return s >= 60L ? s / 60L + ":" + String.format(Locale.ROOT, "%02d", s % 60L) : s + "s";
   }

   static String direction(double dx, double dz) {
      String[] names = new String[]{"east", "south-east", "south", "south-west", "west", "north-west", "north", "north-east"};
      double a = Math.toDegrees(Math.atan2(dz, dx));
      int i = (int)Math.round((a % 360.0 + 360.0) % 360.0 / 45.0) % 8;
      return names[i];
   }

   public void testFight(String id, Location at, int seconds) {
      WorldBossDef def = this.defs.get(id);
      if (def == null) {
         Eventyr.get().getLogger().info("EVENTYR-BOSSTEST worldboss " + id + " unknown");
      } else {
         Location c = at.getBlock().getLocation().add(0.5, 0.0, 0.5);
         WorldBossFight f = new WorldBossFight(def, this.file.scaling, new Ground.Flat(c, 16), false, true, (x, v, k) -> {});
         f.testLength(seconds);
         f.start();
         this.tests.add(new WorldBossModule.TestRun(f, this.ticks + Math.max(10, seconds) * 20L, seconds));
         Eventyr.get().getLogger().info("EVENTYR-BOSSTEST worldboss " + id + " start seconds=" + seconds);
      }
   }

   public boolean enabled(String id) {
      WorldBossDef def = this.defs.get(id);
      return def != null && BossReserve.enabled(id, def.enabled, true);
   }

   public boolean practice(String id, Location at) {
      WorldBossDef def = this.defs.get(id);
      if (def != null && at.getWorld() != null) {
         WorldBossFight f = new WorldBossFight(def, this.file.scaling, new Ground.Flat(at.clone(), 24), false, false, (x, v, k) -> {});
         f.practice = true;

         try {
            f.start();
         } catch (RuntimeException var6) {
            f.cleanup();
            throw var6;
         }

         this.tests.add(new WorldBossModule.TestRun(f, this.ticks + 12000L, 600));
         return true;
      } else {
         return false;
      }
   }

   public PracticeEncounter startPractice(String id, Location at) {
      if (this.enabled(id) && PracticeRules.owns(at)) {
         WorldBossFight f = new WorldBossFight(this.defs.get(id), this.file.scaling, new Ground.Flat(at.clone(), 46), false, false, (x, v, k) -> {});
         f.practice = true;

         try {
            f.start();
         } catch (RuntimeException var5) {
            f.cleanup();
            throw var5;
         }

         WorldBossModule.TestRun run = new WorldBossModule.TestRun(f, this.ticks + 12000L, 600);
         this.tests.add(run);
         return new PracticeEncounter(() -> !f.over(), () -> {
            f.cleanup();
            this.tests.remove(run);
         });
      } else {
         return null;
      }
   }

   public List<String> ids() {
      return List.copyOf(this.defs.keySet());
   }

   private WorldBossFight fightOf(Entity e) {
      if (this.event != null && this.event.fight != null && !this.event.fight.over() && this.event.fight.boss() != null && this.event.fight.owns(e)) {
         return this.event.fight;
      } else {
         for (WorldBossModule.TestRun t : this.tests) {
            if (t.fight().owns(e)) {
               return t.fight();
            }
         }

         return null;
      }
   }

   private WorldBossFight fightOwning(Entity e) {
      if (e == null) {
         return null;
      } else {
         WorldBossFight f = this.fightOf(e);
         if (f != null) {
            return f;
         } else if (this.event != null && this.event.fight != null && !this.event.fight.over() && this.event.fight.isMinion(e)) {
            return this.event.fight;
         } else {
            for (WorldBossModule.TestRun test : this.tests) {
               if (test.fight.isMinion(e)) {
                  return test.fight;
               }
            }

            return null;
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onSovereignMinionDamage(EntityDamageEvent e) {
      WorldBossFight f = this.fightOwning(e.getEntity());
      if (f != null && f.sovereign() != null) {
         f.sovereign().minionDamage(e);
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void onSovereignMinionHit(EntityDamageEvent e) {
      WorldBossFight f = this.fightOwning(e.getDamageSource().getCausingEntity());
      if (f != null && f.sovereign() != null) {
         f.sovereign().minionHit(e);
      }
   }

   @EventHandler(
      priority = EventPriority.LOW
   )
   public void onHoneyHit(PrePlayerAttackEntityEvent e) {
      if (this.event != null
         && this.event.fight != null
         && this.event.fight.sovereign() != null
         && this.event.fight.sovereign().smash(e.getPlayer(), e.getAttacked())) {
         e.setCancelled(true);
      }

      for (WorldBossModule.TestRun test : this.tests) {
         if (test.fight.sovereign() != null && test.fight.sovereign().smash(e.getPlayer(), e.getAttacked())) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onHoneyMove(PlayerMoveEvent e) {
      if (!(e instanceof PlayerTeleportEvent)) {
         if (this.event != null && this.event.fight != null && this.event.fight.sovereign() != null) {
            this.event.fight.sovereign().bound(e);
         }

         for (WorldBossModule.TestRun test : this.tests) {
            if (test.fight.sovereign() != null) {
               test.fight.sovereign().bound(e);
            }
         }
      }
   }

   public double mythicHealth(LivingEntity entity) {
      WorldBossFight fight = this.fightOf(entity);
      return fight == null ? 0.0 : fight.mythicHealth() / (fight.twins() != null && !fight.twins().health.merged ? 2 : 1);
   }

   public double mythicRawDamage(LivingEntity entity, double amount) {
      WorldBossFight fight = this.fightOf(entity);
      return fight == null ? amount : fight.mythicRawDamage(amount);
   }

   public boolean mythicSlice(Player caster, LivingEntity entity, double fraction) {
      WorldBossFight fight = this.fightOf(entity);
      if (fight == null) {
         return false;
      } else {
         fight.mythicSlice(caster, entity, fraction);
         return true;
      }
   }

   private LiteralArgumentBuilder<CommandSourceStack> command() {
      return Commands.literal("worldboss")
         .executes(ctx -> {
            this.status(ctx.getSource().getSender());
            return 1;
         })
         .then(Commands.literal("list").executes(ctx -> {
            this.list(ctx.getSource().getSender());
            return 1;
         }))
         .then(Commands.literal("join").executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p) {
               this.join(p, false);
            }

            return 1;
         }).then(Commands.literal("confirm").executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p) {
               this.join(p, true);
            }

            return 1;
         })))
         .then(Commands.literal("return").executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p) {
               this.doReturn(p);
            }

            return 1;
         }))
         .then(Commands.literal("cancel").executes(ctx -> {
            ctx.getSource().getSender().sendMessage(Component.text("Okay, staying here.", NamedTextColor.GRAY));
            return 1;
         }))
         .then(
            Commands.literal("start")
               .requires(WorldBossModule::admin)
               .executes(ctx -> this.start(ctx, null, 60))
               .then(
                  Commands.argument("id", StringArgumentType.word())
                     .suggests((ctx, b) -> {
                        this.defs.keySet().forEach(b::suggest);
                        return b.buildFuture();
                     })
                     .executes(ctx -> this.start(ctx, StringArgumentType.getString(ctx, "id"), 60))
                     .then(
                        Commands.argument("seconds", IntegerArgumentType.integer(10, 3600))
                           .executes(ctx -> this.start(ctx, StringArgumentType.getString(ctx, "id"), IntegerArgumentType.getInteger(ctx, "seconds")))
                     )
               )
         )
         .then(Commands.literal("stop").requires(WorldBossModule::admin).executes(ctx -> {
            CommandSender s = ctx.getSource().getSender();

            for (WorldBossModule.TestRun run : new ArrayList<>(this.tests)) {
               if (run.fight().practice) {
                  run.fight().cleanup();
                  this.tests.remove(run);
               }
            }

            if (this.event == null) {
               s.sendMessage(Component.text("No world boss event is running.", NamedTextColor.GRAY));
            } else {
               this.event.stop();
               s.sendMessage(Component.text("World boss event stopped; the arena crumbles.", NamedTextColor.YELLOW));
            }

            return 1;
         }))
         .then(
            Commands.literal("next")
               .requires(WorldBossModule::admin)
               .then(
                  Commands.argument("minutes", IntegerArgumentType.integer(0, 100000))
                     .executes(
                        ctx -> {
                           int m = IntegerArgumentType.getInteger(ctx, "minutes");
                           this.store.next(System.currentTimeMillis() + m * 60000L);
                           ctx.getSource()
                              .getSender()
                              .sendMessage(
                                 Component.text(
                                    "Next world boss in " + m + " minutes (warning " + (int)this.sched().warning_minutes + " minutes before).",
                                    NamedTextColor.GREEN
                                 )
                              );
                           return 1;
                        }
                     )
               )
         )
         .then(Commands.literal("tp").requires(WorldBossModule::admin).executes(ctx -> {
            if (ctx.getSource().getSender() instanceof Player p && this.event != null && this.event.arena != null) {
               Travel.teleport(p, this.event.arena.center());
            } else {
               ctx.getSource().getSender().sendMessage(Component.text("No arena to teleport to.", NamedTextColor.GRAY));
            }

            return 1;
         }));
   }

   static Component joinButton() {
      return Component.text("[Take me there]", TextColor.color(16765514))
         .decorate(TextDecoration.UNDERLINED)
         .clickEvent(ClickEvent.runCommand("/worldboss join"))
         .hoverEvent(HoverEvent.showText((Component)Component.text("Teleport to the arena (asks first). You can return afterwards.")));
   }

   private void join(Player p, boolean confirmed) {
      if (this.event != null
         && this.event.arena != null
         && (this.event.state == WorldBossModule.State.WARNING || this.event.state == WorldBossModule.State.FIGHT)) {
         if (!confirmed) {
            p.sendMessage(
               Component.text("Teleport to " + this.event.def.arenaName() + "? You can come back here when the fight is over. ", TextColor.color(15261904))
                  .append(
                     Component.text("[Yes, take me]", NamedTextColor.GREEN)
                        .decorate(TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.runCommand("/worldboss join confirm"))
                  )
                  .append(Component.text("  "))
                  .append(Component.text("[No]", NamedTextColor.RED).decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand("/worldboss cancel")))
            );
         } else {
            Location l = p.getLocation();
            Location to = this.event.arena.center().clone().add(0.5, 1.0, 0.5);
            if (!Travel.teleport(p, to)) {
               p.sendMessage(Component.text("The teleport failed. Try again.", NamedTextColor.RED));
            } else {
               if (!p.getPersistentDataContainer().has(RETURN)) {
                  p.getPersistentDataContainer()
                     .set(
                        RETURN,
                        PersistentDataType.STRING,
                        l.getWorld().getName() + "," + l.getX() + "," + l.getY() + "," + l.getZ() + "," + l.getYaw() + "," + l.getPitch()
                     );
               }

               p.setFallDistance(0.0F);
               p.playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 0.8F);
               p.sendMessage(Component.text("Good luck! When the fight is over, ", TextColor.color(15261904)).append(returnButton()));
            }
         }
      } else {
         p.sendMessage(Component.text("No world boss is waiting right now.", NamedTextColor.GRAY));
      }
   }

   static Component returnButton() {
      return Component.text("[Return to where I was]", TextColor.color(8377599))
         .decorate(TextDecoration.UNDERLINED)
         .clickEvent(ClickEvent.runCommand("/worldboss return"))
         .hoverEvent(HoverEvent.showText((Component)Component.text("Teleport back to where you joined from")));
   }

   private void doReturn(Player p) {
      String raw = p.getPersistentDataContainer().get(RETURN, PersistentDataType.STRING);
      if (raw == null) {
         p.sendMessage(Component.text("You have no place to return to.", NamedTextColor.GRAY));
      } else if (this.event != null
         && this.event.state == WorldBossModule.State.FIGHT
         && this.event.arena != null
         && this.event.arena.center().getWorld() == p.getWorld()
         && this.event.arena.center().distanceSquared(p.getLocation()) < 14400.0) {
         p.sendMessage(Component.text("Not during the fight. Win it (or flee on foot) first.", NamedTextColor.RED));
      } else {
         String[] s = raw.split(",");
         World w = Bukkit.getWorld(s[0]);
         if (w == null) {
            p.getPersistentDataContainer().remove(RETURN);
         } else {
            Location l = new Location(
               w, Double.parseDouble(s[1]), Double.parseDouble(s[2]), Double.parseDouble(s[3]), Float.parseFloat(s[4]), Float.parseFloat(s[5])
            );
            if (!Travel.teleport(p, l)) {
               p.sendMessage(Component.text("The teleport failed. Try again.", NamedTextColor.RED));
            } else {
               p.getPersistentDataContainer().remove(RETURN);
               p.setFallDistance(0.0F);
               p.playSound(l, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.2F);
            }
         }
      }
   }

   private void offerReturn() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         if (p.getPersistentDataContainer().has(RETURN)) {
            p.sendMessage(Component.text("The fight is over. ", TextColor.color(15261904)).append(returnButton()));
         }
      }
   }

   private static boolean admin(CommandSourceStack s) {
      return s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin");
   }

   private int start(CommandContext<CommandSourceStack> ctx, String id, int seconds) {
      CommandSender s = ctx.getSource().getSender();
      if (this.event != null) {
         s.sendMessage(Component.text("A world boss event is already running (/worldboss stop first).", NamedTextColor.RED));
         return 0;
      } else {
         List<WorldBossDef> pool = this.defs.values().stream().filter(d -> this.enabled(d.id)).toList();
         WorldBossDef def = id == null ? (pool.isEmpty() ? null : pool.get(ThreadLocalRandom.current().nextInt(pool.size()))) : this.defs.get(id);
         if (def == null) {
            s.sendMessage(Component.text("Unknown world boss " + id + ". Known: " + String.join(", ", this.defs.keySet()), NamedTextColor.RED));
            return 0;
         } else {
            this.begin(def, seconds * 20, false);
            s.sendMessage(Component.text("Starting " + def.fullName() + " with a " + seconds + " s warning.", NamedTextColor.GREEN));
            return 1;
         }
      }
   }

   private void status(CommandSender s) {
      if (this.event != null) {
         s.sendMessage(prefix().append((Component)Component.text(this.event.status(), TextColor.color(15261904))));
      } else {
         long left = this.store.next() - System.currentTimeMillis();
         String when;
         if (left <= this.sched().warning_minutes * 60000.0) {
            when = "any moment now (it waits for someone to be online)";
         } else {
            long m = left / 60000L;
            when = "in about " + (m >= 60L ? m / 60L + "h " + m % 60L + "m" : m + "m");
         }

         s.sendMessage(prefix().append((Component)Component.text("The next world boss gathers " + when + ".", TextColor.color(15261904))));
         if (this.store.kills() > 0) {
            s.sendMessage(Component.text("  World bosses felled on this server: " + this.store.kills(), NamedTextColor.GRAY));
         }
      }
   }

   private void list(CommandSender s) {
      s.sendMessage(prefix().append((Component)Component.text(this.defs.size() + " world bosses:", TextColor.color(15261904))));

      for (WorldBossDef d : this.defs.values()) {
         s.sendMessage(
            Component.text("  " + d.fullName(), TextColor.color(WFx.color(d.color, Color.WHITE).asRGB()))
               .append(Component.text(" - " + d.arenaName() + ", " + d.phases.size() + " phases", NamedTextColor.GRAY))
         );
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      SolarArsenal.quit(e.getPlayer());
      if (this.event != null && this.event.fight != null) {
         this.event.fight.restoreTime(e.getPlayer());
      }

      for (WorldBossModule.TestRun t : this.tests) {
         t.fight().restoreTime(e.getPlayer());
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onBossDamage(EntityDamageEvent e) {
      if (e.getEntity().getPersistentDataContainer().has(BOSS_KEY)) {
         WorldBossFight f = this.fightOf(e.getEntity());
         if (f == null) {
            e.setCancelled(true);
            e.getEntity().remove();
         } else {
            f.onDamaged(e);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onCombust(EntityCombustEvent e) {
      if (e.getEntity().getPersistentDataContainer().has(BOSS_KEY)) {
         e.setCancelled(true);
      }
   }

   @EventHandler
   public void onDeath(EntityDeathEvent e) {
      if (e.getEntity().getScoreboardTags().contains("eventyr_worldboss") && e.getEntity().getPersistentDataContainer().has(BOSS_KEY)) {
         e.getDrops().clear();
         e.setDroppedExp(0);
      }
   }

   @EventHandler
   public void onPlayerDeath(PlayerDeathEvent e) {
      Entity src = e.getDamageSource().getCausingEntity();
      WorldBossFight f = this.fightOwning(src);
      if (f != null) {
         Long until = this.tauntCooldown.get(e.getPlayer().getUniqueId());
         if (until == null || until <= this.ticks) {
            this.tauntCooldown.put(e.getPlayer().getUniqueId(), this.ticks + 400L);
            f.say("player_killed");
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onProjectileHit(ProjectileHitEvent e) {
      WbSignatures.onProjectileHit(e);
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent e) {
      Player p = e.getPlayer();
      dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.WorldBossModule")
         .runTaskLater(
            Eventyr.get(),
            () -> {
               if (p.isOnline()) {
                  Location l = p.getLocation();
                  boolean onArena = this.event != null && this.event.arena != null && this.event.arena.inside(l);
                  if (!onArena
                     && this.store.nearLastArena(l.getWorld().getName(), l.getX(), l.getY(), l.getZ())
                     && l.clone().subtract(0.0, 1.0, 0.0).getBlock().getType().isAir()) {
                     p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 900, 0, true, false, true));
                     p.sendMessage(Component.text("The sky arena you stood on is gone - the wind lowers you gently.", TextColor.color(12576511)));
                  }

                  List<String> owed = this.store.takePending(p.getUniqueId());
                  if (!owed.isEmpty()) {
                     p.sendMessage(
                        prefix().append((Component)Component.text("You were away when the world boss fell - here are your spoils.", TextColor.color(16765562)))
                     );
                     for (String o : owed) {
                        if (o.startsWith("!boss:")) {
                           AdvancementModule.event(p, "worldboss_kill");
                           AdvancementModule.addUnique(p, "unique_worldbosses", o.substring(6));
                           AdvancementModule.addStat(p, "worldboss_kills", 1);
                        } else if (o.startsWith("!signature:")) {
                           ItemDef signature = Eventyr.get().content().items.get(o.substring(11));
                           p.showTitle(
                              Title.title(
                                 Component.text("SIGNATURE CLAIMED", TextColor.color(16765562)),
                                 Component.text(signature == null ? o.substring(11) : signature.name, TextColor.color(16765562))
                              )
                           );
                        }
                     }

                     for (Rewards.Pending bundle : Rewards.pending(owed)) {
                        WorldBossDef boss = this.defs.get(bundle.boss());
                        Rewards.give(p, bundle.items(), boss == null ? 0 : boss.loot_armor_tier);
                     }
                  }

                  if (this.event != null && this.event.state != WorldBossModule.State.SEARCHING) {
                     p.sendMessage(prefix().append((Component)Component.text(this.event.status(), TextColor.color(15261904))));
                  }
               }
            },
            40L
         );
   }

   public boolean protectsBlast(Location at,double margin) {
      SkyArena a=arena();
      return a!=null&&at.getWorld().equals(a.world)
          &&Math.abs(at.getX()-a.cx)<=a.plan.extent+margin+4
          &&Math.abs(at.getZ()-a.cz)<=a.plan.extent+margin+4;
   }
   private SkyArena arena() {
      return this.event == null ? null : this.event.arena;
   }

   @EventHandler(
      ignoreCancelled = true,
      priority = EventPriority.LOW
   )
   public void onBreak(BlockBreakEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.isArenaBlock(e.getBlock())) {
         e.setCancelled(true);
         e.getPlayer().sendActionBar(Component.text("The sky arena cannot be broken.", NamedTextColor.GRAY));
      }
   }

   @EventHandler(
      ignoreCancelled = true,
      priority = EventPriority.LOW
   )
   public void onPlace(BlockPlaceEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(e.getBlock())) {
         e.setCancelled(true);
         e.getPlayer().sendActionBar(Component.text("The sky arena is temporary - you cannot build on it.", NamedTextColor.GRAY));
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBucket(PlayerBucketEmptyEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(e.getBlock())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onExplode(EntityExplodeEvent e) {
      SkyArena a = this.arena();
      if (a != null) {
         e.blockList().removeIf(b -> a.isArenaBlock(b) || a.inBox(b));
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBlockExplode(BlockExplodeEvent e) {
      SkyArena a = this.arena();
      if (a != null) {
         e.blockList().removeIf(b -> a.isArenaBlock(b) || a.inBox(b));
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onFlow(BlockFromToEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(e.getToBlock())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onIgnite(BlockIgniteEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(e.getBlock())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBurn(BlockBurnEvent e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(e.getBlock())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onFade(BlockFadeEvent e) {
      this.guard(e.getBlock(), e);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onForm(BlockFormEvent e) {
      this.guard(e.getBlock(), e);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSpread(BlockSpreadEvent e) {
      this.guard(e.getBlock(), e);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onChange(EntityChangeBlockEvent e) {
      this.guard(e.getBlock(), e);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPiston(BlockPistonExtendEvent e) {
      SkyArena a = this.arena();
      if (a != null) {
         for (Block b : e.getBlocks()) {
            if (a.inBox(b) || a.inBox(b.getRelative(e.getDirection()))) {
               e.setCancelled(true);
               return;
            }
         }
      }
   }

   private void guard(Block b, Cancellable e) {
      SkyArena a = this.arena();
      if (a != null && a.inBox(b)) {
         e.setCancelled(true);
      }
   }

   private static enum State {
      SEARCHING,
      WARNING,
      FIGHT,
      GRACE,
      CRUMBLE;
   }

   private record TestRun(WorldBossFight fight, long until, int seconds) {
   }

   private final class WbEvent {
      final WorldBossDef def;
      final boolean empowered;
      final boolean practice;
      final int warnTicks;
      WorldBossModule.State state;
      SkyArena arena;
      WorldBossFight fight;
      long clock;
      long warnEnd;
      long fightEnd;
      long graceEnd;
      final BossBar warnBar;
      final List<UUID> barViewers;

      WbEvent(WorldBossDef def, int warnTicks, boolean empowered) {
         Objects.requireNonNull(WorldBossModule.this);
         super();
         this.state = WorldBossModule.State.SEARCHING;
         this.barViewers = new ArrayList<>();
         this.def = def;
         this.practice = !WorldBossModule.this.enabled(def.id);
         this.warnTicks = Math.max(200, warnTicks);
         this.empowered = empowered;
         this.warnBar = BossBar.bossBar((Component)Component.text("World boss"), 1.0F, net.kyori.adventure.bossbar.BossBar.Color.YELLOW, Overlay.PROGRESS);
      }

      void search() {
         World w = WorldBossModule.overworld();
         ArenaPlan plan = ArenaPlan.create(this.def.style, ThreadLocalRandom.current().nextLong());
         boolean above = "above_spawn".equals(this.def.placement);
         SkyArena.find(w, plan, above, WorldBossModule.this.sched().min_distance, WorldBossModule.this.sched().max_distance, found -> {
            if (WorldBossModule.this.event != this) {
               if (found != null) {
                  found.releaseTickets();
               }
            } else if (found == null) {
               Eventyr.get().getLogger().warning("World boss " + this.def.id + ": no empty sky spot found near spawn; retrying in 20 minutes");
               WorldBossModule.this.event = null;
               WorldBossModule.this.store.next(System.currentTimeMillis() + 1200000L + (long)(WorldBossModule.this.sched().warning_minutes * 60000.0));
            } else {
               this.arena = found;
               WorldBossModule.this.store.arena(w.getName(), this.arena.cx, this.arena.cy, this.arena.cz, this.arena.plan.extent);
               this.arena.build(() -> {});
               this.state = WorldBossModule.State.WARNING;
                if (!this.practice) dk.ondskabensherre.eventyr.bounty.BossBounties.unlock(this.def.id);
               this.warnEnd = this.clock + this.warnTicks;
               this.announce();
            }
         });
      }

      void tick() {
         this.clock++;
         if (this.arena != null) {
            this.arena.tick();
         }

         switch (this.state) {
            case WARNING:
               this.warningTick();
               break;
            case FIGHT:
               this.fightTick();
               break;
            case GRACE:
               long left = this.graceEnd - this.clock;
               if (left == 200L || left == 100L) {
                  this.broadcastNear("The arena begins to crumble in " + left / 20L + " seconds!", NamedTextColor.YELLOW);
               }

               if (left <= 0L) {
                  this.crumble();
               }
         }

         if (this.clock % 40L == 0L && (this.state == WorldBossModule.State.WARNING || this.state == WorldBossModule.State.FIGHT)) {
            this.compass();
         }
      }

      private void warningTick() {
         long left = this.warnEnd - this.clock;
         if (this.clock % 20L == 0L) {
            World w = WorldBossModule.overworld();

            for (Player p : w.getPlayers()) {
               if (!this.barViewers.contains(p.getUniqueId())) {
                  p.showBossBar(this.warnBar);
                  this.barViewers.add(p.getUniqueId());
               }
            }

            this.barViewers.removeIf(u -> {
               Player px = Bukkit.getPlayer(u);
               if (px != null && px.getWorld() == w) {
                  return false;
               } else {
                  if (px != null) {
                     px.hideBossBar(this.warnBar);
                  }

                  return true;
               }
            });
            this.warnBar
               .name(
                  Component.text("World boss in " + WorldBossModule.clock(left) + "  ·  ", TextColor.color(16769126))
                     .append(this.name())
                     .append(Component.text("  ·  " + this.def.arenaName() + " (" + this.where() + ")", TextColor.color(15261904)))
               );
            this.warnBar.progress((float)Math.max(0.0, Math.min(1.0, (double)left / this.warnTicks)));
         }

         if (left == 6000L || left == 1200L || left == 600L || left == 200L) {
            Bukkit.broadcast(
               WorldBossModule.prefix()
                  .append(this.name())
                  .append(
                     (Component)Component.text(
                        " arrives in " + WorldBossModule.clock(left) + " - " + this.where() + ". Ride the updraft beside the beam!", TextColor.color(16769126)
                     )
                  )
            );

            for (Player px : Bukkit.getOnlinePlayers()) {
               px.playSound(px.getLocation(), Sound.BLOCK_BELL_USE, SoundCategory.MASTER, 0.8F, 0.6F);
            }
         }

         if (left <= 100L && left > 0L && left % 20L == 0L) {
            for (Player px : this.arenaPlayers()) {
               px.showTitle(
                  Title.title(
                     Component.text(String.valueOf(left / 20L), TextColor.color(16769126)),
                     Component.empty(),
                     Times.times(Duration.ZERO, Duration.ofMillis(900L), Duration.ofMillis(100L))
                  )
               );
               px.playSound(px.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.0F, 0.6F);
            }
         }

         if (left <= 0L && !this.arena.building()) {
            if (!this.practice && !WorldBossModule.this.enabled(this.def.id)) {
               this.stop();
            } else {
               this.hideWarnBar();
               if (Bukkit.getOnlinePlayers().isEmpty()) {
                  Eventyr.get().getLogger().info("World boss " + this.def.id + ": nobody online when it arrived; postponed 30 minutes");
                  WorldBossModule.this.store.next(System.currentTimeMillis() + 1800000L);
                  this.crumble();
               } else {
                  this.fight = new WorldBossFight(
                     this.def, WorldBossModule.this.file.scaling, this.arena, this.empowered, false, (f, victory, killer) -> this.ended(victory)
                  );
                  this.fight.practice = this.practice;
                  this.fight.start();
                  this.state = WorldBossModule.State.FIGHT;
                  this.fightEnd = this.clock + (long)(WorldBossModule.this.sched().fight_minutes * 1200.0);
                  Bukkit.broadcast(
                     WorldBossModule.prefix()
                        .append(this.name())
                        .append((Component)Component.text(" has descended on " + this.def.arenaName() + "! ", TextColor.color(16747098)))
                        .append(WorldBossModule.joinButton())
                  );
               }
            }
         }
      }

      private void fightTick() {
         if (this.fight != null) {
            this.fight.tick();
            if (this.state == WorldBossModule.State.FIGHT) {
               long left = this.fightEnd - this.clock;
               if (left == 6000L || left == 1200L) {
                  this.broadcastNear(this.def.displayName() + " grows restless - " + WorldBossModule.clock(left) + " until it escapes!", NamedTextColor.YELLOW);
               }

               if (left <= 0L) {
                  this.fight.escape();
                  this.ended(false);
               }
            }
         }
      }

      private void ended(boolean victory) {
         if (this.state == WorldBossModule.State.FIGHT) {
            this.state = WorldBossModule.State.GRACE;
            if (victory) {
               List<Rewards.Spoils> spoils = !this.fight.shadowVictory && !this.fight.practice
                  ? Rewards.roll(this.fight, WorldBossModule.this.file.rewards_table)
                  : List.of();
               Rewards.deliver(this.fight, spoils, WorldBossModule.this.store, this.fight.lastDeath);

               for (Player p : this.arenaPlayers()) {
                  String signature = this.def.rewards.signature;
                  boolean won = signature != null && spoils.stream().anyMatch(s -> s.player().equals(p.getUniqueId()) && s.items().contains(signature + ":1"));
                  ItemDef item = won ? Eventyr.get().content().items.get(signature.substring(8)) : null;
                  p.showTitle(
                     Title.title(
                        Component.text(won ? "SIGNATURE CLAIMED" : "VICTORY", TextColor.color(16765562)).decorate(TextDecoration.BOLD),
                        (Component)(won && item != null
                           ? Component.text(item.name, TextColor.color(16765562))
                           : this.fight.name(false).append((Component)Component.text(" has fallen", TextColor.color(15261904)))),
                        Times.times(Duration.ofMillis(300L), Duration.ofSeconds(4L), Duration.ofSeconds(1L))
                     )
                  );
               }

               this.graceEnd = this.clock + Math.max(10, WorldBossModule.this.sched().victory_grace_seconds) * 20L;
               this.broadcastNear(
                  "The arena will crumble in " + Math.max(10, WorldBossModule.this.sched().victory_grace_seconds) + " seconds. You will float down safely.",
                  NamedTextColor.GRAY
               );
            } else {
               Bukkit.broadcast(
                  WorldBossModule.prefix().append(this.name()).append((Component)Component.text(" escaped. The sky arena falls apart.", NamedTextColor.GRAY))
               );
               this.graceEnd = this.clock + 200L;
            }

            WorldBossModule.this.finished(this, victory);
            WorldBossModule.this.offerReturn();
         }
      }

      private void crumble() {
         this.hideWarnBar();
         this.state = WorldBossModule.State.CRUMBLE;
         if (this.fight != null && !this.fight.over()) {
            this.fight.cleanup();
         }

         if (this.arena == null) {
            WorldBossModule.this.event = null;
         } else {
            this.arena.crumble(() -> {
               if (WorldBossModule.this.event == this) {
                  WorldBossModule.this.event = null;
               }
            });
         }
      }

      void shutdown() {
         this.hideWarnBar();
         if (this.fight != null) {
            this.fight.cleanup();
         }

         if (this.arena != null) {
            this.arena.restoreNow();
         }
      }

      void stop() {
         if (this.state == WorldBossModule.State.SEARCHING) {
            WorldBossModule.this.event = null;
         } else if (this.state != WorldBossModule.State.CRUMBLE) {
            if (this.state == WorldBossModule.State.FIGHT || this.state == WorldBossModule.State.WARNING) {
               WorldBossModule.this.finished(this, false);
            }

            this.crumble();
         }
      }

      private void hideWarnBar() {
         for (UUID u : this.barViewers) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
               p.hideBossBar(this.warnBar);
            }
         }

         this.barViewers.clear();
      }

      private void announce() {
         Component sub = Component.text("gathers in the sky " + this.where(), TextColor.color(15261904));
         Location c = this.arena.center();
         Bukkit.broadcast(Component.text(""));
         Bukkit.broadcast(
            WorldBossModule.prefix()
               .append(this.name())
               .append((Component)Component.text(", " + (this.def.title == null ? "" : this.def.title), TextColor.color(15261904)))
         );
         Bukkit.broadcast(
            Component.text(
               "  "
                  + this.def.arenaName()
                  + " rises "
                  + this.where()
                  + " ("
                  + c.getBlockX()
                  + ", "
                  + c.getBlockY()
                  + ", "
                  + c.getBlockZ()
                  + "). It arrives in "
                  + WorldBossModule.clock(this.warnEnd - this.clock)
                  + ".",
               TextColor.color(15261904)
            )
         );
         Bukkit.broadcast(Component.text("  Follow the beam of light and ride the wind updraft beside it up to the arena.", NamedTextColor.GRAY));
         Bukkit.broadcast(
            Component.text("  A fight for everyone: all who help get loot. ", NamedTextColor.GRAY)
               .append(
                  Component.text("[What is this?]", TextColor.color(8377599))
                     .decorate(TextDecoration.UNDERLINED)
                     .clickEvent(ClickEvent.runCommand("/wiki chapter:worldbosses"))
                     .hoverEvent(HoverEvent.showText((Component)Component.text("Open the World Bosses page of your journal")))
               )
               .append(Component.text(" "))
               .append(
                  Component.text("[Take me there]", TextColor.color(16765514))
                     .decorate(TextDecoration.UNDERLINED)
                     .clickEvent(ClickEvent.runCommand("/worldboss join"))
                     .hoverEvent(HoverEvent.showText((Component)Component.text("Teleport to the arena (asks first). You can return afterwards.")))
               )
         );
         if (this.empowered) {
            Bukkit.broadcast(Component.text("  It is EMPOWERED: stronger, but its spoils are richer.", TextColor.color(16765514)));
         }

         String line = this.def.line("warning");
         if (line != null) {
            Bukkit.broadcast(
               Component.text("  \"" + line + "\"", TextColor.color(WFx.color(this.def.color, Color.WHITE).asRGB())).decorate(TextDecoration.ITALIC)
            );
         }

         for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(
               Title.title(
                  Component.text("World Boss", TextColor.color(16765562)).decorate(TextDecoration.BOLD),
                  this.name().append(Component.text(" ").append(sub)),
                  Times.times(Duration.ofMillis(500L), Duration.ofSeconds(5L), Duration.ofSeconds(1L))
               )
            );
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 1.0F, 0.8F);
         }

         Voice.line(this.def.id, "warning", c, 100000.0);
      }

      private void compass() {
         Location target = this.arena.updraftBase();

         for (Player p : WorldBossModule.overworld().getPlayers()) {
            if (!this.arena.inside(p.getLocation())) {
               Location l = p.getLocation();
               double dx = target.getX() - l.getX();
               double dz = target.getZ() - l.getZ();
               int dist = (int)Math.sqrt(dx * dx + dz * dz);
               String dir = dist < 6 ? "right here - step into the updraft" : dist + " blocks " + WorldBossModule.direction(dx, dz);
               p.sendActionBar(
                  Component.text("⚑ ", TextColor.color(16769126)).append(this.name()).append(Component.text("  ·  updraft " + dir, TextColor.color(15261904)))
               );
            }
         }
      }

      private String where() {
         Location s = WorldBossModule.overworld().getSpawnLocation();
         Location c = this.arena.center();
         double dx = c.getX() - s.getX();
         double dz = c.getZ() - s.getZ();
         int d = (int)Math.sqrt(dx * dx + dz * dz);
         return d < 24 ? "above spawn" : d + " blocks " + WorldBossModule.direction(dx, dz) + " of spawn";
      }

      private Component name() {
         return Component.text(
               (this.empowered ? "Empowered " : "") + this.def.displayName(),
               this.empowered ? TextColor.color(16765514) : TextColor.color(WFx.color(this.def.color, Color.WHITE).asRGB())
            )
            .decorate(TextDecoration.BOLD);
      }

      private List<Player> arenaPlayers() {
         List<Player> out = new ArrayList<>();
         if (this.arena == null) {
            return out;
         } else {
            for (Player p : this.arena.world().getPlayers()) {
               if (this.arena.inside(p.getLocation())) {
                  out.add(p);
               }
            }

            return out;
         }
      }

      private void broadcastNear(String text, NamedTextColor color) {
         if (this.arena != null) {
            Location c = this.arena.center();

            for (Player p : c.getWorld().getPlayers()) {
               if (p.getLocation().distanceSquared(c) < WorldBossModule.this.file.scaling.range * WorldBossModule.this.file.scaling.range * 2.0) {
                  p.sendMessage(Component.text(text, color));
               }
            }
         }
      }

      String status() {
         return switch (this.state) {
            case SEARCHING -> "A world boss is gathering... (choosing its arena)";
            case WARNING -> this.def.fullName()
               + " arrives in "
               + WorldBossModule.clock(this.warnEnd - this.clock)
               + " at "
               + this.def.arenaName()
               + ", "
               + this.where()
               + ".";
            case FIGHT -> String.format(
               Locale.ROOT,
               "%s is fighting at %s (%s): %.0f%% health, phase %d/%d, %d fighter(s), %s left.",
               this.def.displayName(),
               this.def.arenaName(),
               this.where(),
               this.fight.health() / this.fight.maxHealth() * 100.0,
               this.fight.phaseIndex() + 1,
               this.def.phases.size(),
               this.fight.participants(),
               WorldBossModule.clock(this.fightEnd - this.clock)
            );
            case GRACE, CRUMBLE -> this.def.arenaName() + " is crumbling away.";
         };
      }
   }
}
