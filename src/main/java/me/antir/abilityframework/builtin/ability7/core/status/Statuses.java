package me.antir.abilityframework.builtin.ability7.core.status;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.StatusSet;
import me.antir.abilityframework.builtin.ability7.core.Symbols;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * One name space for statuses, two stores behind it.
 *
 * <ul>
 * <li><b>Typed</b>: a Java class, registered here, one component type each. The archetype says who
 *     wears it, so a system can query on it and a damage filter skips everyone else. Holds fields and
 *     hooks. Costs an archetype move to add or drop.</li>
 * <li><b>Rows</b>: any other name, a row in {@link StatusSet}. Authored, no data beyond stacks, cheap
 *     to churn every hit.</li>
 * </ul>
 *
 * <p>{@code { "Status": "Stunned" }}, {@code ClearStatus} and {@code Status(Name)} resolve the name at
 * link time, so content never says which store it means. A <b>family</b> is a name for several typed
 * statuses: {@code Status(CrowdControl)} counts the members worn, and {@link Family#query()} is the
 * archetype test a Java system wants.
 *
 * <p>Register during setup, before content links. Reads are unsynchronized after that.
 */
public final class Statuses
{
    /** What a death does to a status. */
    public enum Lifetime
    {
        /** A death clears it. */
        SESSION,
        /** It survives a death; {@link Status#onRespawn} re-installs whatever the death stripped. */
        KEEP
    }

    /** Several typed statuses under one name. */
    public record Family(String name, int id, StatusType<?>[] members, Query<EntityStore> query) {}

    private static final Int2ObjectOpenHashMap<StatusType<?>> TYPES = new Int2ObjectOpenHashMap<>();
    private static final Int2ObjectOpenHashMap<Family> FAMILIES = new Int2ObjectOpenHashMap<>();

    private Statuses() {}

    // ======================== REGISTRATION ========================
    /** A session-only status: never saved. */
    public static synchronized <S extends Status> StatusType<S> register(ComponentRegistryProxy<EntityStore> registry, String name,
                                                                       Class<S> cls, Supplier<S> factory, Lifetime lifetime)
    {
        int id = claim(name);
        ComponentType<EntityStore, S> type = registry.registerComponent(cls, factory);
        return install(registry, name, id, type, cls, factory, lifetime);
    }

    /**
     * A saved status. It cannot be {@link Status.Lapsing}: a deadline is a tick of this session, and
     * whatever saved the status owns taking it off.
     */
    public static synchronized <S extends Status> StatusType<S> registerPersisted(ComponentRegistryProxy<EntityStore> registry, String name,
                                                                                Class<S> cls, Supplier<S> factory, String persistId,
                                                                                BuilderCodec<S> codec, Lifetime lifetime)
    {
        if (Status.Lapsing.class.isAssignableFrom(cls))
            throw new IllegalArgumentException("status '" + name + "' can lapse, so it cannot persist (its deadline is a tick of this session)");
        int id = claim(name);
        ComponentType<EntityStore, S> type = registry.registerComponent(cls, persistId, codec);
        return install(registry, name, id, type, cls, factory, lifetime);
    }

    private static int claim(String name)
    {
        int id = Symbols.intern(name);
        if (TYPES.containsKey(id) || FAMILIES.containsKey(id)) throw new IllegalArgumentException("status '" + name + "' is already registered");
        return id;
    }

    private static <S extends Status> StatusType<S> install(ComponentRegistryProxy<EntityStore> registry, String name, int id,
                                                           ComponentType<EntityStore, S> type, Class<S> cls, Supplier<S> factory,
                                                           Lifetime lifetime)
    {
        StatusType<S> st = new StatusType<>(name, id, type, factory, lifetime,
            Status.Lapsing.class.isAssignableFrom(cls), Held.class.isAssignableFrom(cls));
        StatusSystems.install(registry, st);
        TYPES.put(id, st);
        return st;
    }

    /** Names several typed statuses as one. */
    public static synchronized Family family(String name, StatusType<?>... members)
    {
        int id = claim(name);
        @SuppressWarnings("unchecked")
        Query<EntityStore>[] parts = new Query[members.length];
        for (int i = 0; i < members.length; i++) parts[i] = members[i].componentType();
        Family f = new Family(name, id, members.clone(), Query.or(parts));
        FAMILIES.put(id, f);
        return f;
    }

    // ======================== LOOKUP ========================
    @Nullable
    public static StatusType<?> type(int id) {
        return TYPES.get(id);
    }

    @Nullable
    public static StatusType<?> type(String name)
    {
        int id = Symbols.intern(name);
        return TYPES.get(id);
    }

    @Nullable
    public static Family family(int id) {
        return FAMILIES.get(id);
    }

    /** Whether the name is a typed status or a family (anything else is a {@link StatusSet} row). */
    public static boolean isTyped(int id) {
        return TYPES.containsKey(id) || FAMILIES.containsKey(id);
    }

    // ======================== READING ========================
    /**
     * What {@code Status(Name)} reads: a typed status's {@link Status#stacks()} while worn, the number of
     * a family's members worn, or a row's stacks.
     */
    public static int stacks(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, int id, long now)
    {
        if (ref == null || !ref.isValid()) return 0;
        StatusType<?> type = TYPES.get(id);
        if (type != null)
        {
            Status s = type.get(access, ref, now);
            return s != null ? s.stacks() : 0;
        }
        Family family = FAMILIES.get(id);
        if (family != null)
        {
            int n = 0;
            for (StatusType<?> member : family.members())
            {
                if (member.has(access, ref, now)) n++;
            }
            return n;
        }
        StatusSet set = access.getComponent(ref, Ability7.statusType());
        return set != null ? set.stacks(id, now) : 0;
    }

    public static boolean has(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, int id, long now) {
        return stacks(access, ref, id, now) > 0;
    }
}
