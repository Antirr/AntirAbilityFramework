package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;

import javax.annotation.Nullable;

/**
 * A polymorphic, JSON-authorable descriptor that rides on a {@link Damage} event as metadata.
 *
 * <p>Framework-level and generation-neutral on purpose. A descriptor says what a hit IS — cursed,
 * bleeding, aimed at a limb, thrown by a weapon that executes — and that is a claim about the game,
 * not about which ability system happened to build the event. So it lives here beside
 * {@link DamageComposition} and {@link CastProvenance} rather than inside one ability generation:
 * gen-3 authors them on {@code DealDamageAction}, gen-4 on its own {@code DealDamage} verb, items
 * supply them as extension defaults through {@link DamageMetadataItems}, and plain Java stamps them
 * with {@link #stamp}. One type serves all four, and a host project registers its descriptors once
 * (through {@link DamageMetadataRegistry}) instead of once per generation.
 *
 * <p>This is the <em>authoring/stamping</em> abstraction only. Storage stays typed: each concrete
 * type owns its own {@link MetaKey} (returned by {@link #key()}), so reader systems fetch their
 * descriptor by its concrete key — {@code damage.getIfPresentMetaObject(MyMeta.KEY)} — instead of
 * iterating a polymorphic list and {@code instanceof}-ing. One instance of each type per event.
 *
 * <p>Two ways a descriptor influences the number, and they must not blur:
 * <ul>
 *   <li><b>Qualitative</b> — type/nature/flags the descriptor carries are <em>read</em> by
 *       boost/reduction {@link com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem}s.</li>
 *   <li><b>Quantitative</b> — an attacker-side numeric effect known at cast goes through
 *       {@link #contribute} into the one {@link DamageModifiers} accumulator, which
 *       {@link FoldDamageModifiersSystem} collapses. Never call
 *       {@code damage.setAmount(...)} from a descriptor — that reintroduces the order-leak
 *       {@code DamageModifiers} exists to prevent.</li>
 * </ul>
 *
 * <p>A descriptor is NOT how a fighter's own body speaks — that is {@link DamageProfile}, which is
 * granted per entity and reaches hits from abilities its author never saw. A descriptor is what one
 * authored blow (or one held weapon) says about itself.
 */
public interface IDamageMetadata
{
    /**
     * The typed key this descriptor stores itself under on the event. Each concrete type declares
     * a {@code public static final MetaKey<Self> KEY} on {@link Damage#META_REGISTRY} and returns
     * it here. Null-default ({@code registerMetaObject()}) so a hit with no descriptor stays empty.
     */
    MetaKey<? extends IDamageMetadata> key();

    /**
     * A deep copy safe to mutate on a single event. Authored instances are shared flyweights (one
     * per ability asset / item default), so the stamp path copies before attaching — otherwise a
     * runtime mutation (e.g. a reduction system clearing a flag) corrupts the template for every
     * future hit.
     */
    IDamageMetadata copy();

    /**
     * Optional attacker-side numeric contribution, folded into the accumulator at stamp time. Sees
     * only the two refs the blow is between — anything depending on live defender state belongs in a
     * reader system instead, and anything depending on cast state belongs in the number the verb
     * already computed. Pure descriptors leave this default.
     *
     * <p>Both refs are <b>nullable</b>: they are non-null on the ability path, but null when the
     * descriptor was stamped from a held-item default on a plain melee hit (no ability cast), where
     * the event is being built by the engine and there is nothing to hand over. A contribution that
     * needs either must null-check; self-contained numerics (the descriptor's own authored fields)
     * ignore them, which is the overwhelmingly common case.
     */
    default void contribute(@Nullable Ref<EntityStore> attacker, @Nullable Ref<EntityStore> target,
                            DamageModifiers mods)
    {
    }

    /**
     * Fuses {@code other}'s data into this descriptor — the default item-vs-ability policy. Called on
     * the descriptor already present on the event (the higher-precedence one, e.g. ability-authored)
     * with the lower-precedence one ({@code other}, e.g. a held-weapon default) of the SAME type, so
     * {@code this} should win on scalar conflicts while pulling in what {@code other} adds (fill
     * unset scalars, union list-like fields, OR flags, stack additive counters).
     *
     * <p>Must only READ {@code other}, never mutate it ({@code other} may be a shared item flyweight).
     * Numeric contributions ({@link #contribute}) are folded per-source separately, so do NOT merge
     * those here or they double-count. Default keeps {@code this} unchanged (no fusion).
     */
    default void mergeFrom(IDamageMetadata other)
    {
    }

    /**
     * Stamps {@code meta} onto {@code damage} under its own typed key. The cast is safe by the
     * {@link #key()} contract: a descriptor's key is the key whose value type is the descriptor's
     * own type, so reads through the concrete {@code KEY} return the right type.
     */
    @SuppressWarnings("unchecked")
    static void stamp(Damage damage, IDamageMetadata meta)
    {
        damage.putMetaObject((MetaKey<IDamageMetadata>) meta.key(), meta);
    }

    /**
     * Copies {@code authored} onto {@code damage} and folds its numeric contribution, the whole of
     * what an ability verb does with one descriptor.
     *
     * <p>The copy is what gets stamped — {@code authored} is the asset's shared flyweight — and the
     * fold is recorded against the trace, so {@code /aaf debug} can say which descriptor moved the
     * number. Both ability generations go through here so neither can drift from the other.
     */
    static void apply(Damage damage, IDamageMetadata authored, @Nullable Ref<EntityStore> attacker,
                      @Nullable Ref<EntityStore> target)
    {
        IDamageMetadata copy = authored.copy();
        stamp(damage, copy);

        DamageModifiers mods = damage.getMetaObject(DamageModifiers.KEY);
        float flat = mods.flatBonus, mult = mods.multiplier, pen = mods.penetration;
        copy.contribute(attacker, target, mods);
        DamageTrace.recordDelta(damage, "ability meta", copy, mods, flat, mult, pen);
    }
}
