package dk.ondskabensherre.eventyr.mythic;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.util.DuelOverrides;
import dk.ondskabensherre.eventyr.util.Travel;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

final class Duel implements Listener {
   private static final long DUEL_MS = 300000L;
   private static final long CHALLENGE_MS = 60000L;
   private static final TextColor GOLD = TextColor.color(15249482);
   private final Map<UUID, Duel.Challenge> challenges = new HashMap<>();
   private final Set<UUID> spectators = new HashSet<>();
   private final Set<UUID> moving = new HashSet<>();
   private final Map<UUID, Duel.Grace> grace = new HashMap<>();
   private final DuelArena arena = new DuelArena();
   private DuelReturns returns;
   private BukkitTask task;
   private UUID a;
   private UUID b;
   private UUID match;
   private long starts;
   private long ends;
   private boolean ready;
   private WatcherModule.Session watcher;
   private final Map<UUID, String> oldTeam = new HashMap<>();

   void enable() {
      this.returns = new DuelReturns(Eventyr.get().getDataPath().resolve("duel-returns.yml"));

      try {
         this.returns.load();
         this.ready = true;
      } catch (Exception var2) {
         warn("Return journal unreadable; duels disabled", var2);
      }

      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.Duel").runTaskTimer(Eventyr.get(), this::tick, 1L, 5L);
   }

   void disable() {
      if (this.task != null) {
         this.task.cancel();
      }

      this.finish(null, "The duel ended for a reload.");
      if (this.returns != null) {
         for (Player p : Bukkit.getOnlinePlayers()) {
            this.recover(p);
         }
      }

      for (Duel.Challenge ch : List.copyOf(this.challenges.values())) {
         if (ch.watcher != null) {
            ch.watcher.ended();
         }
      }

      this.challenges.clear();
      this.ready = false;
   }

   LiteralArgumentBuilder<CommandSourceStack> command() {
      return Commands.literal("duel").executes(ctx -> {
         ctx.getSource().getSender().sendMessage(Component.text("/duel <player>, /duel accept, /duel leave. Click a duel announcement to spectate.", GOLD));
         return 1;
      }).then(Commands.literal("accept").executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.accept(p);
         }

         return 1;
      })).then(Commands.literal("deny").executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.deny(p);
         }

         return 1;
      })).then(Commands.literal("leave").executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.leave(p);
         }

         return 1;
      })).then(Commands.literal("spectate").then(Commands.argument("match", StringArgumentType.word()).executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.spectate(p, StringArgumentType.getString(ctx, "match"));
         }

         return 1;
      }))).then(Commands.argument("player", StringArgumentType.word()).suggests((ctx, builder) -> {
         for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase())) {
               builder.suggest(p.getName());
            }
         }

         return builder.buildFuture();
      }).executes(ctx -> {
         if (ctx.getSource().getSender() instanceof Player p) {
            this.challenge(p, StringArgumentType.getString(ctx, "player"));
         }

         return 1;
      }));
   }

   private boolean fighter(UUID id) {
      return id.equals(this.a) || id.equals(this.b);
   }

   private boolean visiting(Player p) {
      return this.returns != null && this.returns.pending.containsKey(p.getUniqueId());
   }

   boolean watching(Player p) {
      return this.visiting(p) && !this.fighter(p.getUniqueId());
   }

   UUID armyMatch(Player p) {
      return this.watcher == null && this.match != null && this.fighter(p.getUniqueId()) ? this.match : null;
   }

   boolean armyInside(Player p, UUID token, Location at) {
      return token != null && token.equals(this.armyMatch(p)) && DuelArena.contains(at, false);
   }

   Boolean armyTarget(Player p, Entity target) {
      if (!DuelArena.owns(p.getLocation()) && !DuelArena.owns(target.getLocation())) {
         return null;
      } else if (this.match == null
         || !this.fighter(p.getUniqueId())
         || System.currentTimeMillis() < this.starts
         || !DuelArena.contains(p.getLocation(), false)
         || !DuelArena.contains(target.getLocation(), false)) {
         return false;
      } else if (this.watcher != null) {
         return this.watcher.fight != null && this.watcher.fight.owns(target);
      } else {
         Player other = target instanceof Player pl ? pl : ShadowArmy.owner(target);
         return other != null && !other.equals(p) && this.fighter(other.getUniqueId());
      }
   }

   private boolean available(Player p) {
      return p.isOnline()
         && !p.isDead()
         && !p.isInsideVehicle()
         && !MythicControl.disabled(p)
         && !this.visiting(p)
         && !ColosseumModule.inRun(p)
         && !DuelArena.owns(p.getLocation());
   }

   private boolean eligible(Player p) {
      return this.available(p) && p.getGameMode() == GameMode.SURVIVAL;
   }

   static Component invitation(String name) {
      return Component.text(name + " challenges you. Both players keep their items. ", GOLD)
         .append(Component.text("[Accept]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/duel accept")))
         .append(Component.text(" [Deny]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/duel deny")))
         .append(Component.text(" (expires in 60 s)", NamedTextColor.GRAY));
   }

   private void request(Player p, String name) {
      p.sendMessage(invitation(name));
      p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6F, 1.1F);
   }

   boolean watcherArenaFree(Player p) {
      long now = System.currentTimeMillis();
      return this.ready
         && this.match == null
         && Bukkit.getOnlinePlayers().stream().noneMatch(this::visiting)
         && this.challenges
            .entrySet()
            .stream()
            .noneMatch(e -> now - e.getValue().when <= 60000L && (e.getKey().equals(p.getUniqueId()) || e.getValue().from.equals(p.getUniqueId())));
   }

   boolean watcherAvailable(Player p) {
      long now = System.currentTimeMillis();
      return this.ready
         && this.match == null
         && this.eligible(p)
         && Bukkit.getOnlinePlayers().stream().noneMatch(this::visiting)
         && this.challenges
            .entrySet()
            .stream()
            .noneMatch(e -> now - e.getValue().when <= 60000L && (e.getKey().equals(p.getUniqueId()) || e.getValue().from.equals(p.getUniqueId())));
   }

   boolean offerWatcher(Player p, WatcherModule.Session s) {
      if (s.forced ? this.watcherArenaFree(p) : this.watcherAvailable(p)) {
         this.challenges.put(p.getUniqueId(), new Duel.Challenge(UUID.randomUUID(), System.currentTimeMillis(), s));
         this.request(p, s.name);
         return true;
      } else {
         return false;
      }
   }

   boolean watcherFighting(WatcherModule.Session s) {
      return this.watcher == s && this.match != null && System.currentTimeMillis() >= this.starts;
   }

   void clearWatcher(WatcherModule.Session s) {
      this.challenges.entrySet().removeIf(e -> e.getValue().watcher == s);
      if (this.watcher == s) {
         this.finish(null, "The Watcher duel ended.");
      }
   }

   private void deny(Player p) {
      Duel.Challenge ch = this.challenges.remove(p.getUniqueId());
      if (ch != null && System.currentTimeMillis() - ch.when <= 60000L) {
         if (ch.watcher != null) {
            ch.watcher.rejected("denied");
         }

         tell(p, "Challenge denied.");
      } else {
         if (ch != null && ch.watcher != null) {
            ch.watcher.rejected("expired");
         }

         tell(p, "No current challenge.");
      }
   }

   private void challenge(Player p, String name) {
      Player t = Bukkit.getPlayerExact(name);
      if (t == null || t.equals(p)) {
         tell(p, "Choose another online player.");
      } else if (this.ready && this.eligible(p) && this.eligible(t)) {
         Duel.Challenge replaced = this.challenges.put(t.getUniqueId(), new Duel.Challenge(p.getUniqueId(), System.currentTimeMillis()));
         if (replaced != null && replaced.watcher != null) {
            replaced.watcher.rejected("replaced by player duel");
         }

         tell(p, "You challenged " + t.getName() + ". Both players keep their items; first knockout wins.");
         this.request(t, p.getName());
      } else {
         tell(p, "Both players must be in survival, outside another arena or spectator visit.");
      }
   }

   private void accept(Player p) {
      Duel.Challenge ch = this.challenges.get(p.getUniqueId());
      if (ch != null && ch.watcher != null) {
         this.acceptWatcher(p, ch);
      } else {
         Player c = ch == null ? null : Bukkit.getPlayer(ch.from);
         if (c == null || System.currentTimeMillis() - ch.when > 60000L) {
            tell(p, "No current challenge.");
         } else if (!this.ready || this.match != null || Bukkit.getOnlinePlayers().stream().anyMatch(this::visiting)) {
            tell(p, "The duel arena is busy; try again after this duel returns everyone online.");
         } else if (this.eligible(p) && this.eligible(c)) {
            try {
               this.arena.prepare();
            } catch (Exception var7) {
               warn("Arena could not be prepared", var7);
               tell(p, "The duel arena is unavailable.");
               return;
            }

            p.closeInventory();
            c.closeInventory();
            this.returns.pending.put(p.getUniqueId(), DuelReturns.Back.capture(p));
            this.returns.pending.put(c.getUniqueId(), DuelReturns.Back.capture(c));
            if (!this.save()) {
               this.returns.pending.remove(p.getUniqueId());
               this.returns.pending.remove(c.getUniqueId());
               tell(p, "Could not save return locations; please try later.");
            } else {
               this.a = c.getUniqueId();
               this.b = p.getUniqueId();
               this.match = UUID.randomUUID();
               MythicModule.clearArmy(c);
               MythicModule.clearArmy(p);
               this.grace.remove(this.a);
               this.grace.remove(this.b);
               this.starts = System.currentTimeMillis() + 3000L;
               this.ends = this.starts + 300000L;
               this.challenges.entrySet().removeIf(e -> {
                  if (!this.fighter(e.getKey()) && !this.fighter(e.getValue().from)) {
                     return false;
                  } else {
                     if (e.getValue().watcher != null) {
                        e.getValue().watcher.ended();
                     }

                     return true;
                  }
               });
               if (this.move(c, this.arena.start(true)) && this.move(p, this.arena.start(false))) {
                  DuelOverrides.allow(c, p, 304000L);
                  this.unteam(c);
                  this.unteam(p);
                  Component invite = Component.text("[Spectate the duel between " + c.getName() + " and " + p.getName() + "]", GOLD)
                     .clickEvent(ClickEvent.runCommand("/duel spectate " + this.match));

                  for (Player o : Bukkit.getOnlinePlayers()) {
                     if (!this.fighter(o.getUniqueId())) {
                        o.sendMessage(invite);
                     } else {
                        tell(o, "Fight in 3 seconds! Five minutes, first knockout wins. /duel leave forfeits.");
                        o.playSound(o.getLocation(), Sound.EVENT_RAID_HORN, 0.8F, 1.1F);
                     }
                  }
               } else {
                  this.finish(null, "A teleport was refused; the duel was cancelled.");
               }
            }
         } else {
            tell(p, "Both players must be available in survival, outside another arena.");
         }
      }
   }

   private void acceptWatcher(Player p, Duel.Challenge ch) {
      WatcherModule.Session s = ch.watcher;
      if (s.closed || System.currentTimeMillis() - ch.when > 60000L) {
         this.challenges.remove(p.getUniqueId(), ch);
         s.rejected("expired");
         tell(p, "No current challenge.");
      } else if (this.ready && this.match == null && !Bukkit.getOnlinePlayers().stream().anyMatch(this::visiting)) {
         if (s.forced || this.eligible(p) && WatcherModule.instance.safeToStart(p)) {
            try {
               this.arena.prepare();
               p.closeInventory();
               this.returns.pending.put(p.getUniqueId(), DuelReturns.Back.capture(p));
               if (!this.save()) {
                  this.returns.pending.remove(p.getUniqueId());
                  WatcherModule.log("return journal failed for " + p.getName() + "; no travel");
                  tell(p, "Could not save return locations; please try later.");
                  return;
               }

               this.a = p.getUniqueId();
               this.b = UUID.randomUUID();
               this.match = UUID.randomUUID();
               this.watcher = s;
               MythicModule.clearArmy(p);
               this.grace.remove(this.a);
               this.starts = System.currentTimeMillis() + 3000L;
               this.ends = Long.MAX_VALUE;
               this.challenges.remove(p.getUniqueId());
               this.challenges.entrySet().removeIf(e -> e.getValue().from.equals(this.a));
               if (!this.move(p, this.arena.start(true))) {
                  this.finish(null, "A teleport was refused; the duel was cancelled.");
                  return;
               }

               s.start(this.arena.start(false));
               tell(p, "Fight in 3 seconds! First knockout wins. /duel leave forfeits.");
               p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 0.8F, 1.1F);
               WatcherModule.log("accepted by " + p.getName() + "; durable return saved, arena reserved");
            } catch (RuntimeException var5) {
               WatcherModule.log("setup failed for " + p.getName() + ": " + var5);
               if (this.watcher == s) {
                  this.finish(null, "The duel arena is unavailable.");
               } else {
                  this.challenges.remove(p.getUniqueId());
                  s.ended();
               }
            }
         } else {
            WatcherModule.log("accept refused for " + p.getName() + ": activity/combat changed");
            tell(p, "You must be available in survival, outside another fight.");
         }
      } else {
         WatcherModule.log("accept deferred for " + p.getName() + ": arena/return busy");
         tell(p, "The duel arena is busy; try again after this duel returns everyone online.");
      }
   }

   private void spectate(Player p, String token) {
      if (this.watcher != null) {
         tell(p, "That duel is private.");
      } else if (this.match == null || !this.match.toString().equals(token)) {
         tell(p, "That duel has ended.");
      } else if (this.ready && this.available(p)) {
         p.closeInventory();
         this.returns.pending.put(p.getUniqueId(), DuelReturns.Back.capture(p));
         if (!this.save()) {
            this.returns.pending.remove(p.getUniqueId());
            tell(p, "Could not save your return location.");
         } else {
            this.spectators.add(p.getUniqueId());
            this.moving.add(p.getUniqueId());

            try {
               p.setGameMode(GameMode.SPECTATOR);
            } finally {
               this.moving.remove(p.getUniqueId());
            }

            if (p.getGameMode() == GameMode.SPECTATOR && this.move(p, this.arena.balcony())) {
               tell(p, "Spectating. You return automatically after the duel; /duel leave returns now.");
            } else {
               this.spectators.remove(p.getUniqueId());
               this.recover(p);
            }
         }
      } else {
         tell(p, "Leave your current activity before spectating.");
      }
   }

   private void leave(Player p) {
      if (this.fighter(p.getUniqueId())) {
         this.finish(p.getUniqueId(), null);
      } else {
         this.spectators.remove(p.getUniqueId());
         this.recover(p);
      }
   }

   private boolean move(Player p, Location to) {
      if (to == null) {
         return false;
      } else {
         this.moving.add(p.getUniqueId());

         boolean var3;
         try {
            p.setFallDistance(0.0F);
            var3 = Travel.teleport(p, to) && p.getWorld().equals(to.getWorld()) && p.getLocation().distanceSquared(to) < 0.01;
         } finally {
            this.moving.remove(p.getUniqueId());
         }

         return var3;
      }
   }

   private void recover(Player p) {
      if (this.returns != null && !p.isDead() && p.isOnline()) {
         DuelReturns.Back back = this.returns.pending.get(p.getUniqueId());
         if (back != null) {
            MythicControl.release(p);
         }

         if (back != null && this.move(p, back.location())) {
            this.moving.add(p.getUniqueId());

            try {
               back.restore(p);
            } finally {
               this.moving.remove(p.getUniqueId());
            }

            if (p.getGameMode() == back.mode()) {
               p.saveData();
               this.returns.pending.remove(p.getUniqueId());
               if (!this.save()) {
                  this.returns.pending.put(p.getUniqueId(), back);
               }
            }
         }
      }
   }

   private void unteam(Player p) {
      Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
      Team t = sb.getEntryTeam(p.getName());
      if (t != null && !t.allowFriendlyFire()) {
         Team duel = sb.getTeam("eventyr_duel");
         if (duel == null) {
            duel = sb.registerNewTeam("eventyr_duel");
         }

         duel.setAllowFriendlyFire(true);
         this.oldTeam.put(p.getUniqueId(), t.getName());
         duel.addEntry(p.getName());
      }
   }

   private void reteam(UUID id) {
      String name = this.oldTeam.remove(id);
      OfflinePlayer op = Bukkit.getOfflinePlayer(id);
      if (name != null && op.getName() != null) {
         Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
         Team t = sb.getTeam(name);
         if (t != null) {
            t.addEntry(op.getName());
         } else {
            Team d = sb.getTeam("eventyr_duel");
            if (d != null) {
               d.removeEntry(op.getName());
            }
         }
      }
   }

   private void finish(UUID loser, String reason) {
      if (this.match != null) {
         if (this.watcher != null) {
            WatcherModule.Session old = this.watcher;
            this.watcher = null;
            this.match = null;
            this.a = null;
            this.b = null;
            MythicModule.clearArmy(old.p);
            Status.clear(old.p.getUniqueId());
            old.ended();
            this.spectators.clear();
            WatcherModule.log("duel finished for " + old.p.getName() + (loser != null ? ": knockout/forfeit" : ": " + reason));
            if (loser != null) {
               tell(old.p, "You looked away.");
            }

            for (Player p : Bukkit.getOnlinePlayers()) {
               if (this.visiting(p)) {
                  this.recover(p);
               }
            }

            WatcherModule.log("return for " + old.p.getName() + (this.visiting(old.p) ? " pending durable retry" : " completed"));
         } else {
            UUID oldA = this.a;
            UUID oldB = this.b;
            Player pa = Bukkit.getPlayer(oldA);
            Player pb = Bukkit.getPlayer(oldB);
            if (pa != null) {
               MythicModule.clearArmy(pa);
            }

            if (pb != null) {
               MythicModule.clearArmy(pb);
            }

            DuelOverrides.end(oldA, oldB);
            this.reteam(oldA);
            this.reteam(oldB);
            long until = System.currentTimeMillis() + 15000L;
            this.grace.put(oldA, new Duel.Grace(oldB, until));
            this.grace.put(oldB, new Duel.Grace(oldA, until));
            Status.clear(oldA);
            Status.clear(oldB);
            this.match = null;
            this.a = null;
            this.b = null;
            this.spectators.clear();
            if (loser != null && pa != null && pb != null) {
               Player winner = loser.equals(oldA) ? pb : pa;
               Player lost = loser.equals(oldA) ? pa : pb;
               Bukkit.broadcast(Component.text(winner.getName() + " has won the duel against " + lost.getName() + ".", GOLD));
               dk.ondskabensherre.eventyr.trophy.Records.duel(winner, lost);
            } else if (reason != null) {
               Bukkit.broadcast(Component.text(reason, GOLD));
            }

            for (Player px : Bukkit.getOnlinePlayers()) {
               if (this.visiting(px)) {
                  this.recover(px);
               }
            }
         }
      }
   }

   private void tick() {
      long now = System.currentTimeMillis();
      this.grace.values().removeIf(g -> g.until < now);

      for (Entry<UUID, Duel.Challenge> entry : List.copyOf(this.challenges.entrySet())) {
         if (now - entry.getValue().when > 60000L) {
            this.challenges.remove(entry.getKey(), entry.getValue());
            if (entry.getValue().watcher != null) {
               entry.getValue().watcher.rejected("ignored/expired");
            }
         }
      }

      if (this.match != null && this.watcher != null) {
         Player p = this.watcher.p;
         if (p.isOnline() && !p.isDead() && p.getWorld() == this.arena.start(true).getWorld()) {
            if (!DuelArena.contains(p.getLocation(), false) && !this.move(p, this.arena.start(true))) {
               this.finish(null, "Arena return refused.");
            }

            if (this.match != null && now < this.starts) {
               p.sendActionBar(Component.text("Fight in " + Math.max(1L, (this.starts - now + 999L) / 1000L) + "...", GOLD));
            }
         } else {
            this.finish(null, "A fighter left.");
         }
      } else if (this.match != null) {
         Player pa = Bukkit.getPlayer(this.a);
         Player pb = Bukkit.getPlayer(this.b);
         if (pa == null || pb == null || pa.isDead() || pb.isDead()) {
            this.finish(null, "The duel ended: a fighter left.");
         } else if (now >= this.ends) {
            this.finish(null, "The duel reached the five-minute limit: draw.");
         } else {
            for (Player p : new Player[]{pa, pb}) {
               if (!DuelArena.contains(p.getLocation(), false)) {
                  this.move(p, this.arena.start(p.getUniqueId().equals(this.a)));
               }

               if (now < this.starts) {
                  p.sendActionBar(Component.text("Fight in " + Math.max(1L, (this.starts - now + 999L) / 1000L) + "...", GOLD));
               }
            }
         }
      }

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (this.spectators.contains(p.getUniqueId())) {
            if (p.getSpectatorTarget() != null) {
               p.setSpectatorTarget(null);
            }

            if (!DuelArena.contains(p.getLocation(), true)) {
               this.move(p, this.arena.balcony());
            }
         } else if (!this.fighter(p.getUniqueId()) && this.visiting(p)) {
            this.recover(p);
         }
      }
   }

   private boolean save() {
      try {
         this.returns.save();
         return true;
      } catch (IOException var2) {
         warn("Could not save duel returns", var2);
         return false;
      }
   }

   private static void tell(Player p, String text) {
      p.sendMessage(Component.text(text, GOLD));
   }

   private static void warn(String text, Exception ex) {
      Eventyr.get().getLogger().warning(text + ": " + ex.getMessage());
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onDamage(EntityDamageEvent e) {
      if (e.getEntity() instanceof Player p) {
         UUID var8 = p.getUniqueId();
         Entity source = e.getDamageSource().getCausingEntity();
         Duel.Grace previous = this.grace.get(var8);
         if (previous != null && previous.until > System.currentTimeMillis() && source != null) {
            Player by = source instanceof Player pl ? pl : ShadowArmy.owner(source);
            if (by != null && by.getUniqueId().equals(previous.other)) {
               e.setCancelled(true);
               return;
            }
         }

         if (this.visiting(p) && !this.fighter(var8)) {
            e.setCancelled(true);
         } else if (this.fighter(var8)) {
            if (System.currentTimeMillis() < this.starts) {
               e.setCancelled(true);
            } else {
               if (source != null) {
                  Player by = source instanceof Player pl ? pl : ShadowArmy.owner(source);
                  if (this.watcher != null
                     ? this.watcher.fight == null || !this.watcher.fight.owns(source)
                     : by == null || by.equals(p) || !this.fighter(by.getUniqueId())) {
                     e.setCancelled(true);
                     return;
                  }
               }

               if (e.getFinalDamage() >= p.getHealth()) {
                  e.setCancelled(true);
                  this.starts = Long.MAX_VALUE;
                  UUID ended = this.match;
                  dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.Duel").runTask(Eventyr.get(), () -> {
                     if (ended.equals(this.match)) {
                        this.finish(var8, null);
                     }
                  });
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void onDeath(PlayerDeathEvent e) {
      Player p = e.getPlayer();
      if (this.visiting(p)) {
         e.setKeepInventory(true);
         e.setKeepLevel(true);
         e.getDrops().clear();
         e.setDroppedExp(0);
         e.setShouldDropExperience(false);
         if (this.fighter(p.getUniqueId())) {
            this.finish(p.getUniqueId(), null);
         } else {
            this.spectators.remove(p.getUniqueId());
         }
      }
   }

   @EventHandler
   public void onRespawn(PlayerRespawnEvent e) {
      if (this.visiting(e.getPlayer())) {
         Location home = this.returns.pending.get(e.getPlayer().getUniqueId()).location();
         if (home != null) {
            e.setRespawnLocation(home);
         }

         dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.Duel").runTask(Eventyr.get(), () -> this.recover(e.getPlayer()));
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent e) {
      dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.Duel").runTask(Eventyr.get(), () -> this.recover(e.getPlayer()));
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      Player p = e.getPlayer();
      if (this.fighter(p.getUniqueId())) {
         this.finish(p.getUniqueId(), null);
      } else {
         this.spectators.remove(p.getUniqueId());
         this.recover(p);
      }

      Duel.Challenge ch = this.challenges.remove(p.getUniqueId());
      if (ch != null && ch.watcher != null) {
         ch.watcher.ended();
      }

      this.challenges.entrySet().removeIf(c -> c.getValue().from.equals(p.getUniqueId()));
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTeleport(PlayerTeleportEvent e) {
      if (!this.moving.contains(e.getPlayer().getUniqueId())) {
         if (!this.fighter(e.getPlayer().getUniqueId()) || e.getCause() != TeleportCause.PLUGIN || !DuelArena.contains(e.getTo(), false)) {
            if (this.visiting(e.getPlayer()) || DuelArena.owns(e.getTo())) {
               e.setCancelled(true);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onMove(PlayerMoveEvent e) {
      Player p = e.getPlayer();
      if (!this.moving.contains(p.getUniqueId())) {
         if (this.fighter(p.getUniqueId()) || this.spectators.contains(p.getUniqueId())) {
            boolean watching = this.spectators.contains(p.getUniqueId());
            if (!DuelArena.contains(e.getTo(), watching)) {
               e.setTo(
                  DuelArena.contains(e.getFrom(), watching)
                     ? e.getFrom()
                     : (watching ? this.arena.balcony() : this.arena.start(p.getUniqueId().equals(this.a)))
               );
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onMode(PlayerGameModeChangeEvent e) {
      if (!this.fighter(e.getPlayer().getUniqueId())
         || !DuelArena.contains(e.getPlayer().getLocation(), false)
         || !MythicModule.shadowTravelMode(e.getPlayer(), e.getNewGameMode())) {
         if (this.visiting(e.getPlayer()) && !this.moving.contains(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onCamera(PlayerStartSpectatingEntityEvent e) {
      if (this.visiting(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void onSwap(PlayerSwapHandItemsEvent e) {
      if (this.watching(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void onSneak(PlayerToggleSneakEvent e) {
      if (this.watching(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onCommand(PlayerCommandPreprocessEvent e) {
      if (this.visiting(e.getPlayer())) {
         String text = e.getMessage().toLowerCase(Locale.ROOT).trim();
         if (!this.fighter(e.getPlayer().getUniqueId()) || !text.matches("/(?:[a-z0-9_]+:)?(?:shadows|ss)(?:\\s+.*)?")) {
            if (!text.matches("/(?:[a-z0-9_]+:)?duel\\s+leave")) {
               e.setCancelled(true);
               tell(e.getPlayer(), "Use /duel leave to return (fighters forfeit).");
            }
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onDrop(PlayerDropItemEvent e) {
      if (this.visiting(e.getPlayer())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPickup(EntityPickupItemEvent e) {
      if (e.getEntity() instanceof Player p && this.visiting(p)) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBreak(BlockBreakEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPlace(BlockPlaceEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBucket(PlayerBucketEmptyEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onFill(PlayerBucketFillEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onExplode(EntityExplodeEvent e) {
      if (DuelArena.owns(e.getLocation())) {
         e.blockList().clear();
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onBlockExplode(BlockExplodeEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.blockList().clear();
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onChange(EntityChangeBlockEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onFlow(BlockFromToEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onFire(BlockIgniteEvent e) {
      if (DuelArena.owns(e.getBlock().getLocation())) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSpawn(CreatureSpawnEvent e) {
      if (DuelArena.owns(e.getLocation()) && e.getSpawnReason() != SpawnReason.CUSTOM) {
         e.setCancelled(true);
      }
   }

   private record Challenge(UUID from, long when, WatcherModule.Session watcher) {
      Challenge(UUID from, long when) {
         this(from, when, null);
      }
   }

   private record Grace(UUID other, long until) {
   }
}
