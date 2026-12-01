package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * A trigger is an activation DOOR (design doc 7), not a behavior: it declares HOW an
 * ability (top-level {@code "Triggers"}) or a move (its {@code "Triggers"}) is activated.
 * The base carries what every door shares — the {@code "Variants"} state gate ("Sneaking",
 * "Airborne", channel/marker/flag bits) that must ALL be set for the door to open — and
 * the compiler sorts the authored array by KIND, never by concrete class:
 *
 * <ul>
 * <li>{@link EventTrigger} — an event door: owns a {@link TriggerFamily}, fired by a
 *     thin event system through {@code AbilityActivator.fireTrigger}; activation runs the
 *     shared funnel (cooldown, costs, gate, timeline) with the event's subject seeded.</li>
 * <li>{@link Binding} — a press-path door ({@link InteractionTrigger}): folded at compile
 *     into the move's {@code bindIndex}/{@code variantMask} and discarded, so a press
 *     stays int compares. Never contributes a bit; only legal on a move.</li>
 * <li>{@link OnTickIntervalTrigger} — the tick door: keeps a bit for the passive-mask
 *     fast-reject but is polled by its own pacing system, not event-matched.</li>
 * </ul>
 *
 * <p><b>Adding a custom trigger type (downstream project, no framework edits):</b>
 * <ol>
 * <li>Claim a {@link TriggerFamily} — your type's bit AND the payload it carries, in one
 *     declaration: {@code public static final TriggerFamily<MyInfo> FAMILY =
 *     TriggerFamily.claim("MyType", MyInfo.class);} (use {@code Void.class} when the bit
 *     alone is the whole event). The payload can be any object — a record declared next to
 *     the trigger, or an engine type verbatim.</li>
 * <li>Subclass {@code EventTrigger<MyInfo>} and return that family from {@code family()};
 *     the bit and the payload check both derive from it, and {@code matches} receives the
 *     payload already typed.</li>
 * <li>Build a {@code BuilderCodec} over {@link #ABSTRACT_CODEC} so the shared
 *     {@code "Variants"} key is inherited:
 *     {@code BuilderCodec.builder(MyTrigger.class, MyTrigger::new, Trigger.ABSTRACT_CODEC)}.
 *     Keep every authored field round-trippable (Parent inheritance clones assets THROUGH
 *     the codec; an interned index alone has no inverse).</li>
 * <li>Register it at plugin setup:
 *     {@code AbilityRegistries.registerTrigger("MyType", MyTrigger.class, MyTrigger.CODEC)}
 *     — referencing the codec initializes the class, so the bit is claimed before any
 *     program compiles.</li>
 * <li>Write your own thin firing system: identify the owner, build the payload and call
 *     {@code AbilityActivator.fireTrigger(store, cb, owner, MyTrigger.FAMILY, payload,
 *     seedTarget, null)} — the family types the payload, so the pairing is checked at
 *     compile. Precedent: the trigger-volume integration's
 *     {@code VolumeSystems.ZoneTriggerSystem}.</li>
 * </ol>
 */
public abstract class Trigger
{
    protected static final String[] NO_STRINGS = new String[0];

    /**
     * Shared field definitions with NO supplier — the reusable parent for every trigger
     * codec (the AbilityAsset subtype pattern): a concrete trigger builds
     * {@code BuilderCodec.builder(Sub.class, Sub::new, ABSTRACT_CODEC)} and inherits the
     * {@code "Variants"} key without re-declaring it.
     */
    public static final BuilderCodec<Trigger> ABSTRACT_CODEC = BuilderCodec.abstractBuilder(Trigger.class)
        .append(new KeyedCodec<>("Variants", Codec.STRING_ARRAY), (t, v) -> t.setVariants(v), t -> t.variantNames)
        .documentation("State-variant bits that must ALL be set for this trigger to fire (\"Sneaking\", \"Airborne\", "
                + "\"Channeling:...\", ...). On a binding trigger they gate the press; on event/tick triggers they gate "
                + "the fire moment against the owner's live state.")
        .add()
        .append(new KeyedCodec<>("Scope", Codec.STRING), (t, v) -> t.setScope(v), t -> t.scopeName)
        .documentation("WHERE the ability must sit for this door to fire: \"Slotted\" (default — anywhere in the "
                + "loadout), \"Selected\" (the active bar's highlight), \"Bar:<Name>\" (that named bar only — how a "
                + "passive bar is separated from an active one), or \"Learned\" (fires whenever the ability is known, "
                + "slotted or not). An owner with no loadout at all (an NPC caster carrying only a book) always "
                + "passes, so scope never silences AI.")
        .add()
        .build();

    /** Fires whenever the ability is known, slotted or not — the pre-scope behaviour. */
    public static final byte SCOPE_LEARNED = 0;
    /** Fires while the ability sits in ANY loadout bar (the default). */
    public static final byte SCOPE_SLOTTED = 1;
    /** Fires only while the ability IS the active bar's highlight. */
    public static final byte SCOPE_SELECTED = 2;
    /** Fires only while the ability sits in one named bar ({@link #scopeBar}). */
    public static final byte SCOPE_BAR = 3;

    private static final String BAR_PREFIX = "Bar:";

    private String[] variantNames = NO_STRINGS;
    /** The authored spelling, kept for re-encode; "" = unauthored (the {@link #SCOPE_SLOTTED} default). */
    private String scopeName = "";
    private byte scopeKind = SCOPE_SLOTTED;
    /** The bar name for {@link #SCOPE_BAR}; resolved per-entity at fire time (bar indexes are per-loadout). */
    private String scopeBar = "";
    /** Folded from the names at decode (interning happens once here, never on a hot path). */
    private int variantMask;

    /** Interns the variant names to the mask now (decode time); keeps the names for re-encode. */
    private void setVariants(String[] variants)
    {
        this.variantNames = variants != null ? variants : NO_STRINGS;
        int mask = 0;
        for (String name : this.variantNames)
            mask |= Variants.bit(name);
        this.variantMask = mask;
    }

    /**
     * Folds the authored scope spelling to its kind at decode. An unrecognised spelling is left
     * as {@link #SCOPE_LEARNED} with the name kept, so {@link #linkBase} can report it against
     * the asset path rather than silently downgrading the door.
     */
    private void setScope(String scope)
    {
        this.scopeName = scope != null ? scope : "";
        this.scopeBar = "";
        if (scopeName.isEmpty()) { this.scopeKind = SCOPE_SLOTTED; return; }
        if (scopeName.regionMatches(true, 0, BAR_PREFIX, 0, BAR_PREFIX.length()))
        {
            this.scopeKind = SCOPE_BAR;
            this.scopeBar = scopeName.substring(BAR_PREFIX.length());
            return;
        }
        if (scopeName.equalsIgnoreCase("Slotted")) this.scopeKind = SCOPE_SLOTTED;
        else if (scopeName.equalsIgnoreCase("Selected")) this.scopeKind = SCOPE_SELECTED;
        else if (scopeName.equalsIgnoreCase("Learned")) this.scopeKind = SCOPE_LEARNED;
        else this.scopeKind = SCOPE_LEARNED; // unknown — linkBase errors on it
    }

    /**
     * Whether this door is about the loadout rather than fired from within it, and so must not be
     * scope-filtered by loadout membership. The unslot edge is the case: by the time it fires the
     * ability is not slotted, so the default Slotted gate would reject every firing and the door
     * would look silently dead. Such a trigger is pinned to {@link #SCOPE_LEARNED}, and authoring
     * any other scope on it is an error rather than a quiet override.
     */
    protected boolean forcesLearnedScope() {
        return false;
    }

    /** Code-authoring: the scope gate by spelling (folded immediately, like decode). */
    protected final void scope(String scope) {
        setScope(scope);
    }

    /** The authored scope spelling; "" = the {@link #SCOPE_SLOTTED} default. */
    public final String scopeName() {
        return scopeName;
    }

    public final byte scopeKind() {
        return scopeKind;
    }

    /**
     * Whether this door may fire for the ability sitting at {@code bookSlot}.
     *
     * <p>A null loadout — or one with no bars installed — always passes: an NPC caster carries an
     * learned-ability table and often no loadout at all,
     * and scoping must never be what silences its AI.
     */
    public final boolean scopeAllows(AbilityLoadout loadout, int bookSlot)
    {
        if (scopeKind == SCOPE_LEARNED) return true;
        if (loadout == null || !loadout.hasLayout()) return true;
        return switch (scopeKind)
        {
            case SCOPE_SELECTED -> loadout.selectedBookSlotOrEmpty() == bookSlot;
            case SCOPE_BAR -> loadout.isInBar(scopeBar, bookSlot);
            default -> loadout.isSlotted(bookSlot);
        };
    }

    /**
     * Validates the shared base keys, then runs the concrete type's own {@link #link}. The
     * compiler calls THIS (never {@code link} directly) so a subclass overriding {@code link}
     * without chaining up can't skip the base validation.
     */
    public final void linkAll(LinkContext ctx)
    {
        linkBase(ctx);
        link(ctx);
    }

    private void linkBase(LinkContext ctx)
    {
        if (forcesLearnedScope())
        {
            // Pinned, and loudly: silently overriding an authored Scope would leave the asset
            // saying one thing and the door doing another.
            if (!scopeName.isEmpty() && !scopeName.equalsIgnoreCase("Learned"))
                ctx.error("\"Scope\" cannot be set on this trigger — it fires once the ability has already "
                    + "left the loadout, so it is always Learned");
            scopeKind = SCOPE_LEARNED;
            return;
        }
        if (scopeName.isEmpty()) return;
        if (scopeKind == SCOPE_BAR)
        {
            if (scopeBar.isEmpty()) ctx.error("\"Scope\": \"Bar:\" is missing its bar name");
            return;
        }
        if (scopeKind == SCOPE_LEARNED && !scopeName.equalsIgnoreCase("Learned"))
            ctx.error("unknown \"Scope\" \"" + scopeName + "\" — expected Slotted, Selected, Learned or Bar:<Name>");
    }

    /** Code-authoring: the variant gate as names (interned immediately, like decode). */
    protected final void variants(String... names) {
        setVariants(names);
    }

    /** The authored variant gate names; empty = ungated. */
    public final String[] variantNames() {
        return variantNames;
    }

    /** The interned variant gate (all bits must be set on the owner for the door to open); 0 = ungated. */
    public final int variantMask() {
        return variantMask;
    }

    /**
     * This trigger TYPE's bit (an {@link EventTrigger} derives it from its {@link TriggerFamily}), 0 for kinds that never event-dispatch
     * (bindings). The per-entity OR of learned abilities' bits gates event systems with a
     * single AND.
     */
    public int typeBit() {
        return 0;
    }

    /** True for trigger types that only make sense declared ON a move (press-path bindings). */
    public boolean moveOnly() {
        return false;
    }

    public void link(LinkContext ctx) {}

    /**
     * The PRESS-PATH kind: instead of gating an event system by bit, a Binding is folded
     * by the compiler into the move's {@code bindIndex} + {@code variantMask} and
     * discarded — the press path stays a bind lookup of int compares, never an event scan.
     * At most one Binding per move; never legal at ability level ({@link #moveOnly}).
     * The variant methods are satisfied by the {@link Trigger} base.
     */
    public interface Binding
    {
        /** The slot name this move binds to (interned via SlotRegistry at compile; pseudo-slots welcome). */
        String slotName();

        /** The authored variant gate names (implemented by the {@link Trigger} base). */
        String[] variantNames();

        /** The interned variant gate (implemented by the {@link Trigger} base). */
        int variantMask();
    }
}
