package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Steals a summon you don't own (supply it via a Ray query): the targeted NPC is unsummoned
 * and the caster gains its summon ability, with one of three severities applied to the
 * original owner:
 *
 * <ul>
 *   <li>{@code Cooldown} — owner keeps the ability + mastery, but it goes on a long cooldown;
 *       caster learns a fresh (level 1) copy.</li>
 *   <li>{@code Lock} — owner keeps the ability + mastery but it's suppressed (can't summon);
 *       caster learns a fresh copy.</li>
 *   <li>{@code Transfer} — owner loses the ability entirely; the caster receives it with the
 *       owner's full mastery (level + XP) and it counts as already tamed.</li>
 * </ul>
 *
 * <pre>
 * { "Type": "ForEachTarget", "Query": { "Type": "Ray", "Distance": 8, "Filter": { "IsConstruct": true } },
 *   "Actions": [ { "Type": "StealOwnership", "Mode": "Transfer" } ] }
 * </pre>
 */
public class StealOwnershipAction implements Action
{
    public enum Mode
    {
        Cooldown,
        Lock,
        Transfer;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<StealOwnershipAction> CODEC = BuilderCodec.builder(StealOwnershipAction.class, StealOwnershipAction::new)
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v, a -> a.mode).add()
        .append(new KeyedCodec<>("CooldownSeconds", ScaledFloat.CODEC), (a, v) -> a.cooldownSeconds = v, a -> a.cooldownSeconds)
        .documentation("Cooldown mode: how long to lock out the original owner's ability.").add()
        .build();

    private Mode mode = Mode.Cooldown;
    private ScaledFloat cooldownSeconds = ScaledFloat.of(300.0f);

    @Override
    public void link(LinkContext ctx)
    {
        cooldownSeconds.resolve(ctx, "CooldownSeconds");
    }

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
            if (tag == null || tag.abilityId == null || tag.abilityId.isEmpty()) continue;
            if (tag.isOwnedBy(casterUuid.getUuid())) continue; // not your own

            String abilityId = tag.abilityId;
            Ref<EntityStore> originalOwner = tag.owner(ctx.store);

            // Read the original owner's mastery BEFORE removing anything.
            int transferLevel = 1;
            int transferXp = 0;
            boolean ownerKnows = originalOwner != null && AbilityBooks.knows(ctx.store, originalOwner, abilityId);
            if (ownerKnows)
            {
                transferLevel = AbilityBooks.level(ctx.store, originalOwner, abilityId);
                transferXp = AbilityBooks.experienceOf(ctx.store, originalOwner, abilityId);
            }

            // Unsummon the stolen NPC (and drop it from the original owner's tracker).
            if (originalOwner != null)
            {
                SummonTracker ownerTracker = ctx.commandBuffer.getComponent(originalOwner, SummonTracker.getComponentType());
                UUIDComponent summonUuid = ctx.commandBuffer.getComponent(summon, UUIDComponent.getComponentType());
                if (ownerTracker != null && summonUuid != null) ownerTracker.remove(summonUuid.getUuid());
            }
            ctx.commandBuffer.removeEntity(summon, RemoveReason.REMOVE);

            // Severity on the original owner.
            switch (mode)
            {
                case Cooldown ->
                {
                    if (ownerKnows)
                        AbilityBooks.consumeCharge(ctx.commandBuffer, originalOwner, abilityId, ctx.tick(),
                            Math.max(1L, Math.round(cooldownSeconds.value(ctx) * ctx.tps())), ctx.tps(), 0);
                }
                case Lock ->
                {
                    // Scoped to this one ability, keyed by the thief so two thefts of different
                    // abilities never lift each other. Rides the same lock a domain uses, so the
                    // slot greys out and refuses to select wherever it sits in the loadout.
                    if (ownerKnows)
                        AbilityBooks.addLock(ctx.commandBuffer, originalOwner, "steal:" + casterUuid.getUuid() + ":" + abilityId,
                            Tags.EMPTY, new String[] {abilityId}, Tags.EMPTY);
                }
                case Transfer ->
                {
                    if (originalOwner != null) AbilityApi.unlearn(ctx.store, ctx.commandBuffer, originalOwner, abilityId);
                    AbilityData ownerData = originalOwner != null
                        ? ctx.commandBuffer.getComponent(originalOwner, AbilityData.getComponentType()) : null;
                    TameData.forget(ownerData, abilityId);
                }
            }

            // The caster gains the ability (with mastery on Transfer, fresh otherwise) and it's tamed for them.
            int grantLevel = mode == Mode.Transfer ? transferLevel : 1;
            AbilityApi.learn(ctx.store, ctx.commandBuffer, ctx.caster, abilityId, grantLevel);
            // No slot guard: banked xp is id-keyed and stands on its own, so it lands whether or not
            // the learn above found the caster a presentation slot.
            if (mode == Mode.Transfer) AbilityBooks.setExperience(ctx.commandBuffer, ctx.caster, abilityId, transferXp);

            AbilityData casterData = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
            TameData.markTamed(casterData, abilityId, TameData.TYPE_STOLEN);

            notify(ctx, "Stole " + abilityId + (mode == Mode.Transfer ? " (with its mastery)" : "") + ".");
            return; // steal one per cast
        }
    }

    private static void notify(AbilityContext ctx, String text)
    {
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text));
    }
}
