package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * {@code Config.<Section>.<Path>}: a number (or boolean, read as 1/0) from a plugin's server config.
 *
 * <pre>
 * "Config.Construction.Level.CostPerLevel"
 * AbilityModule.registerConfig("Construction", ConstructionConfig.CODEC, ConstructionConfig::get);
 * </pre>
 *
 * <ul>
 * <li>Paths use the config file's keys: they are resolved against the codec's BSON encoding, not
 *     Java field names.</li>
 * <li>The encoded document is cached per live instance. A replaced instance re-encodes on its own;
 *     an in-place edit needs {@link #invalidate()} (the config editor calls it).</li>
 * <li>{@link Stage#TICK} so an owner's edit reaches running stances.</li>
 * <li>A path naming nothing fails at bind (a load error), never a silent zero.</li>
 * </ul>
 */
public final class ConfigTerm implements Term
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final Binder BINDER = ConfigTerm::bind;

    /** One registered section and its cached encoding, keyed by the identity of the live instance. */
    private static final class Section
    {
        private final BuilderCodec<?> codec;
        private final Supplier<?> live;

        @Nullable
        private Object encodedFrom;
        @Nullable
        private BsonDocument encoded;

        private Section(BuilderCodec<?> codec, Supplier<?> live)
        {
            this.codec = codec;
            this.live = live;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        @Nullable
        private synchronized BsonDocument document()
        {
            Object instance = this.live.get();
            if (instance == null) return null;
            if (this.encoded != null && this.encodedFrom == instance) return this.encoded;

            try
            {
                this.encoded = ((BuilderCodec) this.codec).encode(instance, new ExtraInfo());
                this.encodedFrom = instance;
            }
            catch (RuntimeException failure)
            {
                // Logged once per invalidation (encodedFrom is still set); reads then answer absent.
                LOGGER.atWarning().withCause(failure).log("Config section could not be encoded for reading");
                this.encoded = null;
                this.encodedFrom = instance;
            }
            return this.encoded;
        }

        private synchronized void clear()
        {
            this.encoded = null;
            this.encodedFrom = null;
        }
    }

    private static final Object2ObjectMap<String, Section> SECTIONS = new Object2ObjectOpenHashMap<>();

    /** Re-registering a name replaces it (plugin reload). */
    public static synchronized void register(String name, BuilderCodec<?> codec, Supplier<?> live)
    {
        if (name == null || name.isEmpty() || codec == null || live == null) return;
        SECTIONS.put(name, new Section(codec, live));
    }

    /** Drops every cached document, after an in-place edit. */
    public static synchronized void invalidate()
    {
        for (Section section : SECTIONS.values()) section.clear();
    }

    // ======================== BINDING ========================
    private final Section section;
    private final String[] path;

    private ConfigTerm(Section section, String[] path)
    {
        this.section = section;
        this.path = path;
    }

    @Nullable
    private static synchronized Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int dot = args.indexOf('.');
        if (dot <= 0 || dot == args.length() - 1) return null;

        Section section = SECTIONS.get(args.substring(0, dot));
        if (section == null) return null;

        String[] path = args.substring(dot + 1).split("\\.");

        // Checked here so a typo is a load error, but resolved per read because a section can be
        // reloaded wholesale. A section with no document yet (config not loaded) is accepted
        // unchecked rather than refusing correct paths over load order.
        BsonDocument document = section.document();
        if (document != null && !resolves(document, path))
        {
            LOGGER.atWarning().log("Config path 'Config.%s' names nothing in that section", args);
            return null;
        }

        return new ConfigTerm(section, path);
    }

    /** Whether {@code path} reaches a number or a boolean. */
    private static boolean resolves(BsonDocument document, String[] path)
    {
        BsonValue found = at(document, path);
        return found != null && (found.isNumber() || found.isBoolean());
    }

    /** What {@code path} names in {@code document}, or null. */
    @Nullable
    private static BsonValue at(BsonDocument document, String[] path)
    {
        BsonValue current = document;
        for (String segment : path)
        {
            if (current == null || !current.isDocument()) return null;
            current = current.asDocument().get(segment);
        }
        return current;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        BsonDocument document = this.section.document();
        if (document == null) return 0.0f;

        BsonValue current = at(document, this.path);
        if (current == null) return 0.0f;
        if (current.isNumber()) return (float) current.asNumber().doubleValue();
        if (current.isBoolean()) return current.asBoolean().getValue() ? 1.0f : 0.0f;
        return 0.0f;
    }
}
