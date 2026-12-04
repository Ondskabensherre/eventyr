package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.worldboss.WorldBossDef;
import java.util.List;

/** Crate-only theme: deliberately absent from natural world-boss selection and completion counts. */
public final class HydraRewards {
    private HydraRewards(){}
    public static WorldBossDef theme(){
        WorldBossDef d=new WorldBossDef();d.id="hydra";d.name="Void Hydra";d.color="#B57DFF";
        d.rewards.materials=List.of(stack("ender_alloy",18,26),stack("astral_dust",24,36),stack("star_fragment",8,12),stack("triune_scale",8,10));
        d.rewards.armor=List.of("eventyr:hydrascale_helmet","eventyr:hydrascale_chestplate","eventyr:hydrascale_leggings","eventyr:hydrascale_boots");
        d.rewards.signature="eventyr:triune_fang";return d;
    }
    private static WorldBossDef.Stack stack(String id,int min,int max){
        WorldBossDef.Stack s=new WorldBossDef.Stack();s.item="eventyr:"+id;s.min=min;s.max=max;return s;
    }
}
