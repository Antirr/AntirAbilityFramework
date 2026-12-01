package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.AnimationSlots;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.systems.AnimationSystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Empties an animation slot.
 *
 * <pre>
 * "StopAnimation"
 * { "StopAnimation": { "Slot": "Action", "SendToSelf": true } }
 * { "StopAnimation": { "Slot": "Action", "SendToSelf": true, "Blend": false } }
 * </pre>
 *
 * <ul>
 * <li>The explicit teardown for {@link Animation}, for channels whose end no clip length predicts.</li>
 * <li>{@code "Blend"} (default true): on the {@code Action} slot, blend through neutral and empty
 *     the slot shortly after instead of snapping. {@code false} cuts, e.g. for an interrupt. Ignored
 *     on other slots.</li>
 * <li>Stopping an empty slot is a no-op.</li>
 * </ul>
 */
public final class StopAnimation implements IAction
{
    private final AnimationSlot slot;
    private final boolean sendToSelf;
    private final Subject subject;
    private final boolean blend;

    public StopAnimation(AnimationSlot slot, boolean sendToSelf, Subject subject, boolean blend)
    {
        this.slot = slot;
        this.sendToSelf = sendToSelf;
        this.subject = subject;
        this.blend = blend;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        AnimationSlot slot = Animation.slot(config, out);
        if (slot == null) return;

        out.emit(new StopAnimation(slot, Bson.bool(config, "SendToSelf", false),
            Subject.of(config, "Target", out, Subject.Caster),
            Bson.bool(config, "Blend", true)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        ComponentType<EntityStore, AnimationSlots> type = AnimationSlots.getComponentType();
        AnimationSlots slots = type == null ? null : PendingAttach.find(ctx.getStore(), target, type, ctx.tick());

        if (this.blend && this.slot == AnimationSlot.Action)
        {
            // Neutral now, release scheduled on a slot record (attached if missing).
            if (slots == null && type != null)
                slots = PendingAttach.attach(ctx.getStore(), target, type, AnimationSlots::new, ctx.tick());

            if (slots != null)
            {
                String set = slots.setOn(this.slot);
                AnimationUtils.playAnimation(target, this.slot, set, AnimationSlots.NEUTRAL, this.sendToSelf, ctx.getStore());
                slots.hold(this.slot, null, set, this.sendToSelf, AnimationSlots.RELEASE,
                    ctx.tick() + AnimationSystems.releaseTicks(ctx.tps()), 0);
                return;
            }
        }

        AnimationUtils.stopAnimation(target, this.slot, this.sendToSelf, ctx.getStore());

        // Drop anything the record still owed, so the next play is not treated as a repeat.
        if (slots != null) slots.clear(this.slot);
    }
}
