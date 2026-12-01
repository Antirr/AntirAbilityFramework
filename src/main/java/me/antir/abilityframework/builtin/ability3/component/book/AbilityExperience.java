package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Per-ability LEVEL and banked XP, keyed by ability id.
 *
 * <p>Standalone by construction: it needs no slot table, no ordering and no sibling component. An
 * entity that has never levelled anything simply does not carry it, and every reader falls back to
 * the resting values ({@link #DEFAULT_LEVEL}, 0 xp) — which is what "absent" has always meant.
 * That is the whole reason this is id-keyed: when it was a {@code levels[]} column beside
 * {@code ids[]}, removing a slot had to compact this array too or a player's levels silently
 * shifted onto the wrong abilities.
 */
public final class AbilityExperience implements Component<EntityStore>
{
    /** An ability with no recorded progress is level 1, never 0. */
    public static final int DEFAULT_LEVEL = 1;

    public static final BuilderCodec<AbilityExperience> CODEC;

    private final IdRows rows = new IdRows();
    private int[] levels = new int[0];
    private int[] experience = new int[0];

    public static ComponentType<EntityStore, AbilityExperience> getComponentType() {
        return AbilitiesModule.abilityExperienceType();
    }

    /** The level recorded for this ability, or {@link #DEFAULT_LEVEL} when none is. */
    public int level(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < levels.length ? Math.max(DEFAULT_LEVEL, levels[row]) : DEFAULT_LEVEL;
    }

    public void setLevel(String abilityId, int level)
    {
        int row = ensure(abilityId);
        levels[row] = Math.max(DEFAULT_LEVEL, level);
    }

    /** Banked XP toward the ability's next level; 0 when none is recorded. */
    public int experience(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < experience.length ? experience[row] : 0;
    }

    public void setExperience(String abilityId, int xp)
    {
        int row = ensure(abilityId);
        experience[row] = Math.max(0, xp);
    }

    /** Whether anything is recorded for this ability at all. */
    public boolean tracks(String abilityId) {
        return rows.rowOf(abilityId) >= 0;
    }

    /** Drops every record for the ability (unlearn). No-op when untracked. */
    public void forget(String abilityId)
    {
        int row = rows.removeRow(abilityId);
        if (row < 0) return;
        int size = rows.size();
        levels = IdRows.removeAt(levels, row, size + 1);
        experience = IdRows.removeAt(experience, row, size + 1);
    }

    public boolean isEmpty() {
        return rows.size() == 0;
    }

    private int ensure(String abilityId)
    {
        int row = rows.ensureRow(abilityId);
        if (rows.grew()) normalize();
        return row;
    }

    /** Trues the value columns up to the id count — after a decode, or after a row is appended. */
    private void normalize()
    {
        int size = rows.size();
        levels = IdRows.fit(levels, size, DEFAULT_LEVEL);
        experience = IdRows.fit(experience, size, 0);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityExperience copy = new AbilityExperience();
        copy.rows.load(rows);
        copy.levels = levels.clone();
        copy.experience = experience.clone();
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityExperience.class, AbilityExperience::new)
            .append(new KeyedCodec<>("Ids", Codec.STRING_ARRAY), (c, v) -> c.rows.setIds(v), c -> c.rows.ids())
            .documentation("Ability ids this component records progress for; the key column for Levels/Experience.").add()
            .append(new KeyedCodec<>("Levels", Codec.INT_ARRAY), (c, v) -> c.levels = v, c -> c.levels)
            .documentation("Per-ability level, parallel to Ids; absent or short entries read as 1.").add()
            .append(new KeyedCodec<>("Experience", Codec.INT_ARRAY), (c, v) -> c.experience = v, c -> c.experience)
            .documentation("Banked XP toward the next level, parallel to Ids; absent or short entries read as 0.").add()
            .afterDecode(AbilityExperience::normalize)
            .build();
    }
}
