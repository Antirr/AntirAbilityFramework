package me.antir.abilityframework.builtin.ability.data.standing;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;

/**
 * One piece of standing work on an entity: an authored body that outlives the cast that started it
 * and runs later in fresh executions. What every kind shares is which body it runs; the kinds differ
 * only in their clock.
 *
 * <ul>
 * <li>{@link PulseRow}: repeats on a tick interval until stopped (stance upkeep).</li>
 * <li>{@link TaskRow}: accumulates seconds and ends once (construction, forging).</li>
 * <li>Rows store {@code abilityId#Id}, not the bodies: they persist across sessions and reloads, and
 *     a key nothing answers to any more (ability deleted) makes the sweep drop the row.</li>
 * </ul>
 */
public abstract class StandingRow
{
    public static final BuilderCodec<StandingRow> BASE_CODEC = BuilderCodec.abstractBuilder(StandingRow.class)
        .append(new KeyedCodec<>("Key", Codec.STRING), (r, v) -> r.key = v != null ? v : "", r -> r.key)
        .documentation("The row's identity, as abilityId#Id; what PulseDefs or TaskDefs is asked for.").add()
        .append(new KeyedCodec<>("Ability", Codec.STRING), (r, v) -> r.abilityId = v != null ? v : "", r -> r.abilityId)
        .documentation("The ability whose program the bodies run against.").add()
        .append(new KeyedCodec<>("Move", Codec.STRING), (r, v) -> r.moveName = v != null ? v : "", r -> r.moveName)
        .documentation("Which move of that ability they were compiled into; empty for a top-level Execute.").add()
        .append(new KeyedCodec<>("Level", Codec.INTEGER), (r, v) -> r.level = v != null ? v : 1, r -> r.level)
        .documentation("The ability level the row was started at.").add()
        .build();

    protected String key = "";
    protected String abilityId = "";
    /** By name, not index: indexes shift when moves are inserted. */
    protected String moveName = "";
    /** Frozen at start, so a cost does not change silently mid-run; a re-entry picks up a new level. */
    protected int level = 1;

    protected StandingRow() {}

    protected StandingRow(@Nonnull String key, @Nonnull String abilityId, @Nonnull String moveName, int level)
    {
        this.key = key;
        this.abilityId = abilityId;
        this.moveName = moveName;
        this.level = Math.max(1, level);
    }

    @Nonnull
    public String key() {
        return this.key;
    }

    @Nonnull
    public String abilityId() {
        return this.abilityId;
    }

    @Nonnull
    public String moveName() {
        return this.moveName;
    }

    public int level() {
        return this.level;
    }
}
