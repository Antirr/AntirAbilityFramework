package me.antir.abilityframework.builtin.ability.data.actions.selection;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Spawn;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Carry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Facing;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Sweep;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Acts on something the caster is holding, in ITS context rather than the caster's.
 *
 * <pre>
 * { "Tell": { "Ref": "Controlled", "State": "Launched" } }
 * { "Tell": { "Ref": "Controlled", "Do": [ { "Move": "Still" } ] } }
 * { "Tell": { "Ref": "Controlled", "Set": { "Damage": "18 + 2 * Level", "Bite": "@MaxRadius" } } }
 * { "Tell": { "Ref": "Compressed_Blood", "State": "Summoned", "Into": "Lance_Mouth" } }
 * { "Tell": { "Ref": "Controlled", "Become": "Blue_Maximum",
 *             "Keep": [ "Reach", "Smoothing" ],
 *             "Set": { "Life": "Held.Controlled.Life + @MaxPromoteLife" } } }
 * </pre>
 *
 * <ul>
 * <li>{@code State}: the preferred form; the construct file says what the state means.
 *     {@code Do}: a one-off body, run with the construct as caster (its params, position and
 *     damage origin).</li>
 * <li>{@code Into}: re-file the construct under another ref key, taking it out of a shared stock.</li>
 * <li>{@code Set}: re-stamp the named params in the caller's context, resolved by name at runtime;
 *     missing params are skipped silently. Does not move the lifetime (use the {@code Lifetime}
 *     verb).</li>
 * <li>{@code Become}: replace the held construct with another definition, for changes a re-stamp
 *     cannot reach (model, hitbox, states, pulse rates). Keeps position, heading, state (by name),
 *     group, refs, owner, marks and data; params come from the new file's defaults. The old one is
 *     removed silently (no {@code OnEnd}).</li>
 * <li>{@code Keep} (with {@code Become}): params carried over by name. {@code Keep} and {@code Set}
 *     resolve while the old construct still stands, so {@code Held.<Ref>.Life} reads what it had
 *     left.</li>
 * <li>{@code Do} beside {@code Become} is a load error: the replacement is not live until the flush.</li>
 * </ul>
 */
public final class Tell implements IAction
{
    private final int key;

    /** Null when this only runs a body. */
    @Nullable
    private final String state;

    private final ActionList body;

    /**
     * Ref key to re-file the construct under, or 0. Claiming one member of a stock this way stops
     * later moves (which take a group's first survivor) from reaching the one already in use.
     */
    private final int into;

    /** Param names re-stamped by {@code Set}, parallel to {@link #setValues}. */
    private final String[] setNames;

    /** Resolved in the caller's context. */
    private final Value[] setValues;

    /** Interned construct id for {@code Become}, or -1. */
    private final int become;

    /** Params carried across by name (the two files need not order params alike). */
    private final String[] keepNames;

    public Tell(int key, @Nullable String state, ActionList body, int into,
                String[] setNames, Value[] setValues, int become, String[] keepNames)
    {
        this.become = become;
        this.keepNames = keepNames;
        this.key = key;
        this.state = state;
        this.body = body;
        this.into = into;
        this.setNames = setNames;
        this.setValues = setValues;
    }

    private static final String[] NO_NAMES = new String[0];
    /** For {@link Spawn#stamp} with nothing overridden. */
    private static final int[] NO_SLOTS = new int[0];

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String key = Bson.str(config, "Ref", null);
        if (key == null || key.isEmpty())
        {
            out.error("Ref", "names nothing that is being held");
            return;
        }

        String state = Bson.str(config, "State", null);
        String into = Bson.str(config, "Into", null);
        // A block: it runs on another entity, so it cannot park on this cast's program counter.
        ActionList actions = out.block(Bson.get(config, "Do"), "Do", AbilityCompile.Reach.CONDITIONAL);

        int become = -1;
        String named = Bson.str(config, "Become", null);
        if (named != null && !named.isEmpty())
        {
            // The '#' asset sigil is optional here.
            become = ConstructEntityRegistry.intern(named.charAt(0) == '#' ? named.substring(1) : named);

            if (!actions.isEmpty())
            {
                out.error("Do", "cannot run beside \"Become\": the replacement does not exist as a"
                    + " live entity until this tick flushes, so there is nothing to run it on. Put"
                    + " what the new construct should do in ITS Do or in the OnEnter of the state it"
                    + " arrives in, and what the caster should do beside this Tell");
                return;
            }
        }

        String[] keepNames = NO_NAMES;
        List<String> kept = Bson.strings(config, "Keep");
        if (!kept.isEmpty())
        {
            if (become < 0)
            {
                out.error("Keep", "only means something beside \"Become\" — an ordinary Tell already"
                    + " keeps every param it does not name in a Set");
                return;
            }
            keepNames = kept.toArray(NO_NAMES);
        }

        BsonDocument set = Bson.doc(config, "Set");
        String[] setNames = NO_NAMES;
        Value[] setValues = Value.EMPTY_ARRAY;
        if (set != null)
        {
            setNames = new String[set.size()];
            setValues = new Value[set.size()];
            int written = 0;
            out.push("Set");
            try
            {
                for (Map.Entry<String, BsonValue> field : set.entrySet())
                {
                    if (Bson.isComment(field.getKey())) continue;
                    setNames[written] = field.getKey();
                    setValues[written] = out.value(field.getValue(), field.getKey(), 0.0f);
                    written++;
                }
            }
            finally
            {
                out.pop();
            }
            setNames = Arrays.copyOf(setNames, written);
            setValues = Arrays.copyOf(setValues, written);
        }

        if (state == null && actions.isEmpty() && into == null && setNames.length == 0 && become < 0)
        {
            out.error("Tell", "says nothing to do — give it a State, a Set, a Become, an Into, a Do,"
                + " or any of them");
            return;
        }
        out.emit(new Tell(AbilityRefs.KEYS.intern(key), state, actions,
            into == null || into.isEmpty() ? 0 : AbilityRefs.KEYS.intern(into), setNames, setValues,
            become, keepNames));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        AbilityRefs refs = ctx.getComponent(ctx.getCasterRef(), AbilityRefs.getComponentType());
        Ref<EntityStore> held = refs != null ? refs.get(this.key, ctx.tick()) : null;
        // Not a failure; the ability's own guard decides whether a lost hold matters.
        if (held == null) return;

        // Handles its own re-filing: the result is a different entity.
        if (this.become >= 0)
        {
            become(ctx, refs, held);
            return;
        }

        // Re-file and re-stamp before the state change, so OnEnter sees the new filing and params.
        if (this.into != 0 && this.into != this.key)
        {
            refs.forget(held);
            refs.spawned(this.into, held, ctx.tick());
        }

        if (this.setNames.length > 0) restamp(ctx, held);

        if (this.state != null && !enter(ctx, held)) return;
        if (this.body.isEmpty())
        {
            ctx.worked = true;
            return;
        }

        AbilityContext inner = AbilitySystems.contextOn(ctx.getStore(), held,
            ctx.program(), ctx.getLevel(), ctx.tick(), ctx.tps());
        this.body.run(inner);
        ctx.worked = true;
    }

    /**
     * Writes the named params, resolved in the caller's context. A params array saved before the file
     * gained a param is first grown from the definition's defaults, evaluated against the entity's
     * existing params.
     */
    private void restamp(AbilityContext ctx, Ref<EntityStore> held)
    {
        ConstructEntity construct = ctx.getStore().getComponent(held, ConstructEntity.getComponentType());
        if (construct == null) return;

        ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
        if (definition == null) return;

        int count = definition.paramCount();
        if (construct.params.length < count)
        {
            float[] grown = Arrays.copyOf(construct.params, count);
            float[] outer = ctx.stamped;
            ctx.stamped = grown;
            try
            {
                for (int slot = construct.params.length; slot < count; slot++)
                {
                    Value fallback = definition.paramDefault(slot);
                    grown[slot] = fallback != null ? fallback.get(ctx) : 0.0f;
                }
            }
            finally
            {
                ctx.stamped = outer;
            }
            construct.params = grown;
        }

        for (int i = 0; i < this.setNames.length; i++)
        {
            int slot = definition.paramSlot(this.setNames[i]);
            if (slot >= 0 && slot < construct.params.length)
                construct.params[slot] = this.setValues[i].get(ctx);
        }
    }

    // ======================== BECOME ========================
    /**
     * Replaces the held construct. Order matters:
     *
     * <ol>
     *   <li>read position, heading and state while the old one exists;</li>
     *   <li>resolve params (new defaults, then {@code Keep}, then {@code Set}) while it still exists;</li>
     *   <li>clone its data and marks;</li>
     *   <li>remove it silently;</li>
     *   <li>assemble, transfer state and belongings, add, re-file.</li>
     * </ol>
     *
     * Uses {@link Spawn#holderFor}, not {@code Spawn.place}, so state, group and charge group are set
     * before the add (otherwise the orb is visibly still for a tick).
     */
    private void become(AbilityContext ctx, AbilityRefs refs, Ref<EntityStore> held)
    {
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        ConstructEntityDefinition next = ConstructEntityRegistry.of(this.become);
        if (next == null) return;

        ConstructEntity old = commandBuffer.getComponent(held, ConstructEntity.getComponentType());
        // Only constructs: a Hold also files players and mobs.
        if (old == null) return;

        TransformComponent transform = commandBuffer.getComponent(held, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d at = new Vector3d(transform.getPosition());
        // Its own heading, so an orb in flight keeps going. Null falls back to the caster's look.
        Vector3d heading = Aim.direction(commandBuffer, held);

        ConstructEntityDefinition previous = ConstructEntityRegistry.of(old.def);
        // By name, since state indices differ between files. An explicit State wins.
        String stateName = this.state != null ? this.state
            : previous != null ? previous.states().name(old.state) : null;

        float[] params = Spawn.stamp(ctx, next, NO_SLOTS, Value.EMPTY_ARRAY);
        keep(previous, next, old, params);
        for (int i = 0; i < this.setNames.length; i++)
        {
            int slot = next.paramSlot(this.setNames[i]);
            if (slot >= 0 && slot < params.length) params[slot] = this.setValues[i].get(ctx);
        }

        // Cloned: the removal still walks the originals.
        AbilityDataComponent data = commandBuffer.getComponent(held, AbilityDataComponent.getComponentType());
        AbilityDataComponent carried = data != null ? (AbilityDataComponent) data.clone() : null;
        DynamicMarkers marks = commandBuffer.getComponent(held, DynamicMarkers.getComponentType());
        DynamicMarkers worn = marks != null && !marks.isEmpty() ? (DynamicMarkers) marks.clone() : null;

        // Silently: `ended` blocks OnEnd and other teardown this tick; `handedBack` stops the removal
        // sweep returning carried data home, since it moves to the replacement.
        refs.forget(held);
        old.ended = true;
        old.handedBack = true;
        commandBuffer.tryRemoveEntity(held, RemoveReason.REMOVE);

        float[] outer = ctx.stamped;
        ctx.stamped = params;
        float lifetime;
        float pulse;
        try
        {
            lifetime = next.lifetime() != null ? next.lifetime().get(ctx) : 0.0f;
            pulse = next.pulse() != null ? next.pulse().get(ctx) : 0.0f;
        }
        finally
        {
            ctx.stamped = outer;
        }

        Holder<EntityStore> holder = Spawn.holderFor(ctx, next, at,
            new Facing.Pose(heading, 0.0f, false), params, lifetime, pulse, old.group,
            Sweep.NONE, next.carry());

        ConstructEntity born = holder.getComponent(ConstructEntity.getComponentType());
        if (born != null)
        {
            int state = stateName != null ? next.states().indexOf(stateName) : AbilityStates.UNKNOWN;
            // An unknown state name wakes in the default.
            if (state != AbilityStates.UNKNOWN) born.state = (byte) state;

            // Keep the charge ladder the chant was poured onto, even if a different ability promotes.
            if (old.chargeGroup >= 0 && old.chargeGroup != born.chargeGroup)
            {
                born.chargeGroup = old.chargeGroup;
                Carry.arm(born, next.carry(), born.chargeGroup);
            }
            // Replaces whatever holderFor handed over: the old orb's data is the real handover.
            if (carried != null) holder.putComponent(AbilityDataComponent.getComponentType(), carried);
        }
        if (worn != null) holder.putComponent(DynamicMarkers.getComponentType(), worn);

        Ref<EntityStore> spawned = commandBuffer.addEntity(holder, AddReason.SPAWN);
        if (old.group != 0) refs.spawned(old.group, spawned, ctx.tick());
        refs.spawned(this.into != 0 ? this.into : this.key, spawned, ctx.tick());
        ctx.worked = true;
    }

    /** Carries {@code Keep} params across by name; names missing on either side are skipped. */
    private void keep(@Nullable ConstructEntityDefinition previous, ConstructEntityDefinition next,
                      ConstructEntity old, float[] params)
    {
        if (previous == null) return;

        for (String name : this.keepNames)
        {
            int from = previous.paramSlot(name);
            int to = next.paramSlot(name);
            if (from < 0 || to < 0 || to >= params.length) continue;
            params[to] = old.param(from, params[to]);
        }
    }

    /**
     * Moves the construct into the named state, running exit and entry lists on the construct.
     *
     * @return whether the state changed
     */
    private boolean enter(AbilityContext ctx, Ref<EntityStore> held)
    {
        ConstructEntity construct = ctx.getStore().getComponent(held, ConstructEntity.getComponentType());
        if (construct == null) return false;

        ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
        if (definition == null) return false;

        AbilityStates states = definition.states();
        int to = states.indexOf(this.state);
        if (to == AbilityStates.UNKNOWN || to == construct.state) return false;

        SetState.moveConstruct(ctx, held, construct, states, to);
        return true;
    }
}
