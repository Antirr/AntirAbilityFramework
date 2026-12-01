package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Met when another ability is currently UNLOCKED (in the book and not locked):
 * {"Type": "AbilityUnlocked", "Ability": "reverse_technique"}. Set "Learned": true to
 * accept it merely being in the book (e.g. learned-but-re-locked persistent abilities). This
 * is the prerequisite-chain primitive — unlocking A re-fires evaluation of anything gated on A.
 */
public class AbilityUnlockedRequirement implements UnlockRequirement
{
    public static final BuilderCodec<AbilityUnlockedRequirement> CODEC = BuilderCodec.builder(AbilityUnlockedRequirement.class, AbilityUnlockedRequirement::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true), (r, v) -> r.ability = v, r -> r.ability).add()
        .append(new KeyedCodec<>("Learned", Codec.BOOLEAN), (r, v) -> r.learnedOnly = v, r -> r.learnedOnly).add()
        .build();

    private String ability;
    private boolean learnedOnly;

    @Override
    public void link(LinkContext ctx)
    {
        if (ability == null || ability.isEmpty()) ctx.error("AbilityUnlocked requirement is missing its \"Ability\"");
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        if (!AbilityBooks.knows(ctx.reader(), ctx.entity, ability)) return false;
        if (learnedOnly) return true;
        // A prerequisite that does not COMPILE cannot be "unlocked": a link error drops the ability
        // from the program map, and treating a missing program as ungated let one broken asset open
        // every chain that named it (Pull_Orb failing to link satisfied Void_Burst's gate).
        AbilityProgram program = AbilityDefinitions.programFor(ctx.reader(), ctx.entity, ability);
        if (program == null) return false;
        // The old FLAG_STATE_LOCKED bit, computed at its source. Asked through AbilityBooks so the
        // absent-component case stays conservative — see AbilityBooks#isCurrentStateUsable.
        return AbilityBooks.isCurrentStateUsable(ctx.reader(), ctx.entity, ability, program);
    }

    @Override
    public String describe() {
        return ability != null ? RequirementText.abilityName(ability) : null;
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink) {
        sink.none(); // reads no entity attributes
    }
}