package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.EffectScale;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.TitleRegistry;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.StatModifierEffect;
import me.antir.abilityframework.builtin.titles.data.effect.TitleEffectContext;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent;
import me.antir.abilityframework.builtin.titles.ui.TitleUI;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates synergies after every equip or unequip, checking only those that could be
 * affected by the title that changed. Runs after the equip/unequip handler.
 */
public class TitleSynergyHandler extends EntityEventSystem<EntityStore, TitleEquipEvent>
{
    public TitleSynergyHandler()
    {
        super(TitleEquipEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return TitleComponent.getComponentType();
    }

    // ── Context ───────────────────────────────────────────────────────────────────────────────────

    private record SynergyCtx(
        Ref<EntityStore> ref,
        Store<EntityStore> store,
        CommandBuffer<EntityStore> buffer,
        TitleComponent comp,
        List<Title> equipped
    ) {}

    private record ScaleCtx(
        Ref<EntityStore> ref,
        Store<EntityStore> store,
        CommandBuffer<EntityStore> buffer,
        EffectScale[] scales,
        boolean activate
    ) {}

    // ── Static lambdas (no captures) ─────────────────────────────────────────────────────────────

    private static final TitleRegistry.SynergyConsumer<SynergyCtx> CHECK_SYNERGY =
        (synergy, ctx) -> {
            boolean conditionMet = synergy.isConditionMet(ctx.equipped());
            boolean wasActive    = ctx.comp().getActiveSynergies().contains(synergy.getId());
            if (conditionMet == wasActive) return;

            TitleEffectContext effectCtx = new TitleEffectContext(ctx.ref(), ctx.store(), ctx.buffer(), synergy);
            if (conditionMet)
            {
                ctx.comp().getActiveSynergies().add(synergy.getId());
                for (ITitleEffect e : synergy.getBonusEffects()) e.apply(effectCtx);
                applyEffectScales(synergy.getEffectScales(), ctx.comp(), ctx.ref(), ctx.store(), ctx.buffer(), true);

                PlayerRef playerRef = ctx.store().getComponent(ctx.ref(), PlayerRef.getComponentType());
                if (playerRef != null && !synergy.getDisplayName().isEmpty())
                    TitleUI.showSynergyActivated(playerRef, synergy.getDisplayName());
            }
            else
            {
                ctx.comp().getActiveSynergies().remove(synergy.getId());
                for (ITitleEffect e : synergy.getBonusEffects()) e.remove(effectCtx);
                applyEffectScales(synergy.getEffectScales(), ctx.comp(), ctx.ref(), ctx.store(), ctx.buffer(), false);
            }
        };

    private static final TitleComponent.TitleConsumer<ScaleCtx> APPLY_SCALE =
        (title, ctx) -> {
            TitleEffectContext effectCtx = new TitleEffectContext(ctx.ref(), ctx.store(), ctx.buffer(), title);
            scaleEffects(title.getActiveEffects(),  ctx.scales(), effectCtx, ctx.activate(), false);
            scaleEffects(title.getPassiveEffects(), ctx.scales(), effectCtx, ctx.activate(), true);
        };

    private static final TitleComponent.TitleConsumer<List<Title>> COLLECT_EQUIPPED =
        (title, list) -> list.add(title);

    // ── Handler ───────────────────────────────────────────────────────────────────────────────────

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull TitleEquipEvent event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        TitleComponent comp = chunk.getComponent(index, TitleComponent.getComponentType());
        if (comp == null) return;

        List<Title> equipped = new ArrayList<>();
        comp.forEachEquippedTitle(equipped, COLLECT_EQUIPPED);

        SynergyCtx ctx = new SynergyCtx(ref, store, commandBuffer, comp, equipped);
        Title.getRegistry().forEachSynergyFor(event.title.getId(), event.title.getTags(), ctx, CHECK_SYNERGY);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────────────────────────

    private static void applyEffectScales(EffectScale[] scales, TitleComponent comp,
                                          Ref<EntityStore> ref, Store<EntityStore> store,
                                          CommandBuffer<EntityStore> buffer, boolean activate)
    {
        if (scales.length == 0) return;
        comp.forEachEquippedTitle(new ScaleCtx(ref, store, buffer, scales, activate), APPLY_SCALE);
    }

    private static void scaleEffects(ITitleEffect[] effects, EffectScale[] scales,
                                     TitleEffectContext ctx, boolean activate, boolean passiveEffects)
    {
        for (EffectScale scale : scales)
        {
            if (scale.isAffectsPassive() != passiveEffects) continue;
            float multiplier = activate ? scale.getMultiplier() : 1.0f;
            for (ITitleEffect effect : effects)
            {
                if (!(effect instanceof StatModifierEffect statEffect)) continue;
                if (scale.getTargetStat() != null && !scale.getTargetStat().equals(statEffect.getStat())) continue;
                statEffect.applyScaled(ctx, multiplier);
            }
        }
    }
}
