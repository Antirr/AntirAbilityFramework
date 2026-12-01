package me.antir.abilityframework.builtin.ability3.api;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.world.BlockAction;

import javax.annotation.Nullable;

/**
 * The extension point a claim / region / spawn-protection plugin implements to veto
 * ability-driven block edits. Installed through {@link AbilityApi#addBlockProtectionPolicy}.
 *
 * <p><b>Why an SPI and not a cancellable event.</b> A radius-25 domain writes on the order of
 * 16k blocks in one operation. Allocating and dispatching an ECS event per block would cost
 * more than the block writes themselves, so protection is a plain interface call the framework
 * can hoist, batch, and short-circuit — see {@code BlockGuard}. If you want event semantics,
 * dispatch your own event from inside an implementation of this.
 *
 * <p><b>Contract.</b> Implementations must be:
 * <ul>
 *   <li><b>Fast</b> — this is called once per candidate block on a hot loop. Cache your region
 *       lookups; do not touch the ECS store or allocate. Anything expensive belongs in
 *       {@link #forOperation}, which runs once per edit instead of once per block.</li>
 *   <li><b>Thread-confined-safe</b> — called from the world's tick thread during action
 *       execution, before the deferred write task runs.</li>
 *   <li><b>Pure</b> — return a verdict, do not mutate. Feedback to the player belongs in the
 *       caller, which knows how many blocks were denied in total rather than firing one
 *       message per block.</li>
 * </ul>
 *
 * <p>Policies are chained: a block is written only if EVERY installed policy allows it. There is
 * no "force allow" override — deny always wins, so one plugin cannot punch through another's claim.
 */
@FunctionalInterface
public interface BlockProtectionPolicy
{
    /**
     * @param caster the entity whose ability is editing, or null for an ownerless world effect
     *               (a construct that outlived its owner, a scripted world edit)
     * @param actor  the entity the edit physically emanates from — the construct running the
     *               action, which for a projectile is somewhere else entirely from its caster.
     *               Equal to {@code caster} for a directly cast ability, null when unknown.
     * @return true to permit the edit at this position
     */
    boolean allows(World world, @Nullable Ref<EntityStore> caster, @Nullable Ref<EntityStore> actor,
                   int x, int y, int z, BlockAction action);

    /**
     * Opens this policy on one edit operation, before the first block is tested: the hook for
     * everything that must NOT happen per block — reading the ECS store, resolving which region
     * the actor stands in, snapshotting a claim list.
     *
     * <p>Return a view with all of that precomputed and {@code allows} reduced to arithmetic, the
     * policy itself ({@code this}, the default) when there is nothing to precompute, or <b>null</b>
     * when this policy has no say over this particular operation — a null view is dropped from the
     * guard entirely, so a policy that only restricts edits inside its regions costs nothing at all
     * on an edit that happens outside every one of them.
     *
     * <p>Called once per {@code BlockGuard}, which spans a whole (possibly multi-tick) destruction
     * or fill. A returned view is used by that operation alone, so it may hold mutable state.
     */
    default BlockProtectionPolicy forOperation(World world, @Nullable Ref<EntityStore> caster,
                                               @Nullable Ref<EntityStore> actor) {
        return this;
    }
}
