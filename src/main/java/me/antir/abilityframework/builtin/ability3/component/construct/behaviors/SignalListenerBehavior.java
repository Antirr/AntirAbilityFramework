package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Signal ear for constructs (the construct half of the FireSignal/OnSignal bus): while this
 * behavior rides a construct, an {@code AbilitySignalEvent} invoked on it runs the matching
 * entry's {@code Actions} against the construct's program — the emitter seeds the target buffer
 * and the signal's numeric data is already in the construct's {@code AbilityData} (verbatim keys).
 * System-backed: {@code ConstructSignalSystem} keys on this component; nothing ticks.
 *
 * <p>One listener holds any number of signal subscriptions. Single-id shorthand:
 * <pre>"Behaviors": [ { "Type": "SignalListener", "Id": "Detonate",
 *   "Actions": [ { "Type": "RunBundle", "Bundle": "explode" } ] } ]</pre>
 *
 * Several ids on one construct go through {@code Listeners} (the component-per-type rule means only
 * ONE SignalListener behavior attaches per construct, so ids multiplex INSIDE it, never as repeated
 * {@code "Type": "SignalListener"} entries):
 * <pre>{ "Type": "SignalListener", "Listeners": [
 *   { "Id": "Detonate", "Actions": [ ... ] },
 *   { "Id": "Recall",   "Actions": [ ... ] } ] }</pre>
 */
public class SignalListenerBehavior implements ConstructBehavior
{
    /** One signal subscription: the id to match and the actions it runs. */
    public static final class Entry
    {
        public static final BuilderCodec<Entry> CODEC = BuilderCodec.builder(Entry.class, Entry::new)
            .append(new KeyedCodec<>("Id", Codec.STRING, true), (e, v) -> e.signalId = v, e -> e.signalId)
            .documentation("The signal id to listen for (matches FireSignal's Id verbatim, case-sensitive).").add()
            .append(new KeyedCodec<>("Actions", ActionList.CODEC), (e, v) -> e.actions = v, e -> e.actions)
            .documentation("Runs on the construct when the signal arrives; emitter seeded as the target, data in AbilityData.").add()
            .build();

        private String signalId;
        private ActionList actions = ActionList.EMPTY;

        public String signalId() { return signalId; }

        public ActionList actions() { return actions; }
    }

    private static final Entry[] NONE = new Entry[0];

    public static final BuilderCodec<SignalListenerBehavior> CODEC = BuilderCodec.builder(SignalListenerBehavior.class, SignalListenerBehavior::new)
        .append(new KeyedCodec<>("Id", Codec.STRING), (b, v) -> b.signalId = v, b -> b.signalId)
        .documentation("Single-subscription shorthand: the signal id to listen for (with the top-level Actions).").add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (b, v) -> b.actions = v, b -> b.actions)
        .documentation("Single-subscription shorthand: runs when the Id signal arrives.").add()
        .append(new KeyedCodec<>("Listeners", new ArrayCodec<>(Entry.CODEC, Entry[]::new)), (b, v) -> b.listeners = v != null ? v : NONE, b -> b.listeners.length == 0 ? null : b.listeners)
        .documentation("Any number of {Id, Actions} subscriptions; combines with the shorthand pair if both are present.").add()
        .build();

    private String signalId;
    private ActionList actions = ActionList.EMPTY;
    private Entry[] listeners = NONE;

    /** The shorthand pair + Listeners folded into one array (link time, prototypes only). */
    private transient Entry[] entries = NONE;
    /** The compiled construct-carrier program the actions run against (captured at bake). */
    private transient AbilityProgram program;

    @SuppressWarnings("unchecked")
    public static ComponentType<EntityStore, SignalListenerBehavior> componentType() {
        return (ComponentType<EntityStore, SignalListenerBehavior>) BehaviorRegistry.typeOf(SignalListenerBehavior.class);
    }

    public Entry[] entries() { return entries; }

    public AbilityProgram program() { return program; }

    @Override
    public void link(LinkContext ctx)
    {
        int count = (signalId != null ? 1 : 0) + listeners.length;
        if (count == 0)
        {
            ctx.error("SignalListener needs an \"Id\" or a \"Listeners\" array");
            return;
        }
        entries = new Entry[count];
        int i = 0;
        if (signalId != null)
        {
            Entry shorthand = new Entry();
            shorthand.signalId = signalId;
            shorthand.actions = actions;
            entries[i++] = shorthand;
        }
        for (Entry entry : listeners) entries[i++] = entry;

        for (Entry entry : entries)
        {
            if (entry.signalId == null || entry.signalId.isBlank()) ctx.error("SignalListener entry is missing its \"Id\"");
            entry.actions.link(ctx, "Actions");
        }
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        for (Entry entry : entries) entry.actions.compile(builder);
    }

    @Override
    public void bake(ConstructProgram program)
    {
        this.program = program.program;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SignalListenerBehavior copy = new SignalListenerBehavior();
        copy.signalId = signalId;
        copy.actions = actions;
        copy.listeners = listeners;
        copy.entries = entries;
        copy.program = program;
        return copy;
    }
}
