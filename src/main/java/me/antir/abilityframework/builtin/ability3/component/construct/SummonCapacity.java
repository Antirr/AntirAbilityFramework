package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.ExpandSummonCapacityAction;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Owner-side, per-summon-ability capacity BONUS: extra simultaneous summons of a given summonable
 * the player has unlocked beyond the ability's authored base {@code GroupCap}. Taming is per-ability
 * (one tamed wolf → all wolves spawn tamed, {@link TameData}); this is the "certain types let
 * you hold more of them" layer on top — an expandable summonable's effective live-cap is
 * {@code GroupCap + bonus(abilityId)}.
 *
 * <p>The bonus is raised by {@link ExpandSummonCapacityAction}
 * (the <em>what</em> that triggers an expansion — a talent, a repeat-tame, an item — is left to the
 * ability author). Keyed verbatim by ability id; present only on players who have expanded something.
 */
public class SummonCapacity implements Component<EntityStore>
{
    public static final BuilderCodec<SummonCapacity> CODEC = BuilderCodec.builder(SummonCapacity.class, SummonCapacity::new)
        .append(new KeyedCodec<>("Bonus", new MapCodec<>(Codec.INTEGER, LinkedHashMap::new)),
            (c, v) -> c.bonus = toPrimitive(v), c -> c.bonus)
        .add()
        .build();

    private Object2IntMap<String> bonus = new Object2IntOpenHashMap<>();

    public static ComponentType<EntityStore, SummonCapacity> getComponentType() {
        return AbilitiesModule.summonCapacityType();
    }

    /** Extra slots unlocked for {@code abilityId} beyond its base GroupCap (0 if none). */
    public int bonus(String abilityId) {
        return abilityId == null ? 0 : bonus.getInt(abilityId);
    }

    /**
     * Raises the per-ability bonus by {@code amount}, clamped to {@code [0, max]} ({@code max <= 0}
     * = unbounded). @return the new bonus total.
     */
    public int expand(String abilityId, int amount, int max)
    {
        if (abilityId == null || abilityId.isEmpty()) return 0;
        int next = bonus.getInt(abilityId) + amount;
        if (next < 0) next = 0;
        if (max > 0 && next > max) next = max;
        bonus.put(abilityId, next);
        return next;
    }

    private static Object2IntMap<String> toPrimitive(Map<String, Integer> boxed)
    {
        Object2IntOpenHashMap<String> map = new Object2IntOpenHashMap<>(Math.max(2, boxed.size()));
        for (Map.Entry<String, Integer> entry : boxed.entrySet()) {
            map.put(entry.getKey(), entry.getValue().intValue());
        }
        return map;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SummonCapacity copy = new SummonCapacity();
        copy.bonus = new Object2IntOpenHashMap<>(bonus);
        return copy;
    }
}
