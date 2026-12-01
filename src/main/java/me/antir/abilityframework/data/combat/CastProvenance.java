package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;

import javax.annotation.Nullable;

/**
 * Which ability a hit came out of, carried on the hit itself.
 *
 * <p>A {@link Damage} says how hard, by what cause, from whom. It does not say WHAT — and without
 * that, "answer anything a domain throws at me" and "answer this one technique" cannot be written at
 * all. The engine's own source kinds do not help: an ability's blow and a native weapon swing are
 * both a {@link Damage.EntitySource}, so the only thing that can tell them apart is whether one of
 * these is attached.
 *
 * <h2>Identity is an index, and tags are the useful half</h2>
 * {@link #abilityId} is a {@code FieldPath.ABILITIES} index, which is what a {@code Program} already
 * carries — so stamping costs a field read rather than a name lookup, and {@code From.Ability.<Id>}
 * compares two ints. {@link #tags} is the ability's EXPANDED declaration, so a hit from an ability
 * tagged {@code arcane.type.domain.malevolent} answers a reaction asking about
 * {@code arcane.type.domain} without either side enumerating the other.
 *
 * <p>Tags are the half most reactions should use. An exact id is a promise about one file; a tag is a
 * promise about a category, and a category survives the ability being renamed, split in two, or
 * joined by a second one that ought to behave the same.
 *
 * <h2>What inherits it</h2>
 * Anything a cast puts in the world and which later deals damage on the cast's behalf — a projectile,
 * a construct, a summon's strike — carries the provenance of the cast that made it. That rule is what
 * makes selective interception honest: an arrow is the delivery, not the ability, and a reaction
 * written against the technique should not be defeated by the technique having chosen to travel.
 *
 * <p>Not persisted and never held past the dispatch it rides. {@link #caster} is a live ref.
 */
public final class CastProvenance
{
    /**
     * Registered once, at module setup, before any hit can be built.
     *
     * <p>Null-default rather than instance-default: the ABSENCE of provenance is the signal that a
     * hit did not come from an ability, and a registry that manufactured an empty one on first read
     * would make every native swing look like a nameless ability.
     */
    public static final MetaKey<CastProvenance> KEY = Damage.META_REGISTRY.registerMetaObject();

    /** {@code FieldPath.ABILITIES} index of the ability that built this hit; -1 when unknown. */
    public int abilityId = -1;

    /** Which move of it, as the program's own index; -1 for a file-level or synthetic program. */
    public int moveIndex = -1;

    /** The ability's expanded tag declaration — engine tag indexes, as {@code Program.tags()} holds them. */
    public IntSet tags = IntSets.EMPTY_SET;

    /** Who cast it. Usually the damage source too, but not for a construct or a summon striking for its owner. */
    @Nullable
    public Ref<EntityStore> caster;

    public CastProvenance() {}

    public CastProvenance(int abilityId, int moveIndex, @Nullable IntSet tags, @Nullable Ref<EntityStore> caster)
    {
        this.abilityId = abilityId;
        this.moveIndex = moveIndex;
        this.tags = tags != null ? tags : IntSets.EMPTY_SET;
        this.caster = caster;
    }

    /** The provenance on a hit, or null when nothing stamped one — which means no ability built it. */
    @Nullable
    public static CastProvenance of(@Nullable Damage damage)
    {
        if (damage == null) return null;
        CastProvenance provenance = damage.getIfPresentMetaObject(KEY);
        return provenance != null && provenance.abilityId >= 0 ? provenance : null;
    }

    public static void stamp(@Nullable Damage damage, @Nullable CastProvenance provenance)
    {
        if (damage != null && provenance != null) damage.putMetaObject(KEY, provenance);
    }

    /** Whether the ability behind this hit declared a tag — already expanded, so this is one set test. */
    public boolean hasTag(int tagIndex) {
        return tagIndex >= 0 && this.tags.contains(tagIndex);
    }

    @Override
    public String toString() {
        return "CastProvenance{ability=" + this.abilityId + ", move=" + this.moveIndex
            + ", tags=" + this.tags.size() + "}";
    }
}
