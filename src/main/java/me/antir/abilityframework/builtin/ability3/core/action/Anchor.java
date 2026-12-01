package me.antir.abilityframework.builtin.ability3.core.action;

import com.hypixel.hytale.codec.codecs.EnumCodec;

/**
 * Who a presentation action (animation, particle, sound, camera) plays on — the shared
 * {@code "Target"} convention for visual actions:
 *
 * <ul>
 *   <li>{@code Caster} — always {@code ctx.caster}, even inside construct-driven lists.
 *       Default for body-level actions (PlayAnimation, StopAnimation, RunInteraction).</li>
 *   <li>{@code Self} — the spatial anchor {@code ctx.self}: the caster for plain casts,
 *       the construct for construct-driven lists (projectile lifecycle, Area hooks).
 *       Default for world-anchored FX (SpawnParticle, PlaySound, CameraShake).</li>
 *   <li>{@code Targets} — every entry of the pooled target buffer (typically inside
 *       {@code ForEachTarget}); position-based actions prefer the stored hit location
 *       over the entity position when one was recorded.</li>
 * </ul>
 */
public enum Anchor
{
    Caster,
    Self,
    Targets;

    public static final EnumCodec<Anchor> CODEC = new EnumCodec<>(Anchor.class);
}
