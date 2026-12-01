package me.antir.abilityframework.builtin.ability3.core.program;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.cast.CastAttempt;
import me.antir.abilityframework.builtin.ability3.api.cast.CastHandler;
import me.antir.abilityframework.builtin.ability3.api.cast.CastPhase;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;

import javax.annotation.Nullable;

/**
 * WHICH compiled program this cast runs, decided on the cast seam instead of inline in the funnel:
 * the caster's modifier VARIANT (talents, title grants, socketed modifiers) resolved through
 * {@link AbilityDefinitions#programFor}, then handed back on the attempt.
 *
 * <p>The framework's own handler, registered by {@code AbilitiesModule} at the lowest order, so it
 * is the first thing in every PRECHECK walk. Two things follow from that placement, and they are
 * the whole point of moving it here:
 *
 * <ul>
 *   <li>Every OTHER PRECHECK handler sees the program the cast will actually run, rather than the
 *       base definition. A vow that seals a technique, a domain policy that reads its lanes, a
 *       sentence that inspects its moves — all of them were reading whatever the caller happened to
 *       pass in.</li>
 *   <li>A host mod can register after it and substitute AGAIN — a domain rewriting a technique
 *       inside its boundary, an item that forces a fixed build. There was no seam for that at all:
 *       the variant was resolved by a static call the caller made before anyone could see it.</li>
 * </ul>
 *
 * <p>The resolution itself is unchanged and still cached — a learned ability hits the book's
 * per-slot cache (one array index) and the global variant cache only works on the first use per
 * talent set. This handler is the DECISION point, not a second implementation of it; the many
 * non-cast readers (HUDs, wheels, the NPC advisor) keep calling {@code programFor} directly,
 * because "what does this ability look like for this caster" is not a cast question.
 */
public final class ModifierVariantHandler extends CastHandler
{
    /** No book, no modifiers — the archetype test costs less than the component fetch would. */
    private static final Query<EntityStore> HAS_BOOK = Archetype.of(AbilitySlots.getComponentType());

    @Override
    public CastPhase getPhase() {
        return CastPhase.PRECHECK;
    }

    /**
     * FIRST, always. Everything else in the phase is a policy question asked ABOUT the program, so
     * a handler that answers "which program" has to have run before any of them.
     */
    @Override
    public int getOrder() {
        return Integer.MIN_VALUE;
    }

    @Override
    @Nullable
    public Query<EntityStore> getQuery() {
        return HAS_BOOK;
    }

    @Override
    public void handle(CastAttempt attempt)
    {
        AbilityProgram program = attempt.program();
        if (program == null) return;


        // Null on a hot reload that dropped the ability mid-press; keeping the incoming program is
        // strictly better than casting nothing, and the funnel's own checks still have their say.
        attempt.useProgram(AbilityDefinitions.programFor(attempt.accessor(), attempt.caster(), program.id));
    }
}
