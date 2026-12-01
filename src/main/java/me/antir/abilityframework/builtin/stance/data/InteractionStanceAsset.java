package me.antir.abilityframework.builtin.stance.data;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.data.asset.DocumentAsset;
import me.antir.abilityframework.builtin.stance.StanceModule;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One STANCE file: a named set of engine input overrides an entity can be put into.
 *
 * <p>A stance is the answer to "what do my keys do right now" when the answer is not supposed to
 * come from the hand. The engine already owns the machinery for it:
 * {@code com.hypixel.hytale.server.core.modules.interaction.Interactions} is a component mapping an
 * {@code InteractionType} to a root-interaction id, consulted BEFORE the held item (unarmed
 * included) and network-synced so the client predicts the overridden chains normally. What was
 * missing was an owner. Three separate systems used to write that component, each defending its
 * rows with a string-prefix guard, and two of them reconciling the same key had no winner: the
 * symptom was a key that silently did nothing, indistinguishable from an unmet requirement.
 *
 * <p>So the table moved into an asset and the writing moved into one system. Ownership stops being
 * "does this id look like mine" and becomes "is this key in the installed stance", which is a fact
 * the component holds rather than a heuristic on a string.
 *
 * <h2>The authored shape</h2>
 * <pre>
 * {
 *   "Interactions": { "Ability1": "Technique_Slot0", "Use": "Technique_Slot3" },
 *   "Yield":  "Bound",
 *   "Bar":    "Techniques",
 *   "Carrier": "Abilities_Fists"
 * }
 * </pre>
 *
 * <p>{@code Interactions} is spelled exactly as the engine component spells it, and its keys are
 * {@code InteractionType} constants, because that is what the map being written is keyed by. Any
 * other spelling would be a second vocabulary for one thing.
 *
 * <p>Loaded by a module of its own, independently of any ability content: nothing in an ability
 * compiler reads a stance, and nothing here reads an ability. What a stance names on a key is a root
 * interaction id, which is engine vocabulary — the file would still mean what it means on a server
 * running no ability system at all.
 *
 * @see me.antir.abilityframework.builtin.stance.data.Stance for the compiled shape
 */
public class InteractionStanceAsset
    implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, InteractionStanceAsset>>, DocumentAsset
{
    protected String id = "";
    protected BsonDocument body = new BsonDocument();

    public static final AbilityAssetCodec<InteractionStanceAsset> MAP_CODEC =
        new AbilityAssetCodec<>(InteractionStanceAsset::new);

    public static IndexedLookupTableAssetMap<String, InteractionStanceAsset> getAssetMap() {
        return StanceModule.stanceAssetMap();
    }

    public InteractionStanceAsset() {}

    @Override
    public String getId() {
        return this.id;
    }

    @Override
    public void setId(String id) {
        this.id = id;
    }

    @Override
    public BsonDocument getBody() {
        return this.body;
    }

    @Override
    public void setBody(BsonDocument body) {
        this.body = body != null ? body : new BsonDocument();
    }

    /**
     * The override table, keyed by {@code InteractionType} name.
     *
     * <p>Named {@code Interactions} rather than {@code Keys} deliberately: this IS the map the
     * engine's {@code Interactions} component holds, with the same keys and the same values, and a
     * second name for it would mean an author had to learn a translation to read either one.
     */
    @Nullable
    public BsonDocument interactions() {
        return Bson.doc(this.body, "Interactions");
    }

    /**
     * How this stance treats a key the HELD ITEM has something to say about. See
     * {@code Stance.Yield}; defaults to {@code Bound}, which hands every key the held item has any
     * binding for back to the item and fills in only the keys it left empty.
     */
    @Nullable
    public String yield() {
        return Bson.str(this.body, "Yield", null);
    }

    /**
     * The loadout bar focused on entering, restored on leaving. A bare string, or an array of
     * candidates of which the first one this entity actually HAS is taken; empty for a stance that
     * does not move focus.
     *
     * <p>This is the item's {@code SwapTo} block, for a stance that has no item. A gen-4 press reads
     * the FOCUSED bar, and only an item's {@code SwapTo} ever moves focus, so a bare hand would
     * never reach a bar that nothing is holding.
     *
     * <p>The candidate list is not a convenience. The bars a stance wants may not be installed yet
     * when it is entered (a player can be put in a stance before the content that grants its bars has
     * run), and which of several a given entity has is a question about that entity rather than about
     * the stance. Naming them in order says "the resting one, else whichever of these exists", which
     * is what makes entering a stance arrive somewhere known rather than somewhere remembered.
     */
    public List<String> bars() {
        return Bson.strings(this.body, "Bar");
    }

    /**
     * Whether entering clears the selection on the bar it lands on. Default false.
     *
     * <p>True for a bar whose slots are a SEQUENCE rather than a menu (the combat deck's stance
     * bars, walked by the combo), where a cursor sitting on one would mean nothing. False for a
     * technique bar, where the selection is the cursor the mouse buttons address.
     */
    public boolean deselect() {
        return Bson.bool(this.body, "Deselect", false);
    }

    /**
     * The item id whose {@code PlayerAnimationsId} this stance should APPEAR to be holding, or null
     * to leave the real hand alone.
     *
     * <p>The client derives a player's whole locomotion animation set from one string, the
     * {@code rightHandItemId} of the equipment update, and there is no per-entity animation-set
     * override component. So a stance that wants its own idle names a model-less carrier item here
     * and {@code StanceSystems.Visual} pushes it in place of the real bare hand. The inventory is
     * never touched, and the spoof only ever applies to a genuinely empty hand.
     */
    @Nullable
    public String carrier() {
        return Bson.str(this.body, "Carrier", null);
    }

    /**
     * Per-BAR carriers, overriding {@link #carrier()} when the focused bar is named here.
     *
     * <pre>
     * "Carriers": { "Stance:Aggressive": "Stance_Aggressive" }
     * </pre>
     *
     * <p>Exists because a stance can have postures inside it. A combat stance that cycles between an
     * aggressive and a defensive bar wants a different idle for each, and those are one stance by
     * every other measure: the same keys, the same overrides, the same way in and out. Keying on the
     * bar rather than adding a second stance is what keeps that true.
     */
    @Nullable
    public BsonDocument carriers() {
        return Bson.doc(this.body, "Carriers");
    }

    /**
     * The stance a cycle press moves to FROM here, or null to end the chain.
     *
     * <p>A successor rather than a ring, so the order lives in one place per step and a file can be
     * added to or removed from a cycle by editing its neighbours. A ring repeated in every member
     * would be four copies of one fact, and the failure of a disagreeing copy is a key that cycles
     * differently depending on where you started.
     */
    @Nullable
    public String next() {
        return Bson.str(this.body, "Next", null);
    }

    /**
     * A human name for this stance, for a message or a HUD label; defaults to the id.
     *
     * <p>Here rather than in the code that announces a switch, because the announcement is about a
     * stance and every project that adds one would otherwise need a Java edit to have it named.
     */
    @Nullable
    public String display() {
        return Bson.str(this.body, "Display", this.id);
    }

    /** True for {@code "Abstract": true} templates: a Parent for other stance files, never compiled. */
    public boolean isAbstract() {
        return Bson.bool(this.body, "Abstract", false);
    }

    /** Inert replacement installed when a stance file is removed (indexed slots persist). */
    public static InteractionStanceAsset getUnknownFor(String id)
    {
        InteractionStanceAsset asset = new InteractionStanceAsset();
        asset.id = id != null ? id : "";
        return asset;
    }

    @Override
    public String toString() {
        return "InteractionStanceAsset{" + this.id + "}";
    }
}
