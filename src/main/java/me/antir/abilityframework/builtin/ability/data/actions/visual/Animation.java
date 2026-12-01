package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.AnimationSlots;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.fx.AnimationDebug;
import me.antir.abilityframework.builtin.ability.data.fx.Clips;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Plays an animation clip.
 *
 * <pre>
 * { "PlayAnimation": "Interact" }
 * { "PlayAnimation": { "Animation": "Cast_Forward", "Slot": "Action", "Set": "Staff", "SendToSelf": true } }
 * { "PlayAnimation": { "Animation": "Guard", "SendToSelf": true, "ClearOnFinish": false } }
 * { "PlayAnimation": { "Animation": "Chant", "SendToSelf": true, "ClearAfter": "@ChantTime" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Set"}: an {@code ItemPlayerAnimations} id to look the clip up in; omitted, the
 *     entity's model answers. {@code "Slot"}: default {@code Action}.</li>
 * <li>{@code "SendToSelf"} (default false): the caster's own first-person arms are normally driven
 *     by the interaction system, and sending both plays the swing twice.</li>
 * <li>Cold overlay: base swing clips are {@code KeepPreviousFirstPersonAnimation}, and a player's
 *     {@code Action} slot is cold on a fresh session, so the first blending clip would never play.
 *     The first such play warms the slot with a neutral clip and sends the real one a tick later;
 *     {@link AnimationSlots} remembers the overlay is awake.</li>
 * <li>{@code "ClearOnFinish"} (default true): cleared at the clip's natural end (asset length plus a
 *     tick of grace); looping clips never clear. {@code "ClearAfter"} overrides the length. The
 *     clear blends through neutral rather than snapping.</li>
 * <li>A repeat of the clip already on {@code Action} stops the slot first, since the client ignores
 *     a play of the clip it is showing.</li>
 * <li>{@link StopAnimation} is the explicit teardown for channels.</li>
 * </ul>
 */
public final class Animation implements IAction
{
    private final AnimationSlot slot;
    @Nullable
    private final String set;
    private final String animation;
    private final boolean sendToSelf;
    private final Subject subject;
    /** Ignored when {@link #clearAfter} is set. */
    private final boolean clearOnFinish;
    @Nullable
    private final Value clearAfter;

    /** Cached once resolvable; null while the clip's assets are still loading. */
    @Nullable
    private volatile Clips facts;

    public Animation(AnimationSlot slot, @Nullable String set, String animation, boolean sendToSelf,
                     Subject subject, boolean clearOnFinish, @Nullable Value clearAfter)
    {
        this.slot = slot;
        this.set = set;
        this.animation = animation;
        this.sendToSelf = sendToSelf;
        this.subject = subject;
        this.clearOnFinish = clearOnFinish;
        this.clearAfter = clearAfter;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String clip = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Animation", "");
        if (clip == null || clip.isEmpty())
        {
            out.error("Animation", "a played animation names the clip");
            return;
        }

        AnimationSlot slot = slot(config, out);
        if (slot == null) return;

        String set = Bson.str(config, "Set", "");

        // Starts the asset load now so the first cast knows the length; the play path still resolves.
        Clips.prefetch(set, clip);

        out.emit(new Animation(slot, set == null || set.isEmpty() ? null : set, clip,
            Bson.bool(config, "SendToSelf", false),
            Subject.of(config, "Target", out, Subject.Caster),
            Bson.bool(config, "ClearOnFinish", true),
            Bson.has(config, "ClearAfter")
                ? out.value(Bson.get(config, "ClearAfter"), "PlayAnimation.ClearAfter", 0.0f) : null));
    }

    /** Shared with {@link StopAnimation}. */
    @Nullable
    static AnimationSlot slot(@Nullable BsonDocument config, AbilityCompile out)
    {
        if (!Bson.has(config, "Slot")) return AnimationSlot.Action;

        AnimationSlot slot = Bson.enumOf(AnimationSlot.class, config, "Slot");
        if (slot == null) out.error("Slot", "'" + Bson.str(config, "Slot", "") + "' is not an animation slot");
        return slot;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        // Unresolved: run on conservative defaults (no clear, warm as though it blends).
        Clips clip = this.facts;
        if (clip == null)
        {
            clip = Clips.resolve(this.set, this.animation);
            if (clip != null) this.facts = clip;
            else clip = Clips.UNKNOWN;
        }

        int clearTicks = clearTicks(ctx, clip);
        AnimationSlots slots = slots(ctx, target, clearTicks);

        if (AnimationDebug.tracing())
        {
            AnimationDebug.trace(ctx.getStore(), target, "t" + ctx.tick() + " play '" + this.animation
                + "' slot=" + this.slot + " set=" + (this.set == null ? "<entity>" : this.set)
                + " self=" + this.sendToSelf
                + " | measured=" + (this.facts == null ? "UNRESOLVED" : clip.seconds() + "s")
                + " blends=" + clip.blendsFromPrevious()
                + " clearIn=" + (clearTicks > 0 ? clearTicks + "t" : "never")
                + " mode=" + AnimationDebug.clearMode()
                + " record=" + (slots == null ? "none" : "warm:" + slots.isWarm()));
        }

        if (slots == null)
        {
            AnimationUtils.playAnimation(target, this.slot, this.set, this.animation, this.sendToSelf, ctx.getStore());
            return;
        }

        if (warmUp(ctx, target, slots, clip))
        {
            AnimationDebug.trace(ctx.getStore(), target, "t" + ctx.tick()
                + " warming cold overlay with '" + AnimationSlots.NEUTRAL + "', real clip next tick");
            // Recorded on the slot now, so a repeat arriving before it plays is still recognised.
            AnimationUtils.playAnimation(target, this.slot, this.set, AnimationSlots.NEUTRAL, this.sendToSelf, ctx.getStore());
            slots.hold(this.slot, this.animation, this.set, this.sendToSelf,
                AnimationSlots.PLAY, ctx.tick() + 1L, clearTicks);
            return;
        }

        // The client ignores a replay of the showing clip, so empty the slot first (packets apply in order).
        if (this.slot == AnimationSlot.Action && this.animation.equals(slots.clipOn(this.slot)))
        {
            AnimationUtils.stopAnimation(target, this.slot, this.sendToSelf, ctx.getStore());
            AnimationDebug.trace(ctx.getStore(), target, "t" + ctx.tick() + " repeat of '" + this.animation
                + "': stopped the slot first to force a re-trigger");
        }

        AnimationUtils.playAnimation(target, this.slot, this.set, this.animation, this.sendToSelf, ctx.getStore());
        slots.hold(this.slot, this.animation, this.set, this.sendToSelf,
            clearTicks > 0 ? AnimationSlots.BLEND : AnimationSlots.IDLE, ctx.tick() + clearTicks, 0);
    }

    /**
     * Ticks until the clear, or 0 to hold the pose. A natural length gets one tick of grace so
     * rounding cannot truncate the final frames.
     */
    private int clearTicks(AbilityContext ctx, Clips clip)
    {
        if (this.clearAfter != null)
        {
            float seconds = this.clearAfter.get(ctx);
            return seconds > 0.0f ? Math.max(1, Math.round(seconds * ctx.tps())) : 0;
        }
        if (!this.clearOnFinish || clip.seconds() <= 0.0f) return 0;
        return Math.max(1, Math.round(clip.seconds() * ctx.tps())) + 1;
    }

    /**
     * The slot record, attached only when needed (the {@code Action} slot or a pending clear), so
     * most NPC plays stay a bare packet outside the tick system's archetype.
     */
    @Nullable
    private AnimationSlots slots(AbilityContext ctx, Ref<EntityStore> target, int clearTicks)
    {
        if (this.slot != AnimationSlot.Action && clearTicks <= 0) return null;

        ComponentType<EntityStore, AnimationSlots> type = AnimationSlots.getComponentType();
        if (type == null) return null;

        // PendingAttach: getComponent cannot see an attach queued earlier this tick.
        return PendingAttach.attach(ctx.getStore(), target, type, AnimationSlots::new, ctx.tick());
    }

    /** Whether this play must wake the player's first-person overlay first; marks it awake. */
    private boolean warmUp(AbilityContext ctx, Ref<EntityStore> target, AnimationSlots slots, Clips clip)
    {
        if (this.slot != AnimationSlot.Action || !this.sendToSelf) return false;
        if (slots.isWarm()) return false;
        if (ctx.getComponent(target, PlayerRef.getComponentType()) == null) return false;

        // Any play wakes the overlay; only a blending clip needs the warm-up itself.
        slots.setWarm(true);
        return clip.blendsFromPrevious();
    }
}
