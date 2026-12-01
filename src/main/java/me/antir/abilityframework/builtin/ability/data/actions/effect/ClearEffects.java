package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * Strips the active effects matching a {@link Filter} ({@link RemoveEffect} takes off one named
 * effect).
 *
 * <pre>
 * { "ClearEffects": { "Debuffs": true, "Except": [ "Reverse_Technique" ] } }
 * { "ClearEffects": { "Only": [ "Poison", "Burn" ], "Max": 1 } }
 * { "ClearEffects": true }
 * </pre>
 *
 * <ul>
 * <li>Walks the active set and removes matches, rather than clearing and re-applying survivors
 *     (which would reset their durations and re-fire them).</li>
 * <li>{@code "Max"}: cap per run, for gradual cleansing. Clearing nothing is not a failure; guard
 *     with {@code HasEffect} when that matters.</li>
 * </ul>
 */
public final class ClearEffects implements IAction
{
    private final Filter filter;
    private final int max;
    private final Subject subject;

    public ClearEffects(Filter filter, int max, Subject subject)
    {
        this.filter = filter;
        this.max = max;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        int max = Bson.i(config, "Max", 0);
        out.emit(new ClearEffects(Filter.compile(config, out), max > 0 ? max : Integer.MAX_VALUE,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        if (target == null || commandBuffer == null) return;

        EffectControllerComponent controller = ctx.getComponent(target, EffectControllerComponent.getComponentType());
        if (controller == null) return;

        int cleared = 0;
        for (int index : controller.getActiveEffectIndexes())
        {
            if (cleared >= this.max) return;
            if (!this.filter.matches(index)) continue;

            EntityEffects.remove(target, commandBuffer, index);
            cleared++;
        }
    }

    /**
     * An effect predicate ({@code "Only"}, {@code "Except"}, {@code "Debuffs"}), shared with the
     * {@code HasEffect} guard so the guard and the work agree. Ids intern at compile; an unknown id is
     * a load error.
     */
    public static final class Filter
    {
        private static final int[] NO_INDEXES = new int[0];

        /** Empty = anything. */
        private final int[] only;
        private final int[] except;
        private final boolean debuffsOnly;

        public Filter(int[] only, int[] except, boolean debuffsOnly)
        {
            this.only = only;
            this.except = except;
            this.debuffsOnly = debuffsOnly;
        }

        public static Filter compile(@Nullable BsonDocument config, AbilityCompile out)
        {
            return new Filter(indexes(config, "Only", out), indexes(config, "Except", out),
                Bson.bool(config, "Debuffs", false));
        }

        private static int[] indexes(@Nullable BsonDocument config, String field, AbilityCompile out)
        {
            List<String> ids = Bson.strings(config, field);
            if (ids.isEmpty()) return NO_INDEXES;

            int[] resolved = new int[ids.size()];
            int count = 0;
            for (String id : ids)
            {
                int index = ApplyEffect.indexOf(id);
                if (index == Integer.MIN_VALUE) out.error(field, "'" + id + "' is not an entity effect");
                else resolved[count++] = index;
            }
            return count == resolved.length ? resolved : Arrays.copyOf(resolved, count);
        }

        public boolean matches(int effectIndex)
        {
            if (contains(this.except, effectIndex)) return false;
            if (this.only.length > 0) return contains(this.only, effectIndex);
            if (!this.debuffsOnly) return true;

            EntityEffect asset = ApplyEffect.asset(effectIndex);
            return asset != null && asset.isDebuff();
        }

        private static boolean contains(int[] indexes, int value)
        {
            for (int index : indexes)
            {
                if (index == value) return true;
            }
            return false;
        }
    }
}
