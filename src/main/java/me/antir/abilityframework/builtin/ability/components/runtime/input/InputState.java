package me.antir.abilityframework.builtin.ability.components.runtime.input;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;

import javax.annotation.Nullable;
import java.util.Objects;

/**
 * Per-player key state in four independent sections: the arming latch, the key takeover, the
 * modifier hold and the open move page. Everything here is about keys and what they are bound to;
 * presses whose meaning takes several ticks to settle (gestures, the dodge-or-sprint key) live on
 * {@link MovementArbiter}. No section reads another. Session-local, no codec.
 */
public final class InputState implements Component<EntityStore>
{
    @Nullable
    public static ComponentType<EntityStore, InputState> getComponentType()
    {
        AbilityModule module = AbilityModule.get();
        return module != null ? module.getInputStateComponentType() : null;
    }

    // ======================== THE ARMING LATCH ========================
    // When an input's binding changes under a key already held (item swap, Interactions override),
    // the client starts the new chain immediately although nothing was pressed (e.g. holding sprint
    // while equipping the combat deck fires a dodge). RequireNewClick does not cover this. Each
    // watched input's latch drops when its root id changes and re-arms by either release:
    //   Soft: SOFT_GRACE_SECONDS passed and the key is observably released. Only the sprint key has
    //   server-visible held bits (HELD_BITS); for other inputs soft release is unconditional.
    //   Hard: HARD_GRACE_SECONDS passed, whatever the bits say. Needed because sprinting is
    //   motion-derived and a quick retap may never show a not-sprinting tick.

    /**
     * Inputs a player physically holds that can start a cast. Every input any interaction asset can be
     * bound to must be listed: {@link #blocked} rejects every press on an unobserved input.
     */
    public static final InteractionType[] WATCHED = {
        InteractionType.Primary, InteractionType.Secondary, InteractionType.Use,
        InteractionType.Ability1, InteractionType.Ability2, InteractionType.Ability3, InteractionType.Ability4,
        InteractionType.Dodge, InteractionType.Pick
    };

    /** {@link InteractionType#ordinal()} to index in {@link #WATCHED}, or -1 when unwatched. */
    private static final int[] SLOT_OF = new int[InteractionType.VALUES.length];
    /** Per watched input: the movement bits that mean "the key still looks held"; 0 = unobservable. */
    private static final int[] HELD_BITS = new int[WATCHED.length];

    static
    {
        java.util.Arrays.fill(SLOT_OF, -1);
        for (int i = 0; i < WATCHED.length; i++) SLOT_OF[WATCHED[i].ordinal()] = i;
        // Dodge is the sprint key, whose hold the Sprinting bit reports (read via MoveStates to stay consistent).
        HELD_BITS[SLOT_OF[InteractionType.Dodge.ordinal()]] = MoveStates.SPRINTING;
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
    /** Monotonic seconds since this state attached. */
    private double now;
    /** False until the first observation has been recorded, which arms rather than latches. */
    private boolean primed;

    public double advance(float deltaTime)
    {
        this.now += deltaTime;
        return this.now;
    }

    /**
     * Folds one tick of observation into one input's latch. Once armed it stays armed until the
     * binding changes again.
     *
     * @param rootId       the root interaction id in effect for it right now, or {@code null}
     * @param movementBits the entity's live {@link MoveStates} mask, for the held-key probe
     */
    public void observe(InteractionType type, @Nullable String rootId, int movementBits)
    {
        int slot = SLOT_OF[type.ordinal()];
        if (slot < 0) return;

        if (!Objects.equals(this.boundId[slot], rootId))
        {
            this.boundId[slot] = rootId;
            this.boundAt[slot] = this.now;
            // The first observation is not a rebind, so it arms straight away.
            this.armed[slot] = !this.primed || rootId == null;
            return;
        }

        if (this.armed[slot] || rootId == null) return;
        double elapsed = this.now - this.boundAt[slot];
        if (elapsed < SOFT_GRACE_SECONDS) return;
        if (elapsed >= HARD_GRACE_SECONDS || (movementBits & HELD_BITS[slot]) == 0) this.armed[slot] = true;
    }

    /** Call once every input has been folded into the first observation. */
    public void prime() {
        this.primed = true;
    }

    public boolean primed() {
        return this.primed;
    }

    public boolean armed(InteractionType type)
    {
        int slot = SLOT_OF[type.ordinal()];
        return slot < 0 || this.armed[slot];
    }

    /** {@code null} when unbound or unwatched. */
    @Nullable
    public String boundId(InteractionType type)
    {
        int slot = SLOT_OF[type.ordinal()];
        return slot < 0 ? null : this.boundId[slot];
    }

    /**
     * The gate every input-driven interaction asks before honouring a press.
     * <ul>
     * <li>First the chain's own root id ({@code getRootInteractionId}) is compared with the last
     *     observation, which catches a client-predicted item swap whose echo arrives in the same tick.
     *     The latch then covers the ticks after.</li>
     * <li>No state (NPCs, non-player chains) or unprimed state passes: a modifier or focus press can
     *     attach this component on the very tick it is judged.</li>
     * </ul>
     */
    public static boolean blocked(@Nullable InteractionContext context, CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> entity, InteractionType type)
    {
        InputState state = find(commandBuffer, entity);
        if (state == null || !state.primed) return false;
        if (context != null && !Objects.equals(context.getRootInteractionId(type), state.boundId(type))) return true;
        return !state.armed(type);
    }

    @Nullable
    private static InputState find(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> entity)
    {
        ComponentType<EntityStore, InputState> type = getComponentType();
        return type != null && entity != null && entity.isValid() ? commandBuffer.getComponent(entity, type) : null;
    }

    // ======================== THE KEY TAKEOVER ========================
    // Bookkeeping for InputTakeoverSystems: which stolen keys this framework overrode and with what
    // root. An Interactions override belongs to the player, so clearing must know which were ours.

    /**
     * Inputs {@code InteractionContext.forInteraction} resolves against the ability bench (inventory
     * section -11) instead of the held item whenever anything is in hand.
     */
    public static final InteractionType[] STOLEN = { InteractionType.Ability2, InteractionType.Ability3 };

    /** The root installed for each of {@link #STOLEN}, index for index; null for one we do not hold. */
    private final String[] installed = new String[STOLEN.length];

    @Nullable
    public String installed(int index) {
        return this.installed[index];
    }

    public void record(int index, @Nullable String root) {
        this.installed[index] = root;
    }

    public boolean noTakeover()
    {
        for (String root : this.installed)
        {
            if (root != null) return false;
        }
        return true;
    }

    // ======================== THE MODIFIER HOLD ========================
    // Which chord modifier key is down. A stamp restamped every tick by ModifierInteraction rather
    // than a flag, because releases can go missing, and a stranded modifier silently re-points every
    // other button on the kit. A stamp older than MODIFIER_GRACE_TICKS reads as released.

    /** Three, not one, so a long server tick does not read as a release mid-chord. */
    public static final long MODIFIER_GRACE_TICKS = 3L;

    /** Interned through {@link Modifiers}. */
    private int heldModifier = Modifiers.NONE;
    /** Meaningless while {@link #heldModifier} is NONE. */
    private long modifierTick;

    /** Called once per tick of the hold. */
    public void assertHeld(int modifier, long tick)
    {
        this.heldModifier = modifier;
        this.modifierTick = tick;
    }

    public void releaseModifier() {
        this.heldModifier = Modifiers.NONE;
    }

    /** {@link Modifiers#NONE} once the stamp has gone stale. */
    public int heldModifier(long tick)
    {
        return this.heldModifier != Modifiers.NONE && tick - this.modifierTick <= MODIFIER_GRACE_TICKS
            ? this.heldModifier : Modifiers.NONE;
    }

    /** The press path's question; short-circuits when no ability declares a chord. */
    public static int modifier(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> entity, long tick)
    {
        if (!Modifiers.any()) return Modifiers.NONE;
        return modifierNow(commandBuffer, entity, tick);
    }

    /**
     * Without the {@link Modifiers#any()} short circuit, for an interaction root that authored a
     * modifier: such chords live in interaction assets and never reach the ability chord table.
     */
    public static int modifierNow(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> entity, long tick)
    {
        InputState state = find(commandBuffer, entity);
        return state != null ? state.heldModifier(tick) : Modifiers.NONE;
    }

    // ======================== THE OPEN MOVE PAGE ========================
    // Which ability a two-stage kit (Abilities_Focus) has opened: the slot keys now address that
    // ability's moves. Not a second selection; the loadout cursor is separate, and a one-stage kit
    // never opens a page. A single tap of the opening key closes the page, so that key is remembered
    // per entity.

    public static final int NO_SLOT = -1;

    private String bar = "";
    private int slot = NO_SLOT;

    /** Interned through {@link Inputs}; a single tap of it closes the page. */
    private int openedBy = Inputs.NONE;

    /** What a HUD compares against to know its picture is current. */
    private long focusTick;

    /** The ability the page was built for, so a bar edit under it closes the page. */
    private AbilityKey ability = AbilityKey.NONE;

    /**
     * Checks bar, slot and ability, since any can change under an open page; a page that no longer
     * matches reads as closed.
     */
    public boolean isOpen(@Nullable String barName, int slotIndex, @Nullable AbilityKey ability)
    {
        if (this.slot == NO_SLOT || this.slot != slotIndex) return false;
        if (barName != null && !barName.isEmpty() && !this.bar.equals(barName)) return false;
        return ability == null || ability.isNone() || this.ability == ability;
    }

    public boolean isOpen() {
        return this.slot != NO_SLOT;
    }

    public String bar() {
        return this.bar;
    }

    public int slot() {
        return this.slot;
    }

    public AbilityKey ability() {
        return this.ability;
    }

    /** {@link #ability()} by name; empty when closed. */
    public String abilityId() {
        return this.ability.name();
    }

    public int openedBy() {
        return this.openedBy;
    }

    public long tick() {
        return this.focusTick;
    }

    public void open(@Nullable String barName, int slotIndex, AbilityKey ability, int input, long worldTick)
    {
        this.bar = barName != null ? barName : "";
        this.slot = slotIndex;
        this.ability = ability != null ? ability : AbilityKey.NONE;
        this.openedBy = input;
        this.focusTick = worldTick;
        // A fresh open clears the close memory so it cannot read as the tail of a double tap.
        this.closedBy = Inputs.NONE;
    }

    // ======================== THE CLOSE MEMORY ========================
    // A single tap of the opening key closes the page at once; a double tap fires that key's move.
    // Rather than delay every close by the double-tap window, the close is immediate and remembered,
    // and a second tap inside the window re-opens the page and presses the move (isReopen/reopen).

    /** The button that closed the page, while a re-open could still follow. */
    private int closedBy = Inputs.NONE;
    private long closedTick;
    private String closedBar = "";
    private int closedSlot = NO_SLOT;
    private AbilityKey closedAbility = AbilityKey.NONE;

    public void close(long worldTick)
    {
        this.closedBy = this.openedBy;
        this.closedTick = worldTick;
        this.closedBar = this.bar;
        this.closedSlot = this.slot;
        this.closedAbility = this.ability;

        this.bar = "";
        this.slot = NO_SLOT;
        this.ability = AbilityKey.NONE;
        this.openedBy = Inputs.NONE;
    }

    /**
     * Whether this press is the second tap of a close.
     *
     * @param withinTicks the repeat window
     */
    public boolean isReopen(int input, long worldTick, long withinTicks)
    {
        if (this.closedBy == Inputs.NONE || input != this.closedBy) return false;
        if (this.closedSlot == NO_SLOT || this.closedAbility.isNone()) return false;
        long since = worldTick - this.closedTick;
        return since >= 0L && since <= withinTicks;
    }

    /** Restores the closed page and spends the memory, so a third tap is a fresh press. */
    public void reopen(long worldTick)
    {
        this.bar = this.closedBar;
        this.slot = this.closedSlot;
        this.ability = this.closedAbility;
        this.openedBy = this.closedBy;
        this.focusTick = worldTick;
        this.closedBy = Inputs.NONE;
    }

    /** A press of some other key spends the close memory. */
    public void forgetClose() {
        this.closedBy = Inputs.NONE;
    }

    // ======================== COPY ========================
    /** Arrays are copied (never shared); their string contents are shared. */
    @Override
    public Component<EntityStore> clone()
    {
        InputState copy = new InputState();

        System.arraycopy(this.boundId, 0, copy.boundId, 0, this.boundId.length);
        System.arraycopy(this.boundAt, 0, copy.boundAt, 0, this.boundAt.length);
        System.arraycopy(this.armed, 0, copy.armed, 0, this.armed.length);
        copy.now = this.now;
        copy.primed = this.primed;

        System.arraycopy(this.installed, 0, copy.installed, 0, this.installed.length);

        copy.heldModifier = this.heldModifier;
        copy.modifierTick = this.modifierTick;

        copy.bar = this.bar;
        copy.slot = this.slot;
        copy.ability = this.ability;
        copy.openedBy = this.openedBy;
        copy.focusTick = this.focusTick;
        copy.closedBy = this.closedBy;
        copy.closedTick = this.closedTick;
        copy.closedBar = this.closedBar;
        copy.closedSlot = this.closedSlot;
        copy.closedAbility = this.closedAbility;

        return copy;
    }
}
