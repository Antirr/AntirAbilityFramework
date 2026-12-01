package me.antir.abilityframework.builtin.ability.data.constructEntity;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Data that travels between an owner and its construct. Spawning hands the declared keys to the
 * construct; removal hands them back with whatever accumulated.
 *
 * <ul>
 * <li>Hand-back runs from the engine's removal hook ({@code ConstructSystems.Sweep}), so every removal
 *     path returns the data, not only known despawn sites.</li>
 * <li>Unloading is not removal: a construct unloaded with its chunk keeps the data and hands back at
 *     its next real removal.</li>
 * </ul>
 */
public final class Carry
{
    private static final byte[] NO_POLICY = new byte[0];

    /** The one authored name that is per charge group rather than a single registered key. */
    private static final String CHARGE_KEY = "Charge";

    // ======================== RETURN POLICY ========================
    /** Added to what the owner holds (default). */
    public static final byte RETURN_SUM = 0;
    public static final byte RETURN_MAX = 1;
    /** Overwrites: for status-like values where the newest reading is the true one. */
    public static final byte RETURN_LAST = 2;
    /** Discarded; the construct had a working copy only. */
    public static final byte RETURN_DROP = 3;

    // ======================== OWNER-LOST POLICY ========================
    /** Keep the data on the construct so a returning owner gets it at the next real removal (default, no-op). */
    public static final byte LOST_HOLD = 0;
    public static final byte LOST_DROP = 1;
    /** Write it to the owner's stored data even though the owner is not loaded. */
    public static final byte LOST_PERSIST = 2;

    private Carry() {}

    public static byte parseReturn(String name)
    {
        if (name == null || name.isEmpty()) return RETURN_SUM;
        return switch (name)
        {
            case "Max" -> RETURN_MAX;
            case "Last" -> RETURN_LAST;
            case "Drop" -> RETURN_DROP;
            default -> RETURN_SUM;
        };
    }

    public static byte parseOwnerLost(String name)
    {
        if (name == null || name.isEmpty()) return LOST_HOLD;
        return switch (name)
        {
            case "Drop" -> LOST_DROP;
            case "Persist" -> LOST_PERSIST;
            default -> LOST_HOLD;
        };
    }

    // ======================== AUTHORING ========================
    /**
     * What a construct file declares it takes with it.
     *
     * <pre>
     * "Carry": { "Charge": { "Return": "Drop" } }
     * "Carry": { "Trust": { "Return": "Max", "OwnerLost": "Persist" } }
     * "Carry": { "Heat": true }
     * </pre>
     *
     * <p>Holds names, not ids: {@code Charge} depends on the spawner's charge group, so {@link #arm}
     * resolves them at spawn.
     */
    public record Spec(String[] keys, byte[] returnPolicy, byte[] ownerLostPolicy)
    {
        public static final Spec EMPTY = new Spec(new String[0], NO_POLICY, NO_POLICY);

        public boolean isEmpty() {
            return this.keys.length == 0;
        }
    }

    /** Reads a {@code Carry} block. A non-object entry ({@code true}) means default policies. */
    public static Spec compile(@Nullable BsonValue authored, AbilityCompile out)
    {
        BsonDocument block = Bson.asDoc(authored);
        if (block == null || block.isEmpty()) return Spec.EMPTY;

        List<String> keys = new ArrayList<>();
        ByteArrayList returns = new ByteArrayList();
        ByteArrayList lost = new ByteArrayList();

        for (Map.Entry<String, BsonValue> entry : block.entrySet())
        {
            String name = entry.getKey();
            if (Bson.isComment(name)) continue;

            BsonDocument policy = Bson.asDoc(entry.getValue());
            keys.add(name);
            returns.add(parseReturn(policy != null ? Bson.str(policy, "Return", null) : null));
            lost.add(parseOwnerLost(policy != null ? Bson.str(policy, "OwnerLost", null) : null));
        }
        if (keys.isEmpty()) return Spec.EMPTY;

        return new Spec(keys.toArray(new String[0]), returns.toByteArray(), lost.toByteArray());
    }

    /**
     * Turns a spec's names into live key ids on a construct about to be spawned.
     *
     * <p>{@code Charge} expands into the count plus its decay clock ({@code left}, {@code step}), so the
     * clock travels with the count. The clock keys always return {@code Drop}: they are readings, not
     * balances.
     *
     * @param group the spawner's charge group, which {@code Charge} names here
     */
    public static void arm(ConstructEntity construct, Spec spec, int group)
    {
        if (spec == null || spec.isEmpty()) return;

        IntArrayList ids = new IntArrayList(spec.keys().length + 2);
        ByteArrayList returns = new ByteArrayList(spec.keys().length + 2);
        ByteArrayList lost = new ByteArrayList(spec.keys().length + 2);

        for (int i = 0; i < spec.keys().length; i++)
        {
            String name = spec.keys()[i];
            byte returnPolicy = i < spec.returnPolicy().length ? spec.returnPolicy()[i] : RETURN_SUM;
            byte ownerLost = i < spec.ownerLostPolicy().length ? spec.ownerLostPolicy()[i] : LOST_HOLD;

            DataKey charge = CHARGE_KEY.equals(name) ? ChargeGroups.charge(group) : null;
            if (charge != null)
            {
                add(ids, returns, lost, charge, returnPolicy, ownerLost);
                add(ids, returns, lost, ChargeGroups.left(group), RETURN_DROP, LOST_DROP);
                add(ids, returns, lost, ChargeGroups.step(group), RETURN_DROP, LOST_DROP);
                continue;
            }
            add(ids, returns, lost, AbilityVocabulary.key(name), returnPolicy, ownerLost);
        }

        construct.carriedKeys = ids.toIntArray();
        construct.returnPolicy = returns.toByteArray();
        construct.ownerLostPolicy = lost.toByteArray();
    }

    /**
     * Appends one resolved key; skips unregistered names and charge sentinels (e.g. {@code ChargeLeft}
     * resolves to a registered key that holds no value).
     */
    private static void add(IntArrayList ids, ByteArrayList returns, ByteArrayList lost,
                            @Nullable DataKey key, byte returnPolicy, byte ownerLost)
    {
        if (key == null || ChargeGroups.sentinel(key) >= 0) return;

        ids.add(key.id());
        returns.add(returnPolicy);
        lost.add(ownerLost);
    }

    // ======================== HAND OVER ========================
    /**
     * Copies each carried key from the owner onto a construct's {@link Holder} before it is added, so it
     * is never observed without them.
     *
     * <p>Copy and {@link #taken} are split for volleys: N shots from one cast each get a full copy and
     * the owner is cleared once.
     */
    public static void handOver(AbilityContext ctx, Holder<EntityStore> holder, ConstructEntity data)
    {
        if (data.carriedKeys.length == 0) return;

        AbilityDataComponent from = ctx.entityData();
        if (from == null) return;

        AbilityDataComponent to = new AbilityDataComponent();
        boolean carried = false;
        for (int keyId : data.carriedKeys)
        {
            if (!from.has(keyId)) continue;
            to.setById(keyId, from.getById(keyId, 0.0f));
            carried = true;
        }
        // No empty component: it would put the construct in the decay sweep's archetype for nothing.
        if (carried) holder.addComponent(AbilityDataComponent.getComponentType(), to);
    }

    /** Clears the carried keys off the owner after the whole spawn has copied them: the transfer is the spend. */
    public static void taken(AbilityContext ctx, ConstructEntity data)
    {
        if (data.carriedKeys.length == 0) return;

        AbilityDataComponent from = ctx.entityData();
        if (from == null) return;

        for (int keyId : data.carriedKeys)
            from.clearById(keyId);
    }

    // ======================== HAND BACK ========================
    /**
     * Returns each carried key, combined by its {@code Return} policy. Idempotent, because removal can
     * be reached from more than one path in the same tick.
     */
    public static void handBack(ComponentAccessor<EntityStore> store, CommandBuffer<EntityStore> commands,
                                Ref<EntityStore> construct, ConstructEntity data)
    {
        if (data.handedBack || data.carriedKeys.length == 0) return;
        data.handedBack = true;

        AbilityDataComponent from = store.getComponent(construct, AbilityDataComponent.getComponentType());
        if (from == null) return;

        boolean ownerLive = data.isOwnerLive();
        AbilityDataComponent to = null;
        if (ownerLive)
        {
            to = commands.getComponent(data.owner, AbilityDataComponent.getComponentType());
            if (to == null) to = commands.addComponent(data.owner, AbilityDataComponent.getComponentType());
        }

        for (int i = 0; i < data.carriedKeys.length; i++)
        {
            int keyId = data.carriedKeys[i];
            if (!from.has(keyId)) continue;
            float carried = from.getById(keyId, 0.0f);

            if (!ownerLive || to == null)
            {
                // HOLD (and PERSIST) leave the data on the construct for a rejoining owner.
                byte lost = i < data.ownerLostPolicy.length ? data.ownerLostPolicy[i] : LOST_HOLD;
                if (lost == LOST_DROP) from.clearById(keyId);
                continue;
            }

            byte policy = i < data.returnPolicy.length ? data.returnPolicy[i] : RETURN_SUM;
            float existing = to.getById(keyId, 0.0f);
            switch (policy)
            {
                case RETURN_SUM:
                    to.setById(keyId, existing + carried);
                    break;
                case RETURN_MAX:
                    to.setById(keyId, Math.max(existing, carried));
                    break;
                case RETURN_LAST:
                    to.setById(keyId, carried);
                    break;
                default:
                    break;
            }
            from.clearById(keyId);
        }
    }
}
