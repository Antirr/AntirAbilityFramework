package me.antir.abilityframework.builtin.ability3.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemDescriptionBuilder;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/**
 * An item that HOLDS abilities: while the item is held, {@code AbilityHolderSystem} learns
 * the listed abilities (unlearning them again on switch-away, unless already known), adds a
 * session bar named {@code Bar} and slots them in list order — so the item's interactions
 * cast specific slots via {@code {"Type": "CastAbilityAtSlot", "Bar": ..., "Slot": N}}.
 *
 * <p><b>Stored values.</b> {@code Readouts} declares the resource slots the item itself banks
 * (Dragon Bone's absorbed cursed energy); the numbers live in {@code Data} on the STACK, so they
 * belong to the weapon and survive being dropped, chested or traded — the blade keeps what it
 * drank, whoever next draws it. While the item is held, {@code AbilityHolderSystem} mirrors each
 * slot into the wielder's {@link AbilityData} under
 * the same {@code Key} and writes any change straight back, so ability JSON reads and writes the
 * value with the ordinary data vocabulary ({@code FetchValue} / {@code CaptureValue} /
 * {@code ArcaneData}) and never has to know it is really stack-resident.
 *
 * <pre>"Extensions": { "AbilityHolder": {
 *     "Bar": "Dragon_Bone",
 *     "Abilities": ["Dragon_Bone_Release"],
 *     "Readouts": [ { "Ability": "Dragon_Bone_Release", "Key": "DragonBoneCe", "Label": "Stored Cursed Energy" } ]
 * } }</pre>
 */
public final class AbilityHolderExtension implements IItemExtension
{
    /**
     * One banked value the item carries: an {@code AbilityData} key it syncs through while held,
     * shown in the tooltip under {@code Ability}'s entry when named (otherwise as a standalone
     * resource line at the bottom).
     */
    public static final class Readout
    {
        public static final BuilderCodec<Readout> CODEC = BuilderCodec.builder(Readout.class, Readout::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (r, v) -> r.ability = v != null ? v : "", r -> r.ability)
            .documentation("Ability id this value nests under; empty renders it as a standalone resource line.").add()
            .append(new KeyedCodec<>("Key", Codec.STRING, true), (r, v) -> r.key = v != null ? v : "", r -> r.key)
            .documentation("AbilityData key this slot syncs through while the item is held.").add()
            .append(new KeyedCodec<>("Label", Codec.STRING), (r, v) -> r.label = v != null ? v : "", r -> r.label)
            .documentation("Tooltip label the value renders under (defaults to the key spelling).").add()
            .build();

        private String ability = "";
        private String key = "";
        private String label = "";
        /** Interned {@link #key}, resolved on first sync (never on a cast hot path). */
        private transient int keyIndex = -1;

        public Readout() {}

        public String getAbility() {
            return ability;
        }

        public String getKey() {
            return key;
        }

        public String getLabel() {
            return !label.isEmpty() ? label : key;
        }

        /** The interned {@code AbilityData} index for {@link #getKey()}. */
        public int keyIndex()
        {
            if (keyIndex < 0) keyIndex = DataKeys.intern(key);
            return keyIndex;
        }
    }

    /**
     * A requirement gate on ONE of the abilities this item grants. Kept as its own optional list
     * rather than folded into {@link #getAbilities()} so the common item — one that simply hands
     * over its abilities — authors nothing, costs nothing, and is never asked the question:
     * {@link #hasGates()} is a length check, and everything downstream short-circuits on it.
     *
     * <pre>"AbilityHolder": {
     *     "Abilities": ["Dragon_Bone_Release"],
     *     "Gates": [ { "Ability": "Dragon_Bone_Release",
     *                  "Require": [ { "Type": "AbilityLevel", "Ability": "Cursed_Artifact_Handling", "AtLeast": 3 } ] } ]
     * }</pre>
     */
    public static final class Gate
    {
        public static final BuilderCodec<Gate> CODEC = BuilderCodec.builder(Gate.class, Gate::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING, true), (g, v) -> g.ability = v != null ? v : "", g -> g.ability)
            .documentation("Ability id this gate guards — must be one of this holder's Abilities.").add()
            .append(new KeyedCodec<>("Require", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new)),
                (g, v) -> g.require = v != null ? v : UnlockRequirement.EMPTY, g -> g.require)
            .documentation("Requirements the holder must meet before this ability is learned or slotted.").add()
            .build();

        private String ability = "";
        private UnlockRequirement[] require = UnlockRequirement.EMPTY;

        public Gate() {}

        public String getAbility() {
            return ability;
        }

        public UnlockRequirement[] getRequire() {
            return require;
        }
    }

    private static final Gate[] NO_GATES = new Gate[0];

    public static final BuilderCodec<AbilityHolderExtension> CODEC = BuilderCodec.builder(AbilityHolderExtension.class, AbilityHolderExtension::new)
        .append(new KeyedCodec<>("Bar", Codec.STRING), (e, v) -> e.bar = v != null ? v : "", e -> e.bar)
        .documentation("Name of the session loadout bar the abilities slot into while the item is held.").add()
        .append(new KeyedCodec<>("Abilities", new ArrayCodec<>(Codec.STRING, String[]::new)), (e, v) -> e.abilities = v != null ? v : e.abilities, e -> e.abilities)
        .documentation("Ability ids granted while held, in bar-slot order (interactions cast these slots).").add()
        .append(new KeyedCodec<>("Readouts", new ArrayCodec<>(Readout.CODEC, Readout[]::new)), (e, v) -> e.readouts = v != null ? v : e.readouts, e -> e.readouts)
        .documentation("Resource slots this item banks, synced to the wielder's AbilityData while held.").add()
        .append(new KeyedCodec<>("Data", new MapCodec<>(Codec.FLOAT, HashMap::new, false)), (e, v) -> e.data = v, e -> e.data)
        .documentation("The banked values, keyed by readout Key — per-stack, so they travel with the item.").add()
        .append(new KeyedCodec<>("Gates", new ArrayCodec<>(Gate.CODEC, Gate[]::new)), (e, v) -> e.gates = v != null ? v : NO_GATES, e -> e.gates)
        .documentation("Per-ability requirement gates. Omit entirely (the normal case) and this holder grants everything it lists.").add()
        .append(new KeyedCodec<>("Locked", new ArrayCodec<>(Codec.STRING, String[]::new)), (e, v) -> e.locked = v, e -> e.locked)
        .documentation("RUNTIME-WRITTEN (per-stack): ability ids an AbilityHolderGate is withholding from the "
            + "current holder — greyed out in the tooltip instead of hidden, so the item still advertises what it "
            + "will eventually give. Display only; the grant re-checks the gate itself.").add()
        .build();

    public static final KeyedCodec<AbilityHolderExtension> KEYED_CODEC = new KeyedCodec<>("AbilityHolder", CODEC);

    private String bar = "";
    private String[] abilities = new String[0];
    private Readout[] readouts = new Readout[0];
    private Map<String, Float> data;
    private Gate[] gates = NO_GATES;
    private String[] locked;

    /** Requirement link pass state — run once, lazily, on first evaluation. */
    private transient boolean linked;

    /** Colour of an ability the holder cannot yet call on. */
    private static final String COLOR_LOCKED = "#7A7A7A";

    private static final String[] EMPTY_IDS = new String[0];
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Reused per thread: gate evaluation is self-contained and runs on the world threads. */
    private static final ThreadLocal<UnlockContext> UNLOCK_CONTEXT = ThreadLocal.withInitial(UnlockContext::new);

    public AbilityHolderExtension() {}

    public String getBar() {
        return bar;
    }

    public String[] getAbilities() {
        return abilities;
    }

    public Readout[] getReadouts() {
        return readouts;
    }

    public boolean hasReadouts() {
        return readouts.length > 0;
    }

    /** This stack's banked value for a readout key (0 when the item has never banked any). */
    public float getData(String key)
    {
        Float value = data != null ? data.get(key) : null;
        return value != null ? value : 0f;
    }

    /** Copy with {@code key}'s banked value set (0 removes the entry). */
    @Nonnull
    public AbilityHolderExtension withData(String key, float value)
    {
        AbilityHolderExtension copy = new AbilityHolderExtension();
        copy.bar = bar;
        copy.abilities = abilities.clone();
        copy.readouts = readouts;
        copy.gates = gates;
        copy.linked = linked;
        copy.locked = locked;
        copy.data = data != null ? new HashMap<>(data) : new HashMap<>();
        if (value > 0f) copy.data.put(key, value);
        else copy.data.remove(key);
        if (copy.data.isEmpty()) copy.data = null;
        return copy;
    }

    public Gate[] getGates() {
        return gates;
    }

    /**
     * Whether this item gates any of its abilities at all. The whole per-ability requirement path
     * hangs off this one check, so an item that just hands over its abilities never pays for it.
     */
    public boolean hasGates() {
        return gates.length > 0;
    }

    /**
     * Is {@code abilityId} withheld from {@code entity} by this item's own gates? Evaluated live;
     * an ability with no gate is never withheld.
     *
     * <p>Item extensions are not compiled through the ability asset pipeline, so the requirements
     * have never had their {@link UnlockRequirement#link} pass — it runs here once per decoded
     * instance (in practice once per item type, since the asset map hands out one).
     */
    public boolean isGatedFor(@Nonnull Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                              @Nonnull Ref<EntityStore> entity, @Nonnull String abilityId)
    {
        if (gates.length == 0) return false;
        if (!linked) link();

        for (Gate gate : gates)
        {
            if (!abilityId.equals(gate.getAbility())) continue;
            UnlockContext ctx = UNLOCK_CONTEXT.get();
            for (UnlockRequirement requirement : gate.getRequire())
            {
                if (requirement == null) continue;
                ctx.begin(store, commandBuffer, entity, abilityId, 1);
                if (!requirement.isMet(ctx)) return true;
            }
            return false;
        }
        return false;
    }

    /** Every ability this item is currently withholding from {@code entity} (empty when none). */
    @Nonnull
    public String[] lockedFor(@Nonnull Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                              @Nonnull Ref<EntityStore> entity)
    {
        if (gates.length == 0) return EMPTY_IDS;

        String[] out = new String[abilities.length];
        int count = 0;
        for (String abilityId : abilities)
        {
            if (isGatedFor(store, commandBuffer, entity, abilityId)) out[count++] = abilityId;
        }
        return count == 0 ? EMPTY_IDS : java.util.Arrays.copyOf(out, count);
    }

    /**
     * Link errors are logged rather than thrown: one bad gate must not take the item store down,
     * and an unlinked requirement fails closed on its own.
     */
    private void link()
    {
        linked = true; // before the work — a failing link must not retry on every tick

        LinkContext ctx = new LinkContext("item:AbilityHolder[" + bar + "]", 1);
        for (Gate gate : gates)
        {
            ctx.push(gate.getAbility());
            try
            {
                for (UnlockRequirement requirement : gate.getRequire())
                {
                    if (requirement != null) requirement.link(ctx);
                }
            }
            finally
            {
                ctx.pop();
            }
        }
        for (String error : ctx.errors()) LOGGER.atWarning().log("[abilityholder] %s", error);
    }

    /** The ability ids currently withheld from the holder (never null). */
    @Nonnull
    public String[] getLocked() {
        return locked != null ? locked : EMPTY_IDS;
    }

    /** Copy with the withheld set stamped for display (empty/null clears it). */
    @Nonnull
    public AbilityHolderExtension withLocked(@Nullable String[] lockedAbilities)
    {
        AbilityHolderExtension copy = new AbilityHolderExtension();
        copy.bar = bar;
        copy.abilities = abilities.clone();
        copy.readouts = readouts;
        copy.gates = gates;
        copy.linked = linked;
        copy.data = data != null ? new HashMap<>(data) : null;
        copy.locked = lockedAbilities != null && lockedAbilities.length > 0 ? lockedAbilities : null;
        return copy;
    }

    private boolean isLocked(String abilityId)
    {
        if (locked == null) return false;
        for (String id : locked)
        {
            if (id.equals(abilityId)) return true;
        }
        return false;
    }

    /**
     * A compact stamp of every readout's banked value — {@code AbilityHolderSystem} diffs this
     * against the wielder's live AbilityData to decide which side of the sync moved.
     */
    @Nonnull
    public String signature()
    {
        StringBuilder out = new StringBuilder(readouts.length * 8);
        for (Readout readout : readouts) out.append((long) getData(readout.getKey())).append(';');
        return out.toString();
    }

    @Override
    public void describe(@Nonnull ItemDescriptionBuilder out)
    {
        if (abilities.length > 0)
        {
            int section = ItemDescriptionBuilder.SECTION_ABILITIES;
            out.add(section, Message.raw("Abilities:").color("#B080FF"));
            for (String id : abilities)
            {
                // A locked entry is greyed rather than dropped: the weapon should still show what it
                // is holding back, or there is nothing to work toward.
                boolean isLocked = isLocked(id);
                out.add(section, Message.raw("• " + displayName(id) + (isLocked ? " (locked)" : ""))
                    .color(isLocked ? COLOR_LOCKED : "#D0B0FF"));
                for (Readout readout : readouts)
                {
                    if (!id.equals(readout.getAbility())) continue;
                    float value = getData(readout.getKey());
                    if (value > 0f)
                        out.add(section, Message.raw("   " + readout.getLabel() + ": " + (long) value)
                            .color(isLocked ? COLOR_LOCKED : "#00FFFF"));
                }
            }
        }
        // Readouts naming no ability stand on their own, below everything else.
        for (Readout readout : readouts)
        {
            if (!readout.getAbility().isEmpty()) continue;
            float value = getData(readout.getKey());
            if (value > 0f)
                out.add(ItemDescriptionBuilder.SECTION_RESOURCE, Message.raw(readout.getLabel() + ": " + (long) value).color("#00FFFF"));
        }
    }

    private static String displayName(String abilityId)
    {
        AbilityAsset asset = AbilityAsset.getAssetMap().getAsset(abilityId);
        return asset != null ? asset.getDisplayName() : abilityId;
    }
}
