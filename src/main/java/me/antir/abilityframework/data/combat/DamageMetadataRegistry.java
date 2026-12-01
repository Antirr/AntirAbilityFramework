package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.lookup.MapProvidedMapCodec;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one place a host project declares its {@link IDamageMetadata} types, for every ability
 * generation at once.
 *
 * <p>Unlike the {@code "Type"}-dispatched registries the ability generations keep for their own
 * verbs, a descriptor is authored as an id-keyed OBJECT — the outer key IS the discriminator — so
 * {@link #CODEC} maps the block straight to {@code Map<id, IDamageMetadata>} and an ability reading
 * it back knows which descriptor it decoded without asking the value:
 *
 * <pre>
 * { "DealDamage": { "Amount": 12, "Metadata": { "CursedDamage": { "Nature": "cursed" } } } }
 * </pre>
 *
 * <p>Registration is a plain map write with no load-order rule, because a codec map is consulted at
 * DECODE time: a plugin registers during setup and every asset loaded afterwards can name the type.
 * Registering the same id twice replaces, which is how a content pack retunes a descriptor the
 * framework shipped.
 *
 * <p>A type that a WEAPON should also be able to carry as a default registers with
 * {@link DamageMetadataItems} as well — that is a second, item-side declaration of the same class
 * and deliberately not folded in here, since plenty of descriptors are authored by abilities only.
 */
public final class DamageMetadataRegistry
{
    /** Registered descriptor codecs by authored id. Live view: decoding reads it as it stands. */
    public static final Map<String, BuilderCodec<? extends IDamageMetadata>> TYPES = new ConcurrentHashMap<>();

    /** Field codec for the id-keyed {@code "Metadata"} object; preserves the id as the map key. */
    public static final Codec<Map<String, IDamageMetadata>> CODEC =
        new MapProvidedMapCodec<>(TYPES, DamageMetadataRegistry::widen, LinkedHashMap::new);

    private DamageMetadataRegistry() {}

    public static void register(String id, BuilderCodec<? extends IDamageMetadata> codec)
    {
        TYPES.put(id, codec);
    }

    public static void unregister(String id) {
        TYPES.remove(id);
    }

    @Nullable
    public static BuilderCodec<? extends IDamageMetadata> get(String id) {
        return TYPES.get(id);
    }

    /** Widens a registered builder to the map-codec's value type; safe — every value IS an IDamageMetadata. */
    @SuppressWarnings("unchecked")
    private static Codec<IDamageMetadata> widen(BuilderCodec<? extends IDamageMetadata> codec)
    {
        return (Codec<IDamageMetadata>) (Codec<?>) codec;
    }

    /**
     * No-op touch that forces this class to load (and thus {@link #TYPES} to exist) at a controlled
     * point during plugin setup, before any asset can name a type — the {@code DamageModifiers.init}
     * idiom.
     */
    public static void init()
    {
    }
}
