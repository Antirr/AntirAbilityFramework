package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.effectExtension.api.EffectStacks;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts an engine entity effect on someone.
 *
 * <pre>
 * { "ApplyEffect": "Reverse_Technique" }
 * { "ApplyEffect": { "Effect": "Burning", "Seconds": "4 + 0.5 * Level", "Target": "Target" } }
 * { "ApplyEffect": { "Effect": "Domain_Sure_Hit", "Seconds": 0 } }
 * { "ApplyEffect": { "Effect": "Fire_Buildup", "Stacks": 40, "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Seconds"}: overrides the asset's duration (absent uses the asset's). {@code 0} means
 *     infinite, not "expire immediately".</li>
 * <li>{@code "Stacks"}: build-up contributed per application. {@code EffectStacks} owns the ceiling,
 *     threshold and decay (the effect's {@code Stacking} extension), and the effect lands only on the
 *     application that reaches {@code TriggerAt}. No {@code Stacking} block acts as
 *     {@code MaxStacks=1, TriggerAt=1}. A count of zero or less applies nothing.</li>
 * <li>The asset index is resolved at compile and the asset re-read per use, so hot reloads land.</li>
 * <li>Application is deferred through {@link EntityEffects}: this can run inside a damage dispatch
 *     while the engine iterates the effect map, so a direct write would be a concurrent
 *     modification.</li>
 * </ul>
 */
public final class ApplyEffect implements IAction
{
    private final int effectIndex;
    @Nullable
    private final Value seconds;
    @Nullable
    private final Value stacks;
    private final Subject subject;

    public ApplyEffect(int effectIndex, @Nullable Value seconds, @Nullable Value stacks, Subject subject)
    {
        this.effectIndex = effectIndex;
        this.seconds = seconds;
        this.stacks = stacks;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Effect", "");
        if (id == null || id.isEmpty())
        {
            out.error("Effect", "an applied effect names the effect asset");
            return;
        }

        int index = indexOf(id);
        if (index == Integer.MIN_VALUE)
        {
            out.error("Effect", "'" + id + "' is not an entity effect");
            return;
        }

        // Absent and zero differ, so presence is tested.
        Value seconds = Bson.has(config, "Seconds")
            ? out.value(Bson.get(config, "Seconds"), "ApplyEffect.Seconds", 0.0f) : null;
        Value stacks = Bson.has(config, "Stacks")
            ? out.value(Bson.get(config, "Stacks"), "ApplyEffect.Stacks", 1.0f) : null;
        out.emit(new ApplyEffect(index, seconds, stacks, Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== ASSET LOOKUP ========================
    // Shared with RemoveEffect and ClearEffects. The asset map is null in unit tests and early setup,
    // so a missing map answers as an unknown id rather than throwing.
    /** The interned index for an effect id, or {@link Integer#MIN_VALUE}. */
    public static int indexOf(@Nullable String id)
    {
        if (id == null || id.isEmpty()) return Integer.MIN_VALUE;

        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        if (map == null) return Integer.MIN_VALUE;

        int index = map.getIndex(id);
        return index < 0 ? Integer.MIN_VALUE : index;
    }

    @Nullable
    static EntityEffect asset(int index)
    {
        if (index == Integer.MIN_VALUE || index < 0) return null;

        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        return map == null ? null : map.getAsset(index);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        if (target == null || commandBuffer == null) return;

        EntityEffect asset = asset(this.effectIndex);
        if (asset == null) return;

        // Build-up form: one slot per entity (sub-target 0).
        if (this.stacks != null)
        {
            int count = Math.round(this.stacks.get(ctx));
            if (count <= 0) return;
            if (!EffectStacks.addAndCheckTrigger(target, ctx.getStore(), commandBuffer, this.effectIndex, 0, count))
                return;
        }

        if (this.seconds == null)
        {
            EntityEffects.apply(target, commandBuffer, asset);
            return;
        }

        float duration = this.seconds.get(ctx);
        if (duration > 0.0f)
            EntityEffects.apply(target, commandBuffer, this.effectIndex, asset, duration, asset.getOverlapBehavior());
        else
            EntityEffects.applyInfinite(target, commandBuffer, this.effectIndex, asset);
    }
}
