package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * One fighter's spoils for the current run. Grows after every wave the fighter took part in; handed over only on
 * claim (never as items in the world). Gear is stored as ids and built on claim so it always matches current content.
 */
final class Pot {

    private static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    /** Something notable that happened on a roll (shown as a title / broadcast). */
    record Event(String kind, Component text, boolean broadcast, String item) {
        Event(String kind, Component text, boolean broadcast) { this(kind,text,broadcast,null); }
    }

    final Map<String, Integer> stacks = new LinkedHashMap<>();
    final List<String> gear = new ArrayList<>();
    final Map<String, Integer> luckyUsed = new HashMap<>();
    int xp;
    boolean trophy;
    /** Laurel Tokens earned this run (banked on claim, lost on death). */
    int tokens;
    int deepestWave;

    int size() {
        return stacks.size() + gear.size();
    }

    boolean isEmpty() {
        return stacks.isEmpty() && gear.isEmpty() && xp == 0 && tokens == 0;
    }

    /** A champion's rare drop or the Emperor's item: goes straight into the pot. */
    Event addRare(String item, String why) {
        gear.add(item);
        return new Event("exclusive", Component.text(why + ": ", TextColor.color(0xFFC94A)).append(name(item)), true,item);
    }

    // ------------------------------------------------------------------ rolling

    /**
     * Adds wave {@code wave}'s spoils. {@code tier} is the highest enemy tier of the wave; {@code laurelDone} is true
     * if this fighter already owns the Champion's Laurel; {@code party} is the number of fighters in the wave (solo and
     * small parties get bigger material amounts and gear chances, exclusives are the same for everyone);
     * {@code bonusRolls} come from the wave's arena condition.
     */
    List<Event> rollWave(ColosseumDef def, int wave, int tier, int party, int bonusRolls, boolean laurelDone, Random rnd) {
        List<Event> events = new ArrayList<>();
        ColosseumDef.Rewards r = def.rewards;
        xp = (int)Math.min(Integer.MAX_VALUE, ((long)r.xp.base + (long)r.xp.per_wave * wave) * party);
        int rolls = Math.min(r.rolls.max, r.rolls.base + wave / Math.max(1, r.rolls.per_waves)) + Math.max(0, bonusRolls);
        double partyFactor = ColosseumDef.bySize(r.party_reward_factor, party);
        double scale = (1 + r.amount_scale_per_wave * wave) * partyFactor * party
                * RewardMath.depthScale(wave,r.infinite_pool_growth);
        for (int i = 0; i < rolls; i++) {
            ColosseumDef.Bracket b = bracket(r, wave);
            if (b == null) break;
            if (rnd.nextDouble() < r.previous_bracket_chance) {
                ColosseumDef.Bracket prev = bracket(r, b.from - 1);
                if (prev != null) b = prev;
            }
            ColosseumDef.Entry e = pick(b.entries, rnd);
            if (e == null) continue;
            int n = e.min + (e.max > e.min ? rnd.nextInt(e.max - e.min + 1) : 0);
            n = Math.max(1, (int)Math.min(1_000_000, Math.round(n * scale)));
            stacks.merge(e.item, n, Pot::add);
        }
        // gear
        ColosseumDef.Gear g = r.gear;
        if (rnd.nextDouble() < Math.min(g.max_chance, (g.base_chance + g.per_wave * wave) * partyFactor)) {
            String id = gear(def, wave, tier, 0, rnd);
            if (id != null) gear.add(id);
        }
        // lucky crits
        for (ColosseumDef.Lucky l : r.lucky) {
            if (luckyUsed.getOrDefault(l.id, 0) >= l.max_per_run) continue;
            if (rnd.nextDouble() >= l.chanceAt(wave)) continue;
            Event ev = lucky(def, l, wave, tier, rnd);
            if (ev == null) continue;
            luckyUsed.merge(l.id, 1, Integer::sum);
            events.add(ev);
        }
        // exclusives (at most one per wave, rarest first)
        List<ColosseumDef.Exclusive> ex = new ArrayList<>(r.exclusives);
        ex.sort((a, b) -> Integer.compare(b.min_wave, a.min_wave));
        Content c = Eventyr.get().content();
        for (ColosseumDef.Exclusive x : ex) {
            if (c.items.get(x.item) == null || gear.contains(x.item)) continue;
            if (rnd.nextDouble() >= x.chanceAt(wave)) continue;
            gear.add(x.item);
            events.add(new Event("exclusive", Component.text("Colosseum exclusive: ", TextColor.color(0xFFC94A))
                    .append(name(x.item)), true,x.item));
            break;
        }
        // trophy
        if (!laurelDone && !trophy && wave >= r.trophy.wave && c.items.get(r.trophy.item) != null) {
            trophy = true;
            gear.add(r.trophy.item);
            events.add(new Event("trophy", Component.text("Trophy: ", TextColor.color(0xFFC94A)).append(name(r.trophy.item)), true));
        }
        return events;
    }

    private Event lucky(ColosseumDef def, ColosseumDef.Lucky l, int wave, int tier, Random rnd) {
        TextColor gold = TextColor.color(0xFFD45A);
        switch (l.id) {
            case "double_pot" -> {
                if (stacks.isEmpty()) return null;
                stacks.replaceAll((k, v) -> add(v, v));
                xp = add(xp,xp);
                return new Event(l.id, Component.text(l.name + "!", gold), false);
            }
            case "golden_roll" -> {
                String id = gear(def, wave, tier, 1, rnd);
                if (id == null) return null;
                gear.add(id);
                return new Event(l.id, Component.text(l.name + ": ", gold).append(name(id)), false);
            }
            case "jackpot" -> {
                String id = gearOfRarity(def, "legendary", tier, rnd);
                if (id == null) return null;
                gear.add(id);
                return new Event(l.id, Component.text(l.name + "! ", TextColor.color(0xFF4D6D)).append(name(id)), true);
            }
            case "relic" -> {
                List<String> ok = new ArrayList<>();
                for (String ref : l.items) {
                    String id = ref.startsWith("eventyr:") ? ref.substring(8) : ref;
                    MaterialDef m = Eventyr.get().content().materials.get(id);
                    if (m != null && m.tier <= tier) ok.add(ref);
                }
                if (ok.isEmpty()) return null;
                String ref = ok.get(rnd.nextInt(ok.size()));
                stacks.merge(ref, 1, Integer::sum);
                return new Event(l.id, Component.text(l.name + ": ", gold).append(name(ref)), true);
            }
            default -> {
                return null;
            }
        }
    }

    static ColosseumDef.Bracket bracket(ColosseumDef.Rewards r, int wave) {
        for (ColosseumDef.Bracket b : r.brackets) if (wave >= b.from && wave <= b.to) return b;
        if(r.brackets.isEmpty() || wave<r.brackets.getFirst().from) return null;
        ColosseumDef.Bracket last=r.brackets.getLast();
        if(wave<=last.to) return last;
        ColosseumDef.Bracket next=new ColosseumDef.Bracket();
        next.from=RewardMath.poolStart(wave); next.to=next.from+9;
        next.name="Beyond "+last.name+" +"+Math.round((RewardMath.depthScale(wave,r.infinite_pool_growth)-1)*100)+"%";
        String[] colors={"WHITE","LIME","YELLOW","CYAN","PURPLE","BLUE","ORANGE","RED","MAGENTA","PINK","BLACK","LIGHT_BLUE","BROWN","GREEN","GRAY","LIGHT_GRAY"};
        next.color=colors[RewardMath.pool(wave)%colors.length];
        next.entries=last.entries;
        return next;
    }

    private static int add(int a, int b) { return (int)Math.min(Integer.MAX_VALUE, (long)a+b); }

    /** One shared jackpot roll for the whole wave. Dedicated rewards never enter generic gear pools. */
    Event jackpot(ColosseumDef def, int wave, Random rnd) {
        var j=def.rewards.jackpot;
        if (j.items.isEmpty() || rnd.nextDouble()>=j.chanceAt(wave)) return null;
        String item=j.items.get(rnd.nextInt(j.items.size()));
        if (!Eventyr.get().content().items.containsKey(item)) return null;
        gear.add(item);
        return new Event("jackpot",Component.text("JACKPOT! ",TextColor.color(0xFF4D6D)).append(name(item)),true,item);
    }

    /** Conserves all shared material stacks and XP. Gear is indivisible, assigned with the same weighted shares. */
    static Map<String,Integer> split(Pot shared, List<Pot> pots, double[] shares, Random rnd) {
        Map<String,Integer> owners=new HashMap<>();
        int rotation=rnd.nextInt(pots.size());
        for (var entry:shared.stacks.entrySet()) {
            int[] amounts=RewardMath.allocate(entry.getValue(),shares,rotation++);
            for (int i=0;i<pots.size();i++) if(amounts[i]>0) pots.get(i).stacks.merge(entry.getKey(),amounts[i],Pot::add);
        }
        int[] xp=RewardMath.allocate(shared.xp,shares,rotation);
        for (int i=0;i<pots.size();i++) pots.get(i).xp=add(pots.get(i).xp,xp[i]);
        for (String item:shared.gear) {
            double roll=rnd.nextDouble(); int owner=shares.length-1;
            for (int i=0;i<shares.length;i++) { roll-=shares[i]; if(roll<0){owner=i;break;} }
            pots.get(owner).gear.add(item); owners.put(item,owner);
        }
        return owners;
    }

    List<Event> milestones(ColosseumDef def,int wave,boolean laurelDone) {
        deepestWave=Math.max(deepestWave,wave);
        List<Event> events=new ArrayList<>();
        for(var milestone:def.rewards.milestones) if(milestone.wave==wave)
            for(String item:milestone.items) events.add(addRare(item,"Depth milestone " + wave));
        if(!laurelDone && !trophy && wave>=def.rewards.trophy.wave) {
            trophy=true; events.add(addRare(def.rewards.trophy.item,"Champion's trophy"));
        }
        return events;
    }

    private static ColosseumDef.Entry pick(List<ColosseumDef.Entry> list, Random rnd) {
        int total = 0;
        for (ColosseumDef.Entry e : list) total += Math.max(0, e.weight);
        if (total <= 0) return null;
        int roll = rnd.nextInt(total);
        for (ColosseumDef.Entry e : list) {
            roll -= Math.max(0, e.weight);
            if (roll < 0) return e;
        }
        return null;
    }

    /** Rolls a rarity by the wave's weights (shifted up by {@code bump} steps) and picks gear of the tier window. */
    private static String gear(ColosseumDef def, int wave, int tier, int bump, Random rnd) {
        Map<String, double[]> w = def.rewards.gear.rarity_weights;
        double[] weights = new double[RARITIES.size()];
        double total = 0;
        for (int i = 0; i < RARITIES.size(); i++) {
            double[] ab = w.getOrDefault(RARITIES.get(i), new double[]{i == 0 ? 1 : 0, 0});
            weights[i] = Math.max(0, ab[0] + (ab.length > 1 ? ab[1] : 0) * wave);
            total += weights[i];
        }
        int idx = 0;
        if (total > 0) {
            double roll = rnd.nextDouble() * total;
            for (int i = 0; i < weights.length; i++) {
                roll -= weights[i];
                if (roll < 0) { idx = i; break; }
            }
        }
        idx = Math.min(RARITIES.size() - 1, idx + bump);
        for (int i = idx; i >= 0; i--) {
            String id = gearOfRarity(def, RARITIES.get(i), tier, rnd);
            if (id != null) return id;
        }
        return null;
    }

    private static String gearOfRarity(ColosseumDef def, String rarity, int tier, Random rnd) {
        ColosseumDef.Gear g = def.rewards.gear;
        List<String> exclusive = new ArrayList<>();
        for (ColosseumDef.Exclusive x : def.rewards.exclusives) exclusive.add(x.item);
        exclusive.add(def.rewards.trophy.item);
        List<ItemDef> near = new ArrayList<>(), any = new ArrayList<>();
        for (ItemDef d : Eventyr.get().content().items.values()) {
            if (dk.ondskabensherre.eventyr.loot.LootPolicy.lateTool(d) || dk.ondskabensherre.eventyr.loot.LootPolicy.dedicated(d)
                    || dk.ondskabensherre.eventyr.mythic.NetherArts.localReward(d.id)) continue;
            if (!rarity.equals(d.rarity) || exclusive.contains(d.id) || g.excluded_types.contains(d.type)) continue;
            if (d.source == null || g.excluded_sources.contains(d.sourceKind())) continue;
            if (!(d.isWeapon() || d.isArmor() || d.isTool() || "accessory".equals(d.type))) continue;
            if (d.tier > tier) continue;
            any.add(d);
            if (d.tier >= tier - g.tier_window) near.add(d);
        }
        List<ItemDef> from = near.isEmpty() ? any : near;
        return from.isEmpty() ? null : from.get(rnd.nextInt(from.size())).id;
    }

    // ------------------------------------------------------------------ output

    /** Builds the item stacks to hand over (split into max stack sizes). */
    List<ItemStack> build() {
        List<ItemStack> out = new ArrayList<>();
        ItemModule im = ItemModule.get();
        for (Map.Entry<String, Integer> e : stacks.entrySet()) {
            int left = e.getValue();
            while (left > 0) {
                ItemStack s = im.resolve(e.getKey(), left);
                if (s == null) break;
                int n = Math.min(left, s.getMaxStackSize());
                s.setAmount(n);
                out.add(s);
                left -= n;
            }
        }
        for (String id : gear) {
            ItemStack s = im.create(id, 1);
            if (s != null) out.add(s);
        }
        return out;
    }

    List<ItemStack> buildBoxes(java.util.UUID owner, String playerName, ColosseumDef def) {
        return RewardBoxes.pack(build(),owner,playerName,deepestWave,def.rewards);
    }

    /** "12 stacks, 3 gear, 840 xp" plus a hover list of everything. */
    Component summary() {
        TextComponent.Builder hover = Component.text();
        hover.append(Component.text("Your spoils", TextColor.color(0xFFC94A)));
        for (String id : gear) hover.append(Component.newline()).append(name(id));
        for (Map.Entry<String, Integer> e : stacks.entrySet())
            hover.append(Component.newline()).append(Component.text(e.getValue() + "x ", NamedTextColor.GRAY)).append(name(e.getKey()));
        hover.append(Component.newline()).append(Component.text(xp + " xp", NamedTextColor.GREEN));
        hover.append(Component.newline()).append(Component.text(tokens + " Laurel Tokens", TextColor.color(0x9FE07A)));
        int items = 0;
        for (int v : stacks.values()) items += v;
        return Component.text("[Spoils: " + items + " items, " + gear.size() + " gear, " + xp + " xp, " + tokens + " laurels]", TextColor.color(0xFFD45A))
                .hoverEvent(hover.build());
    }

    /** Display name of an item/material/vanilla ref, coloured by rarity. */
    static Component name(String ref) {
        String id = ref.startsWith("eventyr:") ? ref.substring(8) : ref;
        Content c = Eventyr.get().content();
        ItemDef d = c.items.get(id);
        if (d != null) return Component.text(d.name, ItemModule.RARITY_COLORS.getOrDefault(d.rarity, NamedTextColor.WHITE));
        MaterialDef m = c.materials.get(id);
        if (m != null) return Component.text(m.name, ItemModule.RARITY_COLORS.getOrDefault(m.rarity, NamedTextColor.WHITE));
        String plain = id.startsWith("minecraft:") ? id.substring(10) : id;
        return Component.text(ItemModule.cap(plain.replace('_', ' ')), NamedTextColor.WHITE);
    }
}
