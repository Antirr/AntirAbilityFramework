package me.antir.abilityframework.config;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.util.Config;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * One config FILE that the shared editor may read and write.
 *
 * <p>A plugin registers one of these per config it owns, and the editor can then render, diff and
 * save it without knowing anything else about that plugin. Everything the pages need is here: the
 * codec they derive the form from, the live instance they encode, how to write the file, and what to
 * repaint once an edit is live.
 *
 * <h2>Why the live instance and not a snapshot</h2>
 * The engine's {@link Config} has no setter for its instance, so a freshly decoded config cannot be
 * swapped in. {@link #applyAndSave(BsonDocument, UUID)} therefore decodes INTO the object the supplier
 * hands back, which every reader in the owning plugin already holds. That is what makes an edit take
 * effect with no restart, and it is also why a source must hand out the live object rather than a
 * copy of it.
 *
 * @param <T> the config class this source edits
 */
public final class ConfigSource<T>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    @Nonnull private final String id;
    @Nonnull private final String displayName;
    @Nonnull private final String fileName;
    @Nonnull private final String permission;
    @Nonnull private final String group;
    @Nonnull private final String rootTitle;
    @Nonnull private final String rootDocumentation;
    @Nonnull private final BuilderCodec<T> codec;
    @Nonnull private final Supplier<T> live;
    @Nonnull private final Supplier<CompletableFuture<Void>> save;
    @Nonnull private final Runnable afterSave;
    @Nonnull private final ConfigDecor decor;
    @Nonnull private final Map<String, List<String>> choices;

    private ConfigSource(@Nonnull Builder<T> builder)
    {
        this.id = builder.id;
        this.displayName = builder.displayName != null ? builder.displayName : builder.id;
        this.fileName = builder.fileName != null ? builder.fileName : builder.id + ".json";
        this.permission = builder.permission;
        this.group = builder.group;
        this.rootTitle = builder.rootTitle;
        this.rootDocumentation = builder.rootDocumentation;
        this.codec = builder.codec;
        this.live = builder.live;
        this.save = builder.save;
        this.afterSave = builder.afterSave;
        this.decor = builder.decor;
        this.choices = Map.copyOf(builder.choices);
    }

    // ======================== IDENTITY ========================
    @Nonnull
    public String id() {
        return id;
    }

    @Nonnull
    public String displayName() {
        return displayName;
    }

    /** File this source writes, shown under the page title so an operator knows what they are editing. */
    @Nonnull
    public String fileName() {
        return fileName;
    }

    @Nonnull
    public String permission() {
        return permission;
    }

    /** Group every section of this source belongs to unless its {@link ConfigDecor} places it elsewhere. */
    @Nonnull
    public String group() {
        return group;
    }

    /** Tile title for the root codec's own loose fields, which belong to no named section. */
    @Nonnull
    public String rootTitle() {
        return rootTitle;
    }

    @Nonnull
    public String rootDocumentation() {
        return rootDocumentation;
    }

    @Nonnull
    public BuilderCodec<T> codec() {
        return codec;
    }

    @Nonnull
    public ConfigDecor decor() {
        return decor;
    }

    /**
     * Fixed value sets for keys the codec declares as a plain string, by dotted path.
     *
     * <p>A setting stored as a string but backed by a Java enum looks free-form to the schema, because
     * {@code Codec.STRING} is all the codec was told. Listing it here is what turns its row into a
     * dropdown rather than a box an operator can misspell.
     */
    @Nullable
    public List<String> choicesFor(@Nonnull String dottedKey) {
        return choices.get(dottedKey);
    }

    // ======================== READING ========================
    /** The live config as BSON: the working copy the editor renders and edits. */
    @Nullable
    public BsonDocument snapshot()
    {
        T instance = live.get();
        if (instance == null) return null;
        return codec.encode(instance, new ExtraInfo());
    }

    /** A pristine default config as BSON: the source of every "put this back" on the pages. */
    @Nonnull
    public BsonDocument defaults() {
        return codec.encode(codec.getDefaultValue(), new ExtraInfo());
    }

    /** Whether the owning plugin has loaded its config yet. */
    public boolean isLoaded() {
        return live.get() != null;
    }

    // ======================== WRITING ========================
    /**
     * Decodes a whole edited document into the live config, writes the file, then pushes the repaint.
     *
     * <p>Applied twice on purpose: first into a THROWAWAY instance, which runs the codec's validators
     * against an object nothing is reading, and only if that survives into the live one. A value the
     * codec refuses therefore fails with a message instead of half-writing the running config.
     *
     * <h2>The write lands later</h2>
     * The engine's {@link Config#save()} only queues the file write on its Document Writer pool and hands
     * back the future. Waiting on it here would park the world thread behind every player save already
     * in that queue, so the result answers for the APPLY alone. A write that fails afterwards is logged
     * and told to {@code operator} in chat, since the page that asked may be closed by then.
     *
     * @param operator who to tell if the file write fails, or {@code null} for the log alone
     * @return {@code null} once the values are live, or a message meant for the operator
     */
    @Nullable
    public String applyAndSave(@Nonnull BsonDocument root, @Nullable UUID operator)
    {
        try
        {
            codec.decode(root, new ExtraInfo());
        }
        catch (RuntimeException e)
        {
            return "Rejected: " + describe(e);
        }

        T instance = live.get();
        if (instance == null) return "The " + displayName + " config is not loaded yet.";

        try
        {
            codec.decode(root, instance, new ExtraInfo());
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("Failed to apply an edited config to the live %s instance", id);
            return "Failed to apply: " + describe(e);
        }

        // Pushed before the write lands, and whether or not it does: the new values ARE live, and a
        // readout that disagrees with them would be the more confusing half of a failed write.
        pushAfterSave();
        LOGGER.atInfo().log("%s config updated from the in-game editor", displayName);

        CompletableFuture<Void> write;
        try
        {
            write = save.get();
        }
        catch (RuntimeException e)
        {
            write = CompletableFuture.failedFuture(e);
        }
        write.whenComplete((ignored, failure) -> {
            if (failure != null) reportWriteFailure(failure, operator);
        });
        return null;
    }

    private void reportWriteFailure(@Nonnull Throwable failure, @Nullable UUID operator)
    {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                ? failure.getCause() : failure;
        LOGGER.atWarning().withCause(cause).log("%s config applied in memory but could not be written to disk", id);
        if (operator == null) return;

        // Universe and PlayerRef.sendMessage are both safe off the world thread, which is where this runs.
        PlayerRef player = Universe.get().getPlayer(operator);
        if (player != null)
        {
            player.sendMessage(Message.raw("The " + displayName + " config is live, but " + fileName
                    + " could not be written: " + describe(cause) + ". It will revert on restart.")
                    .color("#ff6b6b"));
        }
    }

    private void pushAfterSave()
    {
        try
        {
            afterSave.run();
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("A live-apply hook for the %s config threw", id);
        }
    }

    @Nonnull
    private static String describe(@Nonnull Throwable e)
    {
        String message = e.getMessage();
        return message != null && !message.isBlank() ? message : e.getClass().getSimpleName();
    }

    // ======================== BUILDING ========================
    @Nonnull
    public static <T> Builder<T> builder(@Nonnull String id, @Nonnull BuilderCodec<T> codec,
                                         @Nonnull Supplier<T> live,
                                         @Nonnull Supplier<CompletableFuture<Void>> save)
    {
        return new Builder<>(id, codec, live, save);
    }

    /** The common case: a plugin's own {@code Config} handle is both the reader and the writer. */
    @Nonnull
    public static <T> Builder<T> builder(@Nonnull String id, @Nonnull BuilderCodec<T> codec,
                                         @Nonnull Config<T> config)
    {
        return new Builder<>(id, codec, config::get, config::save);
    }

    public static final class Builder<T>
    {
        @Nonnull private final String id;
        @Nonnull private final BuilderCodec<T> codec;
        @Nonnull private final Supplier<T> live;
        @Nonnull private final Supplier<CompletableFuture<Void>> save;

        @Nullable private String displayName;
        @Nullable private String fileName;
        @Nonnull private String permission = ConfigEditing.DEFAULT_PERMISSION;
        @Nonnull private String group = ConfigGroups.FRAMEWORK;
        @Nonnull private String rootTitle = "General";
        @Nonnull private String rootDocumentation = "";
        @Nonnull private Runnable afterSave = () -> { };
        @Nonnull private ConfigDecor decor = ConfigDecor.DEFAULT;
        @Nonnull private Map<String, List<String>> choices = Map.of();

        private Builder(@Nonnull String id, @Nonnull BuilderCodec<T> codec, @Nonnull Supplier<T> live,
                        @Nonnull Supplier<CompletableFuture<Void>> save)
        {
            this.id = id;
            this.codec = codec;
            this.live = live;
            this.save = save;
        }

        @Nonnull
        public Builder<T> displayName(@Nonnull String displayName)
        {
            this.displayName = displayName;
            return this;
        }

        @Nonnull
        public Builder<T> fileName(@Nonnull String fileName)
        {
            this.fileName = fileName;
            return this;
        }

        @Nonnull
        public Builder<T> permission(@Nonnull String permission)
        {
            this.permission = permission;
            return this;
        }

        @Nonnull
        public Builder<T> group(@Nonnull String group)
        {
            this.group = group;
            return this;
        }

        @Nonnull
        public Builder<T> root(@Nonnull String title, @Nonnull String documentation)
        {
            this.rootTitle = title;
            this.rootDocumentation = documentation;
            return this;
        }

        /** What to repaint once an edit is live, before its file write lands. See {@code ConfigSource}. */
        @Nonnull
        public Builder<T> afterSave(@Nonnull Runnable afterSave)
        {
            this.afterSave = afterSave;
            return this;
        }

        @Nonnull
        public Builder<T> decor(@Nonnull ConfigDecor decor)
        {
            this.decor = decor;
            return this;
        }

        @Nonnull
        public Builder<T> choices(@Nonnull Map<String, List<String>> choices)
        {
            this.choices = choices;
            return this;
        }

        /**
         * Builds the source WITHOUT publishing it.
         *
         * <p>For a test, or anything else that wants to read a config through the same lens the
         * editor uses without offering it to every page on the server.
         */
        @Nonnull
        public ConfigSource<T> build() {
            return new ConfigSource<>(this);
        }

        /** Builds the source and puts it in {@link ConfigSources}, which is the only place pages look. */
        @Nonnull
        public ConfigSource<T> register()
        {
            ConfigSource<T> source = build();
            ConfigSources.register(source);
            return source;
        }
    }
}
