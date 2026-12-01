package me.antir.abilityframework.builtin.ability3.data.damage;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * A {@link Damage.Source} for damage that originates from an ability.
 *
 * <p>Extends the engine's {@link Damage.EntitySource} so it carries the caster ref (available via
 * {@link #getRef()}) and participates in every engine system that inspects an entity source
 * (death messages, kill feed, EntityStatOnHit, ...). On top of that it carries the framework-level
 * identity of <em>which</em> ability fired: {@link #getAbilityId()} and {@link #getAbilityLevel()}.
 *
 * <p>Content plugins subclass this to attach their own as-of-cast attacker snapshot (grade, traits,
 * resource output, ...) as strongly-typed fields, so defensive pipeline systems can
 * {@code instanceof}-check and read them without a metadata-key sprawl. Keep subclass fields
 * <b>immutable snapshots</b> captured at fire time — the {@code Damage} event may be queued/deferred
 * and the caster's live state can change (or the caster despawn) before the hit resolves.
 *
 * <p><b>Two refs.</b> {@link #getCaster()} is what swung, which for a construct's hit is the
 * construct. {@link #getRef()} is who answers for it, which is that construct's owner. They are the
 * same entity for an ordinary cast. The split is there because a construct carries no
 * {@code EntityStatMap}, and an NPC handed one as its attacker files it as a hostile and then dies
 * inside the engine's {@code TargetStatPercentageCondition}, which reads that map behind an
 * {@code assert} and so dereferences null on a live server. The gen-4 {@code AbilitySource} explains it
 * in full; this is the same fix in the shipping framework.
 *
 * @see DamageModifiers for the mutable, per-hit accumulator that rides as event metadata instead.
 */
public class AbilitySource extends Damage.EntitySource
{
    /** What actually swung: the construct itself for a construct's hit, the caster otherwise. */
    protected final Ref<EntityStore> caster;

    protected final String abilityId;
    protected final int abilityLevel;

    /** A hit with nobody behind the caster: responsible and caster are the same entity. */
    public AbilitySource(Ref<EntityStore> caster, String abilityId, int abilityLevel)
    {
        this(caster, caster, abilityId, abilityLevel);
    }

    /**
     * @param caster      what swung, which a construct's hit answers with the construct
     * @param responsible who answers for it, which is that construct's owner
     */
    public AbilitySource(Ref<EntityStore> caster, Ref<EntityStore> responsible, String abilityId, int abilityLevel)
    {
        super(responsible);
        this.caster = caster;
        this.abilityId = abilityId;
        this.abilityLevel = abilityLevel;
    }

    /** What swung: the construct for a construct's hit, the caster for everything else. */
    public Ref<EntityStore> getCaster() {
        return this.caster;
    }

    /** Identifies which ability produced this damage (the ability asset id). */
    public String getAbilityId() {
        return abilityId;
    }

    /** The effective level of the ability at cast time (for scaling / display). */
    public int getAbilityLevel() {
        return abilityLevel;
    }
}
