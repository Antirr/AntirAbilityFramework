package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;

/**
 * Formula terms over progression:
 *
 * <ul>
 *     <li>{@code Xp.Current}, {@code Xp.Next}, {@code Xp.Ratio}: the running ability's experience, what
 *     the next level costs, and how far along it is (0..1; 1 at the max level). Self only.</li>
 *     <li>{@code Witnessed.<AbilityId>}: how many times the subject has been on the receiving end of
 *     that ability ({@code Target.Witnessed.A7_Domain_Field} for a target).</li>
 * </ul>
 */
public final class ProgressTerms
{
    private static final int CURRENT = 0, NEXT = 1, RATIO = 2;

    private ProgressTerms() {}

    public static void register(AbilityExtensions ext)
    {
        ext.term("Xp", (rest, subject) ->
        {
            if (subject != Symbol.S_SELF) return -1;
            return switch (rest)
            {
                case "Current" -> CURRENT;
                case "Next" -> NEXT;
                case "Ratio" -> RATIO;
                default -> -1;
            };
        }, ProgressTerms::xp);
        ext.term("Witnessed", (rest, subject) -> rest.isEmpty() ? -1 : Symbols.intern(rest), ProgressTerms::witnessed);
    }

    private static float xp(EffectContext ctx, int subject, int which)
    {
        AbilitySet.Instance inst = ctx.instance;
        if (inst == null || inst.resolved == null) return 0f;
        boolean maxed = inst.level >= inst.resolved.maxLevel;
        return switch (which)
        {
            case CURRENT -> inst.xp;
            case NEXT -> maxed ? 0f : Progression.xpToNext(inst.resolved, inst, inst.level);
            default -> maxed ? 1f : inst.xp / Progression.xpToNext(inst.resolved, inst, inst.level);
        };
    }

    private static float witnessed(EffectContext ctx, int subject, int abilityId)
    {
        Ref<EntityStore> ref = ctx.subject(subject);
        if (ref == null || !ref.isValid()) return 0f;
        AbilityProgress p = ctx.access.getComponent(ref, Ability7.progressType());
        return p != null ? p.witnessed(Symbols.name(abilityId)) : 0f;
    }
}
