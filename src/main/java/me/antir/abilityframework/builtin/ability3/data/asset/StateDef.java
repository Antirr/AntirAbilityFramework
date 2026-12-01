package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One named ability state: which actions a cast runs while in this state, plus
 * enter/exit hooks. The first declared state is the default. Distinct from the cast
 * timeline: states persist between casts on the learner.
 */
public class StateDef
{
    public static final BuilderCodec<StateDef> CODEC = BuilderCodec.builder(StateDef.class, StateDef::new)
        .append(new KeyedCodec<>("DisplayName", com.hypixel.hytale.codec.Codec.STRING), (d, v) -> d.displayName = v != null ? v : "", d -> d.displayName)
        .documentation("UI name for this state on mode wheels and HUDs. Omit and the wheels split the camelCase "
            + "identifier instead (\"AllOutOffence\" reads as \"All Out Offence\"), which is close enough that "
            + "authoring one is a polish step, not a requirement.")
        .add()
        .append(new KeyedCodec<>("Description", com.hypixel.hytale.codec.Codec.STRING), (d, v) -> d.description = v != null ? v : "", d -> d.description)
        .documentation("Short line shown while this state is hovered on a wheel.")
        .add()
        .append(new KeyedCodec<>("Hidden", com.hypixel.hytale.codec.Codec.BOOLEAN), (d, v) -> d.hidden = v != null && v, d -> d.hidden)
        .documentation("Keep this state off every mode wheel. For a state the ABILITY moves itself into and out of "
            + "(a grab that re-points the buttons until the held thing is let go) rather than one the player arms: "
            + "its moves assume something has happened, so offering it as a pickable mode would let a player enter "
            + "it with that thing not true.")
        .add()
        .append(new KeyedCodec<>("Icon", com.hypixel.hytale.codec.Codec.STRING), (d, v) -> d.icon = v != null ? v : "", d -> d.icon)
        .documentation("Icon texture path for this state, resolved from the custom-UI root "
            + "(\"Icons/Abilities/Reinforcement_Offence.png\"). Omit for a text-only slice.")
        .add()
        .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (d, v) -> d.onStart = v, d -> d.onStart)
        .documentation("This state body's GATE: pure guards and IAbilityCost checks (compile-enforced). It runs "
            + "WITH the payload when the state body extends a cast in flight, and as a real activation gate for "
            + "the state's synthesized Default move.")
        .add()
        .append(new KeyedCodec<>("OnExecute", ActionList.CODEC), (d, v) -> d.onExecute = v, d -> d.onExecute)
        .documentation("Runs (after the ability's own payload) when cast while in this state.")
        .add()
        .append(new KeyedCodec<>("Execute", ActionList.CODEC), (d, v) -> d.legacyExecute = v, d -> d.legacyExecute)
        .documentation("LEGACY, being migrated out: one list whose gate/payload boundary the compiler INFERS. "
            + "Author OnStart/OnExecute instead.")
        .add()
        .append(new KeyedCodec<>("Moves", new MapCodec<>(MoveDef.CODEC, LinkedHashMap::new)), (d, v) -> d.moves = v, d -> d.moves)
        .documentation("Moves that exist ONLY while the ability is in this state — same shape as the ability's "
            + "top-level Moves, and they pre-empt a top-level move bound to the same input. Everything a move "
            + "owns (its own cooldown pool, unlock bit, charge window) is unchanged by living here; the state "
            + "only decides whether it is dispatchable at all. Moves the ability keeps in EVERY state — the "
            + "toggle that leaves this one, an upkeep pulse — stay at the top level.")
        .add()
        .append(new KeyedCodec<>("OnEnter", ActionList.CODEC), (d, v) -> d.onEnter = v, d -> d.onEnter)
        .add()
        .append(new KeyedCodec<>("OnExit", ActionList.CODEC), (d, v) -> d.onExit = v, d -> d.onExit)
        .add()
        .append(new KeyedCodec<>("Charge", ChargePhaseDef.CODEC), (d, v) -> d.charge = v, d -> d.charge)
        .documentation("Charge requirement while in this state; omit to inherit the ability's top-level charge window (root Chargeable).")
        .add()
        .append(new KeyedCodec<>("Cooldown", CooldownDef.CODEC), (d, v) -> d.cooldown = v, d -> d.cooldown)
        .documentation("Cooldown/Charges while in this state; omit to inherit the ability's top-level Cooldown.")
        .add()
        .append(new KeyedCodec<>("Unlock", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new)), (d, v) -> d.unlock = v, d -> d.unlock)
        .documentation("One-shot requirements to UNLOCK this state. Once met, ChangeState into it is permitted permanently; the unlock layer writes the flag, never re-checked.")
        .add()
        .build();

    private String displayName = "";
    private String description = "";
    private String icon = "";
    private boolean hidden;
    private Map<String, MoveDef> moves = new LinkedHashMap<>();
    private ActionList onStart = ActionList.EMPTY;
    private ActionList onExecute = ActionList.EMPTY;
    /** The legacy one-list form; normalized into the pair above by the compiler, then empty. */
    private ActionList legacyExecute = ActionList.EMPTY;
    private ActionList onEnter = ActionList.EMPTY;
    private ActionList onExit = ActionList.EMPTY;
    private ChargePhaseDef charge;
    private CooldownDef cooldown;
    private UnlockRequirement[] unlock = UnlockRequirement.EMPTY;

    public StateDef()
    {
    }

    public StateDef(ActionList onExecute, ActionList onEnter, ActionList onExit)
    {
        this.onExecute = onExecute;
        this.onEnter = onEnter;
        this.onExit = onExit;
    }

    /**
     * Copies everything off {@code source} that the phase constructor does NOT carry. A modifier
     * that rewrites one phase of a state rebuilds the whole {@link StateDef} from three action
     * lists, so without this the rewritten copy comes back stripped — nameless on the wheel, and
     * (since states began owning them) with its whole {@code Moves} block gone, which would delete
     * half an ability's inputs the moment a talent touched one of its states.
     */
    public StateDef carryFrom(StateDef source)
    {
        if (source != null)
        {
            this.onStart = source.onStart;
            this.legacyExecute = source.legacyExecute;
            this.displayName = source.displayName;
            this.description = source.description;
            this.icon = source.icon;
            this.moves = source.moves;
            this.charge = source.charge;
            this.cooldown = source.cooldown;
            this.unlock = source.unlock;
        }
        return this;
    }

    public void link(LinkContext ctx, String name)
    {
        ctx.push(name);
        onStart.link(ctx, "OnStart");
        onExecute.link(ctx, "OnExecute");
        onEnter.link(ctx, "OnEnter");
        onExit.link(ctx, "OnExit");
        if (charge != null) charge.link(ctx, "Charge");
        if (cooldown != null)
        {
            ctx.push("Cooldown");
            cooldown.seconds().resolve(ctx, "Seconds");
            ctx.pop();
        }
        ctx.push("Unlock");
        for (int i = 0; i < unlock.length; i++)
        {
            ctx.push("[" + i + "]");
            unlock[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();
        ctx.pop();
    }

    /** Authored UI name, or empty — the wheels fall back to splitting the state's identifier. */
    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public String icon() {
        return icon;
    }

    /** Whether the mode wheels skip this state (an ability-driven mode, not a player-armed one). */
    public boolean hidden() {
        return hidden;
    }

    public UnlockRequirement[] unlock() {
        return unlock;
    }

    public ChargePhaseDef charge() {
        return charge;
    }

    public CooldownDef cooldown() {
        return cooldown;
    }

    /** Moves scoped to this state (declaration order); empty for a state that adds no inputs. */
    public Map<String, MoveDef> moves() {
        return moves;
    }


    /** This state body's gate; after the compiler's normalization this is the authoritative one. */
    public ActionList onStart() {
        return onStart;
    }

    public ActionList onExecute() {
        return onExecute;
    }

    /** The legacy one-list form, or empty once normalized. */
    public ActionList legacyExecute() {
        return legacyExecute;
    }

    /** True when this state authors no body of its own (it only re-tunes the shared cast). */
    public boolean isBodyEmpty() {
        return onStart.isEmpty() && onExecute.isEmpty() && legacyExecute.isEmpty();
    }

    /** Compiler: installs the normalized (gate, payload) pair and retires the legacy list. */
    public void setBody(ActionList onStart, ActionList onExecute)
    {
        this.onStart = onStart != null ? onStart : ActionList.EMPTY;
        this.onExecute = onExecute != null ? onExecute : ActionList.EMPTY;
        this.legacyExecute = ActionList.EMPTY;
    }

    /** Modifier seam: a talent rewriting one list of this state (see ModifierMutator). */
    public void setOnStart(ActionList list) {
        this.onStart = list != null ? list : ActionList.EMPTY;
    }

    public void setOnExecute(ActionList list) {
        this.onExecute = list != null ? list : ActionList.EMPTY;
    }

    public void setLegacyExecute(ActionList list) {
        this.legacyExecute = list != null ? list : ActionList.EMPTY;
    }

    public ActionList onEnter() {
        return onEnter;
    }

    public ActionList onExit() {
        return onExit;
    }
}
