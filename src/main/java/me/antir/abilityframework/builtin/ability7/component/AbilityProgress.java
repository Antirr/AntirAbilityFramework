package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;

import java.util.HashMap;
import java.util.Map;

/**
 * What a player has lived through, as far as unlocking abilities goes: which abilities they have been
 * on the receiving end of (persisted, by id), and the transient watch the near-death rule keeps.
 *
 * <p>Attached to every player on join, whether or not they have learned anything, because the point is
 * to remember what happened BEFORE an ability was learned. An {@link AbilitySet} on every player would
 * do the same job but would also put every player in the input binder's query.
 */
public final class AbilityProgress implements Component<EntityStore>
{
    public static final BuilderCodec<AbilityProgress> CODEC = BuilderCodec.builder(AbilityProgress.class, AbilityProgress::new)
        .append(new KeyedCodec<>("Witnessed", new MapCodec<>(Codec.INTEGER, HashMap::new, false)), (p, v) -> p.witnessed = v != null ? new HashMap<>(v) : new HashMap<>(), p -> p.witnessed)
        .documentation("Ability id -> how many times this entity has been on the receiving end of it from someone else.").add()
        .build();

    private Map<String, Integer> witnessed = new HashMap<>();

    // ---- transient ----
    /** Per ability index: tick it was last witnessed, so a multi-hit counts once. */
    private final Int2LongOpenHashMap lastWitnessed = new Int2LongOpenHashMap();
    /** Tick another entity last hurt this one; 0 = never. */
    public long harmedByOtherTick;
    /** Tick health first fell to the near-death line; -1 = not near death. */
    public long lowSinceTick = -1L;
    /** The fall to the near-death line had another entity behind it. */
    public boolean lowByOther;
    /** Stayed near death long enough; climbing back now raises the trigger. */
    public boolean brushed;
    /** Next tick the untriggered unlock gates are re-checked on their own. */
    public long nextSweepTick;

    public int witnessed(String abilityId)
    {
        Integer n = witnessed.get(abilityId);
        return n != null ? n : 0;
    }

    public Map<String, Integer> witnessedAll() {
        return witnessed;
    }

    /**
     * Counts a sighting, unless the same ability was seen within {@code cooldownTicks}.
     *
     * @return true when it counted
     */
    public boolean witness(String abilityId, int abilityIndex, int times, long now, long cooldownTicks)
    {
        if (times <= 0) return false;
        if (abilityIndex >= 0 && cooldownTicks > 0)
        {
            long last = lastWitnessed.getOrDefault(abilityIndex, Long.MIN_VALUE);
            if (last != Long.MIN_VALUE && now - last < cooldownTicks) return false;
            lastWitnessed.put(abilityIndex, now);
        }
        witnessed.merge(abilityId, times, Integer::sum);
        return true;
    }

    public void forget(String abilityId) {
        witnessed.remove(abilityId);
    }

    /** Back to "not near death" (healed short of the line, died, or the trigger fired). */
    public void clearBrush()
    {
        lowSinceTick = -1L;
        lowByOther = false;
        brushed = false;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityProgress c = new AbilityProgress();
        c.witnessed = new HashMap<>(witnessed);
        return c;
    }
}
