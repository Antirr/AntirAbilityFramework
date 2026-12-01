package me.antir.abilityframework.builtin.ability3.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.gameplay.WorldConfig;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.BlockProtectionPolicy;

import javax.annotation.Nullable;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The permission gate every ability-driven block edit passes through. Answers one question —
 * "may this caster write this position?" — against the world's gameplay config and any
 * {@link BlockProtectionPolicy} plugins have installed.
 *
 * <p>Before this existed, an ability rewrote terrain regardless of {@code WorldConfig}: a
 * server that had turned block breaking off still lost its builds to any content with a
 * DestroyBlocks action, and there was no seam at all for claim plugins.
 *
 * <p><b>Shape.</b> One guard is built per operation (per pulse of a shaped fill, per barrier
 * raise) and consulted per candidate block, so the expensive parts — reading the world config,
 * opening each policy on the operation via {@link BlockProtectionPolicy#forOperation} — happen
 * once. Policies that decline the operation are dropped here rather than asked per block, and
 * when nothing restricts the world the guard collapses to {@link #unrestricted}, a single boolean
 * field the hot loop reads and returns on.
 *
 * <p><b>Counting.</b> The guard tallies {@link #denied()} so a caller can report "12 blocks were
 * protected" once, instead of the policy spamming a message per block.
 */
public final class BlockGuard
{
    /** Installed policies (deny wins). Copy-on-write: read every block, written once at startup. */
    private static final CopyOnWriteArrayList<BlockProtectionPolicy> POLICIES = new CopyOnWriteArrayList<>();

    private static final BlockProtectionPolicy[] NO_POLICIES = new BlockProtectionPolicy[0];

    /** Shared allow-everything guard for internal, non-ability writes (see {@link #unguarded()}). */
    private static final BlockGuard UNGUARDED = new BlockGuard();

    private final World world;
    private final Ref<EntityStore> caster;
    private final Ref<EntityStore> actor;
    /** The installed policies opened on THIS operation; declining policies are already dropped. */
    private final BlockProtectionPolicy[] policies;
    private final boolean breakAllowed;
    private final boolean placeAllowed;
    /** True when neither the world config nor any policy can say no — the hot-path early-out. */
    private final boolean unrestricted;
    private int denied;

    private BlockGuard()
    {
        this.world = null;
        this.caster = null;
        this.actor = null;
        this.policies = NO_POLICIES;
        this.breakAllowed = true;
        this.placeAllowed = true;
        this.unrestricted = true;
    }

    private BlockGuard(World world, @Nullable Ref<EntityStore> caster, @Nullable Ref<EntityStore> actor)
    {
        this.world = world;
        this.caster = caster;
        this.actor = actor;
        WorldConfig config = world.getGameplayConfig().getWorldConfig();
        // Null asks the world-level question, which is the one this guard caches: the 03-09-2026
        // build widened the call to take the block type being broken so a bypass TAG can permit
        // specific types while breaking is otherwise off. This generation resolves the flag once per
        // operation rather than per block, so it cannot honour that bypass — gen-4 is where a
        // per-type answer belongs.
        this.breakAllowed = config.isBlockBreakingAllowed(null);
        this.placeAllowed = config.isBlockPlacementAllowed();
        this.policies = open(world, caster, actor);
        this.unrestricted = breakAllowed && placeAllowed && policies.length == 0;
    }

    /** Opens every installed policy on this operation, keeping only the ones that claim a say. */
    private static BlockProtectionPolicy[] open(World world, @Nullable Ref<EntityStore> caster,
                                                @Nullable Ref<EntityStore> actor)
    {
        if (POLICIES.isEmpty()) return NO_POLICIES;
        BlockProtectionPolicy[] opened = new BlockProtectionPolicy[POLICIES.size()];
        int count = 0;
        for (BlockProtectionPolicy policy : POLICIES)
        {
            BlockProtectionPolicy scoped = policy.forOperation(world, caster, actor);
            if (scoped != null) opened[count++] = scoped;
        }
        if (count == 0) return NO_POLICIES;
        return count == opened.length ? opened : java.util.Arrays.copyOf(opened, count);
    }

    // ======================== POLICY REGISTRY ========================
    /** Installs a policy. Idempotent per instance; deny from ANY installed policy wins. */
    public static void addPolicy(BlockProtectionPolicy policy)
    {
        if (policy != null && !POLICIES.contains(policy)) POLICIES.add(policy);
    }

    public static void removePolicy(BlockProtectionPolicy policy) {
        POLICIES.remove(policy);
    }

    /** True when any plugin has installed protection — cheap enough to test per operation. */
    public static boolean hasPolicies() {
        return !POLICIES.isEmpty();
    }

    // ======================== CONSTRUCTION ========================
    /**
     * A guard for an ability-driven edit. {@code caster} may be null for an ownerless world
     * effect (a construct that outlived its owner); policies decide what that means. The acting
     * entity is taken to be the caster — use {@link #of(World, Ref, Ref)} when the edit emanates
     * from somewhere else, which for any construct-driven action it does.
     */
    public static BlockGuard of(World world, @Nullable Ref<EntityStore> caster)
    {
        return of(world, caster, caster);
    }

    /**
     * As above, naming the entity the edit physically emanates from separately from the caster who
     * owns it: a projectile carves at its own position, tens of blocks from the player who threw
     * it, so "may this edit happen here" is a question about the projectile — see
     * {@link BlockProtectionPolicy#allows}.
     */
    public static BlockGuard of(World world, @Nullable Ref<EntityStore> caster, @Nullable Ref<EntityStore> actor)
    {
        return world != null ? new BlockGuard(world, caster, actor) : UNGUARDED;
    }

    /**
     * The allow-everything guard, for writes that are NOT a player's ability acting on the
     * world — restoring blocks an ability previously removed, a construct tearing down its own
     * structure. Undoing your own edit must never be blocked by a claim that appeared mid-effect,
     * or abilities would leave permanent litter.
     */
    public static BlockGuard unguarded() {
        return UNGUARDED;
    }

    // ======================== THE GATE ========================
    /**
     * Whether the edit is permitted. Denials are tallied on this guard ({@link #denied()}).
     * The unrestricted case is one field read — the common case on an unprotected world.
     */
    public boolean allows(int x, int y, int z, BlockAction action)
    {
        if (unrestricted) return true;
        if (action == BlockAction.BREAK ? !breakAllowed : !placeAllowed)
        {
            denied++;
            return false;
        }
        for (BlockProtectionPolicy policy : policies)
        {
            if (!policy.allows(world, caster, actor, x, y, z, action))
            {
                denied++;
                return false;
            }
        }
        return true;
    }

    /** How many edits this guard has refused — report once per operation, never per block. */
    public int denied() {
        return denied;
    }

    /** True when at least one edit was refused. */
    public boolean deniedAny() {
        return denied > 0;
    }
}
