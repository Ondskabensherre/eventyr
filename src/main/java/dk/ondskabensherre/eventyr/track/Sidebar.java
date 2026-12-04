package dk.ondskabensherre.eventyr.track;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.RenderType;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A player's personal scoreboard that shows the goal in the sidebar. It is a faithful copy of the MAIN scoreboard
 * otherwise: every team (name, entries, colour, prefix/suffix, options, friendly fire) and the objectives in the tab
 * list and below-name slots are mirrored and kept in sync, so nametag colours, tab list and team behaviour look
 * exactly as before. Gameplay never reads this board: Eventyr and the server keep reading teams from the main one.
 */
final class Sidebar {

    static final String OBJECTIVE = "eventyr_track";
    private static final DisplaySlot[] MIRRORED = {DisplaySlot.PLAYER_LIST, DisplaySlot.BELOW_NAME};

    final Scoreboard board;
    private final Objective side;
    private Component title = Component.empty();
    private final List<Component> shown = new ArrayList<>();

    private Sidebar(Scoreboard board) {
        this.board = board;
        side = board.registerNewObjective(OBJECTIVE, Criteria.DUMMY, Component.empty(), RenderType.INTEGER);
        side.numberFormat(NumberFormat.blank());
        side.setDisplaySlot(DisplaySlot.SIDEBAR);
    }

    static Scoreboard main() {
        return Bukkit.getScoreboardManager().getMainScoreboard();
    }

    /** Puts a fresh personal board on the player; null if the player shows another plugin's board (left alone). */
    static Sidebar attach(Player p) {
        if (p.getScoreboard() != main()) return null;
        Sidebar s = new Sidebar(Bukkit.getScoreboardManager().getNewScoreboard());
        s.sync();
        p.setScoreboard(s.board);
        return s;
    }

    /** Gives the player the main scoreboard back, if this board is still the one shown. */
    void detach(Player p) {
        if (p.isOnline() && p.getScoreboard() == board) p.setScoreboard(main());
    }

    boolean shownTo(Player p) {
        return p.getScoreboard() == board;
    }

    // ------------------------------------------------------------------ the sidebar

    void show(Component newTitle, List<Component> lines) {
        if (!newTitle.equals(title)) {
            side.displayName(newTitle);
            title = newTitle;
        }
        int n = Math.min(lines.size(), 15);
        for (int i = 0; i < n; i++) {
            String entry = entry(i);
            Score score = side.getScore(entry);
            if (!score.isScoreSet() || score.getScore() != n - i) score.setScore(n - i);
            if (i >= shown.size() || !lines.get(i).equals(shown.get(i))) score.customName(lines.get(i));
        }
        for (int i = n; i < shown.size(); i++) board.resetScores(entry(i));
        shown.clear();
        shown.addAll(lines.subList(0, n));
    }

    /** Invisible, unique score holders; never a player name, so no team prefix ever lands on a line. */
    private static String entry(int i) {
        return "§" + Integer.toHexString(i) + "§r";
    }

    // ------------------------------------------------------------------ mirroring the main scoreboard

    /** Copies teams and the tab list / below-name objectives from the main scoreboard; only changes are sent. */
    void sync() {
        Scoreboard main = main();
        Set<String> names = new HashSet<>();
        for (Team src : main.getTeams()) {
            names.add(src.getName());
            Team dst = board.getTeam(src.getName());
            if (dst == null) dst = board.registerNewTeam(src.getName());
            copy(src, dst);
        }
        for (Team t : List.copyOf(board.getTeams())) if (!names.contains(t.getName())) t.unregister();
        for (DisplaySlot slot : MIRRORED) mirror(main, slot);
    }

    private static void copy(Team src, Team dst) {
        if (!Objects.equals(src.displayName(), dst.displayName())) dst.displayName(src.displayName());
        if (!Objects.equals(src.prefix(), dst.prefix())) dst.prefix(src.prefix());
        if (!Objects.equals(src.suffix(), dst.suffix())) dst.suffix(src.suffix());
        if (src.hasColor() && (!dst.hasColor() || !Objects.equals(src.color(), dst.color()))) {
            dst.color(NamedTextColor.nearestTo(src.color()));
        }
        if (src.allowFriendlyFire() != dst.allowFriendlyFire()) dst.setAllowFriendlyFire(src.allowFriendlyFire());
        if (src.canSeeFriendlyInvisibles() != dst.canSeeFriendlyInvisibles()) dst.setCanSeeFriendlyInvisibles(src.canSeeFriendlyInvisibles());
        for (Team.Option o : Team.Option.values()) {
            if (src.getOption(o) != dst.getOption(o)) dst.setOption(o, src.getOption(o));
        }
        Set<String> want = src.getEntries();
        Set<String> have = dst.getEntries();
        List<String> add = new ArrayList<>();
        for (String e : want) if (!have.contains(e)) add.add(e);
        List<String> remove = new ArrayList<>();
        for (String e : have) if (!want.contains(e)) remove.add(e);
        if (!remove.isEmpty()) dst.removeEntries(remove);
        if (!add.isEmpty()) dst.addEntries(add);
    }

    private void mirror(Scoreboard main, DisplaySlot slot) {
        Objective src = main.getObjective(slot);
        Objective dst = board.getObjective(slot);
        if (src == null || src.getName().equals(OBJECTIVE)) {
            if (dst != null && dst != side) dst.unregister();
            return;
        }
        if (dst != null && !dst.getName().equals(src.getName())) {
            dst.unregister();
            dst = null;
        }
        if (dst == null) {
            dst = board.getObjective(src.getName());
            if (dst == null) dst = board.registerNewObjective(src.getName(), Criteria.DUMMY, src.displayName(), src.getRenderType());
            dst.setDisplaySlot(slot);
        }
        if (!Objects.equals(src.displayName(), dst.displayName())) dst.displayName(src.displayName());
        if (src.getRenderType() != dst.getRenderType()) dst.setRenderType(src.getRenderType());
        if (!Objects.equals(src.numberFormat(), dst.numberFormat())) dst.numberFormat(src.numberFormat());
        for (Player online : Bukkit.getOnlinePlayers()) {
            Score from = src.getScore(online.getName());
            Score to = dst.getScore(online.getName());
            if (!from.isScoreSet()) {
                if (to.isScoreSet()) to.resetScore();
            } else if (!to.isScoreSet() || to.getScore() != from.getScore()) {
                to.setScore(from.getScore());
            }
        }
    }
}
