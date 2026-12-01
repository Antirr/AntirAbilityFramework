package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.Modifier;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.StaticModifier;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Publishes a NAMED modifier onto one of a stat's BOUNDS — the standing counterpart to
 * {@link ModifyStatAction}, which moves a stat's current value.
 *
 * <p>The two are not variants of each other. {@code ModifyStat} is an event: heal 4, spend 12, and it
 * is done. This states a lasting fact — "while this holds, your maximum is higher" — and the fact
 * stays until something replaces or removes it. {@code Target} means the same thing on both (WHO
 * receives it); {@code Bound} is this action's own axis, naming which bound moves.
 *
 * <p>{@code Key} is what makes re-application safe. Two writes under the same key replace rather than
 * stack, so a level-up can simply re-publish the new magnitude without first working out what the old
 * one was. It also means the modifier can be found again to remove it, which is the whole teardown
 * story: {@code "Remove": true} drops it. It defaults to {@code "#AbilityId"} — derived, because a
 * hand-written name is one more thing for a removal elsewhere to spell differently.
 *
 * <p>Modifiers persist with the entity, so a published modifier survives a relog and nothing needs to
 * re-apply it on a timer. The flip side is that whatever publishes one owns removing it — an
 * abandoned key sits on the stat for the life of the character.
 *
 * <pre>{ "Type": "AddStatModifier", "Stat": "RctOutput", "Amount": "20 * (level - 1)" }
 * { "Type": "AddStatModifier", "Stat": "Health", "Key": "Stance", "Bound": "Max", "Mode": "Multiplicative", "Amount": 1.25 }
 * { "Type": "AddStatModifier", "Stat": "RctOutput", "Key": "RctMastery", "Remove": true }</pre>
 */
public class AddStatModifierAction implements Action
{
    private static final EnumCodec<Modifier.ModifierTarget> BOUND_CODEC = new EnumCodec<>(Modifier.ModifierTarget.class);
    private static final EnumCodec<StaticModifier.CalculationType> MODE_CODEC = new EnumCodec<>(StaticModifier.CalculationType.class);

    public static final BuilderCodec<AddStatModifierAction> CODEC = BuilderCodec.builder(AddStatModifierAction.class, AddStatModifierAction::new)
        .append(new KeyedCodec<>("Stat", Codec.STRING, true), (a, v) -> a.statId = v, a -> a.statId).add()
        .append(new KeyedCodec<>("Key", Codec.STRING), (a, v) -> a.key = v != null ? v : "", a -> a.key)
        .documentation("Optional override for the modifier's name. Left out it is derived from the ability that "
                + "published it (\"#AbilityId\"), which is what you want almost always — authoring a key by hand only "
                + "matters when one ability needs two independent modifiers on the SAME stat.").add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> a.amount = v, a -> a.amount)
        .documentation("Magnitude; scales per level, e.g. \"20 * (level - 1)\".").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target)
        .documentation("WHO receives it — Caster (default), Self, or the gathered Targets. Same meaning as on "
                + "ModifyStat.").add()
        .append(new KeyedCodec<>("Bound", BOUND_CODEC), (a, v) -> a.bound = v != null ? v : Modifier.ModifierTarget.MAX, a -> a.bound)
        .documentation("Which BOUND is modified: Max (default) or Min.").add()
        .append(new KeyedCodec<>("Mode", MODE_CODEC), (a, v) -> a.mode = v != null ? v : StaticModifier.CalculationType.ADDITIVE, a -> a.mode)
        .documentation("How Amount combines: Additive (default) or Multiplicative.").add()
        .append(new KeyedCodec<>("Remove", Codec.BOOLEAN), (a, v) -> a.remove = v != null && v, a -> a.remove)
        .documentation("Drops the modifier under Key instead of publishing one — the teardown half.").add()
        .build();

    /** The key an ability's modifiers are filed under when none is authored. */
    public static String keyFor(String abilityId) {
        return "#" + abilityId;
    }

    /**
     * Drops every modifier {@code abilityId} published under its derived key, across all stats.
     *
     * <p>Called by the unlearn path so teardown is never something an author has to remember. It
     * works only because the key is DERIVED: the framework can find what an ability left behind
     * without being told what it was, so adding a new modifier to an ability can never leave a
     * matching removal un-written. An authored {@code Key} opts out of this and is the caller's to
     * clean up — which is the real cost of overriding it.
     *
     * <p>Sweeps every stat index rather than tracking which were touched: unlearning is rare, the
     * stat table is small, and a removal for a key that isn't there is a no-op. Cheaper than the
     * bookkeeping that would be needed to know.
     */
    public static void removeAllFrom(EntityStatMap statMap, String abilityId)
    {
        if (statMap == null || abilityId == null || abilityId.isEmpty()) return;

        String key = keyFor(abilityId);
        int count = EntityStatType.getAssetMap().getNextIndex();
        for (int stat = 0; stat < count; stat++) statMap.removeModifier(stat, key);
        statMap.update();
    }

    private String statId;
    private String key = "";
    private ScaledFloat amount;
    private Anchor target = Anchor.Caster;
    private Modifier.ModifierTarget bound = Modifier.ModifierTarget.MAX;
    private StaticModifier.CalculationType mode = StaticModifier.CalculationType.ADDITIVE;
    private boolean remove;

    private int stat = Integer.MIN_VALUE;

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null || statId.isBlank())
        {
            ctx.error("AddStatModifier needs a \"Stat\"");
            return;
        }
        stat = EntityStatType.getAssetMap().getIndex(statId);
        if (stat == Integer.MIN_VALUE) ctx.error("AddStatModifier: unknown stat '" + statId + "'");

        if (!remove && amount == null) ctx.error("AddStatModifier needs an \"Amount\" (or \"Remove\": true)");
        if (amount != null) amount.resolve(ctx, "Amount");

        // Derived, not authored: the publishing ability already identifies the modifier uniquely, and
        // making every author invent a name invites two abilities colliding on the same string — or,
        // worse, a teardown that misses because the removal spelled it differently.
        if (key.isEmpty()) key = "#" + ctx.assetId();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (stat == Integer.MIN_VALUE) return;

        switch (target)
        {
            case Targets -> {
                for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]);
            }
            case Self -> apply(ctx, ctx.self);
            default -> apply(ctx, ctx.caster);
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> subject)
    {
        if (subject == null || !subject.isValid()) return;

        EntityStatMap statMap = ctx.ensureComponent(subject, EntityStatMap.getComponentType());
        if (statMap == null) return;

        if (remove) statMap.removeModifier(stat, key);
        else statMap.putModifier(stat, key, new StaticModifier(bound, mode, ctx.scaled(amount)));
        statMap.update();
    }
}
