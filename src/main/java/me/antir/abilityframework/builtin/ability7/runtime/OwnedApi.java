package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/** What ops and systems do to owned entities. Ending is a flag; the lifecycle system finishes it. */
public final class OwnedApi
{
    private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

    private OwnedApi() {}

    /** Marks an owned entity to end; its OnEnd runs and it is removed on the lifecycle tick. */
    public static void end(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, EndReason reason)
    {
        if (ref == null || !ref.isValid()) return;
        Owned o = access.getComponent(ref, Ability7.ownedType());
        if (o != null && o.live()) o.pendingEnd = reason.ordinal();
    }

    /** Ends every entity of a roster group an owner has. */
    public static void endGroup(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner, int group, EndReason reason)
    {
        if (owner == null || !owner.isValid()) return;
        OwnedRoster roster = access.getComponent(owner, Ability7.rosterType());
        if (roster == null) return;
        for (int i = 0; i < roster.count(); i++)
        {
            if (roster.group(i) == group) end(access, roster.ref(i), reason);
        }
    }

    /** The named ref slot on the running ability instance, if it still points at something alive. */
    @Nullable
    public static Ref<EntityStore> ref(EffectContext ctx, int slot)
    {
        if (ctx.instance == null || slot < 0 || slot >= ctx.instance.refs.length) return null;
        Ref<EntityStore> r = ctx.instance.refs[slot];
        return r != null && r.isValid() ? r : null;
    }

    /**
     * Changes state: the old state's OnExit, then the new one's OnEnter. Timers restart (a state has its
     * own), and entering a Travel state re-aims along the owner's look.
     */
    public static void setState(EffectContext ctx, Ref<EntityStore> ref, Owned owned, int state)
    {
        CompiledEntity def = owned.def;
        if (def == null || state < 0 || state >= def.states.length || owned.state == state) return;
        if (Casts.tracing()) Casts.trace("%s: state %s -> %s", def.id, def.states[Math.min(owned.state, def.states.length - 1)], def.states[state]);
        Hook exit = def.onExitState[Math.min(owned.state, def.states.length - 1)];
        if (!exit.isEmpty())
        {
            EffectContext inner = ctx.world().acquire().entityFrame(ctx.store, ctx.access, ref, owned);
            try
            {
                exit.run(inner);
            }
            finally
            {
                ctx.world().release(inner);
            }
        }
        owned.state = state;
        OwnedParts.Timers timers = ctx.access.getComponent(ref, Ability7.timersType());
        if (timers != null) java.util.Arrays.fill(timers.next, 0L);
        OwnedParts.Motion motion = ctx.access.getComponent(ref, Ability7.motionType());
        if (motion != null) motion.restart();
        if (def.motionByState != null && def.motionByState[state].kind() == CompiledEntity.MotionKind.TRAVEL) aim(ctx, ref, owned, def.motionByState[state]);
        Hook enter = def.onEnterState[state];
        if (enter.isEmpty()) return;
        EffectContext inner = ctx.world().acquire().entityFrame(ctx.store, ctx.access, ref, owned);
        try
        {
            enter.run(inner);
        }
        finally
        {
            ctx.world().release(inner);
        }
    }

    static void aim(EffectContext ctx, Owned owned)
    {
        Vector3d d = DIR.get();
        if (!ctx.facing(owned.ownerRef, d)) return;
        owned.dirX = (float) d.x;
        owned.dirY = (float) d.y;
        owned.dirZ = (float) d.z;
    }

    /**
     * A Travel's heading on entering its state: the owner's look, or with {@code Toward: Crosshair} from
     * the entity to whatever the owner's crosshair rests on (the first block within Range, else the end of
     * the line), so a bolt held off to one side still flies at the point the player aimed at.
     */
    static void aim(EffectContext ctx, Ref<EntityStore> ref, Owned owned, CompiledEntity.Motion spec)
    {
        if (spec.range() == null)
        {
            aim(ctx, owned);
            return;
        }
        Vector3d eye = new Vector3d(), look = new Vector3d(), at = new Vector3d();
        if (!ctx.position(owned.ownerRef, eye) || !ctx.facing(owned.ownerRef, look) || !ctx.position(ref, at))
        {
            aim(ctx, owned);
            return;
        }
        eye.y += 1.6;
        double range = Math.max(1.0, spec.range().eval(ctx));
        org.joml.Vector3i cell = new org.joml.Vector3i();
        double hit = me.antir.abilityframework.builtin.ability.data.world.Blocks.raycast(ctx.store.getExternalData().getWorld(),
            eye.x, eye.y, eye.z, look.x, look.y, look.z, range, cell);
        double reach = Double.isNaN(hit) ? range : hit;
        double dx = eye.x + look.x * reach - at.x, dy = eye.y + look.y * reach - at.y, dz = eye.z + look.z * reach - at.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4)
        {
            aim(ctx, owned);
            return;
        }
        owned.dirX = (float) (dx / len);
        owned.dirY = (float) (dy / len);
        owned.dirZ = (float) (dz / len);
    }

    /**
     * Runtime swap: same entity, new definition. Identity, charge, vars (by name), state (by name) and
     * lifetime are kept; params are re-stamped from the new definition's defaults, carrying values by
     * name where both have the param.
     */
    public static void become(EffectContext ctx, Ref<EntityStore> ref, Owned owned, int entityIndex) {
        become(ctx, ref, owned, entityIndex, true);
    }

    /**
     * @param carryParams false: every param is the new definition's own default (a {@code Tell} that also
     *                    {@code Set}s writes its numbers over them), so a promoted orb is the other file in
     *                    every respect it does not say. The body follows the new definition either way:
     *                    its model, scale and bounding box are rebuilt, and timers, motion and an area it
     *                    newly needs are attached (at the flush).
     */
    public static void become(EffectContext ctx, Ref<EntityStore> ref, Owned owned, int entityIndex, boolean carryParams)
    {
        CompiledEntity next = Ability7.definitions().entity(entityIndex);
        CompiledEntity prev = owned.def;
        if (next == null || prev == null || next == prev) return;

        float[] params = new float[next.paramNames.length];
        for (int i = 0; i < params.length; i++)
        {
            int old = carryParams ? prev.paramSlots.getOrDefault(next.paramNames[i], -1) : -1;
            params[i] = old >= 0 && old < owned.params.length ? owned.params[old] : next.paramDefault[i].eval(ctx);
        }
        float[] vars = next.varInitial.clone();
        for (int i = 0; i < vars.length; i++)
        {
            int old = prev.varSlots.getOrDefault(next.varNames[i], -1);
            if (old >= 0 && old < owned.vars.length) vars[i] = owned.vars[old];
        }
        int state = next.stateIndex(prev.states[Math.min(owned.state, prev.states.length - 1)]);
        owned.def = next;
        owned.entityIndex = entityIndex;
        owned.params = params;
        owned.vars = vars;
        owned.state = state >= 0 ? state : next.defaultState;
        owned.labelMask = next.labelMask;
        ctx.sinks().later(store -> Flush.rebody(store, ref, owned));
    }
}
