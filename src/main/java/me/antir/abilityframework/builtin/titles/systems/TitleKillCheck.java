package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.systems.NPCSystems;
import me.antir.abilityframework.builtin.titles.api.TitleAPI;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.TitleRegistry;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.KillCountRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.TierProgressRequirement;

import javax.annotation.Nonnull;

public class TitleKillCheck extends NPCSystems.OnDeathSystem
{
    private record KillCtx(
        Ref<EntityStore> ref,
        Store<EntityStore> store,
        CommandBuffer<EntityStore> buffer,
        TitleComponent titles,
        RequirementProgressComponent progress,
        String npcType
    ) {}

    private static final TitleRegistry.TitleRequirementConsumer<KillCountRequirement, KillCtx> ON_KILL =
        (title, req, reqIndex, ctx) -> {
            if (ctx.titles().hasTitle(title.getId())) return;
            int count = ctx.progress().incrementProgress(req.progressKey(title.getId(), reqIndex), 1);
            if (count >= req.getTarget() && areAllRequirementsMet(title, ctx.progress()))
                TitleAPI.grantTitle(ctx.ref(), ctx.buffer(), title);
        };

    private static final TitleRegistry.TitleRequirementConsumer<TierProgressRequirement, KillCtx> ON_TIER =
        (title, req, reqIndex, ctx) -> {
            if (!req.matchesNpcType(ctx.npcType())) return;
            if (ctx.titles().hasTitle(title.getId())) return;
            TitleTierProgressCheck.addXp(ctx.ref(), ctx.buffer(), req.getProgressKey(), req.getXpPerKill());
        };

    private static final TitleComponent.TitleConsumer<KillCtx> CHECK_TIER_FOR_LEARNED =
        (learnedTitle, ctx) -> Title.getRegistry().forEachTitleWithRequirement(
            TierProgressRequirement.forPrevious(learnedTitle.getId()), ctx, ON_TIER);

    @Override
    public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent component,
                                 @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        String npcType = getNpcTypeId(ref, store);
        if (npcType == null || npcType.isEmpty()) return;

        Damage deathInfo = component.getDeathInfo();
        if (deathInfo == null) return;
        if (!(deathInfo.getSource() instanceof Damage.EntitySource entitySource)) return;

        Ref<EntityStore> killerRef = entitySource.getRef();
        if (!killerRef.isValid()) return;
        if (store.getComponent(killerRef, PlayerRef.getComponentType()) == null) return;

        RequirementProgressComponent prog = store.getComponent(killerRef, RequirementProgressComponent.getComponentType());
        if (prog == null) return;

        TitleComponent titles = store.getComponent(killerRef, TitleComponent.getComponentType());
        if (titles == null) return;

        KillCtx ctx = new KillCtx(killerRef, store, commandBuffer, titles, prog, npcType);
        Title.getRegistry().forEachTitleWithRequirement(KillCountRequirement.forNpc(npcType), ctx, ON_KILL);
        titles.forEachLearnedTitle(ctx, CHECK_TIER_FOR_LEARNED);
    }

    private static boolean areAllRequirementsMet(Title title, RequirementProgressComponent prog)
    {
        ITitleRequirement[] reqs = title.getRequirements();
        for (int i = 0; i < reqs.length; i++)
            if (prog.getProgress(reqs[i].progressKey(title.getId(), i)) < reqs[i].getTarget()) return false;
        return true;
    }

    /**
     * TODO: return the NPC role/type ID (e.g. {@code "Wolf_Black"}) for the dead entity.
     */
    private String getNpcTypeId(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        return null;
    }
}
