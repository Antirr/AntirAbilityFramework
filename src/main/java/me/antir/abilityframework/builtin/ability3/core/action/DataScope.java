package me.antir.abilityframework.builtin.ability3.core.action;

import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Which entity's {@link AbilityData} store a data verb writes to
 * or reads from. The store lives on the caster by default, but constructs carry their own (their local
 * scalars) and victims/targets carry theirs (marks, immunity), so a verb picks its subject:
 *
 * <ul>
 *   <li>{@code Auto} — the gathered targets when any are present, else {@code ctx.self}. The historical
 *       default of SetData/SetFlag: a plain cast writes the caster ({@code self == caster}), a
 *       construct-driven list writes the construct, and a verb after a gather writes the victims.
 *       For a read/guard, {@code Auto} means {@code ctx.self}.</li>
 *   <li>{@code Self} — always {@code ctx.self} (the caster for plain casts, the construct inside a
 *       construct-driven list).</li>
 *   <li>{@code Caster} — always {@code ctx.caster}, even inside a construct list; the home of shared,
 *       cross-ability state.</li>
 *   <li>{@code Targets} — every gathered target (no self fallback); for a read/guard, the first target.</li>
 * </ul>
 */
public enum DataScope
{
    Auto,
    Self,
    Caster,
    Targets;

    public static final EnumCodec<DataScope> CODEC = new EnumCodec<>(DataScope.class);

    /** The single entity a READ/check verb should consult: Caster, the first gathered target, else ctx.self. */
    public Ref<EntityStore> resolveSubject(AbilityContext ctx)
    {
        return switch (this)
        {
            case Caster -> ctx.caster;
            case Targets -> ctx.targetCount > 0 ? ctx.targets[0] : null;
            default -> ctx.self; // Self / Auto
        };
    }
}
