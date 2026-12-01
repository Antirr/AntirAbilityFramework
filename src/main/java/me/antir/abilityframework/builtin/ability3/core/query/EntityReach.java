package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.EntityReachPolicy;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The gate every ability-driven effect on an entity passes through: "may this actor reach that
 * target?" Registry plus the one call the gather/apply sites make — the entity-side twin of
 * {@code BlockGuard}, kept much simpler because it runs per candidate entity rather than per block.
 *
 * <p>With nothing installed this is one empty-list check and a return, which is the state of any
 * server running no content that restricts reach.
 */
public final class EntityReach
{
    /** Installed policies (deny wins). Copy-on-write: read per target, written once at startup. */
    private static final CopyOnWriteArrayList<EntityReachPolicy> POLICIES = new CopyOnWriteArrayList<>();

    private EntityReach() {}

    public static void addPolicy(EntityReachPolicy policy)
    {
        if (policy != null && !POLICIES.contains(policy)) POLICIES.add(policy);
    }

    public static void removePolicy(EntityReachPolicy policy) {
        POLICIES.remove(policy);
    }

    /** True when any content has installed a reach restriction. */
    public static boolean hasPolicies() {
        return !POLICIES.isEmpty();
    }

    /**
     * Whether {@code actor}'s effect may reach {@code target}. The common path — no policies — is a
     * single field read.
     */
    public static boolean allows(com.hypixel.hytale.server.core.universe.world.World world,
                                 Ref<EntityStore> caster, Ref<EntityStore> actor, Ref<EntityStore> target)
    {
        if (POLICIES.isEmpty()) return true;
        if (target == null || !target.isValid()) return true;
        for (EntityReachPolicy policy : POLICIES)
        {
            if (!policy.allows(world, caster, actor, target)) return false;
        }
        return true;
    }

    /** Convenience for the action sites, which all have a context: actor is {@code ctx.self}. */
    public static boolean allows(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (POLICIES.isEmpty()) return true;
        return allows(ctx.world, ctx.caster, ctx.self, target);
    }
}
