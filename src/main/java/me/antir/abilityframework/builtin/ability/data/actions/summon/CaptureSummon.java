package me.antir.abilityframework.builtin.ability.data.actions.summon;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Captures a beaten summon alive (the Subdue route of taming).
 *
 * <pre>
 * { "Query": { "Look": { "Range": 5 } } }
 * { "ForEach": { "Do": [ { "CaptureSummon": {} } ] } }
 * </pre>
 *
 * <p>Only the caster's own untamed Subdue summon at or below its {@code Taming} health threshold.
 * On success the tame record is written on the caster and the body removed. The kill route is
 * {@code SummonTamingSystems.KillTame}, on the damage event.
 */
public final class CaptureSummon implements IAction
{
    private final Subject subject;

    public CaptureSummon(Subject subject)
    {
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        out.emit(new CaptureSummon(Subject.of(config, "Target", out, Subject.Target)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        Ref<EntityStore> summon = this.subject.resolve(ctx);
        if (summon == null || !summon.isValid()) return;

        UUIDComponent casterUuid = commandBuffer.getComponent(caster, UUIDComponent.getComponentType());
        if (casterUuid == null) return;

        Summoned tag = ctx.getComponent(summon, Summoned.getComponentType());
        if (tag == null || !tag.isOwnedBy(casterUuid.getUuid())) return;
        if (tag.tamed || !tag.capturesAlive()) return;
        if (healthFraction(commandBuffer, summon) > tag.captureThreshold) return;

        if (!SummonTames.markTamed(commandBuffer, caster, tag.abilityId, TameRecord.TYPE_SUBDUE, ctx.tick())) return;

        // Also on the live tag, so same-tick readers agree with the owner's record.
        tag.tamed = true;

        Recall.remove(commandBuffer, caster, summon);
        ctx.worked = true;
    }

    private static float healthFraction(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        EntityStatMap stats = commandBuffer.getComponent(entity, EntityStatMap.getComponentType());
        if (stats == null) return 1.0f;
        EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
        if (health == null || health.getMax() <= 0.0f) return 1.0f;
        return health.get() / health.getMax();
    }
}
