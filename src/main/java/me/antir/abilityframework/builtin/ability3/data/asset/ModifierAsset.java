package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A talent/modifier (design doc 4.5): targets an ability id or tag and declares param
 * deltas plus a cooldown scale ({@code Modify}), and/or structural action-list edits
 * ({@code Mutate}). Applied by recompiling a cached program VARIANT — never at runtime.
 * Volatile in-combat changes are NOT modifiers; those go through calculators and the
 * engine stat pipelines.
 *
 * <pre>{ "Type": "Modifier", "Target": { "Tag": "Fire" },
 *   "Modify": [ { "Param": "Damage", "Mult": 1.2 }, { "CooldownScale": 0.9 } ],
 *   "Mutate": [ { "Phase": "Execute", "Mode": "Append",
 *                 "Actions": [ { "Type": "SpawnParticle", "Particle": "Overcharge" } ] },
 *               { "State": "Empowered", "Phase": "OnEnter", "Mode": "Replace",
 *                 "Actions": [ ... ] } ] }</pre>
 *
 * <p>Mutate addressing: without {@code State}, {@code Phase} is one of Execute,
 * CastStart, ChannelStart, ChannelTick; with {@code State}, one of Execute, OnEnter,
 * OnExit. The addressed structure must exist on the target ability (Execute always
 * does) — a bad address fails the variant compile like any link error.
 */
public class ModifierAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, ModifierAsset>>
{
    public static class TargetDef
    {
        public static final BuilderCodec<TargetDef> CODEC = BuilderCodec.builder(TargetDef.class, TargetDef::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (t, v) -> t.ability = v, t -> t.ability).add()
            .append(new KeyedCodec<>("Tag", Codec.STRING), (t, v) -> t.tag = v, t -> t.tag).add()
            .build();

        String ability;
        String tag;
    }

    public static class ModifyEntry
    {
        public static final BuilderCodec<ModifyEntry> CODEC = BuilderCodec.builder(ModifyEntry.class, ModifyEntry::new)
            .append(new KeyedCodec<>("Param", Codec.STRING), (m, v) -> m.param = v, m -> m.param).add()
            .append(new KeyedCodec<>("Mult", Codec.FLOAT), (m, v) -> m.mult = v, m -> m.mult).add()
            .append(new KeyedCodec<>("Add", Codec.FLOAT), (m, v) -> m.add = v, m -> m.add).add()
            .append(new KeyedCodec<>("CooldownScale", Codec.FLOAT), (m, v) -> m.cooldownScale = v, m -> m.cooldownScale).add()
            .build();

        public String param;
        public float mult = 1.0f;
        public float add;
        public float cooldownScale = 1.0f;
    }

    /**
     * Barrier-spec deltas (radius, open shell, floor disk) for talents that target a
     * domain/veil ability. Unlike {@code Modify}/{@code Mutate} these never touch the
     * compiled program — they are read at spawn time by the BarrierComposeEvent listener
     * and applied to the mutable BarrierSpec before the construct bakes (the barrier's
     * radius lives on its BarrierBehavior, not on any ability param). Stacks multiply the
     * additive radius and the mult exponent (see {@code Stackable}).
     */
    /**
     * The BURST dome (Arcane's 0.2-second domain): a domain flashed open and shut before it
     * can build anything. Every number the flash runs on is authored here rather than compiled
     * in, so the talent JSON — and the binding vow that grants it — is the single source of
     * truth for what "0.2 seconds" actually means.
     *
     * <p>Present at all = the barrier bakes in burst mode; the fields only tune it.
     */
    public static class BurstDef
    {
        public static final BuilderCodec<BurstDef> CODEC = BuilderCodec.builder(BurstDef.class, BurstDef::new)
            .append(new KeyedCodec<>("RadiusScale", Codec.FLOAT), (b, v) -> b.radiusScale = v, b -> b.radiusScale)
            .documentation("Fraction of the composed radius the flash actually reaches (0.5 = half a full domain).").add()
            .append(new KeyedCodec<>("Seconds", Codec.FLOAT), (b, v) -> b.seconds = v, b -> b.seconds)
            .documentation("How long the dome stands once formed — the \"0.2\" of a 0.2-second domain.").add()
            .append(new KeyedCodec<>("FormationSeconds", Codec.FLOAT), (b, v) -> b.formationSeconds = v, b -> b.formationSeconds)
            .documentation("Overrides the barrier's authored formation time; a flash has no time to build.").add()
            .append(new KeyedCodec<>("CollapseSeconds", Codec.FLOAT), (b, v) -> b.collapseSeconds = v, b -> b.collapseSeconds)
            .documentation("Overrides the barrier's authored collapse time.").add()
            .append(new KeyedCodec<>("DiskRadius", Codec.FLOAT), (b, v) -> b.diskRadius = v, b -> b.diskRadius)
            .documentation("Radius of the token floor disk under the caster — the only structure a burst lays. 0 lays none.").add()
            .append(new KeyedCodec<>("RecastScale", Codec.FLOAT), (b, v) -> b.recastScale = v, b -> b.recastScale)
            .documentation("Fraction of the barrier's authored re-open lockout a burst arms (0.5 = half the summon cooldown).").add()
            .append(new KeyedCodec<>("PriceScale", Codec.FLOAT), (b, v) -> b.priceScale = v, b -> b.priceScale)
            .documentation("Fraction of the central domain-loss LINEAGE cooldown a burst pays — the technique behind the "
                    + "flash going quiet for a moment. A flash never raised a domain, so it does NOT run the barrier's own "
                    + "OnCollapse hooks either. 0 = no lockout.").add()
            .append(new KeyedCodec<>("DomainLockout", Codec.BOOLEAN), (b, v) -> b.domainLockout = v, b -> b.domainLockout)
            .documentation("Whether a burst also takes the all-domains lockout (domain-loss AlwaysTags). Off by default: "
                    + "that lockout exists so you cannot answer a LOST domain with another one, and a flash lost nothing — "
                    + "the barrier's own RecastSeconds (scaled by RecastScale) is what governs re-opening.").add()
            .append(new KeyedCodec<>("OutputCeiling", Codec.BOOLEAN), (b, v) -> b.outputCeiling = v, b -> b.outputCeiling)
            .documentation("Whether a burst also takes the domain-loss OUTPUT ceiling. Off by default: the flash never "
                    + "bought the 120% overcharge, so there is no reach to take back.").add()
            .append(new KeyedCodec<>("Effect", Codec.STRING), (b, v) -> b.effect = v, b -> b.effect)
            .documentation("Effect applied to the caster when the flash ends — the burst's own, shorter burnout. Authored "
                    + "here rather than per-domain so there is one place to tune it. Empty = none.").add()
            .append(new KeyedCodec<>("EffectSeconds", Codec.FLOAT), (b, v) -> b.effectSeconds = v, b -> b.effectSeconds)
            .documentation("Duration of Effect.").add()
            .build();

        public float radiusScale = 0.5f;
        public float seconds = 0.2f;
        public float formationSeconds = 0.15f;
        public float collapseSeconds = 0.3f;
        public float diskRadius = 2.0f;
        public float recastScale = 0.5f;
        public float priceScale = 0.35f;
        public boolean domainLockout;
        public boolean outputCeiling;
        public String effect = "";
        public float effectSeconds = 5.0f;
    }

    public static class BarrierDef
    {
        public static final BuilderCodec<BarrierDef> CODEC = BuilderCodec.builder(BarrierDef.class, BarrierDef::new)
            .append(new KeyedCodec<>("RadiusAdd", Codec.FLOAT), (b, v) -> b.radiusAdd = v, b -> b.radiusAdd)
            .documentation("Blocks added to the barrier radius (per stack).").add()
            .append(new KeyedCodec<>("RadiusMult", Codec.FLOAT), (b, v) -> b.radiusMult = v, b -> b.radiusMult)
            .documentation("Multiplies the barrier radius (raised to the stack count).").add()
            .append(new KeyedCodec<>("SuppressShell", Codec.BOOLEAN), (b, v) -> b.suppressShell = v, b -> b.suppressShell)
            .documentation("Drop the shell bands AND the floor disk (open domain): effect-only, no structure at all.").add()
            .append(new KeyedCodec<>("Incomplete", Codec.BOOLEAN), (b, v) -> b.incomplete = v, b -> b.incomplete)
            .documentation("Build no structure, but re-theme the solid blocks already inside a (smaller) radius into the barrier's floor/wall palette — a domain that closes itself only where the world already was closed.").add()
            .append(new KeyedCodec<>("DiskRadiusFraction", Codec.FLOAT), (b, v) -> b.diskRadiusFraction = v, b -> b.diskRadiusFraction)
            .documentation("Shrink the floor disk to this fraction of the (modified) radius; 0 leaves the authored disk.").add()
            .append(new KeyedCodec<>("Homing", Codec.BOOLEAN), (b, v) -> b.homing = v, b -> b.homing)
            .documentation("Grant the homing-domain behaviour (projectiles home onto occupants).").add()
            .append(new KeyedCodec<>("IntegrityAdd", Codec.FLOAT), (b, v) -> b.integrityAdd = v, b -> b.integrityAdd)
            .documentation("Flat clash integrity (per stack) — Compact's edge (design doc §10.2).").add()
            .append(new KeyedCodec<>("LeanAdd", Codec.FLOAT), (b, v) -> b.leanAdd = v, b -> b.leanAdd)
            .documentation("Signed clash lean (per stack): positive resists outside attacks, softens against inside (Inverse_Condition).").add()
            .append(new KeyedCodec<>("Burst", BurstDef.CODEC), (b, v) -> b.burst = v, b -> b.burst)
            .documentation("Flash the domain open and shut instead of raising it (the 0.2-second domain): theme and a token "
                    + "disk only, half reach, no clash, half the re-open lockout. Present at all = burst; the fields tune it.").add()
            .build();

        public float radiusAdd;
        public float radiusMult = 1.0f;
        public boolean suppressShell;
        public boolean incomplete;
        public float diskRadiusFraction;
        public boolean homing;
        public float integrityAdd;
        public float leanAdd;
        /** Non-null = this talent turns the domain into a 0.2-second flash. */
        public BurstDef burst;
    }

    /** How a Mutate entry combines with the addressed action list. */
    public enum MutateMode
    {
        Append,
        Prepend,
        Replace;

        public static final EnumCodec<MutateMode> CODEC = new EnumCodec<>(MutateMode.class);
    }

    /** One structural edit: address an action list (phase, optionally state-scoped) and inject actions. */
    public static class MutateEntry
    {
        public static final BuilderCodec<MutateEntry> CODEC = BuilderCodec.builder(MutateEntry.class, MutateEntry::new)
            .append(new KeyedCodec<>("State", Codec.STRING), (m, v) -> m.state = v, m -> m.state).add()
            .append(new KeyedCodec<>("Phase", Codec.STRING), (m, v) -> m.phase = v, m -> m.phase).add()
            .append(new KeyedCodec<>("Mode", MutateMode.CODEC), (m, v) -> m.mode = v, m -> m.mode).add()
            .append(new KeyedCodec<>("Actions", ActionList.CODEC, true), (m, v) -> m.actions = v, m -> m.actions).add()
            .build();

        String state;
        String phase = "Execute";
        MutateMode mode = MutateMode.Append;
        ActionList actions = ActionList.EMPTY;

        public String state() {
            return state;
        }

        public String phase() {
            return phase;
        }

        public MutateMode mode() {
            return mode;
        }

        public ActionList actions() {
            return actions;
        }
    }

    /** Shared field definitions, no supplier; subtypes chain off this (engine subclass pattern). */
    public static final BuilderCodec<ModifierAsset> ABSTRACT_CODEC = BuilderCodec.abstractBuilder(ModifierAsset.class)
        .append(new KeyedCodec<>("Target", TargetDef.CODEC, true), (a, v) -> a.target = v, a -> a.target).add()
        .append(new KeyedCodec<>("Modify", new ArrayCodec<>(ModifyEntry.CODEC, ModifyEntry[]::new)), (a, v) -> a.modify = v, a -> a.modify).add()
        .append(new KeyedCodec<>("Mutate", new ArrayCodec<>(MutateEntry.CODEC, MutateEntry[]::new)), (a, v) -> a.mutate = v, a -> a.mutate).add()
        .append(new KeyedCodec<>("AddMoves", new MapCodec<>(MoveDef.CODEC, LinkedHashMap::new)), (a, v) -> a.addMoves = v, a -> a.addMoves)
        .documentation("Whole named MOVES injected into the target ability — same shape as an ability's own \"Moves\". "
                + "Each carries its own cooldown/charges, costs, unlock and trigger, so a talent can add a dispatchable "
                + "variant without touching the base ability. Injected moves land at the FRONT of declaration order, "
                + "which is the order bind dispatch walks, so a variant-gated injected move correctly pre-empts the "
                + "unguarded base move sharing its bind.").add()
        .append(new KeyedCodec<>("Barrier", BarrierDef.CODEC), (a, v) -> a.barrier = v, a -> a.barrier)
        .documentation("Barrier-spec deltas applied at spawn for domain/veil targets (radius, open shell, disk).").add()
        .append(new KeyedCodec<>("Stackable", Codec.BOOLEAN), (a, v) -> a.stackable = v, a -> a.stackable)
        .documentation("Each duplicate grant compounds (Barrier deltas scale by stack count); default off (binary).").add()
        .build();

    /** Concrete codec for the base "Modifier" type: this asset's supplier + {@link #ABSTRACT_CODEC}. */
    public static final BuilderCodec<ModifierAsset> CODEC = BuilderCodec.builder(ModifierAsset.class, ModifierAsset::new, ABSTRACT_CODEC).build();

    public static final AssetCodecMapCodec<String, ModifierAsset> MAP_CODEC = new AssetCodecMapCodec<>(Codec.STRING,
        (a, v) -> a.id = v, a -> a.id,
        (a, v) -> a.data = v, a -> a.data,
        true);

    static
    {
        MAP_CODEC.register("Modifier", ModifierAsset.class, CODEC);
    }

    private String id;
    private AssetExtraInfo.Data data;
    private TargetDef target = new TargetDef();
    private ModifyEntry[] modify = new ModifyEntry[0];
    private MutateEntry[] mutate = new MutateEntry[0];
    private Map<String, MoveDef> addMoves = Map.of();
    private BarrierDef barrier;
    private boolean stackable;

    private static final String[] NO_VALUES = new String[0];

    @Override
    public String getId() {
        return id;
    }

    public AssetExtraInfo.Data getData() {
        return this.data;
    }

    /** Starts a code-defined modifier (no JSON file). Register via AbilityApi. */
    public static ModifierAsset code(String id)
    {
        ModifierAsset asset = new ModifierAsset();
        asset.id = id;
        // JSON modifiers get their Data from the engine asset pipeline; code modifiers mint their
        // own so getData()/tagSet()/withTags behave identically on both paths (never a null data).
        asset.data = new AssetExtraInfo.Data(ModifierAsset.class, id, null);
        return asset;
    }

    /** Inert replacement installed when a modifier file is removed (indexed slots persist); targets nothing. */
    public static ModifierAsset getUnknownFor(String id) {
        return code(id);
    }

    /**
     * Code-modifier tags, interned VERBATIM into the engine's global tag table as flat bare keys
     * (the SAME table JSON "Tags" feeds via {@link AssetExtraInfo.Data#putTags}). JSON modifiers
     * author the native "Tags" key instead; both land in {@link #getData()} / {@link #tagSet()}.
     */
    public ModifierAsset withTags(String... tags)
    {
        if (tags == null || tags.length == 0) return this;
        if (this.data == null)
            this.data = new AssetExtraInfo.Data(ModifierAsset.class, id, null);
        Map<String, String[]> flat = new HashMap<>(tags.length);
        for (String tag : tags)
            flat.put(tag, NO_VALUES);
        this.data.putTags(flat);
        return this;
    }

    /** This modifier's own category tags as the engine's native interned set (empty when none). */
    public IntSet tagSet() {
        return data == null ? IntSets.EMPTY_SET : data.getExpandedTagIndexes();
    }

    public ModifyEntry[] modify() {
        return modify;
    }

    public MutateEntry[] mutate() {
        return mutate;
    }

    /** Barrier-spec deltas, or null when this talent doesn't touch barriers. */
    public BarrierDef barrier() {
        return barrier;
    }

    /** Whether duplicate grants compound (Barrier deltas scale by stack count). */
    public boolean stackable() {
        return stackable;
    }

    /** Named moves this talent injects into its target (empty when none). */
    public Map<String, MoveDef> addMoves() {
        return addMoves;
    }

    /** Whether this talent edits the compiled program (drives the variant cache); barrier-only talents don't. */
    public boolean hasProgramEdits() {
        return modify.length > 0 || mutate.length > 0 || !addMoves.isEmpty();
    }

    public boolean appliesTo(AbilityAsset asset)
    {
        if (target.ability != null && target.ability.equalsIgnoreCase(asset.getId())) return true;
        // Tag match is verbatim (case-sensitive) against the engine's interned tag table — the
        // ability's expanded tag set carries keys, values, and "key=value" composites alike.
        if (target.tag != null) return asset.hasTag(target.tag);
        return false;
    }

    public static IndexedLookupTableAssetMap<String, ModifierAsset> getAssetMap() {
        return AbilitiesModule.getModifierAssetMap();
    }
}
