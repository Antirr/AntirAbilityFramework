package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import javax.annotation.Nullable;

/**
 * The INPUT ARMING LATCH — the input-binding counterpart of {@link MovementStateWatch}.
 *
 * <p>{@code MovementStateWatch} exists because an entity that was ALREADY sprinting when the watcher
 * attached must not read as a fresh press; edges only mean something against a state you have been
 * observing continuously. Bindings have exactly the same problem one level up, and nothing was
 * guarding it: the engine's {@code RequireNewClick} only stops the SAME root interaction re-running
 * under a still-held key, and says nothing about a key that was already down when the binding
 * UNDERNEATH it changed. Swap items or install an {@code Interactions} override while a button is
 * held and the client — freshly handed a binding it did not have a moment ago — starts that chain
 * immediately. The player pressed nothing.
 *
 * <p>The symptom that found this was the combat dash: start sprinting, then equip the combat item or
 * toggle combat mode, and the sprint key you were already holding fires a dodge. It is not
 * dash-specific — anything that rewrites a bound input (combat mode alone rewrites eight) has the
 * same echo on whichever of those keys happens to be down.
 *
 * <p>So each watched input carries its own latch: it drops the moment that input's effective root id
 * changes, and comes back only once the press that could have caused the echo is provably over. Two
 * independent releases, because either alone can hang:
 *
 * <ul>
 *   <li><b>Soft</b> — {@link #SOFT_GRACE_SECONDS} have passed AND the input is observably released.
 *       "Observably" is the catch: {@link #heldBits} maps an input to the {@link Variants} bits that
 *       mean "still held", and only the sprint key has one (a held sprint key IS the Sprinting bit).
 *       For every other input there is no server-visible key state, so soft release is unconditional
 *       and the latch simply clears once the binding has settled.</li>
 *   <li><b>Hard</b> — {@link #HARD_GRACE_SECONDS} have passed, whatever the bits say. This is what
 *       makes the sprint latch safe: {@code MovementStates.sprinting} is motion-derived, so a fast
 *       release-and-retap may never produce a single not-sprinting tick, and without a backstop the
 *       latch would stay shut forever. The echo lands within one round trip of the binding change,
 *       so a full second is far past it and costs deliberate play nothing.</li>
 * </ul>
 *
 * <p>Transient, and primed on first sight the way {@code MovementStateWatch} primes: bindings present
 * when we started looking never CHANGED, so a relog costs nobody their first press.
 */
public final class InputArm implements Component<EntityStore>
{
    /**
     * The inputs a player physically holds and that can start a cast. Everything else an
     * {@code InteractionType} can name (Collision, ProjectileHit, Equipped, ...) is server-driven and
     * has no held key to echo.
     */
    public static final InteractionType[] WATCHED = {
        InteractionType.Primary, InteractionType.Secondary, InteractionType.Use,
        InteractionType.Ability1, InteractionType.Ability2, InteractionType.Ability3,
        InteractionType.Dodge, InteractionType.Pick
    };

    /** {@link InteractionType#ordinal()} to index in {@link #WATCHED}, or -1 when unwatched. */
    private static final int[] SLOT_OF = new int[InteractionType.VALUES.length];
    /** Per watched input: the variant bits that mean "the key still looks held"; 0 = unobservable. */
    private static final int[] HELD_BITS = new int[WATCHED.length];

    static
    {
        java.util.Arrays.fill(SLOT_OF, -1);
        for (int i = 0; i < WATCHED.length; i++) SLOT_OF[WATCHED[i].ordinal()] = i;
        // The sprint key. InteractionType.Dodge IS the sprint key, and holding it is exactly what the
        // Sprinting bit reports — the one input whose release the server can actually see. Read through
        // Variants so the latch and the movement doors can never disagree about what "Sprinting" means.
        HELD_BITS[SLOT_OF[InteractionType.Dodge.ordinal()]] = Variants.SPRINTING;
    }

    /** Not-released is only believed once the new binding has settled this long. */
    public static final double SOFT_GRACE_SECONDS = 0.25;
    /** Backstop release, regardless of what the held bits say. */
    public static final double HARD_GRACE_SECONDS = 1.0;

    /** Effective root id bound to each watched input as of last tick; {@code null} = unbound. */
    private final String[] boundId = new String[WATCHED.length];
    /** Local clock reading when the current binding appeared. */
    private final double[] boundAt = new double[WATCHED.length];
    private final boolean[] armed = new boolean[WATCHED.length];
    /** Monotonic seconds since this latch attached — same local-clock choice as MovementStateWatch. */
    private double now;
    /** False until the first observation has been recorded, which arms rather than latches. */
    private boolean primed;

    public InputArm() {}

    public static ComponentType<EntityStore, InputArm> getComponentType() {
        return AbilitiesModule.get().getInputArmComponentType();
    }

    /** Advances the local clock and returns the new reading. */
    public double advance(float deltaTime)
    {
        now += deltaTime;
        return now;
    }

    /**
     * Folds one tick of observation into one input's latch. Once armed it STAYS armed until the
     * binding changes again — re-entering a sprint is not a reason to disarm, only a rebind is.
     *
     * @param type         the watched input
     * @param rootId       the root interaction id in effect for it right now, or {@code null}
     * @param movementBits the caster's live {@link Variants} mask, for the held-key probe
     */
    public void observe(InteractionType type, String rootId, int movementBits)
    {
        int slot = SLOT_OF[type.ordinal()];
        if (slot < 0) return;

        if (!java.util.Objects.equals(boundId[slot], rootId))
        {
            boundId[slot] = rootId;
            boundAt[slot] = now;
            // Priming is not a rebind: whatever was already bound when we started looking was never
            // pressed against anything else, so it arms straight away.
            armed[slot] = !primed || rootId == null;
            return;
        }

        if (armed[slot] || rootId == null) return;
        double elapsed = now - boundAt[slot];
        if (elapsed < SOFT_GRACE_SECONDS) return;
        if (elapsed >= HARD_GRACE_SECONDS || (movementBits & HELD_BITS[slot]) == 0) armed[slot] = true;
    }

    /** Marks the first observation complete; call once every input has been folded in. */
    public void prime()
    {
        primed = true;
    }

    public boolean armed(InteractionType type)
    {
        int slot = SLOT_OF[type.ordinal()];
        return slot < 0 || armed[slot];
    }

    /** The root id this input was bound to when it was last observed; {@code null} = unbound/unwatched. */
    public String boundId(InteractionType type)
    {
        int slot = SLOT_OF[type.ordinal()];
        return slot < 0 ? null : boundId[slot];
    }

    /**
     * The gate every input-driven interaction asks before honouring a press.
     *
     * <p>Two questions, and the FIRST one is what makes this work at all. A polled latch alone only
     * catches a rebind the poll has already seen, which is fine for a server-authoritative one — an
     * {@code Interactions} override reaches the client a sync later, long after the poll — but loses
     * outright to a client-predicted item swap, where the echo can arrive in the same tick the swap
     * did. So the chain is asked what IT is running under: {@code getRootInteractionId} resolves the
     * engine's own way from the item the chain started with, and any disagreement with the last
     * observation means the binding moved underneath us and this press predates it. The latch then
     * covers the ticks afterwards, once the poll has caught up and started the grace.
     *
     * <p>A caster with no latch was never observed by {@code InputArmSystem} — an NPC, or anything else
     * running a chain outside the player input path — and is let through: the latch filters CLIENT
     * input echoes and has nothing to say about a run that did not come from one.
     */
    public static boolean blocked(@Nullable InteractionContext context, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> caster, InteractionType type)
    {
        if (caster == null || !caster.isValid()) return false;
        InputArm arm = commandBuffer.getComponent(caster, getComponentType());
        if (arm == null) return false;
        if (context != null && !java.util.Objects.equals(context.getRootInteractionId(type), arm.boundId(type)))
            return true;
        return !arm.armed(type);
    }

    @Override
    public Component<EntityStore> clone()
    {
        InputArm copy = new InputArm();
        System.arraycopy(boundId, 0, copy.boundId, 0, boundId.length);
        System.arraycopy(boundAt, 0, copy.boundAt, 0, boundAt.length);
        System.arraycopy(armed, 0, copy.armed, 0, armed.length);
        copy.now = now;
        copy.primed = primed;
        return copy;
    }
}
