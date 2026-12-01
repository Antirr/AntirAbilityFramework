package me.antir.abilityframework.builtin.titles.data.requirement;

import com.hypixel.hytale.codec.lookup.CodecMapCodec;

public interface ITitleRequirement
{
    CodecMapCodec<ITitleRequirement> CODEC = new CodecMapCodec<>("Type", false);

    /** Returns the progress key for this requirement. Keys are per-title and per-index. */
    String progressKey(String titleId, int requirementIndex);

    /** Returns the target count needed to satisfy this requirement. */
    int getTarget();

    /** One-line description shown in the admin title editor. */
    default String getDescription() { return "Requirement (target: " + getTarget() + ")"; }

    /**
     * Implement to opt into indexed registry lookups.
     * {@link K} is the key type used to index and query this requirement type —
     * e.g. {@code String} for NPC type or previous title ID.
     */
    interface FilterableRequirement<K> extends ITitleRequirement
    {
        K getFilterKey();
    }
}
