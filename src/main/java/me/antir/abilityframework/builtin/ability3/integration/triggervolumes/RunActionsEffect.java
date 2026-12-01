package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.builtin.triggervolumes.effect.TriggerContext;
import com.hypixel.hytale.builtin.triggervolumes.effect.TriggerEffect;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * Engine trigger-volume effect ({@code "Type": "AafRunActions"}): runs a named ability's
 * PAYLOAD inline on the triggering entity — gate + Execute only, no windup/channel/lane and
 * no book required (the fork path, forced), so it works on any entity the volume tracks.
 * The "actions" are authored as a plain ability JSON (typically just {@code Execute} —
 * damage auras, launch pads, mark applicators), which keeps the whole ability vocabulary
 * (bundles, scaling, queries) available to zone logic without a parallel action pipeline:
 *
 * <pre>{ "Type": "AafRunActions", "Event": "Tick", "Interval": 1.0, "Ability": "zone_lava_burn" }</pre>
 *
 * Cooldown still applies when the entity actually has the ability slotted; the volume's own
 * {@code Interval}/{@code Cooldown} fields are the usual rate limit.
 */
public class RunActionsEffect extends TriggerEffect
{
    public static final BuilderCodec<RunActionsEffect> CODEC = BuilderCodec.builder(RunActionsEffect.class, RunActionsEffect::new, BASE_CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (e, v) -> e.ability = v, e -> e.ability)
        .add()
        .build();

    private String ability = "";

    @Override
    public void execute(@Nonnull TriggerContext context)
    {
        if (ability == null || ability.isEmpty()) return;
        Ref<EntityStore> ref = context.getEntityRef();
        if (!ref.isValid()) return;
        // Hop through an entity event so the handler owns a real CommandBuffer.
        context.getStore().invoke(ref, new VolumeRunEvent(ability));
    }
}
