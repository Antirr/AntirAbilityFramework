package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.modules.entity.component.ActiveAnimationComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.AnimationSlots;
import me.antir.abilityframework.builtin.ability.data.fx.AnimationDebug;
import me.antir.abilityframework.builtin.ability.data.fx.Clips;

import javax.annotation.Nullable;

/**
 * Animation diagnostics: {@link Inspect} shows the server's slot state and clip measurements,
 * {@link Debug} traces plays and picks the clear mode, and {@link Send} fires exactly one packet to
 * separate "never sent" from "client ignored it".
 */
public final class AnimCommands
{
    private AnimCommands() {}

    /**
     * {@code /ability anim}: the caller's slot record, the engine's own slots beside it, and clip
     * lengths (zero means the clip holds its pose; an overdue stage means the tick system is not running).
     */
    public static class Inspect extends AbstractPlayerCommand
    {
        private final OptionalArg<String> clipArg = this.withOptionalArg("clip",
            "Also report what this clip measures, instead of only the ones on the slots", ArgTypes.STRING);
        private final OptionalArg<String> setArg = this.withOptionalArg("set",
            "ItemPlayerAnimations set to measure the clip in; omitted, the Default set", ArgTypes.STRING);

        public Inspect()
        {
            super("anim", "Show the animation slots the framework is holding, and what it measured the clips to be");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            long tick = world.getTick();
            context.sendMessage(Message.raw("Animation slots (tick " + tick + ", " + world.getTps() + " tps)"));

            ComponentType<EntityStore, AnimationSlots> type = AnimationSlots.getComponentType();
            AnimationSlots slots = type != null ? store.getComponent(ref, type) : null;
            if (slots == null)
            {
                context.sendMessage(Message.raw("  no record: nothing has animated this entity through the framework"));
            }
            else
            {
                context.sendMessage(Message.raw("  overlay warm: " + slots.isWarm()
                    + ", next due: " + due(slots.nextDue(), tick)));

                boolean any = false;
                for (AnimationSlot slot : AnimationSlot.VALUES)
                {
                    String clip = slots.clipOn(slot);
                    if (clip == null && slots.stageOn(slot) == AnimationSlots.IDLE) continue;

                    any = true;
                    context.sendMessage(Message.raw("  " + slot + ": clip=" + clip
                        + " set=" + (slots.setOn(slot) == null ? "<entity>" : slots.setOn(slot))
                        + " sendToSelf=" + slots.selfOn(slot)
                        + " stage=" + stage(slots.stageOn(slot))
                        + " due=" + due(slots.dueTickOn(slot), tick)));
                    report(context, slots.setOn(slot), clip);
                }
                if (!any) context.sendMessage(Message.raw("  every slot empty"));
            }

            // The engine's slots are maintained by different code (NPC and deployable paths), so a
            // disagreement localises the fault.
            ActiveAnimationComponent engine = store.getComponent(ref, ActiveAnimationComponent.getComponentType());
            if (engine == null)
            {
                context.sendMessage(Message.raw("  engine ActiveAnimationComponent: absent"));
            }
            else
            {
                String[] active = engine.getActiveAnimations();
                StringBuilder line = new StringBuilder("  engine slots:");
                for (AnimationSlot slot : AnimationSlot.VALUES)
                {
                    String clip = slot.ordinal() < active.length ? active[slot.ordinal()] : null;
                    if (clip != null) line.append(' ').append(slot).append('=').append(clip);
                }
                context.sendMessage(Message.raw(line.length() == 14 ? "  engine slots: all empty" : line.toString()));
            }

            String probe = this.clipArg.get(context);
            if (probe != null && !probe.isEmpty()) report(context, this.setArg.get(context), probe);
        }

        private static void report(CommandContext context, @Nullable String set, @Nullable String animation)
        {
            if (animation == null || animation.isEmpty()) return;

            Clips facts = Clips.resolve(set, animation);
            if (facts == null)
            {
                context.sendMessage(Message.raw("    '" + animation + "': UNRESOLVED — the animation set or its"
                    + " blocky animation is not loaded yet, so no clear can be scheduled for it"));
                return;
            }
            context.sendMessage(Message.raw("    '" + animation + "': length=" + facts.seconds() + "s"
                + (facts.seconds() <= 0.0f ? " (looping or unmeasurable — will HOLD its pose)" : "")
                + ", blendsFromPrevious=" + facts.blendsFromPrevious()));
        }

        private static String stage(byte stage)
        {
            return switch (stage)
            {
                case AnimationSlots.PLAY -> "PLAY";
                case AnimationSlots.BLEND -> "BLEND";
                case AnimationSlots.RELEASE -> "RELEASE";
                default -> "idle";
            };
        }

        private static String due(long dueTick, long now)
        {
            if (dueTick == Long.MAX_VALUE) return "never";
            long delta = dueTick - now;
            return dueTick + (delta >= 0 ? " (in " + delta + " ticks)" : " (" + -delta + " ticks OVERDUE)");
        }
    }

    /**
     * {@code /ability animdebug}: {@code --trace} announces every play and stage in chat as it
     * happens; {@code --clear} picks which packets a clear sends, testable without a rebuild.
     */
    public static class Debug extends AbstractPlayerCommand
    {
        private final OptionalArg<Boolean> traceArg = this.withOptionalArg("trace",
            "Announce every play, stage and packet in the caster's chat as it happens", ArgTypes.BOOLEAN);
        private final OptionalArg<String> clearArg = this.withOptionalArg("clear",
            "How a clear empties the slot: Auto, StopOnly, IdleOnly or None", ArgTypes.STRING);

        public Debug()
        {
            super("animdebug", "Trace animations as they play, and switch how their clear empties the slot");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            Boolean trace = this.traceArg.get(context);
            if (trace != null) AnimationDebug.setTracing(trace);

            String mode = this.clearArg.get(context);
            if (mode != null && !mode.isEmpty())
            {
                try
                {
                    AnimationDebug.setClearMode(AnimationDebug.ClearMode.valueOf(mode));
                }
                catch (IllegalArgumentException e)
                {
                    context.sendMessage(Message.raw("'" + mode + "' is not a clear mode; write Auto, StopOnly, IdleOnly or None."));
                    return;
                }
            }

            context.sendMessage(Message.raw("anim trace: " + AnimationDebug.tracing()
                + ", clear mode: " + AnimationDebug.clearMode()));
        }
    }

    /**
     * {@code /ability animsend}: sends exactly one animation packet, to find which of a scheduled
     * clear's packets the client honours.
     */
    public static class Send extends AbstractPlayerCommand
    {
        private final DefaultArg<String> whatArg = this.withDefaultArg("what",
            "play (the named clip), idle (the neutral blend-out) or stop (empty the slot)",
            ArgTypes.STRING, "stop", "stop");
        private final OptionalArg<String> clipArg = this.withOptionalArg("clip",
            "Clip to play, for --what=play", ArgTypes.STRING);
        private final OptionalArg<String> setArg = this.withOptionalArg("set",
            "ItemPlayerAnimations set; omitted, the entity's own model answers", ArgTypes.STRING);
        private final DefaultArg<String> slotArg = this.withDefaultArg("slot",
            "Animation slot to act on", ArgTypes.STRING, "Action", "Action");
        private final DefaultArg<Boolean> selfArg = this.withDefaultArg("self",
            "Send to the caster as well, which is what makes it visible in first person",
            ArgTypes.BOOLEAN, true, "true");

        public Send()
        {
            super("animsend", "Send one raw animation packet, to tell a client that ignored it from a server that never sent it");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            AnimationSlot slot;
            try
            {
                slot = AnimationSlot.valueOf(this.slotArg.get(context));
            }
            catch (IllegalArgumentException e)
            {
                context.sendMessage(Message.raw("'" + this.slotArg.get(context) + "' is not an animation slot."));
                return;
            }

            String set = this.setArg.get(context);
            if (set != null && set.isEmpty()) set = null;
            boolean self = this.selfArg.get(context);
            String what = this.whatArg.get(context);

            // Writing straight to the store is legal: a command runs outside a tick.
            switch (what)
            {
                case "play" ->
                {
                    String clip = this.clipArg.get(context);
                    if (clip == null || clip.isEmpty())
                    {
                        context.sendMessage(Message.raw("--what=play needs a --clip."));
                        return;
                    }
                    AnimationUtils.playAnimation(ref, slot, set, clip, self, store);
                    context.sendMessage(Message.raw("played '" + clip + "' on " + slot));
                }
                case "idle" ->
                {
                    AnimationUtils.playAnimation(ref, slot, set, AnimationSlots.NEUTRAL, self, store);
                    context.sendMessage(Message.raw("played '" + AnimationSlots.NEUTRAL + "' on " + slot));
                }
                case "stop" ->
                {
                    AnimationUtils.stopAnimation(ref, slot, self, store);
                    context.sendMessage(Message.raw("stopped " + slot));
                }
                default -> context.sendMessage(Message.raw("--what must be play, idle or stop."));
            }
        }
    }
}
