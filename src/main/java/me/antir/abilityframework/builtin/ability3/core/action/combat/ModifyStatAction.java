package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Adds (or sets) a stat amount on the chosen subject: the gathered target buffer by
 * default ({@code "Target": "Targets"}), or the caster/self directly ({@code "Caster"} /
 * {@code "Self"}) — the latter heal/buff the caster with no query at all (no ForEachTarget).
 */
public class ModifyStatAction implements Action
{
    public enum Mode
    {
        Add,
        Set;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<ModifyStatAction> CODEC;

    // The authored id (JSON or code); interned to the index in link.
    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private Mode mode = Mode.Add;
    private CalculatorRef calculator;
    private Anchor target = Anchor.Targets;
    private boolean perSecond;

    public ModifyStatAction() {}

    public ModifyStatAction(String statName, ScaledFloat amount, Mode mode, CalculatorRef calculator)
    {
        this.statId = statName;
        this.amount = amount;
        this.mode = mode;
        this.calculator = calculator;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null)
        {
            ctx.error("ModifyStat is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
        amount.resolve(ctx, "Amount");
        if (calculator != null) calculator.resolve(ctx, "Calculator");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // PerSecond turns Amount into a rate: a sustained drip inside a channel should not change
        // strength when the channel's IntervalSeconds is retuned for smoothness. Opt-in, because the
        // one-shot use (a burst heal on cast) is the common one and must stay a flat amount.
        float base = perSecond ? (float) (ctx.scaled(amount) * ctx.pulseSeconds()) : ctx.scaled(amount);
        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster, base);
            case Self -> apply(ctx, ctx.self, base);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    apply(ctx, ctx.targets[i], base); // e.g. pending spawns inside OnSpawn, or despawned occupants
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> entity, float base)
    {
        if (entity == null || !entity.isValid()) return;
        EntityStatMap statMap = ctx.commandBuffer.getComponent(entity, EntityStatMap.getComponentType());
        if (statMap == null) return;
        float value = calculator != null ? base * calculator.compute(ctx, entity) : base;
        if (mode == Mode.Set) statMap.setStatValue(stat, value);
        else if (value != 0.0f) statMap.addStatValue(stat, value);
    }

    static
    {
        CODEC = BuilderCodec.builder(ModifyStatAction.class, ModifyStatAction::new)
                .append(new KeyedCodec<>("Stat", Codec.STRING, true), (action, value) -> action.statId = value, action -> action.statId).add()
                .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC, true), (action, value) -> action.amount = value, action -> action.amount).add()
                .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, value) -> a.mode = value, action -> action.mode).add()
                .append(new KeyedCodec<>("Calculator", CalculatorRef.CODEC), (action, value) -> action.calculator = value, action -> action.calculator)
                .documentation("Optional runtime multiplier on Amount, computed per subject.").add()
                .append(new KeyedCodec<>("Target", Anchor.CODEC), (action, value) -> action.target = value != null ? value : Anchor.Targets, action -> action.target)
                .documentation("Who to modify: Targets (default, the gathered buffer), Caster, or Self — Caster/Self need no ForEachTarget.").add()
                .append(new KeyedCodec<>("PerSecond", Codec.BOOLEAN), (action, value) -> action.perSecond = value != null && value, action -> action.perSecond)
                .documentation("Read Amount as a rate PER SECOND of channel rather than a flat amount per run — " + "for a sustained drip inside a Channeled OnTick, so retuning IntervalSeconds for smoothness " + "does not change how strong it is. Outside a channel one run counts as one game tick.").add()
                .build();
    }
}
