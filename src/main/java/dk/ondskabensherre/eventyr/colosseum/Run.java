package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * One Colosseum run: countdown, waves, breathers with the continue / claim choice, rewards, deaths and the end.
 * Ticks every 2 ticks while it lives; per-enemy maintenance runs only over this run's own enemies.
 */
final class Run {

    static final NamespacedKey IN_RUN = Keys.key("colosseum_run");
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor SAND = TextColor.color(0xE8D3A0);
    private static final TextColor RED = TextColor.color(0xFF5A4D);

    enum State { COUNTDOWN, FIGHT, BREATHER, ENDED }

    static final class Fighter {
        final UUID id;
        final String name;
        final Pot pot = new Pot();
        final BossBar bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        double waveDamage;
        boolean continued;
        /** Sneak-to-claim only counts after the fighter let go of sneak once (no accidental claims from combat sneaking). */
        boolean sneakArmed;
        int sneak;
        /** Task 67: run score, telegraphed hits this wave, waves in a row without one ("Untouchable"). */
        int score, streak, roarRolls;
        boolean hitThisWave;
        final Map<String, Long> hitStamps = new HashMap<>();

        Fighter(Player p) {
            this.id = p.getUniqueId();
            this.name = p.getName();
        }
    }

    private record Pending(Waves.Spec spec, Location at, long due, long start) {}

    final ColosseumModule mod;
    final ArenaShape shape;
    final String id = UUID.randomUUID().toString();
    private boolean tainted;
    final Map<UUID, Fighter> fighters = new LinkedHashMap<>();
    final Map<UUID, Waves.Enemy> enemies = new HashMap<>();
    private final List<String> roster = new ArrayList<>();
    private final Deque<Waves.Spec> queue = new ArrayDeque<>();
    private final List<Pending> pending = new ArrayList<>();
    private final BossBar waveBar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
    private final Random rnd = new Random();
    private BukkitTask task;
    State state = State.COUNTDOWN;
    int wave;
    private int bestCleared, waveTotal, partySize, requeues;
    private long t, stateStart, lastSpawn;
    private String bossName;
    private LivingEntity bossEntity;
    ColosseumDef.Modifier modifier;
    /** Task 67: this wave's set piece, the champions' kits, the crowd's cheer meter. */
    SetPieces.Active setPiece;
    final Champions champs = new Champions(this);
    private final BossBar cheerBar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_20);
    private double cheer;
    private long lastKill = -9999;
    private ColosseumDef.Champion waveChampion;
    private long championSpawn = -1;
    private String waveChampionId;

    Run(ColosseumModule mod, ArenaShape shape) {
        this.mod = mod;
        this.shape = shape;
    }

    // ------------------------------------------------------------------ lifecycle

    private java.util.function.BooleanSupplier paidStart;
    private Runnable paidCancelled;
    void paidStart(int firstWave, java.util.function.BooleanSupplier receipt,Runnable cancelled) {
        if(state!=State.COUNTDOWN || !fighters.isEmpty())throw new IllegalStateException("Admission already started");
        wave=firstWave-1;paidStart=receipt;paidCancelled=cancelled;
    }

    void start(List<Player> party) {
        for (Player p : party) {
            Fighter f = new Fighter(p);
            fighters.put(p.getUniqueId(), f);
            roster.add(p.getName());
            p.getPersistentDataContainer().set(IN_RUN, PersistentDataType.STRING, id);
            p.showBossBar(waveBar);
            p.showBossBar(f.bar);
            p.showBossBar(cheerBar);
            mod.music(p, mod.def().music.start);
        }
        mod.store.domeDirty = true;
        mod.store.save();
        mod.builder.hold();
        mod.builder.dome(true, () -> { });
        mod.builder.set(shape.brazierBlock(), shape.brazier(true));
        state = State.COUNTDOWN;
        stateStart = 0;
        waveBar.name(Component.text("The Herald calls the games", GOLD));
        CFx.sound(shape.center(), Sound.EVENT_RAID_HORN, 3f, 1f);
        Component names = Component.text(String.join(", ", roster), NamedTextColor.WHITE);
        Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(names).append(Component.text(" entered the arena.", SAND)));
        herald(mod.def().herald.start);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.colosseum.Run").runTaskTimer(Eventyr.get(), this::tick, 2L, 2L);
    }

    private void tick() {
        t += 2;
        try {
            switch (state) {
                case COUNTDOWN -> countdown();
                case FIGHT -> fight();
                case BREATHER -> breather();
                case ENDED -> { }
            }
            if (state != State.ENDED && t % 10 == 0) checkFighters();
            if (state != State.ENDED && t % 20 == 0) {
                mod.kickOutsiders(this);
                updateBars();
            }
        } catch (Throwable ex) {
            Eventyr.get().getLogger().log(java.util.logging.Level.WARNING, "Colosseum run tick failed", ex);
        }
    }

    private void countdown() {
        int total = mod.def().party.countdown_seconds * 20;
        long left = total - (t - stateStart);
        if (left % 20 == 0 && left > 0) {
            int s = (int) (left / 20);
            for (Player p : players()) {
                p.showTitle(Title.title(Component.text(String.valueOf(s), GOLD).decorate(TextDecoration.BOLD),
                        Component.text("The Herald raises his horn...", SAND), times(0, 22, 4)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, s <= 3 ? 1.6f : 1.0f);
            }
        }
        if (left <= 0) {
            if(paidStart!=null) {
                // A refunded/failed debit may never produce a paid wave.
                if(!paidStart.getAsBoolean()){shutdown();mod.runEnded(this);return;}
                paidStart=null;paidCancelled=null;
            }
            nextWave();
        }
    }

    private void nextWave() {
        wave++;
        partySize = Math.max(1, fighters.size());
        ColosseumDef def = mod.def();
        if (wave==1 || wave%10==0) {
            var pool=Pot.bracket(def.rewards,wave);
            for (Player p:players()) {
                p.sendMessage(Component.text("Pool "+(RewardMath.pool(wave)+1)+" unlocked: "+(pool==null ? "Spoils" : pool.name)
                        +" · waves "+RewardMath.poolStart(wave)+"–"+(RewardMath.pool(wave)*10+9),GOLD));
                p.playSound(p.getLocation(),Sound.BLOCK_END_PORTAL_SPAWN,.5f,1.6f);
            }
        }
        queue.clear();
        champs.clear();
        ColosseumDef.SetPiece sp = SetPieces.forWave(def, wave);
        setPiece = sp == null ? null : new SetPieces.Active(sp, this, t);
        waveChampion = def.championAt(wave);
        waveChampionId = null;
        championSpawn = -1;
        // set-piece waves replace the random arena condition; the Crowd Vote picks one after the vote
        modifier = sp != null ? null : mod.waves.modifier(def, wave);
        if (sp == null || !sp.id.equals("crowd_vote")) fillQueue(def);
        waveTotal = queue.size();
        requeues = 0;
        bossEntity = null;
        bossName = null;
        for (Fighter f : fighters.values()) { f.waveDamage = 0; f.continued = false; f.sneak = 0; f.sneakArmed = false; f.hitThisWave = false; f.hitStamps.clear(); }
        boolean boss = waveChampion != null || Waves.bossWave(def, wave), mini = waveChampion == null && Waves.miniWave(def, wave);
        Component sub = waveChampion != null ? Component.text(waveChampion.name + " enters the arena", RED)
                : boss ? Component.text("A champion of old descends", RED)
                : mini ? Component.text("A mini-boss enters the ring", TextColor.color(0xFF9A3D))
                : Component.text(waveTotal + " foes", SAND);
        if (sp != null) {
            TextColor sc = TextColor.color(CFx.color(sp.color, Color.ORANGE).asRGB());
            sub = Component.text(sp.name, sc).decorate(TextDecoration.BOLD).append(Component.text("  ")).append(sub);
        }
        if (modifier != null) {
            TextColor mc = TextColor.color(CFx.color(modifier.color, Color.WHITE).asRGB());
            sub = Component.text(modifier.name, mc).decorate(TextDecoration.BOLD).append(Component.text("  ")).append(sub);
            Component line = Component.text("Arena condition: ", SAND).append(Component.text(modifier.name, mc).decorate(TextDecoration.BOLD))
                    .append(Component.text(" - " + modifier.text, NamedTextColor.GRAY));
            for (Player p : players()) p.sendMessage(line);
        }
        herald(boss ? def.herald.boss : def.herald.wave);
        for (Player p : players()) {
            p.showTitle(Title.title(Component.text("Wave " + wave, GOLD).decorate(TextDecoration.BOLD), sub, times(5, 40, 10)));
            p.playSound(p.getLocation(), boss ? Sound.ENTITY_WITHER_SPAWN : Sound.EVENT_RAID_HORN, boss ? 0.6f : 1.2f, 1f);
            if (wave == def.music.high_wave) mod.music(p, def.music.high_waves);
        }
        mod.fixtures.setBrazierText(Component.text("Wave " + wave, GOLD));
        state = State.FIGHT;
        stateStart = t;
        lastSpawn = t + (boss ? 40 : 16); // let the wave title read before the first sigil lights up
        if (setPiece != null) setPiece.begin(players());
    }

    private void fillQueue(ColosseumDef def) {
        if (waveChampion != null) queue.addAll(mod.waves.planChampion(def, wave, partySize, modifier, waveChampion.id, waveChampion.num("adds_share", 0.35)));
        else queue.addAll(mod.waves.plan(def, wave, partySize, modifier));
    }

    long t() {
        return t;
    }

    // ------------------------------------------------------------------ fight

    private void fight() {
        ColosseumDef def = mod.def();
        if (setPiece != null && setPiece.voting) {
            if (setPiece.holding(t)) {
                long left = (setPiece.voteTicks() - (t - setPiece.start)) / 20;
                if (t % 10 == 0) for (Player p : players()) ActionBar.hud(p, Component.text("The crowd votes... " + left + "s  (click an option in chat)", GOLD));
                return;
            }
            modifier = setPiece.tally();
            if (modifier != null) {
                TextColor mc = TextColor.color(CFx.color(modifier.color, Color.WHITE).asRGB());
                for (Player p : players()) {
                    p.showTitle(Title.title(Component.text("The crowd chose", SAND), Component.text(modifier.name, mc).decorate(TextDecoration.BOLD), times(5, 40, 10)));
                    p.sendMessage(Component.text("The crowd chose ", SAND).append(Component.text(modifier.name, mc).decorate(TextDecoration.BOLD))
                            .append(Component.text(" - " + modifier.text, NamedTextColor.GRAY)));
                }
                CFx.sound(shape.center(), Sound.ENTITY_PILLAGER_CELEBRATE, 3f, 0.8f);
            }
            fillQueue(def);
            waveTotal = queue.size();
            stateStart = t; // hazards of the chosen twist start now
            lastSpawn = t;
        }
        int maxAlive = def.waves.max_alive + ColosseumDef.bySize(def.waves.party_alive_bonus, partySize);
        if (!queue.isEmpty() && t - lastSpawn >= 4 && enemies.size() + pending.size() < maxAlive) {
            Waves.Spec spec = queue.pollFirst();
            boolean big = spec.kind() == Waves.Kind.BOSS || spec.kind() == Waves.Kind.MINIBOSS || spec.kind() == Waves.Kind.NAMED;
            Location at = big ? bossSpot() : sigilSpot();
            int ticks = big ? def.timers.boss_telegraph_ticks : def.timers.spawn_telegraph_ticks;
            pending.add(new Pending(spec, at, t + ticks, t));
            lastSpawn = t;
            CFx.sound(at, big ? Sound.ENTITY_WITHER_SPAWN : Sound.ENTITY_EVOKER_PREPARE_SUMMON, big ? 0.8f : 0.6f, big ? 0.7f : 1.2f);
            if (big) {
                ColosseumDef.Champion ch = spec.kind() == Waves.Kind.NAMED ? def.champion(spec.id()) : null;
                bossName = ch != null ? ch.name : mod.waves.name(spec.id());
                TextColor cc = ch != null ? TextColor.color(CFx.color(ch.color, Color.RED).asRGB()) : RED;
                Component title = Component.text(bossName, cc).decorate(TextDecoration.BOLD);
                String sub = ch != null ? ch.title : mod.waves.title(spec.id());
                for (Player p : players()) p.showTitle(Title.title(title, Component.text(sub, SAND), times(5, 60, 10)));
                if (ch != null) {
                    herald(ch.intro);
                    CFx.sound(shape.center(), Sound.EVENT_RAID_HORN, 3f, 0.7f);
                    for (Player p : players()) mod.music(p, wave >= def.music.high_wave ? def.music.high_waves : def.music.start);
                }
            }
        }
        for (Iterator<Pending> it = pending.iterator(); it.hasNext(); ) {
            Pending pd = it.next();
            telegraph(pd);
            if (t >= pd.due()) {
                it.remove();
                spawnNow(pd.spec(), pd.at());
            }
        }
        if (t % 10 == 0) for (Waves.Enemy en : List.copyOf(enemies.values())) if (en.e.isValid()) Affixes.tick(en, players(), shape, t);
        if (t % 20 == 0) maintainEnemies();
        hazards();
        if (setPiece != null) setPiece.tick(t);
        champs.tick(t);
        if (t % 20 == 0 && cheer > 0) cheer = Math.max(0, cheer - def.cheer.decay_per_second);
        if (queue.isEmpty() && pending.isEmpty() && enemies.isEmpty()) waveCleared();
    }

    /** Arena conditions that act during the wave: spear rain, burning sand, the crowd's favour. */
    private void hazards() {
        if (modifier == null) return;
        long since = t - stateStart;
        switch (modifier.id) {
            case "rain_of_spears" -> {
                if (since < 60 || since % Math.max(20, (long) modifier.num("interval", 80)) != 0) return;
                List<Player> ps = players();
                int strikes = (int) modifier.num("strikes", 3);
                for (int i = 0; i < strikes && !ps.isEmpty(); i++) {
                    Location at = i < ps.size() ? ps.get(rnd.nextInt(ps.size())).getLocation() : shape.randomFloor(28);
                    at.add(rnd.nextDouble() * 2 - 1, 0, rnd.nextDouble() * 2 - 1);
                    at.setY(shape.floor + 1);
                    strike(at, modifier.num("radius", 1.6), modifier.num("damage", 6) * Waves.damage(mod.def(), wave),
                            (int) modifier.num("telegraph", 24), Color.fromRGB(0xFFC94A), false);
                }
            }
            case "burning_sands" -> {
                if (since < 60 || since % Math.max(20, (long) modifier.num("interval", 100)) != 0) return;
                Location at = shape.randomFloor(27);
                List<Player> ps = players();
                if (!ps.isEmpty() && rnd.nextBoolean()) { at = ps.get(rnd.nextInt(ps.size())).getLocation(); at.setY(shape.floor + 1); }
                strike(at, modifier.num("radius", 5), modifier.num("damage", 5) * Waves.damage(mod.def(), wave),
                        (int) modifier.num("telegraph", 30), Color.fromRGB(0xFF6A1A), true);
            }
            case "crowds_favor" -> {
                if (since % 40 == 0) for (Player p : players()) CFx.effect(p, org.bukkit.potion.PotionEffectType.REGENERATION, 60, (int) modifier.num("amplifier", 0));
            }
            default -> { }
        }
    }

    /** A telegraphed ring on the floor that hits fighters standing in it when it lands. */
    private void strike(Location at, double radius, double damage, int tele, Color color, boolean fire) {
        Location g = at.clone().add(0, 0.12, 0);
        CFx.sound(g, fire ? Sound.ITEM_FIRECHARGE_USE : Sound.ENTITY_ARROW_SHOOT, 0.6f, fire ? 0.6f : 0.5f);
        CFx.loop(0, 2, k -> {
            if (state != State.FIGHT) return false;
            if (k * 2 < tele) {
                CFx.ring(g, radius, (int) Math.min(28, 8 + radius * 4), color, 1.2f);
                if (fire && k % 3 == 0) CFx.p(g.clone().add(0, 0.2, 0), Particle.FLAME, 6, radius * 0.4, 0.05, radius * 0.4, 0.01);
                if (!fire && k * 2 >= tele - 8) CFx.p(g.clone().add(0, 6 - (tele - k * 2) * 0.6, 0), Particle.END_ROD, 2, 0.05, 0.01);
                return true;
            }
            if (fire) {
                CFx.p(g.clone().add(0, 0.5, 0), Particle.FLAME, 60, radius * 0.45, 0.4, radius * 0.45, 0.04);
                CFx.p(g.clone().add(0, 0.5, 0), Particle.LAVA, 8, radius * 0.4, 0.1, radius * 0.4, 0);
                CFx.sound(g, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.6f);
            } else {
                CFx.p(g.clone().add(0, 0.3, 0), Particle.CRIT, 25, radius * 0.4, 0.2, 0.3);
                CFx.p(g, Particle.BLOCK, 20, radius * 0.4, 0.1, radius * 0.4, 0.1, Material.SMOOTH_SANDSTONE.createBlockData());
                CFx.sound(g, Sound.ITEM_TRIDENT_HIT_GROUND, 1.2f, 0.8f);
            }
            for (Player p : players()) {
                if (p.getLocation().distanceSquared(g) > radius * radius) continue;
                hurt(p, damage, g, true, fire);
                if (fire) p.setFireTicks(Math.max(p.getFireTicks(), (int) (modifier == null ? 60 : modifier.num("fire", 3) * 20)));
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ task 67 helpers (champions, set pieces)

    void strikeAt(Location at, double radius, double damage, int tele, Color color, boolean fire) {
        strike(at, radius, damage, tele, color, fire);
    }

    void hurt(Player p, double damage, Location from, boolean telegraphed) {
        hurt(p, damage, from, telegraphed, false);
    }

    /** Arena damage that bypasses the enemy damage scaling; a telegraphed hit breaks the fighter's Untouchable streak. */
    void hurt(Player p, double damage, Location from, boolean telegraphed, boolean fire) {
        if (p.isDead() || !fighters.containsKey(p.getUniqueId())) return;
        DamageSource src = DamageSource.builder(fire ? DamageType.IN_FIRE : DamageType.MOB_ATTACK_NO_AGGRO).withDamageLocation(from).build();
        Affixes.internal = true;
        try { p.damage(damage, src); } finally { Affixes.internal = false; }
        Fighter f = fighters.get(p.getUniqueId());
        if (telegraphed && f != null && !f.hitThisWave) {
            f.hitThisWave = true;
            if (f.streak >= 2) p.sendActionBar(Component.text("Untouchable streak broken (" + f.streak + ")", RED));
        }
    }

    /** True once per (player, key, stamp): lets a sweeping hazard hit each fighter once per pass. */
    boolean hitOnce(Player p, String key, long stamp) {
        Fighter f = fighters.get(p.getUniqueId());
        if (f == null) return false;
        Long old = f.hitStamps.put(key, stamp);
        return old == null || old != stamp;
    }

    void warn(Player p, String text) {
        ActionBar.message(p, Component.text(text, TextColor.color(0xFFB347)), 40);
    }

    void bigTitle(Player p, String title, String sub) {
        p.showTitle(Title.title(Component.text(title, GOLD).decorate(TextDecoration.BOLD), Component.text(sub, SAND), times(5, 45, 10)));
    }

    void heraldLine(String line) {
        herald(List.of(line));
    }

    /** A summoning sigil away from the fighters (champion adds come through the gates). */
    Location gateSpot() {
        return sigilSpot();
    }

    /** Beast Gates: {@code n} beasts of the wave's tier burst out of {@code at} right away. */
    void release(Location at, int n) {
        for (int i = 0; i < n; i++) {
            String m = mod.waves.pickMob(mod.def(), Math.max(1, Waves.tierCap(mod.def(), wave) - 1), Waves.tierCap(mod.def(), wave));
            if (m == null) continue;
            spawnNow(new Waves.Spec(m, Waves.Kind.MOB, 0, 1, 1), at.clone().add(rnd.nextDouble() - 0.5, 0, rnd.nextDouble() - 0.5));
            waveTotal++;
        }
    }

    /** Emperor Aurelion's echoes: a lesser copy of an old champion with its kit. */
    void spawnEcho(ColosseumDef.Champion c, Location at, double share) {
        LivingEntity e = champs.spawn(c, at, partySize, share);
        if (e == null) return;
        Waves.Spec spec = new Waves.Spec(c.id, Waves.Kind.MINION, 0, 1, 1);
        e.getPersistentDataContainer().set(Waves.ENEMY, PersistentDataType.STRING, id);
        e.setRemoveWhenFarAway(false);
        e.setPersistent(false);
        Waves.Enemy en = new Waves.Enemy(e, spec, 1, t);
        enemies.put(e.getUniqueId(), en);
        champs.track(c, en, t, true);
        shape.world.strikeLightningEffect(at);
        waveTotal++;
        retarget(en);
    }

    void focus(UUID enemy, Player p) {
        Waves.Enemy en = enemies.get(enemy);
        if (en != null && en.e instanceof Mob m) m.setTarget(p);
    }

    /** Damage multiplier for a fighter hitting an enemy: duel shield and champion stun. */
    double incomingMult(Waves.Enemy target, Player attacker) {
        double m = champs.incomingMult(target.e.getUniqueId(), t);
        if (setPiece != null) m *= setPiece.duelMult(target.e.getUniqueId(), attacker.getUniqueId());
        return m;
    }

    void vote(Player p, int option) {
        if (setPiece == null || !setPiece.voting || !fighters.containsKey(p.getUniqueId())) {
            p.sendActionBar(Component.text("There is no vote right now.", SAND));
            return;
        }
        setPiece.vote(p, option);
    }

    /** The crowd's cheer meter: stylish kills fill it; at full the crowd roars and everyone earns a bonus. */
    private void cheer(Player killer, Waves.Enemy en) {
        ColosseumDef.Cheer c = mod.def().cheer;
        double add = c.per_kill;
        if (t - lastKill <= c.multikill_window_ticks) add += c.multikill;
        lastKill = t;
        if (en.spec.kind() == Waves.Kind.ELITE || en.spec.kind() == Waves.Kind.CHAMPION) add += c.elite;
        if (en.spec.kind() == Waves.Kind.NAMED || en.spec.kind() == Waves.Kind.BOSS) add += c.champion;
        if (killer != null) {
            if (killer.getHealth() / CFx.maxHealth(killer) < c.low_health_below) add += c.low_health;
            if (!((org.bukkit.entity.Entity) killer).isOnGround() && killer.getFallDistance() > 0.5f) add += c.airborne;
            Fighter f = fighters.get(killer.getUniqueId());
            if (f != null && !tainted) f.score += 10;
        }
        cheer += add;
        if (cheer < c.roar_at) return;
        cheer = 0;
        int laurels = mod.def().laurels.roar;
        for (Fighter f : fighters.values()) { if (tainted) continue; f.pot.tokens += laurels; f.roarRolls += c.roar_bonus_rolls; f.score += 100; }
        for (Player p : players()) {
            p.showTitle(Title.title(Component.text("THE CROWD ROARS!", GOLD).decorate(TextDecoration.BOLD),
                    Component.text("+" + laurels + " Laurel Tokens and +" + c.roar_bonus_rolls + " spoils roll", SAND), times(3, 30, 8)));
        }
        herald(mod.def().herald.roar);
        celebrate(false);
    }

    /** Fireworks of dust over the stands and the crowd cheering. */
    private void celebrate(boolean big) {
        Color[] colors = {Color.fromRGB(0xFFC94A), Color.fromRGB(0xC2183A), Color.fromRGB(0xFFFFFF), Color.fromRGB(0xFF8A1F)};
        int bursts = big ? 8 : 4;
        CFx.loop(0, 3, k -> {
            if (k >= bursts) return false;
            double a = rnd.nextDouble() * Math.PI * 2;
            Location at = new Location(shape.world, shape.cx + 0.5 + Math.cos(a) * 38, shape.floor + 16 + rnd.nextInt(6), shape.cz + 0.5 + Math.sin(a) * 38);
            CFx.p(at, Particle.FIREWORK, 30, 0.2, 0.18);
            CFx.dust(at, colors[k % colors.length], 2.2f, 14, 1.6);
            CFx.sound(at, k % 2 == 0 ? Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST : Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 2.5f, 0.9f + rnd.nextFloat() * 0.3f);
            Location stand = new Location(shape.world, shape.cx + 0.5 + Math.cos(a + 1) * 38, shape.floor + 8, shape.cz + 0.5 + Math.sin(a + 1) * 38);
            CFx.sound(stand, k % 2 == 0 ? Sound.ENTITY_PILLAGER_CELEBRATE : Sound.ENTITY_VINDICATOR_CELEBRATE, 2f, 0.8f + rnd.nextFloat() * 0.5f);
            return true;
        });
    }

    /** The Herald calls out a random line to everyone at the arena. */
    void herald(List<String> lines) {
        if (lines == null || lines.isEmpty()) return;
        Component msg = Component.text("The Herald: ", GOLD).decorate(TextDecoration.BOLD)
                .append(Component.text("\"" + lines.get(rnd.nextInt(lines.size())) + "\"", SAND).decoration(TextDecoration.BOLD, false).decorate(TextDecoration.ITALIC));
        for (Player p : shape.center().getNearbyPlayers(ArenaShape.ISLAND_R + 10, 50)) p.sendMessage(msg);
        CFx.sound(shape.center().add(0, 4, 0), Sound.ENTITY_EVOKER_CELEBRATE, 1.5f, 0.6f);
    }

    private void telegraph(Pending pd) {
        boolean big = pd.spec().kind() == Waves.Kind.BOSS || pd.spec().kind() == Waves.Kind.MINIBOSS || pd.spec().kind() == Waves.Kind.NAMED;
        boolean elite = pd.spec().kind() == Waves.Kind.ELITE || pd.spec().kind() == Waves.Kind.CHAMPION;
        double frac = (double) (t - pd.start()) / Math.max(1, pd.due() - pd.start());
        Location g = pd.at().clone().add(0, 0.12, 0);
        Color c = big ? Color.fromRGB(0x9B30FF) : elite ? Color.fromRGB(0xFFC94A) : Color.fromRGB(0xE0402B);
        double r = big ? 3.2 * (1 - frac) + 0.6 : 1.2 * (1 - frac) + 0.3;
        CFx.ring(g, r, big ? 22 : 10, c, big ? 1.6f : 1.1f);
        if (t % 4 == 0) CFx.p(g.clone().add(0, 0.6 + frac * 1.2, 0), big ? Particle.SOUL_FIRE_FLAME : Particle.FLAME, big ? 6 : 2, 0.25, 0.6, 0.25, 0.01);
        if (big && t % 10 == 0) CFx.sound(g, Sound.BLOCK_BEACON_POWER_SELECT, 1f, 0.5f + (float) frac);
    }

    private void spawnNow(Waves.Spec spec, Location at) {
        ColosseumDef def = mod.def();
        if (spec.kind() == Waves.Kind.NAMED) {
            ColosseumDef.Champion c = def.champion(spec.id());
            LivingEntity ce = c == null ? null : champs.spawn(c, at, partySize, 1);
            if (ce == null) return;
            ce.getPersistentDataContainer().set(Waves.ENEMY, PersistentDataType.STRING, id);
            ce.setRemoveWhenFarAway(false);
            ce.setPersistent(false);
            Waves.Enemy en = new Waves.Enemy(ce, spec, 1, t);
            enemies.put(ce.getUniqueId(), en);
            champs.track(c, en, t, false);
            bossEntity = ce;
            championSpawn = t;
            waveChampionId = c.id;
            if (setPiece != null && setPiece.def.id.equals("duel")) setPiece.duelChampion = ce.getUniqueId();
            retarget(en);
            shape.world.strikeLightningEffect(at);
            CFx.p(at.clone().add(0, 1, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
            CFx.sound(at, Sound.BLOCK_TRIAL_SPAWNER_SPAWN_MOB, 1f, 0.6f);
            return;
        }
        LivingEntity e = mod.waves.spawn(def, spec, at, wave, partySize, id);
        if (e == null) return;
        boolean boss = spec.kind() == Waves.Kind.BOSS || spec.kind() == Waves.Kind.MINIBOSS;
        double dmg = Waves.damage(def, wave);
        if (modifier != null && modifier.id.equals("blood_games")) dmg *= 1 + modifier.num("damage", 0.15);
        if (modifier != null && modifier.id.equals("frenzy")) Waves.multiply(e, Attribute.MOVEMENT_SPEED, 1 + modifier.num("speed", 0.2));
        Waves.Enemy en = new Waves.Enemy(e, spec, boss ? Math.pow(dmg, 0.8) : dmg, t);
        if (spec.affixes() > 0) en.affixes.addAll(Affixes.roll(def, wave, spec.affixes(), boss, rnd));
        Affixes.apply(en);
        enemies.put(e.getUniqueId(), en);
        if (boss && spec.kind() == Waves.Kind.BOSS) bossEntity = e;
        if (boss && bossEntity == null) bossEntity = e;
        retarget(en);
        if (boss) {
            shape.world.strikeLightningEffect(at);
            CFx.p(at.clone().add(0, 1, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
        }
        CFx.p(at.clone().add(0, 1, 0), Particle.LARGE_SMOKE, boss ? 30 : 8, 0.3, 0.02);
        CFx.sound(at, Sound.BLOCK_TRIAL_SPAWNER_SPAWN_MOB, 1f, boss ? 0.6f : 1f);
    }

    /** A hostile summoned inside the arena by an enemy ability (minions, slime splits): it must be killed too. */
    void adopt(LivingEntity e) {
        if (enemies.containsKey(e.getUniqueId())) return;
        if (enemies.size() >= 60) { e.remove(); return; }
        String mobId = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        Waves.Spec spec = new Waves.Spec(mobId == null ? e.getType().name().toLowerCase(Locale.ROOT) : mobId, Waves.Kind.MINION, 0, 1, 1);
        e.getPersistentDataContainer().set(Waves.ENEMY, PersistentDataType.STRING, id);
        e.setRemoveWhenFarAway(false);
        e.setPersistent(false);
        Waves.multiply(e, Attribute.MAX_HEALTH, Waves.health(mod.def(), wave, partySize));
        e.setHealth(CFx.maxHealth(e));
        Waves.Enemy en = new Waves.Enemy(e, spec, Waves.damage(mod.def(), wave), t);
        enemies.put(e.getUniqueId(), en);
        retarget(en);
    }

    private Location sigilSpot() {
        List<Player> ps = players();
        List<Location> ok = new ArrayList<>();
        Location best = null;
        double bestD = -1;
        for (int i = 0; i < ArenaShape.GATES; i++) {
            Location s = shape.sigil(i);
            double nearest = Double.MAX_VALUE;
            for (Player p : ps) nearest = Math.min(nearest, p.getLocation().distanceSquared(s));
            if (nearest >= 36) ok.add(s);
            if (nearest > bestD) { bestD = nearest; best = s; }
        }
        return ok.isEmpty() ? best : ok.get(rnd.nextInt(ok.size()));
    }

    /** Opposite the party, 12 blocks from the centre. */
    private Location bossSpot() {
        double sx = 0, sz = 0;
        List<Player> ps = players();
        for (Player p : ps) { sx += p.getLocation().getX() - shape.cx - 0.5; sz += p.getLocation().getZ() - shape.cz - 0.5; }
        double a = ps.isEmpty() || (sx == 0 && sz == 0) ? rnd.nextDouble() * Math.PI * 2 : Math.atan2(-sz, -sx);
        return new Location(shape.world, shape.cx + 0.5 + Math.cos(a) * 12, shape.floor + 1, shape.cz + 0.5 + Math.sin(a) * 12);
    }

    private void maintainEnemies() {
        long stuck = mod.def().timers.stuck_seconds * 20L;
        for (Waves.Enemy en : List.copyOf(enemies.values())) {
            LivingEntity e = en.e;
            if (!e.isValid()) {
                if (e.isDead()) continue; // the death event handles it
                enemies.remove(e.getUniqueId());
                if (en.spec.kind() != Waves.Kind.MINION && requeues++ < 40) queue.addFirst(en.spec);
                continue;
            }
            Location l = e.getLocation();
            if (!shape.inInterior(l)) {
                returnToSigil(en);
                continue;
            }
            if (l.distanceSquared(en.lastLoc) > 1) {
                en.lastLoc = l;
                en.lastMoved = t;
            } else if (!en.boss() && t - en.lastMoved > stuck && t - en.lastHurt > stuck && !nearFighter(l, 3)) {
                returnToSigil(en);
            }
            if (Affixes.summonNow(en)) {
                int tier = Math.max(1, mod.waves.tierOf(en.spec.id()) - 1);
                for (int i = 0; i < Affixes.summonCount(en); i++) {
                    String m = mod.waves.pickMob(mod.def(), Math.max(1, tier - 1), tier);
                    if (m != null) pending.add(new Pending(new Waves.Spec(m, Waves.Kind.MOB, 0, 1, 1), sigilSpot(), t + mod.def().timers.spawn_telegraph_ticks, t));
                }
                waveTotal += Affixes.summonCount(en);
            }
            retarget(en);
        }
    }

    private void returnToSigil(Waves.Enemy en) {
        Location to = en.boss() ? bossSpot() : sigilSpot();
        CFx.p(CFx.center(en.e), Particle.PORTAL, 25, 0.4, 0.5);
        en.e.teleport(to);
        CFx.sound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 0.8f);
        en.lastLoc = to;
        en.lastMoved = t;
    }

    private boolean nearFighter(Location l, double r) {
        for (Player p : players()) if (p.getWorld() == l.getWorld() && p.getLocation().distanceSquared(l) < r * r) return true;
        return false;
    }

    void retarget(Waves.Enemy en) {
        if (!(en.e instanceof Mob m)) return;
        if (m.getTarget() instanceof Player cur && fighters.containsKey(cur.getUniqueId()) && !cur.isDead()) return;
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player p : players()) {
            double d = p.getLocation().distanceSquared(m.getLocation());
            if (d < bd) { bd = d; best = p; }
        }
        if (best == null) return;
        m.setTarget(best);
        if (m instanceof Wolf w) w.setAngry(true);
    }

    // ------------------------------------------------------------------ wave end / breather

    private final Pot waveRewards = new Pot();

    private void waveCleared() {
        ColosseumDef def = mod.def();
        bestCleared = wave;
        double total = 0;
        for (Fighter f : fighters.values()) total += f.waveDamage;
        int tier = Waves.tierCap(def, wave);
        boolean boss = Waves.bossWave(def, wave);
        List<Fighter> eligible = new ArrayList<>();
        for (Fighter f: fighters.values()) if(Bukkit.getPlayer(f.id)!=null && RewardMath.contributed(
                f.waveDamage,total,wave,def.rewards.contribution_min,def.rewards.contribution_flat)) eligible.add(f);
        if(!tainted && !eligible.isEmpty()) {
            waveRewards.stacks.clear(); waveRewards.gear.clear(); waveRewards.xp=0;
            int bonus=(modifier==null?0:modifier.bonus_rolls)+(setPiece==null?0:setPiece.def.bonus_rolls)
                    +eligible.stream().mapToInt(f->f.roarRolls).max().orElse(0);
            var events=waveRewards.rollWave(def,wave,tier,eligible.size(),bonus,true,rnd);
            var jackpot=waveRewards.jackpot(def,wave,rnd);
            if(jackpot!=null) events.add(jackpot);
            double[] shares=RewardMath.shares(eligible.stream().mapToDouble(f->f.waveDamage).toArray(),def.rewards.damage_share);
            var owners=Pot.split(waveRewards,eligible.stream().map(f->f.pot).toList(),shares,rnd);
            for(var ev:events) {
                int recipient=ev.item()==null ? 0 : owners.getOrDefault(ev.item(),0);
                Player receiver=Bukkit.getPlayer(eligible.get(recipient).id);
                if(receiver!=null) announce(receiver,ev);
            }
        }
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p == null) continue;
            boolean fought = eligible.contains(f);
            if (!fought) {
                p.sendMessage(Component.text("You did not fight in wave " + wave + " - no spoils this wave.", RED));
            } else if (!tainted) {
                for (Pot.Event ev : f.pot.milestones(def,wave,mod.store.laurels.contains(f.id))) announce(p,ev);
                double[] share=RewardMath.shares(eligible.stream().mapToDouble(x->x.waveDamage).toArray(),def.rewards.damage_share);
                p.sendMessage(Component.text(String.format(java.util.Locale.ROOT,"Wave share: %.1f%% (75%% even + 25%% damage)",share[eligible.indexOf(f)]*100),SAND));
                // Laurel Tokens (task 67)
                ColosseumDef.Laurels lt = def.laurels;
                int tokens = (int) Math.round(Math.min(lt.max_per_wave, lt.per_wave_base + wave / Math.max(1, lt.per_waves))
                        * ColosseumDef.bySize(def.rewards.party_reward_factor, partySize));
                if (setPiece != null) tokens += setPiece.def.laurels;
                if (f.hitThisWave) f.streak = 0;
                else {
                    f.streak++;
                    int bonusT = Math.min(lt.untouchable_cap, f.streak / 2);
                    tokens += bonusT;
                    if (f.streak >= 2) p.sendMessage(Component.text("Untouchable x" + f.streak + ": no telegraphed attack hit you" + (bonusT > 0 ? " (+" + bonusT + " laurels)" : ""), TextColor.color(0x9FE07A)));
                }
                f.pot.tokens += Math.max(1, tokens);
                f.score += wave * 10 + (f.hitThisWave ? 0 : 25);
                if (wave >= lt.emperor_from_wave && rnd.nextDouble() < Math.min(lt.emperor_chance_max, lt.emperor_chance_per_wave * (wave - lt.emperor_from_wave + 1))
                        && Eventyr.get().content().items.get(lt.emperor_item) != null && !f.pot.gear.contains(lt.emperor_item))
                    announce(p, f.pot.addRare(lt.emperor_item, "The Emperor's favour"));
                f.roarRolls = 0;
                if (mod.store.record(f.id, f.name, wave)) p.sendMessage(Component.text("New personal best: wave " + wave + "!", GOLD));
                dk.ondskabensherre.eventyr.trophy.Records.colosseumWave(p, wave);
                dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "wave", wave);
                String adv = def.advancement_events.get(String.valueOf(wave));
                if (adv != null) AdvancementModule.event(p, adv);
                for (ColosseumDef.Title tt : def.titles) {
                    if (tt.wave == wave) Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(Component.text(f.name, NamedTextColor.WHITE))
                            .append(Component.text(" earned the title ", SAND))
                            .append(Component.text(tt.title, TextColor.color(CFx.color(tt.color, Color.WHITE).asRGB())).decorate(TextDecoration.BOLD)));
                }
            }
            if (boss && def.waves.heal_after_boss > 0) CFx.heal(p, CFx.maxHealth(p) * def.waves.heal_after_boss);
            p.showTitle(Title.title(Component.text("Wave " + wave + " cleared", GOLD).decorate(TextDecoration.BOLD),
                    Component.text("Right-click the brazier to continue  |  hold sneak to claim", SAND), times(5, 60, 15)));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
            p.sendMessage(choiceMessage(f));
        }
        mod.store.save();
        celebrate(boss || Waves.miniWave(def, wave));
        herald(def.herald.cleared);
        modifier = null;
        setPiece = null;
        champs.clear();
        mod.fixtures.setBrazierText(Component.text("Wave " + wave + " cleared - right-click to continue", GOLD));
        state = State.BREATHER;
        stateStart = t;
    }

    private Component choiceMessage(Fighter f) {
        Component cont = Component.text("[Continue]", NamedTextColor.GREEN).decorate(TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/colosseum continue"))
                .hoverEvent(HoverEvent.showText(Component.text("Fight wave " + (wave + 1) + ". Die and you lose these spoils.")));
        Component claim = Component.text("[Claim & Leave]", GOLD).decorate(TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/colosseum claim"))
                .hoverEvent(HoverEvent.showText(Component.text("Take your spoils and return to the gate.")));
        return Component.text("Wave " + wave + " cleared. ", SAND).append(cont).append(Component.text("  ")).append(claim)
                .append(Component.text("  ")).append(f.pot.summary());
    }

    private void announce(Player p, Pot.Event ev) {
        p.showTitle(Title.title(Component.text("Lucky!", TextColor.color(0xFFD45A)).decorate(TextDecoration.BOLD), ev.text(), times(5, 50, 10)));
        p.playSound(p.getLocation(), ev.kind().equals("exclusive") || ev.kind().equals("jackpot") ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.1f);
        CFx.p(p.getLocation().add(0, 1, 0), Particle.TOTEM_OF_UNDYING, 40, 0.5, 0.4);
        p.sendMessage(Component.text("+ ", GOLD).append(ev.text()));
        if (ev.broadcast()) Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(Component.text(p.getName() + " ", NamedTextColor.WHITE))
                .append(ev.text()).append(Component.text(" (wave " + wave + ", not claimed yet)", NamedTextColor.GRAY)));
    }

    private void breather() {
        ColosseumDef def = mod.def();
        long elapsed = t - stateStart;
        long autoClaim = def.timers.auto_claim_seconds * 20L;
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p == null) continue;
            if (!p.isSneaking()) f.sneakArmed = true;
            if (!f.continued && p.isSneaking() && f.sneakArmed) {
                f.sneak += 2;
                int need = Math.max(2, def.timers.sneak_claim_ticks);
                int on = Math.min(10, f.sneak * 10 / need);
                ActionBar.message(p, Component.text("Claiming ", GOLD).append(Component.text("|".repeat(on), GOLD))
                        .append(Component.text("|".repeat(10 - on), NamedTextColor.DARK_GRAY)), 10);
                if (f.sneak >= need) { claim(p); continue; }
            } else {
                f.sneak = 0;
                if (t % 10 == 0) {
                    long left = Math.max(0, (f.continued ? def.timers.breather_seconds * 20L : autoClaim) - elapsed) / 20;
                    ActionBar.hud(p, f.continued ? Component.text("Next wave in " + left + "s (waiting for the others)", SAND)
                            : Component.text("Continue (brazier) or claim (hold sneak) - auto-claim in " + left + "s", SAND));
                }
            }
            if (!f.continued && elapsed >= autoClaim) {
                p.sendMessage(Component.text("No choice made - your spoils were claimed for you.", SAND));
                claim(p);
            }
        }
        if (state == State.ENDED) return;
        boolean allDecided = true;
        for (Fighter f : fighters.values()) if (!f.continued) { allDecided = false; break; }
        if (fighters.isEmpty()) end(null);
        else if (allDecided && elapsed >= def.timers.breather_seconds * 20L) nextWave();
    }

    // ------------------------------------------------------------------ player actions

    void continueVote(Player p) {
        Fighter f = fighters.get(p.getUniqueId());
        if (f == null) return;
        if (state != State.BREATHER) {
            p.sendActionBar(Component.text(state == State.FIGHT ? "Finish the wave first!" : "The games are about to begin.", SAND));
            return;
        }
        if (f.continued) return;
        f.continued = true;
        p.playSound(p.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_0, 0.8f, 1.2f);
        for (Player o : players()) o.sendMessage(Component.text(p.getName() + " fights on.", NamedTextColor.GREEN));
    }

    /** Hands over the pot and sends the fighter down. Only between waves. */
    boolean claim(Player p) {
        Fighter f = fighters.get(p.getUniqueId());
        if (f == null) return false;
        if (state != State.BREATHER) {
            p.sendMessage(Component.text("You can only claim between waves.", RED));
            return false;
        }
        if (!tainted && !settle(f)) {
            p.sendMessage(Component.text("Your spoils could not be saved. Stay here and retry /colosseum claim.", RED));
            return false;
        }
        fighters.remove(f.id);
        leave(p, f);
        mod.toGate(p, () -> mod.delivery.deliver(p));
        p.sendMessage(tainted ? Component.text("Test run ended; no rewards.", SAND)
                : Component.text("Your spoils were saved; free inventory space to receive any waiting items.", GOLD));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.8f);
        Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(Component.text(p.getName(), NamedTextColor.WHITE))
                .append(Component.text(" claimed their spoils after wave " + wave + ".", SAND)));
        herald(mod.def().herald.claim);
        mod.store.save();
        if (fighters.isEmpty()) end(null);
        return true;
    }

    private boolean settle(Fighter f) {
        if (tainted) return true;
        return mod.store.transact("claim-" + id + "-" + f.id, f.id, 0, f.pot.tokens,
                Delivery.encode(f.pot.buildBoxes(f.id,f.name,mod.def())), f.pot.xp, null, f.pot.trophy, f.name, f.score);
    }

    /** Death in the arena: items are kept by the death listener; the pot is lost. */
    void died(Player p) {
        Fighter f = fighters.remove(p.getUniqueId());
        if (f == null) return;
        leave(p, f);
        p.sendMessage(Component.text("You fell in wave " + wave + ". Your items are safe, but the spoils of this run are lost.", RED));
        for (Player o : players()) o.sendMessage(Component.text(p.getName() + " has fallen!", RED));
        herald(mod.def().herald.fallen);
        if (fighters.isEmpty()) end("The party fell in wave " + wave + ".");
    }

    /** Disconnect, creative mode or another rule break: the share is forfeited. */
    void forfeit(Player p, String why) {
        Fighter f = fighters.remove(p.getUniqueId());
        if (f == null) return;
        leave(p, f);
        if (p.isOnline()) {
            p.sendMessage(Component.text("You left the run (" + why + ") and forfeited your spoils.", RED));
            mod.toGate(p, null);
        }
        for (Player o : players()) o.sendMessage(Component.text(p.getName() + " left the run.", RED));
        if (fighters.isEmpty()) end(null);
    }

    private void leave(Player p, Fighter f) {
        p.hideBossBar(waveBar);
        p.hideBossBar(f.bar);
        p.hideBossBar(cheerBar);
        p.removePotionEffect(org.bukkit.potion.PotionEffectType.DARKNESS);
        p.getPersistentDataContainer().remove(IN_RUN);
        mod.music(p, "stop");
        for (Waves.Enemy en : enemies.values()) if (en.e instanceof Mob m && p.equals(m.getTarget())) m.setTarget(null);
    }

    // ------------------------------------------------------------------ checks

    private void checkFighters() {
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p == null || !p.isOnline()) continue;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
                forfeit(p, "game mode changed");
                continue;
            }
            if (p.isDead()) continue;
            if (p.isFlying()) p.setFlying(false);
            if (p.isGliding()) p.setGliding(false);
            if (!shape.inInterior(p.getLocation())) {
                if (state == State.COUNTDOWN) {
                    fighters.remove(f.id);
                    leave(p, f);
                    p.sendMessage(Component.text("You stepped out of the arena before the games began.", SAND));
                    continue;
                }
                mod.allowTeleport(p);
                p.teleport(shape.arrival());
            }
        }
        if (fighters.isEmpty() && state != State.ENDED) end(null);
    }

    private void updateBars() {
        if (state == State.FIGHT) {
            if (bossEntity != null && bossEntity.isValid()) {
                waveBar.name(Component.text("Wave " + wave + "  ", GOLD).append(Component.text(bossName == null ? "Boss" : bossName, RED)));
                waveBar.progress((float) Math.max(0, Math.min(1, bossEntity.getHealth() / CFx.maxHealth(bossEntity))));
                waveBar.color(BossBar.Color.PURPLE);
            } else {
                int remaining = enemies.size() + queue.size() + pending.size();
                waveBar.name(Component.text("Wave " + wave + "  ", GOLD).append(Component.text(remaining + " foes remain", SAND)));
                waveBar.progress((float) Math.max(0, Math.min(1, remaining / (double) Math.max(1, waveTotal))));
                waveBar.color(BossBar.Color.RED);
            }
        } else if (state == State.BREATHER) {
            waveBar.name(Component.text("Wave " + wave + " cleared - continue or claim", GOLD));
            waveBar.progress(1f);
            waveBar.color(BossBar.Color.GREEN);
        }
        double roarAt = Math.max(1, mod.def().cheer.roar_at);
        cheerBar.name(Component.text("Crowd ", TextColor.color(0x9FE07A)).append(Component.text((int) (cheer * 100 / roarAt) + "%", NamedTextColor.WHITE))
                .append(Component.text("  - stylish kills fill it", NamedTextColor.GRAY)));
        cheerBar.progress((float) Math.max(0, Math.min(1, cheer / roarAt)));
        for (Fighter f : fighters.values()) {
            int items = 0;
            for (int v : f.pot.stacks.values()) items += v;
            f.bar.name(Component.text("Your spoils: " + items + " items, " + f.pot.gear.size() + " gear, " + f.pot.tokens + " laurels  |  score " + f.score, TextColor.color(0xFFD45A)));
            f.bar.progress(Math.min(1f, f.pot.size() / 40f));
        }
    }

    // ------------------------------------------------------------------ enemy events (from the module)

    void enemyDied(Waves.Enemy en, EntityDeathEvent e) {
        enemies.remove(en.e.getUniqueId());
        e.getDrops().clear();
        e.setDroppedExp(0);
        Player killer = e.getEntity().getKiller();
        boolean credited = en.partyDamage > 0 || (killer != null && fighters.containsKey(killer.getUniqueId()));
        int splits = Affixes.onDeath(en, players());
        if (state != State.FIGHT) return;
        if (credited) {
            ColosseumDef.Affix a = en.affix("splitting");
            for (int i = 0; i < splits && a != null; i++) {
                Location at = en.e.getLocation().add(rnd.nextDouble() - 0.5, 0.2, rnd.nextDouble() - 0.5);
                spawnNow(mod.waves.splitSpec(en, a), at);
            }
            if (en.e.equals(bossEntity)) {
                for (Player p : players()) {
                    p.showTitle(Title.title(Component.text("CHAMPION SLAIN", GOLD).decorate(TextDecoration.BOLD),
                            Component.text(bossName == null ? "" : bossName, SAND), times(5, 50, 15)));
                    p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                }
                if (en.spec.kind() == Waves.Kind.NAMED) championSlain(en);
            }
            cheer(killer != null && fighters.containsKey(killer.getUniqueId()) ? killer : null, en);
        } else if (en.spec.kind() != Waves.Kind.MINION && requeues++ < 40) {
            queue.addFirst(en.spec);
        }
    }

    /** A named champion fell: laurels, its rare drop roll, first-kill title, fastest-kill record. */
    private void championSlain(Waves.Enemy en) {
        if (tainted) { champs.live.remove(en.e.getUniqueId()); return; }
        ColosseumDef def = mod.def();
        ColosseumDef.Champion c = def.champion(en.spec.id());
        if (c == null) return;
        long ticks = championSpawn < 0 ? 0 : t - championSpawn;
        List<String> names = new ArrayList<>();
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p == null) continue;
            names.add(f.name);
            f.pot.tokens += c.laurels;
            f.score += 250;
            p.sendMessage(Component.text("+" + c.laurels + " Laurel Tokens for " + c.name + " (in your spoils)", TextColor.color(0x9FE07A)));
            if (c.rare_drop != null && Eventyr.get().content().items.get(c.rare_drop) != null && f.waveDamage > 0 && rnd.nextDouble() < c.rare_chance)
                announce(p, f.pot.addRare(c.rare_drop, c.name + "'s rare drop"));
            if (c.title_id != null) dk.ondskabensherre.eventyr.title.TitleModule.grant(p, c.title_id);
        }
        herald(def.herald.champion_slain);
        celebrate(true);
        String who = String.join(", ", names);
        if (ticks > 0 && mod.store.champTime(c.id, who, ticks))
            Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(Component.text(who, NamedTextColor.WHITE))
                    .append(Component.text(" set the fastest " + c.name + " kill: " + String.format(Locale.ROOT, "%.1f", ticks / 20.0) + " s", SAND)));
        champs.live.remove(en.e.getUniqueId());
    }

    void enemyHurt(Waves.Enemy en, Player attacker, double amount) {
        en.lastHurt = t;
        champs.onHurt(en.e.getUniqueId(), t);
        if (attacker == null) return;
        en.partyDamage += amount;
        Fighter f = fighters.get(attacker.getUniqueId());
        if (f != null) f.waveDamage += Math.min(amount, en.e.getHealth() + en.e.getAbsorptionAmount());
        if (!Affixes.internal) Affixes.onHurt(en, attacker, amount);
    }

    // ------------------------------------------------------------------ admin / end

    /** Admin: jump to wave {@code n} (clears the current wave). */
    void jumpTo(int n) {
        if (state == State.ENDED) return;
        tainted = true; // permanent for this run, including every party member and shutdown
        for (Fighter f : fighters.values()) {
            f.pot.stacks.clear(); f.pot.gear.clear(); f.pot.luckyUsed.clear();
            f.pot.tokens = 0; f.pot.xp = 0; f.pot.trophy = false; f.score = 0; f.roarRolls = 0; f.streak = 0;
        }
        for (Player p : players()) p.sendMessage(Component.text("Admin wave jump: this entire run is now a test. Unclaimed spoils are discarded; no further rewards or records.", RED));
        clearEnemies();
        wave = Math.max(0, n - 1);
        if (state != State.ENDED) nextWave();
    }

    private void clearEnemies() {
        for (Waves.Enemy en : enemies.values()) if (en.e.isValid()) en.e.remove();
        enemies.clear();
        queue.clear();
        pending.clear();
        bossEntity = null;
        champs.clear();
        setPiece = null;
    }

    /** Ends the run: everyone left is sent down (their pots are already settled), the arena is restored. */
    void end(String message) {
        if (state == State.ENDED) return;
        if(paidCancelled!=null){Runnable cancel=paidCancelled;paidCancelled=null;paidStart=null;cancel.run();}
        state = State.ENDED;
        if (task != null) task.cancel();
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p != null) { leave(p, f); mod.toGate(p, null); }
        }
        fighters.clear();
        clearEnemies();
        if (!tainted) mod.store.recordParty(roster, bestCleared);
        mod.store.save();
        if (message != null) Bukkit.broadcast(Component.text("[Colosseum] ", GOLD).append(Component.text(message, SAND)));
        mod.runEnded(this);
    }

    /** Plugin disable: pay out everyone still in the run (it is not their fault), restore what can be restored now. */
    void shutdown() {
        if (state == State.ENDED) return;
        if (!tainted && (state == State.BREATHER || state == State.FIGHT)) {
            for (Fighter f : List.copyOf(fighters.values())) {
                if (!settle(f)) Eventyr.get().getLogger().severe("Colosseum shutdown payout could not be journaled: run=" + id + " player=" + f.id + " tokens=" + f.pot.tokens);
            }
        }
        if(paidCancelled!=null){Runnable cancel=paidCancelled;paidCancelled=null;paidStart=null;cancel.run();}
        state = State.ENDED;
        if (task != null) task.cancel();
        for (Fighter f : List.copyOf(fighters.values())) {
            Player p = Bukkit.getPlayer(f.id);
            if (p == null) continue;
            p.hideBossBar(waveBar);
            p.hideBossBar(f.bar);
            p.hideBossBar(cheerBar);
            p.getPersistentDataContainer().remove(IN_RUN);
            mod.allowTeleport(p);
            p.teleport(shape.gateSpot());
            mod.delivery.deliver(p);
        }
        fighters.clear();
        clearEnemies();
        if (!tainted) mod.store.recordParty(roster, bestCleared);
    }

    // ------------------------------------------------------------------ helpers

    List<Player> players() {
        List<Player> out = new ArrayList<>(fighters.size());
        for (UUID u : fighters.keySet()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && p.isOnline() && !p.isDead()) out.add(p);
        }
        return out;
    }

    boolean isFighter(UUID u) {
        return fighters.containsKey(u);
    }

    private static Title.Times times(int in, int stay, int out) {
        return Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(out * 50L));
    }
}
