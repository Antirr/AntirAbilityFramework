package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.SummonTamingSystems;

/**
 * Subdue capture: for each target (supply the caster's own low-HP Subdue summon via a Ray
 * query with {@code OwnedByCaster}), if it is the caster's untamed Subdue summon and its
 * health is at/below its {@code SubdueThreshold}, it is captured alive — marked tamed on the
 * caster ({@link TameData} record, so future summons spawn allied) and desummoned. The "subdue
 * it, then capture it" half of Subdue taming; the one-shot-kill shortcut is handled by
 * {@link SummonTamingSystems}.
 *
 * <pre>
 * { "Type": "ForEachTarget",
 *   "Query": { "Type": "Ray", "Distance": 6, "Filter": { "OwnedByCaster": true } },
 *   "Actions": [ { "Type": "CaptureSummon" } ] }
 * </pre>
 */
public class CaptureSummonAction implements Action
{
    public static final BuilderCodec<CaptureSummonAction> CODEC =
        BuilderCodec.builder(CaptureSummonAction.class, CaptureSummonAction::new).build();

    @Override
    public void execute(AbilityContext ctx)
    {
        UUIDComponent casterUuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        if (casterUuid == null) return;

        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> summon = ctx.targets[i];
            if (summon == null || !summon.isValid()) continue;

            Construct tag = ctx.commandBuffer.getComponent(summon, Construct.getComponentType());
            if (tag == null || !tag.isOwnedBy(casterUuid.getUuid())) continue;

            SummonTaming taming = ctx.commandBuffer.getComponent(summon, SummonTaming.getComponentType());
            if (taming == null || taming.tamed || !taming.capturesAlive()) continue;

            if (healthFraction(ctx, summon) > taming.captureThreshold)
            {
                notify(ctx, "It's not weak enough to capture yet.");
                continue;
            }

            AbilityData casterData = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
            TameData.markTamed(casterData, tag.abilityId, TameData.TYPE_SUBDUE);

            SummonTracker tracker = ctx.commandBuffer.getComponent(ctx.caster, SummonTracker.getComponentType());
            if (tracker != null)
            {
                UUIDComponent summonUuid = ctx.commandBuffer.getComponent(summon, UUIDComponent.getComponentType());
                if (summonUuid != null) tracker.remove(summonUuid.getUuid());
            }
            ctx.commandBuffer.removeEntity(summon, RemoveReason.REMOVE);
            notify(ctx, "Captured " + tag.abilityId + " — it's yours now.");
        }
    }

    private static float healthFraction(AbilityContext ctx, Ref<EntityStore> entity)
    {
        EntityStatMap stats = ctx.commandBuffer.getComponent(entity, EntityStatMap.getComponentType());
        if (stats == null) return 1.0f;
        EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
        if (health == null || health.getMax() <= 0.0f) return 1.0f;
        return health.get() / health.getMax();
    }

    private static void notify(AbilityContext ctx, String text)
    {
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text));
    }
}
