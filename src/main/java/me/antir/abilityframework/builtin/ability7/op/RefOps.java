package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Named refs as something a hook writes and a formula reads, not only what a {@code Spawn} files.
 *
 * <pre>
 * { "Hold": "Held" }        // the block's first target goes in the ability's ref "Held"; none = the block ends
 * { "Unhold": "Held" }      // empties it (the entity is untouched)
 * </pre>
 *
 * Terms (subjects as usual: {@code Self.}, {@code Target.}, {@code Owner.}):
 * <ul>
 * <li>{@code Held.<Ref>}: 1 while the ref holds a living thing. Decided by the binder, so a {@code When}
 *     reading it costs no round trip; holding, unholding, spawning into and losing the ref rebind.</li>
 * <li>{@code Held.<Ref>.Life} (seconds left, 0 = never lapses), {@code Held.<Ref>.Charge},
 *     {@code Held.<Ref>.<Name>} (the held entity's var or param by name).</li>
 * <li>{@code Var.<Name>}, {@code Label.<Label>}, {@code InState.<State>}, {@code Entity.Life},
 *     {@code Entity.Charge}, {@code Entity.Is.<EntityId>}: the subject as an owned entity (0 for anything
 *     else). {@code Target.Var.Chant >= 3} reads the target orb's chant.</li>
 * </ul>
 */
public final class RefOps
{
    private RefOps() {}

    // ======================== Hold / Unhold ========================
    public static final class HoldSpec implements OpSpec
    {
        public static final BuilderCodec<HoldSpec> CODEC = BuilderCodec.builder(HoldSpec.class, HoldSpec::new)
            .append(new KeyedCodec<>("Ref", Codec.STRING), (s, v) -> s.ref = v, s -> s.ref).add()
            .build();

        String ref;

        @Override
        public Op link(Linker l)
        {
            if (ref == null)
            {
                l.error("Hold needs the ref to file into");
                return ctx -> false;
            }
            int slot = l.refSlot(l.text(ref));
            return ctx ->
            {
                if (ctx.instance == null || slot < 0 || slot >= ctx.instance.refs.length) return false;
                Ref<EntityStore> t = ctx.targetCount() > 0 ? ctx.targetAt(0) : null;
                if (t == null || !t.isValid()) return false;
                ctx.instance.refs[slot] = t;
                if (ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
                return true;
            };
        }
    }

    public static final class UnholdSpec implements OpSpec
    {
        public static final BuilderCodec<UnholdSpec> CODEC = BuilderCodec.builder(UnholdSpec.class, UnholdSpec::new)
            .append(new KeyedCodec<>("Ref", Codec.STRING), (s, v) -> s.ref = v, s -> s.ref).add()
            .build();

        String ref;

        @Override
        public Op link(Linker l)
        {
            int slot = ref != null ? l.refSlot(l.text(ref)) : -1;
            if (ref == null) l.error("Unhold needs the ref to empty");
            return ctx ->
            {
                if (ctx.instance == null || slot < 0 || slot >= ctx.instance.refs.length) return true;
                ctx.instance.refs[slot] = null;
                if (ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
                return true;
            };
        }
    }

    // ======================== TERMS ========================
    /** One parsed term name; its index in {@link #TERMS} is the symbol's index. */
    private record Term(int kind, @Nullable String ref, @Nullable String name) {}

    private static final int HELD = 0, HELD_LIFE = 1, HELD_CHARGE = 2, HELD_FIELD = 3;
    private static final int VAR = 4, LABEL = 5, IN_STATE = 6, LIFE = 7, CHARGE = 8, IS = 9;

    private static final List<Term> TERMS = new ArrayList<>();

    private static synchronized int index(Term t)
    {
        int i = TERMS.indexOf(t);
        if (i >= 0) return i;
        TERMS.add(t);
        return TERMS.size() - 1;
    }

    private static Term term(int index)
    {
        synchronized (RefOps.class)
        {
            return TERMS.get(index);
        }
    }

    static void register(AbilityExtensions ext)
    {
        ext.term("Held", (rest, subject) ->
        {
            int dot = rest.indexOf('.');
            if (dot < 0) return index(new Term(HELD, rest, null));
            String ref = rest.substring(0, dot), field = rest.substring(dot + 1);
            return switch (field)
            {
                case "Life" -> index(new Term(HELD_LIFE, ref, null));
                case "Charge" -> index(new Term(HELD_CHARGE, ref, null));
                default -> index(new Term(HELD_FIELD, ref, field));
            };
        }, RefOps::readHeld, true);
        ext.term("Var", (rest, subject) -> index(new Term(VAR, null, rest)), (ctx, subject, i) -> field(owned(ctx, ctx.subject(subject)), term(i).name()));
        ext.term("Label", (rest, subject) -> index(new Term(LABEL, null, rest)), RefOps::readEntity);
        ext.term("InState", (rest, subject) -> index(new Term(IN_STATE, null, rest)), RefOps::readEntity);
        // Dir.<MovementDirection>: 1 for the way the keys steered at the press (None standing), else 0. Off the
        // cast's stamp for the caster (a settled Dodge-key press keeps its own), the movement for anyone else.
        ext.term("Dir", (rest, subject) ->
        {
            for (com.hypixel.hytale.protocol.MovementDirection d : com.hypixel.hytale.protocol.MovementDirection.VALUES)
            {
                if (d.name().equals(rest)) return d.ordinal();
            }
            return -1;
        }, (ctx, subject, i) -> steer(ctx, ctx.subject(subject)) == i ? 1f : 0f);
        ext.term("Entity", (rest, subject) -> switch (rest)
        {
            case "Life" -> index(new Term(LIFE, null, null));
            case "Charge" -> index(new Term(CHARGE, null, null));
            default -> rest.startsWith("Is.") ? index(new Term(IS, null, rest.substring(3))) : -1;
        }, RefOps::readEntity);
    }

    /**
     * {@code Held.<Ref>...}: a held ref is the ability's, so it is read from the running ability instance
     * (an entity frame reads its owner's) whatever the subject prefix says.
     */
    private static float readHeld(EffectContext ctx, int subject, int index)
    {
        Term t = term(index);
        Ref<EntityStore> r = held(ctx, t.ref());
        if (t.kind() == HELD) return r != null && alive(ctx, r) ? 1f : 0f;
        Owned o = owned(ctx, r);
        return switch (t.kind())
        {
            case HELD_LIFE -> life(ctx, o);
            case HELD_CHARGE -> o != null ? o.charge : 0f;
            default -> field(o, t.name());
        };
    }

    private static float readEntity(EffectContext ctx, int subject, int index)
    {
        Term t = term(index);
        Owned o = owned(ctx, ctx.subject(subject));
        if (o == null || o.def == null) return 0f;
        return switch (t.kind())
        {
            case LABEL ->
            {
                int bit = Symbols.labelBit(t.name());
                yield bit >= 0 && (o.labelMask & (1L << bit)) != 0L ? 1f : 0f;
            }
            case IN_STATE -> o.def.stateIndex(t.name()) == o.state ? 1f : 0f;
            case LIFE -> life(ctx, o);
            case CHARGE -> o.charge;
            case IS -> o.def.id.equals(t.name()) ? 1f : 0f;
            default -> 0f;
        };
    }

    /** A MovementDirection ordinal: the press's steer for the caster of a running cast, else the four-way movement. */
    private static int steer(EffectContext ctx, @Nullable Ref<EntityStore> who)
    {
        if (ctx.castLane != null && ctx.castLane.steer > 0 && who != null && who.equals(ctx.caster)) return ctx.castLane.steer;
        return switch (ctx.direction(who))
        {
            case EffectContext.DIR_FORWARD -> 1;
            case EffectContext.DIR_BACK -> 2;
            case EffectContext.DIR_LEFT -> 3;
            case EffectContext.DIR_RIGHT -> 4;
            default -> 0;
        };
    }

    @Nullable
    private static Ref<EntityStore> held(EffectContext ctx, @Nullable String ref)
    {
        if (ref == null || ctx.instance == null || ctx.ability == null) return null;
        int slot = ctx.ability.refSlots.getInt(ref);
        if (slot < 0 || slot >= ctx.instance.refs.length) return null;
        Ref<EntityStore> r = ctx.instance.refs[slot];
        return r != null && r.isValid() ? r : null;
    }

    /** A held owned entity counts while it lives (not ended); anything else while it is valid. */
    private static boolean alive(EffectContext ctx, Ref<EntityStore> r)
    {
        Owned o = owned(ctx, r);
        return o == null || o.live();
    }

    @Nullable
    private static Owned owned(EffectContext ctx, @Nullable Ref<EntityStore> r)
    {
        if (r == null || !r.isValid()) return null;
        return ctx.access.getComponent(r, Ability7.ownedType());
    }

    /** Seconds left; 0 for an entity that never lapses (or none). */
    private static float life(EffectContext ctx, @Nullable Owned o)
    {
        if (o == null || o.endTick == Long.MAX_VALUE) return 0f;
        return Math.max(0f, ctx.seconds(o.endTick - ctx.now));
    }

    /** An owned entity's var or param by name (a var first), or 0. */
    private static float field(@Nullable Owned o, @Nullable String name)
    {
        if (o == null || o.def == null || name == null) return 0f;
        CompiledEntity def = o.def;
        int v = def.varSlots.getOrDefault(name, -1);
        if (v >= 0 && v < o.vars.length) return o.vars[v];
        int p = def.paramSlots.getOrDefault(name, -1);
        if (p >= 0 && p < o.params.length) return o.params[p];
        Casts.trace("%s has no var or param %s", def.id, name);
        return 0f;
    }
}
