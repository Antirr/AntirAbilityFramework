package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import java.util.ArrayList;

/**
 * The state-variant bitset (moves-runners-dispatch design 6.1): cheap engine-state
 * bools as per-entity bits that STEER slot resolution — a crouch variant declares
 * {@code "Variants": ["Sneaking"]} and simply outranks its fallback while the bit is
 * set; anything expensive stays a leading guard action in the move program. <em>Layers
 * answer "what does the slot mean"; guards answer "may I cast it."</em>
 *
 * <p>Open registry (names intern verbatim, link-time only) with a CORE set the
 * framework computes off the replicated {@link MovementStates}. Resolution reads the
 * bits LIVE (one component read + bools per press — always fresh); the edge-triggered
 * watcher mirrors them onto ResolvedSlots purely so the sync generation bumps when a
 * slot's meaning changes (design 8).
 */
public final class Variants
{
    private static final Object2IntOpenHashMap<String> IDS = new Object2IntOpenHashMap<>();
    private static final ArrayList<String> NAMES = new ArrayList<>();
    /** Extra bit sources beyond core movement (channel/marker/flag); consulted on resolution. */
    private static final ArrayList<VariantProvider> PROVIDERS = new ArrayList<>();

    static
    {
        IDS.defaultReturnValue(-1);
    }

    // Core engine-state bits, maintained by compute(). Plugins may intern more names
    // and OR their own bits through ResolvedSlots — the mask is just an int.
    public static final int SNEAKING = bit("Sneaking");
    public static final int SPRINTING = bit("Sprinting");
    /**
     * The two slower tiers of the engine's motion ladder. Engine-side these are mutually
     * exclusive with SPRINTING (MovementSettings gives Walk and Run forward/backward/strafe
     * multipliers but sprint only {@code forwardSprintSpeedMultiplier}) — which is why an
     * omnidirectional movement-key door must watch the UNION of the tiers, not sprint alone.
     */
    public static final int WALKING = bit("Walking");
    public static final int RUNNING = bit("Running");
    public static final int AIRBORNE = bit("Airborne");
    /**
     * The exact COMPLEMENT of {@link #AIRBORNE}, and the reason it exists: a variant gate is an
     * AND of bits with no negation, so "only while NOT in the air" is unsayable without a bit of
     * its own. Leaving such a move ungated instead makes it the catch-all fallback — it matches
     * the airborne press too, which is precisely the ground-dash-in-mid-air class of bug. Defined
     * as the complement rather than {@code states.onGround} so swimming and climbing keep counting
     * as grounded: they are not airborne, and a ground move gated on the raw on-ground flag would
     * silently die in water.
     */
    public static final int GROUNDED = bit("Grounded");
    public static final int SWIMMING = bit("Swimming");
    public static final int CLIMBING = bit("Climbing");
    public static final int GLIDING = bit("Gliding");
    public static final int MOUNTED = bit("Mounted");

    private Variants() {}

    /** Registers a bit source; call before assets compile (provider names are interned at compile). */
    public static synchronized void registerProvider(VariantProvider provider)
    {
        if (provider != null) PROVIDERS.add(provider);
    }

    /** Interns a variant name (verbatim) to its BIT (not index). Link-time only; max 32. */
    public static synchronized int bit(String name)
    {
        int existing = IDS.getInt(name);
        if (existing >= 0) return 1 << existing;
        int index = NAMES.size();
        if (index >= 32) throw new IllegalStateException("variant bit space exhausted (32): " + name);
        NAMES.add(name);
        IDS.put(name, index);
        int bit = 1 << index;
        // Offer the fresh bit to whichever provider owns the name, so it can drive it live
        // (a non-movement name that no provider claims simply stays a dead bit — same as a typo).
        for (int i = 0; i < PROVIDERS.size(); i++)
            if (PROVIDERS.get(i).owns(name)) { PROVIDERS.get(i).bind(name, bit); break; }
        return bit;
    }

    /** Debug spelling of a mask ("Sneaking+Airborne"), allocation is debug-only. */
    public static synchronized String describe(int mask)
    {
        if (mask == 0) return "-";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < NAMES.size(); i++)
        {
            if ((mask & 1 << i) == 0) continue;
            if (sb.length() > 0) sb.append('+');
            sb.append(NAMES.get(i));
        }
        return sb.toString();
    }

    /** The entity's CURRENT variant bits — core movement plus any registered providers. */
    public static int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        return compute(accessor, entity, -1);
    }

    /**
     * The entity's CURRENT variant bits, restricted to those a caller cares about:
     * {@code neededMask} is the OR of the candidate moves' masks, letting each provider skip
     * its component read when none of its bits are wanted ({@code -1} = compute everything).
     */
    public static int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask)
    {
        int mask = movementBits(accessor, entity);
        for (int i = 0; i < PROVIDERS.size(); i++)
            mask |= PROVIDERS.get(i).compute(accessor, entity, neededMask);
        return mask;
    }

    /**
     * The core movement bits — one component read, plain bools, no allocation. Public so the
     * movement-state TRIGGER watcher edge-detects against the exact same mapping the variant
     * gate reads: "Sprinting" can never mean one thing to a variant and another to a door.
     */
    public static int movementBits(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        MovementStatesComponent component = accessor.getComponent(entity, MovementStatesComponent.getComponentType());
        MovementStates states = component != null ? component.getMovementStates() : null;
        if (states == null) return 0;
        int mask = 0;
        if (states.crouching || states.forcedCrouching) mask |= SNEAKING;
        if (states.sprinting) mask |= SPRINTING;
        if (states.walking) mask |= WALKING;
        if (states.running) mask |= RUNNING;
        if (!states.onGround && !states.climbing && !states.swimming) mask |= AIRBORNE;
        else mask |= GROUNDED;
        if (states.swimming) mask |= SWIMMING;
        if (states.climbing) mask |= CLIMBING;
        if (states.gliding) mask |= GLIDING;
        if (states.mounting || states.sitting) mask |= MOUNTED;
        return mask;
    }
}
