package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.server.core.io.NetworkSerializable;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.network.AttributeModifierPacket;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;

import javax.annotation.Nonnull;

/**
 * A named modifier applied to an {@link EntityAttributeValue}.
 *
 * <h3>Target</h3>
 * {@link ModifierTarget#BASE} modifiers are applied to the raw base in the first computation
 * phase, producing an effective base. {@link ModifierTarget#VALUE} modifiers (the default) are
 * applied to the effective base in the second phase, producing the final current value.
 * This mirrors the GAS model where effects can target BaseValue or the derived CurrentValue.
 *
 * <h3>Operation</h3>
 * Within each phase, operations are applied in the order declared by
 * {@link EntityAttributeMap#getCalculationOrder()}:
 * <ul>
 *   <li>{@link ModifierOp#ADDITIVE} — adds to the running total</li>
 *   <li>{@link ModifierOp#MULTIPLICATIVE} — multiplies as {@code (1 + amount)};
 *       {@code 0.25} = +25 %, {@code -0.25} = −25 %</li>
 *   <li>{@link ModifierOp#OVERRIDE} — sets the phase result outright; if multiple OVERRIDEs
 *       are present the last one encountered wins — use distinct keys per source to get
 *       deterministic behaviour</li>
 * </ul>
 *
 * <h3>Persistence</h3>
 * {@link PersistenceType} declares whether a modifier survives a death wipe
 * ({@link AttributeService#clearModifiers(com.hypixel.hytale.component.Ref,
 * com.hypixel.hytale.component.Store, PersistenceType)}). The default is {@link PersistenceType#CLEAR}:
 * a modifier is temporary session state unless its source says otherwise. Sources whose grant lasts as
 * long as the thing granting it — traits, titles, archetypes/grades, equipment, and the derived modifiers
 * installed by attribute outputs — construct their modifiers with {@link PersistenceType#KEEP}.
 * Not to be confused with {@link ApplicationType}, which is about <em>where</em> a modifier is stored
 * (in the map vs folded straight into base), not how long it lives.
 */
public class AttributeModifier implements NetworkSerializable<AttributeModifierPacket>
{
    public static final BuilderCodec<AttributeModifier> CODEC;

    private double amount;
    private ModifierOp op = ModifierOp.ADDITIVE;
    private ModifierTarget target = ModifierTarget.VALUE;
    private ApplicationType applicationType = ApplicationType.PERSISTENT;
    private PersistenceType persistence = PersistenceType.CLEAR;

    public AttributeModifier() {}

    public AttributeModifier(double amount, @Nonnull ModifierOp op)
    {
        this(amount, op, ModifierTarget.VALUE);
    }

    public AttributeModifier(double amount, @Nonnull ModifierOp op, @Nonnull ModifierTarget target)
    {
        this(amount, op, target, ApplicationType.PERSISTENT);
    }

    public AttributeModifier(double amount, @Nonnull ModifierOp op, @Nonnull ModifierTarget target, @Nonnull ApplicationType applicationType)
    {
        this(amount, op, target, applicationType, PersistenceType.CLEAR);
    }

    public AttributeModifier(double amount, @Nonnull ModifierOp op, @Nonnull ModifierTarget target, @Nonnull PersistenceType persistence)
    {
        this(amount, op, target, ApplicationType.PERSISTENT, persistence);
    }

    public AttributeModifier(double amount, @Nonnull ModifierOp op, @Nonnull ModifierTarget target, @Nonnull ApplicationType applicationType, @Nonnull PersistenceType persistence)
    {
        this.amount = amount;
        this.op = op;
        this.target = target;
        this.applicationType = applicationType;
        this.persistence = persistence;
    }

    /**
     * A copy of this modifier marked {@link PersistenceType#KEEP} — for sources whose grant outlives
     * death (traits, titles, archetypes, equipment, output-derived modifiers). Returns a copy rather
     * than mutating: codec-decoded modifiers are shared definition state.
     */
    @Nonnull
    public AttributeModifier keep()
    {
        return persistence == PersistenceType.KEEP ? this
                : new AttributeModifier(amount, op, target, applicationType, PersistenceType.KEEP);
    }

    public double getAmount() {
        return amount;
    }

    public ModifierOp getOp() {
        return op;
    }

    public ModifierTarget getTarget() {
        return target;
    }

    public ApplicationType getApplicationType() {
        return applicationType;
    }

    public PersistenceType getPersistence() {
        return persistence;
    }

    // ── Network serialization ─────────────────────────────────────────────────
    @Override
    @Nonnull
    public AttributeModifierPacket toPacket()
    {
        return new AttributeModifierPacket(op, target, amount);
    }

    // ── VALUE-targeting factories (default) ───────────────────────────────────
    @Nonnull
    public static AttributeModifier additive(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.ADDITIVE, ModifierTarget.VALUE);
    }

    /** {@code 0.25} = +25 %, {@code -0.25} = −25 %. */
    @Nonnull
    public static AttributeModifier multiplicative(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.MULTIPLICATIVE, ModifierTarget.VALUE);
    }

    @Nonnull
    public static AttributeModifier override(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.OVERRIDE, ModifierTarget.VALUE);
    }

    // ── BASE-targeting factories ──────────────────────────────────────────────
    @Nonnull
    public static AttributeModifier additiveBase(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.ADDITIVE, ModifierTarget.BASE);
    }

    @Nonnull
    public static AttributeModifier multiplicativeBase(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.MULTIPLICATIVE, ModifierTarget.BASE);
    }

    @Nonnull
    public static AttributeModifier overrideBase(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.OVERRIDE, ModifierTarget.BASE);
    }

    // ── INSTANT factories (directly mutate base, not stored in modifier map) ──
    @Nonnull
    public static AttributeModifier additiveInstant(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.ADDITIVE, ModifierTarget.VALUE, ApplicationType.INSTANT);
    }

    @Nonnull
    public static AttributeModifier multiplicativeInstant(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.MULTIPLICATIVE, ModifierTarget.VALUE, ApplicationType.INSTANT);
    }

    @Nonnull
    public static AttributeModifier overrideInstant(double amount)
    {
        return new AttributeModifier(amount, ModifierOp.OVERRIDE, ModifierTarget.VALUE, ApplicationType.INSTANT);
    }

    static
    {
        CODEC = BuilderCodec.builder(AttributeModifier.class, AttributeModifier::new)
                .append(new KeyedCodec<>("Amount", Codec.DOUBLE), (m, v) -> m.amount = v != null ? v : 0.0, m -> m.amount).add()
                .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(ModifierOp.class)), (m, v) -> m.op = v != null ? v : ModifierOp.ADDITIVE, m -> m.op).add()
                .append(new KeyedCodec<>("Target", new EnumCodec<>(ModifierTarget.class)), (m, v) -> m.target = v != null ? v : ModifierTarget.VALUE, m -> m.target).add()
                .append(new KeyedCodec<>("ApplicationType", new EnumCodec<>(ApplicationType.class)), (m, v) -> m.applicationType = v != null ? v : ApplicationType.PERSISTENT, m -> m.applicationType).add()
                .append(new KeyedCodec<>("Persistence", new EnumCodec<>(PersistenceType.class)), (m, v) -> m.persistence = v != null ? v : PersistenceType.CLEAR, m -> m.persistence).add()
                .build();
    }

    public enum ModifierOp
    {
        ADDITIVE, MULTIPLICATIVE, OVERRIDE;

        public static final EnumCodec<ModifierOp> CODEC = new EnumCodec<>(ModifierOp.class, EnumCodec.EnumStyle.CAMEL_CASE);
    }

    public enum ModifierTarget
    {
        BASE, VALUE;

        public static final EnumCodec<ModifierTarget> CODEC = new EnumCodec<>(ModifierTarget.class, EnumCodec.EnumStyle.CAMEL_CASE);
    }

    public enum ApplicationType
    {
        PERSISTENT, INSTANT;

        public static final EnumCodec<ApplicationType> CODEC = new EnumCodec<>(ApplicationType.class, EnumCodec.EnumStyle.CAMEL_CASE);
    }

    /**
     * How long a modifier lives across a death wipe.
     *
     * <ul>
     *   <li>{@link #CLEAR} (default) — temporary session state: buffs, stances, overcharges,
     *       effect-driven modifiers. Dropped by a death clear.</li>
     *   <li>{@link #KEEP} — the grant lasts as long as its source does, and no event re-applies it
     *       after a respawn. Traits, titles, archetypes/grades, equipment, and output-derived
     *       modifiers.</li>
     * </ul>
     */
    public enum PersistenceType
    {
        CLEAR, KEEP;

        public static final EnumCodec<PersistenceType> CODEC = new EnumCodec<>(PersistenceType.class, EnumCodec.EnumStyle.CAMEL_CASE);
    }
}
