package dk.ondskabensherre.eventyr.command;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.corpse.CorpseModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * /eventyr selftest (console/RCON friendly): (a) builds every item and material, (b) fires every library ability and
 * signature once from a still zombie at world spawn against still zombie targets, one per tick, (c) removes everything
 * the test spawned 10 s later, (d) prints one grep-able "EVENTYR-SELFTEST" summary, one line per thrown id and the
 * corpse round-trip check.
 */
final class SelfTest {

    private static final double AREA = 48;

    private final CommandSender sender;
    private final Runnable done;
    private final Logger log = Eventyr.get().getLogger();
    private final List<TestAbilities.Case> cases = TestAbilities.cases();
    private final List<String> threwIds = new ArrayList<>();
    private final Set<UUID> before = new HashSet<>();
    private final List<Chunk> tickets = new ArrayList<>();
    private TestAbilities.LogTap tap;
    private BukkitTask task;
    private Location center;
    private Zombie caster;
    private final Zombie[] targets = new Zombie[4];
    private int itemsOk, itemsTotal, ran, declined, threw, index, wait;

    SelfTest(CommandSender sender, Runnable done) {
        this.sender = sender;
        this.done = done;
    }

    void start() {
        items();
        World w = Bukkit.getWorlds().getFirst();
        Location spawn = w.getSpawnLocation();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Chunk c = w.getChunkAt((spawn.getBlockX() >> 4) + dx, (spawn.getBlockZ() >> 4) + dz);
                if (c.addPluginChunkTicket(Eventyr.get())) tickets.add(c);
            }
        }
        center = w.getHighestBlockAt(spawn).getLocation().add(0.5, 1, 0.5);
        for (Entity e : w.getNearbyEntities(center, AREA, AREA, AREA)) before.add(e.getUniqueId());
        tap = new TestAbilities.LogTap().install();
        say("Self-test: " + itemsOk + "/" + itemsTotal + " items built; firing " + cases.size() + " abilities...");
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.command.SelfTest").runTaskTimer(Eventyr.get(), this::tick, 5L, 1L);
    }

    /** (a) every item and material builds and carries an item model. */
    private void items() {
        ItemModule im = ItemModule.get();
        var content = Eventyr.get().content();
        List<String> ids = new ArrayList<>(content.items.keySet());
        ids.addAll(content.materials.keySet());
        itemsTotal = ids.size();
        for (String id : ids) {
            ItemStack s;
            try {
                s = im == null ? null : im.template(id, 1);
            } catch (RuntimeException e) {
                log.warning("EVENTYR-SELFTEST item " + id + " threw " + e);
                continue;
            }
            if (s != null && s.getData(DataComponentTypes.ITEM_MODEL) != null) itemsOk++;
            else log.warning("EVENTYR-SELFTEST item " + id + (s == null ? " was not built" : " has no item_model"));
        }
    }

    private void tick() {
        if (index < cases.size()) {
            fireNext();
            return;
        }
        if (++wait < 200) return;
        finish();
    }

    /** (b) one ability per tick so effects and late exceptions stay attributable. */
    private void fireNext() {
        TestAbilities.Case c = cases.get(index++);
        AbilityModule am = AbilityModule.get();
        if (am == null) return;
        if (caster == null || !caster.isValid()) caster = TestAbilities.dummy(center, 200);
        for (int i = 0; i < targets.length; i++) {
            if (targets[i] == null || !targets[i].isValid() || targets[i].isDead()) {
                double a = Math.PI / 2 * i;
                targets[i] = TestAbilities.dummy(center.clone().add(Math.sin(a) * 3, 0, 3 + Math.cos(a)), 200);
            }
        }
        caster.teleport(center.clone().setDirection(targets[0].getLocation().toVector().subtract(center.toVector())));
        am.resetCooldowns(caster);
        int errorsBefore = tap.caught.size();
        tap.current = c.id();
        boolean ok;
        try {
            ok = am.fire(caster, c.ref(), c.ref().trigger, null, null, targets[index % targets.length], null, null);
        } catch (Throwable t) {
            ok = false;
            tap.caught.add(c.id() + " | " + t);
        }
        if (tap.caught.size() > errorsBefore) {
            threw++;
            threwIds.add(c.id());
        } else if (ok) {
            ran++;
        } else {
            declined++;
        }
    }

    /** (c) cleanup and (d) the report. */
    private void finish() {
        task.cancel();
        tap.uninstall();
        int removed = 0;
        for (Entity e : center.getWorld().getNearbyEntities(center, AREA, AREA, AREA)) {
            if (e instanceof org.bukkit.entity.Player || before.contains(e.getUniqueId())) continue;
            e.remove();
            removed++;
        }
        for (Chunk c : tickets) c.removePluginChunkTicket(Eventyr.get());
        // exceptions from tasks that ran after an ability fired count against the ability that was current
        Set<String> late = new HashSet<>();
        for (String line : tap.caught) late.add(line.substring(0, line.indexOf(" | ")));
        for (String id : late) if (!threwIds.contains(id)) { threwIds.add(id); threw++; }
        int missing = TestAbilities.missing().size();
        String summary = "EVENTYR-SELFTEST items ok " + itemsOk + "/" + itemsTotal + ", abilities ran " + ran + ", declined "
                + declined + ", threw " + threw + ", missing " + missing;
        say(summary);
        for (String line : tap.caught) say("EVENTYR-SELFTEST threw " + line);
        for (String id : TestAbilities.missing()) log.info("EVENTYR-SELFTEST missing " + id);
        List<String> corpse = CorpseModule.selfTest();
        say(corpse.isEmpty() ? "EVENTYR-SELFTEST corpse ok" : "EVENTYR-SELFTEST corpse FAILED: " + String.join("; ", corpse));
        say("EVENTYR-SELFTEST cleanup removed " + removed + " entities");
        done.run();
    }

    void cancel() {
        if (task != null) task.cancel();
        if (tap != null) tap.uninstall();
        for (Entity e : center == null ? List.<Entity>of() : center.getWorld().getNearbyEntities(center, AREA, AREA, AREA)) {
            if (TestAbilities.isDummy(e)) e.remove();
        }
        for (Chunk c : tickets) c.removePluginChunkTicket(Eventyr.get());
    }

    private void say(String line) {
        log.info(line);
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender)) {
            sender.sendMessage(Component.text(line, line.contains("FAILED") || line.contains(" threw ") ? NamedTextColor.RED : NamedTextColor.GRAY));
        }
    }
}
