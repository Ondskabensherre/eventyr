package dk.ondskabensherre.eventyr.vehicle;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ascend.AscendForge;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.end.HydraModule;
import dk.ondskabensherre.eventyr.structure.*;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.*;
import org.bukkit.inventory.InventoryHolder;
import java.util.*;

final class NukeSafety {
    private static final Map<Material,Boolean> TILE_TYPES=new EnumMap<>(Material.class);
    static String refusal(Location at,double margin) {
        World w=at.getWorld();
        // Only the three vanilla dimension names. Instance worlds fail closed.
        if(w==null||!Set.of("world","world_nether","world_the_end").contains(w.getName()))return "Instance world: ordnance locked";
        var cfg=Eventyr.get().getConfig();
        var zones=cfg.isList("nuke.no_zones")?cfg.getMapList("nuke.no_zones"):
                List.of(Map.of("world","world","x",-1400,"z",-3000,"radius",400));
        if(cfg.isList("nuke.no_zones")&&cfg.getList("nuke.no_zones").size()!=zones.size())return "Invalid no-zone configuration";
        for(var zone:zones) {
            try {
                if(!(zone.get("world") instanceof String world)||world.isBlank())return "Invalid no-zone configuration";
                double x=Double.parseDouble(Objects.toString(zone.get("x"))),z=Double.parseDouble(Objects.toString(zone.get("z")));
                double radius=Double.parseDouble(Objects.toString(zone.get("radius")));
                if(!Double.isFinite(x)||!Double.isFinite(z)||!Double.isFinite(radius)||radius<0)return "Invalid no-zone configuration";
                if(w.getName().equals(world)&&NukeRules.circle(at.getX(),at.getZ(),x,z,radius,margin))return "Base no-detonation zone";
            } catch(RuntimeException ex){return "Invalid no-zone configuration";}
        }
        Location spawn=w.getSpawnLocation();
        if(NukeRules.circle(at.getX(),at.getZ(),spawn.getX(),spawn.getZ(),Math.max(300,Bukkit.getSpawnRadius()),margin))return "Spawn no-detonation zone";
        if(!w.getWorldBorder().isInside(at.clone().add(margin,0,margin))||!w.getWorldBorder().isInside(at.clone().add(-margin,0,-margin)))return "World border";
        var plugin=Eventyr.get();
        var structures=plugin.module(StructureModule.class);
        var relics=plugin.module(RelicLandmarks.class);
        var forge=plugin.module(AscendForge.class);
        var bosses=plugin.module(WorldBossModule.class);
        if(structures==null||structures.protectsBlast(at,margin)||relics==null||relics.protectsBlast(at,margin)
                ||forge==null||forge.protectsBlast(at,margin)||bosses==null||bosses.protectsBlast(at,margin))return "Protected structure / landmark / arena";
        var hydra=plugin.module(HydraModule.class);
        if(hydra!=null&&hydra.protectsBlast(at,margin))return "Protected Hydra arena / terrain";
        if(w.getEnvironment()==World.Environment.THE_END) {
            var end=plugin.module(dk.ondskabensherre.eventyr.end.EndOverhaul.class);
            if(end==null||end.protectsBlast(at,margin))return "Protected End landmark";
        }
        if(dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protectsBlast(at,margin)||dk.ondskabensherre.eventyr.testing.PracticeRules.owns(at))return "Protected arena";
        return null;
    }
    static boolean boss(LivingEntity e) {
        if(e instanceof Player)return false; // Progress/seen receipts on players are never boss identity.
        var p=e.getPersistentDataContainer();
        return e instanceof Boss||e.getScoreboardTags().stream().anyMatch(Set.of("eventyr_boss","eventyr_worldboss","eventyr_boss2")::contains)
                ||p.has(WorldBossModule.BOSS_KEY)||p.has(BossModule.BOSS)||HydraModule.isPart(e)||p.has(HydraModule.HELD)
                ||p.getKeys().stream().anyMatch(k->k.getNamespace().equals(Keys.NS)&&(k.getKey().contains("god")||k.getKey().contains("steve")||k.getKey().contains("pantheon")));
    }
    static boolean immune(Block b) {
        Material m=b.getType();
        if(m==Material.BEDROCK||m==Material.BARRIER||m==Material.END_PORTAL||m==Material.END_PORTAL_FRAME||m==Material.NETHER_PORTAL
                ||m==Material.REINFORCED_DEEPSLATE||m==Material.STRUCTURE_BLOCK||m==Material.JIGSAW||m.name().contains("COMMAND_BLOCK"))return true;
        return TILE_TYPES.computeIfAbsent(m,ignored->{
            BlockState state=b.getState(false);
            return state instanceof TileState||state instanceof InventoryHolder||b.getBlockData() instanceof Bed;
        });
    }
    /** Preserve attachment/support neighbours as well as every tile itself. No physics is requested. */
    static boolean safeBlock(Block b) {
        World w=b.getWorld();
        for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++) {
            int x=b.getX()+dx,y=b.getY()+dy,z=b.getZ()+dz;
            if(y<w.getMinHeight()||y>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
            if(immune(w.getBlockAt(x,y,z)))return false;
        }
        return true;
    }
    static boolean loaded(Location at){return at.getWorld()!=null&&at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4);}
}
