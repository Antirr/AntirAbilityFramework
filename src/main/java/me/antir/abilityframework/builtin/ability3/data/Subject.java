package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Whose state a calculator reads. {@code Target} falls back to the caster when no target
 * is in scope (cost evaluation, caster-only contexts) so one calculator definition can
 * serve damage and costs alike. {@code Self} is {@code ctx.self} — the caster on a plain
 * cast, the construct inside a construct-driven list (the only way a construct's own
 * captured data reaches an expression; {@code Caster} inside a construct list is the owner).
 */
public enum Subject
{
    Caster,
    Target,
    Self;

    public static final EnumCodec<Subject> CODEC = new EnumCodec<>(Subject.class);

    public Ref<EntityStore> resolve(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (this == Target && target != null && target.isValid()) return target;
        if (this == Self && ctx.self != null && ctx.self.isValid()) return ctx.self;
        return ctx.caster;
    }
}
