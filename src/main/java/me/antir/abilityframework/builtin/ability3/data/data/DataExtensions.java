package me.antir.abilityframework.builtin.ability3.data.data;

import com.hypixel.hytale.codec.Codec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Registry of {@link IDataExtension} TYPES — the {@code ItemExtensions} sibling for
 * {@link AbilityData}. A type registers once at module setup with a short type key
 * ({@code "Taming"}) and is then attached PER INSTANCE under a composite tag-form key:
 * {@code "<abilityId|roleId>=<typeKey>"} ({@code "rock_golem_summon=Taming"}) — so one data class
 * serves an open set of abilities/roles, each with its own directly-addressable instance, and a
 * special ability can attach additional types under its own id for bespoke progression.
 *
 * <p>Only the TYPE is static; attachment is dynamic ({@link AbilityData#ensureExtension} whenever
 * an ability first needs it — a grant, a tame, a quest step). The type/codec pair itself cannot be
 * lazy: persisted {@code "Extensions"} blocks decode at world load through {@link #codecForKey},
 * before any grant path has run, so register in {@code setup()} like item extensions. An
 * unregistered key is skipped on decode (data-loss on next save), never an error.
 */
public final class DataExtensions
{
    private record Registration(Class<? extends IDataExtension> type, String typeKey, Codec<? extends IDataExtension> codec, Supplier<? extends IDataExtension> factory) {}

    /** Type key ({@code "Taming"}) → registration, for persisted-key decode dispatch. */
    private static final Map<String, Registration> BY_TYPE_KEY = new LinkedHashMap<>();
    /** Class → registration, for the class-addressed lookups. */
    private static final Map<Class<?>, Registration> BY_CLASS = new LinkedHashMap<>();

    private DataExtensions() {}

    /** Registers an extension type; call once per type at module setup, before any world loads. */
    public static <T extends IDataExtension> void register(@Nonnull Class<T> type, @Nonnull String typeKey, @Nonnull Codec<T> codec, @Nonnull Supplier<T> factory)
    {
        Registration registration = new Registration(type, typeKey, codec, factory);
        BY_TYPE_KEY.put(typeKey, registration);
        BY_CLASS.put(type, registration);
    }

    /**
     * The full storage key for an instance of a type: {@code "<id>=<typeKey>"}, or the bare type key
     * for an id-less singleton instance. The id goes FIRST so the type reads as the suffix — the
     * split point on decode is the LAST {@code '='}, so composite ids ({@code "combat=lastHit"})
     * still resolve.
     */
    @Nonnull
    public static String keyFor(@Nonnull Class<? extends IDataExtension> type, @Nonnull String id)
    {
        String typeKey = registrationOf(type).typeKey;
        return id.isEmpty() ? typeKey : id + "=" + typeKey;
    }

    /** The registered type key for a class (throws on an unregistered type — a wiring bug). */
    @Nonnull
    public static String typeKeyOf(@Nonnull Class<? extends IDataExtension> type)
    {
        return registrationOf(type).typeKey;
    }

    /** The codec for a persisted full key ({@code "rock_golem_summon=Taming"}), or null if the type is unknown. */
    @Nullable
    @SuppressWarnings("unchecked")
    static Codec<IDataExtension> codecForKey(@Nonnull String fullKey)
    {
        int split = fullKey.lastIndexOf('=');
        Registration registration = BY_TYPE_KEY.get(split < 0 ? fullKey : fullKey.substring(split + 1));
        return registration != null ? (Codec<IDataExtension>) registration.codec : null;
    }

    /** A fresh instance of an extension type, for {@link AbilityData#ensureExtension}. */
    @Nonnull
    public static IDataExtension create(@Nonnull Class<? extends IDataExtension> type)
    {
        return registrationOf(type).factory.get();
    }

    /** Whether a full storage key holds an instance of {@code type} (suffix match on the type key). */
    public static boolean isInstanceKey(@Nonnull String fullKey, @Nonnull Class<? extends IDataExtension> type)
    {
        String typeKey = registrationOf(type).typeKey;
        return fullKey.equals(typeKey) || fullKey.endsWith("=" + typeKey);
    }

    /** The instance id inside a full storage key of {@code type} ({@code ""} for the singleton form). */
    @Nonnull
    public static String idOf(@Nonnull String fullKey, @Nonnull Class<? extends IDataExtension> type)
    {
        String typeKey = registrationOf(type).typeKey;
        return fullKey.equals(typeKey) ? "" : fullKey.substring(0, fullKey.length() - typeKey.length() - 1);
    }

    @Nonnull
    private static Registration registrationOf(@Nonnull Class<? extends IDataExtension> type)
    {
        Registration registration = BY_CLASS.get(type);
        if (registration == null) throw new IllegalStateException("unregistered data extension: " + type.getName()
            + " — call DataExtensions.register(...) at module setup.");
        return registration;
    }
}
