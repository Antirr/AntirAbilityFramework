package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Met when ANOTHER learned ability sits within a level range:
 * {"Type": "AbilityLevel", "Ability": "pull_orb", "AtLeast": 3}. Reads the prerequisite's
 * level straight off the book (it must be learned, but need not itself be unlocked — pair
 * with {@link AbilityUnlockedRequirement} if you also want it unlocked).
 *
 * <p>"Ability" and the thresholds accept {@code "@Param"} references (and the thresholds also
 * accept a quoted number / formula) so templates can parameterise the prerequisite — e.g.
 * {@code "Ability": "@ProficiencyAbility", "AtLeast": "@ProficiencyLevel"}. The thresholds are
 * scalar gates: their {@link ScaledFloat} value is read once at level 1 during link.
 */
public class AbilityLevelRequirement implements UnlockRequirement
{
    public static final BuilderCodec<AbilityLevelRequirement> CODEC = BuilderCodec.builder(AbilityLevelRequirement.class, AbilityLevelRequirement::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true), (r, v) -> r.ability = v, r -> r.ability).add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (r, v) -> r.atLeast = v, r -> r.atLeast).add()
        .append(new KeyedCodec<>("AtMost", ScaledFloat.CODEC), (r, v) -> r.atMost = v, r -> r.atMost).add()
        .build();

    private String ability;
    private ScaledFloat atLeast;
    private ScaledFloat atMost;
    private Integer atLeastValue;
    private Integer atMostValue;

    public AbilityLevelRequirement() {}

    /** Code-authoring: {@code new AbilityLevelRequirement("arcane_pull_orb", 4)}. */
    public AbilityLevelRequirement(String ability, int atLeast)
    {
        this.ability = ability;
        this.atLeast = ScaledFloat.of(atLeast);
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (ability == null || ability.isEmpty()) ctx.error("AbilityLevel requirement is missing its \"Ability\"");
        else ability = ctx.resolveString(ability);
        if (atLeast == null && atMost == null) ctx.error("AbilityLevel requirement needs \"AtLeast\" and/or \"AtMost\"");
        if (atLeast != null)
        {
            atLeast.resolve(ctx, "AtLeast");
            atLeastValue = Math.round(atLeast.get(1));
        }
        if (atMost != null)
        {
            atMost.resolve(ctx, "AtMost");
            atMostValue = Math.round(atMost.get(1));
        }
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        if (!AbilityBooks.knows(ctx.reader(), ctx.entity, ability)) return false;
        int level = AbilityBooks.level(ctx.reader(), ctx.entity, ability);
        if (atLeastValue != null && level < atLeastValue) return false;
        return atMostValue == null || level <= atMostValue;
    }

    @Override
    public String describe()
    {
        if (ability == null) return null;
        String name = RequirementText.abilityName(ability);
        if (atLeastValue != null && atMostValue != null) return name + " Lvl. " + atLeastValue + "-" + atMostValue;
        if (atLeastValue != null) return name + " Lvl. " + atLeastValue;
        return atMostValue != null ? name + " Lvl. " + atMostValue + " or under" : name;
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink) {
        sink.none(); // reads no entity attributes
    }
}