package me.antir.abilityframework.builtin.ability.data.actions.summon;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Removes the caster's own summons, the counterpart of {@link SummonNpc} (and its {@code Toggle}'s
 * second press).
 *
 * <pre>
 * { "Recall": "DivineDogs" }
 * { "Recall": { "Group": "DivineDogs" } }
 * { "Recall": { "All": true } }
 * </pre>
 *
 * <ul>
 * <li>Removes rather than kills, so on-death rules (like a permanent loss) do not fire.</li>
 * <li>{@code "Group"} defaults to the ability id, matching {@code SummonNpc}; {@code "All"} takes
 *     everything out regardless of group.</li>
 * </ul>
 */
public final class Recall implements IAction
{
    /** More live summons than this under one owner is a bug. */
    private static final int MAX_SWEEP = 4096;

    private final String group;
    private final int groupKey;

    public Recall(String group, int groupKey)
    {
        this.group = group;
        this.groupKey = groupKey;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        String group = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Group", null);

        if ((group == null || group.isEmpty()) && !Bson.bool(config, "All", false))
        {
            group = out.abilityId();
        }
        if (group == null) group = "";

        out.emit(new Recall(group, group.isEmpty() ? -1 : AbilityRefs.KEYS.intern(group)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        if (recall(ctx, commandBuffer, this.group, this.groupKey)) ctx.worked = true;
    }

    /**
     * Removes the caster's living summons of a group, clearing both ledgers.
     *
     * @return whether anything was taken down (a toggle reads this to tell recall from summon)
     */
    public static boolean recall(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer,
                                 String group, int groupKey)
    {
        Ref<EntityStore> caster = ctx.getCasterRef();

        // Collected first: removing during the visit would shift the array being walked.
        List<Ref<EntityStore>> alive = new ArrayList<>();
        SummonTames.forEachLive(commandBuffer, caster, group, ref ->
        {
            if (alive.size() < MAX_SWEEP) alive.add(ref);
        });
        if (alive.isEmpty()) return false;

        AbilityRefs refs = ctx.getComponent(caster, AbilityRefs.getComponentType());
        for (Ref<EntityStore> summon : alive)
        {
            if (refs != null) refs.forget(summon);
            remove(commandBuffer, caster, summon);
        }
        if (refs != null && groupKey >= 0 && refs.count(groupKey, ctx.tick()) == 0) refs.remove(groupKey);
        return true;
    }

    /** Drops one summon from the owner's saved book and removes it (not a kill). Shared with SummonNpc and CaptureSummon. */
    static void remove(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, Ref<EntityStore> summon)
    {
        Summoned tag = commandBuffer.getComponent(summon, Summoned.getComponentType());
        UUIDComponent uuid = commandBuffer.getComponent(summon, UUIDComponent.getComponentType());
        if (uuid != null)
            SummonTames.removeLive(commandBuffer, caster, tag != null ? tag.abilityId : null, uuid.getUuid());
        commandBuffer.tryRemoveEntity(summon, RemoveReason.REMOVE);
    }
}
