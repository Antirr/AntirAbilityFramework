package me.antir.abilityframework.builtin.ability.data.keys;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Charge groups: which ladder a standing charge belongs to. Every ability belongs to a group (its own
 * id unless it declares {@code "ChargeGroup": "<name>"} beside MaxLevel), so two techniques can be
 * mid-chant without taking each other's steps.
 *
 * <ul>
 * <li>{@link #ALL} is shared: a read takes the higher of the reader's own group and {@code All}.</li>
 * <li>A crossing writes only into the ability's own group (never {@code All} unless declared).</li>
 * <li>A spend clears both, so one shared step cannot be cashed in by every technique in turn.</li>
 * <li>Declared per ability, not per charge entry, so {@code $Charge} means one thing inside a file.</li>
 * <li>Storage: ordinary keys {@code Charge#<group>}, {@code ChargeLeft#<group>},
 *     {@code ChargeStep#<group>} in {@code AbilityDataComponent}. Registered via {@code registerKey}
 *     so no per-group term is minted; group names get their own {@link Names} table so they never
 *     show up as abilities in {@code FieldPath} diagnostics.</li>
 * </ul>
 */
public final class ChargeGroups
{
    public static final Names NAMES = new Names("charge group", 1 << 12);

    /** The shared ladder. Index 0, so "is shared" is a compare against zero on the decay path. */
    public static final int ALL;

    /** Per-group keys, indexed by group. Copy-on-write: read hot, written at load. */
    private static volatile DataKey[] charge = DataKey.EMPTY_ARRAY;
    private static volatile DataKey[] left = DataKey.EMPTY_ARRAY;
    private static volatile DataKey[] step = DataKey.EMPTY_ARRAY;

    /**
     * Key id to group, plus one (0 = not a charge key), so {@code Decay} and {@code ChargeFocus} can
     * spot charge slots in a sparse key map without string compares.
     */
    private static volatile int[] groupOfKey = new int[0];

    /** Ability index to group, plus one. 0 is an ability that has not compiled this session. */
    private static volatile int[] groupOfAbility = new int[0];

    /**
     * Group to the first ability that declared it, plus one: a representative whose programs a readout
     * ({@code StandingCharge}) can walk for the ladder's shape.
     */
    private static volatile int[] abilityOfGroup = new int[0];

    /**
     * Sentinel keys that hold no value: an {@code AbilityContext} read or write naming one is
     * redirected to the reader's own group's real key, so no consumer has to resolve a group itself.
     * Registered so {@code AbilityVocabulary.key("Charge")} resolves for authored names and host Java.
     */
    public static DataKey CHARGE;
    public static DataKey CHARGE_LEFT;
    public static DataKey CHARGE_STEP;

    static
    {
        ALL = intern("All");
    }

    private ChargeGroups() {}

    /** Installs the sentinels. Called once, from {@link Keys#register()}. */
    static void registerSentinels()
    {
        CHARGE = key("Charge");
        CHARGE_LEFT = key("ChargeLeft");
        CHARGE_STEP = key("ChargeStep");
    }

    /**
     * Which sentinel a key is (0 count, 1 seconds-left, 2 step length), or -1. Identity compares only:
     * this runs in front of every entity-scoped read and write.
     */
    public static int sentinel(DataKey key)
    {
        if (key == CHARGE) return 0;
        if (key == CHARGE_LEFT) return 1;
        if (key == CHARGE_STEP) return 2;
        return -1;
    }

    /** One of a group's three keys by {@link #sentinel} index. */
    @Nullable
    public static DataKey at(int sentinel, int group)
    {
        return switch (sentinel)
        {
            case 0 -> charge(group);
            case 1 -> left(group);
            case 2 -> step(group);
            default -> null;
        };
    }

    // ======================== GROUPS ========================
    /** Interns a group, minting its three keys on first sight. Load time only, off the tick. */
    public static synchronized int intern(String name)
    {
        int existing = NAMES.indexOf(name);
        if (existing != Names.UNKNOWN) return existing;

        int group = NAMES.intern(name);
        DataKey chargeKey = key("Charge#" + name);
        DataKey leftKey = key("ChargeLeft#" + name);
        DataKey stepKey = key("ChargeStep#" + name);

        DataKey[] grownCharge = Arrays.copyOf(charge, group + 1);
        DataKey[] grownLeft = Arrays.copyOf(left, group + 1);
        DataKey[] grownStep = Arrays.copyOf(step, group + 1);
        grownCharge[group] = chargeKey;
        grownLeft[group] = leftKey;
        grownStep[group] = stepKey;

        int[] grownReverse = groupOfKey;
        int highest = Math.max(chargeKey.id(), Math.max(leftKey.id(), stepKey.id()));
        if (highest >= grownReverse.length) grownReverse = Arrays.copyOf(grownReverse, highest + 1);
        else grownReverse = grownReverse.clone();
        // Only the count is mapped back, so a sweep meets each group once.
        grownReverse[chargeKey.id()] = group + 1;

        charge = grownCharge;
        left = grownLeft;
        step = grownStep;
        groupOfKey = grownReverse;
        return group;
    }

    /** SESSION lifetime: a charge restored next session would vouch for a chant nobody is in. Floored at 0. */
    private static DataKey key(String name)
    {
        return AbilityVocabulary.registerKey(name, DataKey.Scope.ENTITY, DataKey.Lifetime.SESSION,
            0.0f, 0.0f, Float.MAX_VALUE);
    }

    /** The spelling behind a group, or {@code ""}. */
    public static String name(int group)
    {
        String spelled = NAMES.name(group);
        return spelled != null ? spelled : "";
    }

    // ======================== KEYS ========================
    @Nullable
    public static DataKey charge(int group) {
        return pick(charge, group);
    }

    /** Seconds before this group drops its next step. */
    @Nullable
    public static DataKey left(int group) {
        return pick(left, group);
    }

    /** How long one step of this group survives. */
    @Nullable
    public static DataKey step(int group) {
        return pick(step, group);
    }

    @Nullable
    private static DataKey pick(DataKey[] snapshot, int group) {
        return group >= 0 && group < snapshot.length ? snapshot[group] : null;
    }

    /** The group a stored key counts for, or -1 when the key is not a charge count. */
    public static int groupOfKey(int keyId)
    {
        int[] snapshot = groupOfKey;
        return keyId >= 0 && keyId < snapshot.length ? snapshot[keyId] - 1 : -1;
    }

    // ======================== ABILITIES ========================
    /** Records an ability's group as it compiles; null or empty {@code declared} means its own id. */
    public static synchronized void declare(int abilityIndex, @Nullable String declared, String abilityId)
    {
        if (abilityIndex < 0) return;

        int group = intern(declared != null && !declared.isEmpty() ? declared : abilityId);
        int[] grown = groupOfAbility;
        if (abilityIndex >= grown.length) grown = Arrays.copyOf(grown, abilityIndex + 1);
        else grown = grown.clone();

        grown[abilityIndex] = group + 1;
        groupOfAbility = grown;

        int[] representatives = abilityOfGroup;
        if (group >= representatives.length) representatives = Arrays.copyOf(representatives, group + 1);
        else if (representatives[group] > 0) return;
        else representatives = representatives.clone();

        representatives[group] = abilityIndex + 1;
        abilityOfGroup = representatives;
    }

    /** An ability that charges into this group, for reading its ladder's names off; -1 for none. */
    public static int abilityOf(int group)
    {
        int[] snapshot = abilityOfGroup;
        if (group < 0 || group >= snapshot.length) return -1;

        int recorded = snapshot[group];
        return recorded > 0 ? recorded - 1 : -1;
    }

    /**
     * The group an ability charges into, or {@link #ALL} for one never declared (marker reactions,
     * host code assets): a private fallback ladder would strand whatever it built.
     */
    public static int ofAbility(int abilityIndex)
    {
        int[] snapshot = groupOfAbility;
        if (abilityIndex < 0 || abilityIndex >= snapshot.length) return ALL;

        int recorded = snapshot[abilityIndex];
        return recorded > 0 ? recorded - 1 : ALL;
    }

    /**
     * The group an execution belongs to. A construct answers with the group stamped at spawn from its
     * summoner, since its program id ({@code "Construct/<id>"}) matches no ability. Cached per cast by
     * {@code AbilityContext.chargeGroup()}.
     */
    public static int resolve(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> caster,
                              int abilityIndex)
    {
        if (caster != null && caster.isValid())
        {
            ConstructEntity construct = access.getComponent(caster, ConstructEntity.getComponentType());
            if (construct != null && construct.chargeGroup >= 0) return construct.chargeGroup;
        }
        return ofAbility(abilityIndex);
    }

    // ======================== READING ========================
    /**
     * Which ladder a reader in {@code group} stands on: its own, or {@link #ALL} when that is higher.
     * The single place this rule is decided, so terms, chain seeds and readouts agree.
     */
    public static int standing(@Nullable AbilityDataComponent data, int group)
    {
        if (data == null || group == ALL) return group;

        DataKey own = charge(group);
        DataKey shared = charge(ALL);
        if (own == null || shared == null) return group;

        return data.get(shared) > data.get(own) ? ALL : group;
    }

    /** The count a reader in {@code group} sees: the higher of its own ladder and the shared one. */
    public static float count(@Nullable AbilityDataComponent data, int group)
    {
        if (data == null) return 0.0f;

        DataKey key = charge(standing(data, group));
        return key != null ? data.get(key) : 0.0f;
    }

    // ======================== CLEARING ========================
    /** Drops one group's three keys together, so decay never counts down a half-cleared charge. */
    public static void clear(@Nullable AbilityDataComponent data, int group)
    {
        if (data == null) return;

        DataKey count = charge(group);
        DataKey seconds = left(group);
        DataKey size = step(group);
        if (count != null) data.clearById(count.id());
        if (seconds != null) data.clearById(seconds.id());
        if (size != null) data.clearById(size.id());
    }

    /** The spend: drops the climbed group and {@link #ALL}. */
    public static void spend(@Nullable AbilityDataComponent data, int group)
    {
        clear(data, group);
        if (group != ALL) clear(data, ALL);
    }
}
