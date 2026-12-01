package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.builtin.triggervolumes.effect.TriggerContext;
import com.hypixel.hytale.builtin.triggervolumes.effect.TriggerEffect;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;

import javax.annotation.Nonnull;

/**
 * Engine trigger-volume effect ({@code "Type": "AafCastAbility"}): casts an ability ON the
 * triggering entity through the full activation funnel (WORLD door) — lanes, cooldown,
 * charges and the program's own gate all apply, exactly as if the entity pressed the key.
 * Authorable on any volume via the editor tool, commands, or TriggerEffectAsset presets:
 *
 * <pre>{ "Type": "AafCastAbility", "Event": "Enter", "Ability": "arcane_pull_orb" }</pre>
 *
 * <p>The request lands on the entity's learned abilities
 * (players always carry one); a bookless NPC drops it silently — zone logic that must work on
 * arbitrary entities uses {@code AafRunActions} instead. {@code Forced} skips the learned/unlock
 * gate the way an item-bound cast does.
 */
public class CastAbilityEffect extends TriggerEffect
{
    public static final BuilderCodec<CastAbilityEffect> CODEC = BuilderCodec.builder(CastAbilityEffect.class, CastAbilityEffect::new, BASE_CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (e, v) -> e.ability = v, e -> e.ability)
        .add()
        .append(new KeyedCodec<>("Forced", Codec.BOOLEAN, false), (e, v) -> e.forced = v, e -> e.forced ? Boolean.TRUE : null)
        .add()
        .build();

    private String ability = "";
    private boolean forced;

    @Override
    public void execute(@Nonnull TriggerContext context)
    {
        if (ability == null || ability.isEmpty()) return;
        Ref<EntityStore> ref = context.getEntityRef();
        if (!ref.isValid()) return;
        // store.invoke dispatches AbilitySystems.RequestSystem synchronously with a real
        // CommandBuffer (the requestCast(Store, ...) seam) — the effect itself only has a Store.
        context.getStore().invoke(ref, new AbilityCastRequestEvent(ability, AbilityCastRequestEvent.Origin.WORLD, 0.0f, forced));
    }
}
