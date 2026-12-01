package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.InteractionManager;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Fires a {@code RootInteraction} asset on an entity, handing it to the engine's own chain runner.
 *
 * <pre>
 * { "RunInteraction": "Ability_Fireball_Cast" }
 * { "RunInteraction": { "Interaction": "Sword_Heavy_Swing", "Type": "Primary" } }
 * { "RunInteraction": { "Interaction": "Impact_Reaction", "Target": "Target" } }
 * </pre>
 *
 * The only route to effects that ride the interaction packet alone: model trails, client-chosen
 * first-person particles ({@code Particles} vs {@code FirstPersonParticles}), and zoom /
 * {@code HideFirstPersonHeldItem}. Everything else should use the framework's own per-cast verbs.
 *
 * <ul>
 * <li>The chain is queued on the entity's {@link InteractionManager} and runs outside this cast:
 *     nothing waits for it or reads its result, so use it only for presentation.</li>
 * <li>Entities without an {@code InteractionManager} (most bare NPCs, every construct) silently
 *     get nothing.</li>
 * </ul>
 */
public final class RunInteraction implements IAction
{
    /** Interned {@code RootInteraction} index, resolved when it fires. */
    private final int interaction;
    private final InteractionType type;
    private final Subject subject;

    public RunInteraction(int interaction, InteractionType type, Subject subject)
    {
        this.interaction = interaction;
        this.type = type;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    /** {@code { "RunInteraction": "Ability_Cast_Fx" }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Interaction", "");
        if (id == null || id.isEmpty())
        {
            out.error("Interaction", "a run interaction names the root interaction");
            return;
        }

        IndexedLookupTableAssetMap<String, RootInteraction> map = RootInteraction.getAssetMap();
        int index = map == null ? Integer.MIN_VALUE : map.getIndex(id);
        if (index == Integer.MIN_VALUE || index < 0)
        {
            out.error("Interaction", "'" + id + "' is not a root interaction");
            return;
        }

        // Use is the item-independent channel; Primary would act as a click with the held item.
        InteractionType type = InteractionType.Use;
        if (Bson.has(config, "Type"))
        {
            type = Bson.enumOf(InteractionType.class, config, "Type");
            if (type == null)
            {
                out.error("Type", "'" + Bson.str(config, "Type", "") + "' is not an interaction type");
                return;
            }
            // Equipped needs an equipment slot an ability cannot name.
            if (type == InteractionType.Equipped)
            {
                out.error("Type", "\"Equipped\" needs an equipment slot an ability has no way to name");
                return;
            }
        }

        out.emit(new RunInteraction(index, type, Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> who = this.subject.resolve(ctx);
        if (who == null) return;

        RootInteraction root = RootInteraction.getAssetMap().getAsset(this.interaction);
        if (root == null) return;

        InteractionManager manager = ctx.getComponent(who,
            InteractionModule.get().getInteractionManagerComponent());
        if (manager == null) return;

        InteractionContext context = InteractionContext.forInteraction(manager, who, this.type, ctx.getStore());
        // Queued, not executed: executing here would run the first step on a foreign command buffer
        // and the owner would tick it again the same tick.
        InteractionChain chain = manager.initChain(this.type, context, root, false);
        manager.queueExecuteChain(chain);
        ctx.worked = true;
    }
}
