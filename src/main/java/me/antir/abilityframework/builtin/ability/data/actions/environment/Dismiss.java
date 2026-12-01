package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.EndReason;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.systems.ConstructSystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Ends a construct the caster filed under a name, the counterpart of {@link Spawn}.
 *
 * <pre>
 * { "Dismiss": "Domain" }
 * { "Dismiss": { "Ref": "Domain", "Reason": "Released" } }
 * { "Dismiss": { "Ref": "Pull_Orb", "All": true, "Reason": "Cancelled" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Ref"}: the {@code Spawn} {@code Group} or {@code Hold} name, the same one
 *     {@code Held.X} and {@code Tell} use.</li>
 * <li>Ends rather than deletes: runs {@code OnEnd} and the paced structure collapse, like expiry.</li>
 * <li>{@code "Reason"}: which {@code OnEnd} branch runs (default {@link EndReason#RELEASED}).</li>
 * <li>{@code "All"}: end every construct under the name, not just one.</li>
 * <li>The ref is forgotten immediately, so {@code Held.X} reads false during the collapse.</li>
 * <li>A cooldown that should start when the construct comes down is a {@code TriggerCooldown} beside
 *     this.</li>
 * </ul>
 */
public final class Dismiss implements IAction
{
    /** More members than this under one name is a bug. */
    private static final int MAX_SWEEP = 4096;

    private final int key;
    private final byte reason;
    private final boolean all;

    /** Whose refs to search; a construct closing itself needs {@code Owner}. */
    private final Subject subject;

    public Dismiss(int key, byte reason, boolean all, Subject subject)
    {
        this.key = key;
        this.reason = reason;
        this.all = all;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        String key = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Ref", null);
        if (key == null || key.isEmpty())
        {
            out.error("Ref", "names nothing to take down — write the Group a Spawn filed it under");
            return;
        }

        byte reason = EndReason.RELEASED;
        String named = Bson.str(config, "Reason", null);
        if (named != null && !named.isEmpty())
        {
            reason = EndReason.parse(named);
            if (reason < 0)
            {
                out.error("Reason", "'" + named + "' is not an end reason — write Expired, Depleted,"
                    + " Released (the default), Cancelled, OwnerLost, Killed or Blocked");
                reason = EndReason.RELEASED;
            }
        }

        // Interned, not looked up: this may compile before the Spawn that files the name.
        out.emit(new Dismiss(AbilityRefs.KEYS.intern(key), reason, Bson.bool(config, "All", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> holder = this.subject.resolve(ctx);
        AbilityRefs refs = ctx.getComponent(holder, AbilityRefs.getComponentType());
        if (refs == null) return;

        long tick = ctx.tick();
        int tps = ctx.tps();

        for (int taken = 0; taken < MAX_SWEEP; taken++)
        {
            Ref<EntityStore> held = refs.get(this.key, tick);
            if (held == null) return;

            ConstructEntity construct = commandBuffer.getComponent(held, ConstructEntity.getComponentType());
            // A Hold may file a player or mob under the name: stop, never forget or end it.
            if (construct == null) return;

            refs.forget(held);

            ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
            if (definition != null) ConstructSystems.end(commandBuffer, held, construct, definition,
                this.reason, tick, tps);
            ctx.worked = true;

            if (!this.all) return;
        }
    }
}
