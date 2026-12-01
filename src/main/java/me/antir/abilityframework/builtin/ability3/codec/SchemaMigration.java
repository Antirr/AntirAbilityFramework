package me.antir.abilityframework.builtin.ability3.codec;

import com.hypixel.hytale.codec.ExtraInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A migration CHAIN for one saved component: a list of single-hop upgrade steps, applied in
 * order from whatever version the document carried up to the current one.
 *
 * <p>Chained hops rather than one "handle every old version" switch, because each step only has
 * to understand the shape immediately before it. Upgrading a v0 document to v3 runs 0→1, 1→2,
 * 2→3 — and adding v4 later means writing one step, not revisiting three branches.
 *
 * <p>Steps run BEFORE the component's own normalize/validate pass, so a step can leave the value
 * in a shape that normalization then trues up.
 *
 * <h2>Usage</h2>
 * <pre>
 * private static final SchemaMigration&lt;AbilityLoadout&gt; MIGRATIONS =
 *     SchemaMigration.of("AbilityLoadout", SchemaVersions.LOADOUT_CURRENT)
 *         .step(0, (loadout, report) -&gt; { ...convert id-based slots to book slots... })
 *         .build();
 *
 * // in the codec:
 * .afterDecode(MIGRATIONS.andThen(AbilityLoadout::normalize))
 * </pre>
 */
public final class SchemaMigration<T>
{
    /** One version hop. Receives the value mid-upgrade; report anything a human should know. */
    @FunctionalInterface
    public interface Step<T>
    {
        void upgrade(T value, DecodeReporter report);
    }

    /** Narrow sink handed to a step so it cannot do anything but describe what it found. */
    @FunctionalInterface
    public interface DecodeReporter
    {
        void note(String detail);
    }

    private final String component;
    private final int currentVersion;
    /** Index i upgrades version i to i+1; null = that hop needs no work. */
    private final List<Step<T>> steps;

    private SchemaMigration(String component, int currentVersion, List<Step<T>> steps)
    {
        this.component = component;
        this.currentVersion = currentVersion;
        this.steps = steps;
    }

    public static <T> Builder<T> of(String component, int currentVersion) {
        return new Builder<>(component, currentVersion);
    }

    /**
     * Runs every step needed to bring a just-decoded value from its document's version up to
     * current. A step that throws is contained: the failure is reported as data loss and the
     * remaining steps are skipped, because continuing to upgrade a half-migrated value would
     * turn one bad field into a corrupt save.
     */
    public void apply(T value, ExtraInfo extraInfo)
    {
        int from = extraInfo != null ? extraInfo.getVersion() : SchemaVersions.LEGACY_UNVERSIONED;
        // UNSET_VERSION means the codec is not versioned (or we are outside a versioned decode);
        // treat it as current so a stray call cannot re-run migrations on fresh data.
        if (from == ExtraInfo.UNSET_VERSION || from >= currentVersion) return;

        for (int v = Math.max(0, from); v < currentVersion; v++)
        {
            Step<T> step = v < steps.size() ? steps.get(v) : null;
            if (step == null) continue;
            int hop = v;
            try
            {
                step.upgrade(value, detail ->
                    DecodeReport.report(DecodeIssue.migrated(component, hop, "v" + hop + "->v" + (hop + 1) + ": " + detail)));
            }
            catch (Exception e)
            {
                DecodeReport.report(DecodeIssue.dropped(component, hop,
                    "migration v" + hop + "->v" + (hop + 1) + " failed; later steps skipped", e));
                return;
            }
        }
    }

    /** Adapts this chain to the engine's {@code afterDecode} hook, running {@code then} afterwards. */
    public BiConsumer<T, ExtraInfo> andThen(java.util.function.Consumer<T> then)
    {
        return (value, extraInfo) ->
        {
            apply(value, extraInfo);
            then.accept(value);
        };
    }

    /** Adapts this chain to the engine's {@code afterDecode} hook with no follow-up pass. */
    public BiConsumer<T, ExtraInfo> asAfterDecode() {
        return this::apply;
    }

    public static final class Builder<T>
    {
        private final String component;
        private final int currentVersion;
        private final List<Step<T>> steps = new ArrayList<>();

        private Builder(String component, int currentVersion)
        {
            this.component = component;
            this.currentVersion = currentVersion;
        }

        /**
         * Registers the hop upgrading {@code fromVersion} to {@code fromVersion + 1}.
         * Versions with no registered step are a no-op hop (the shape did not change in a way
         * a load must react to).
         */
        public Builder<T> step(int fromVersion, Step<T> step)
        {
            if (fromVersion < 0) throw new IllegalArgumentException("version cannot be negative: " + fromVersion);
            if (fromVersion >= currentVersion)
                throw new IllegalArgumentException(component + " step from v" + fromVersion
                    + " is at or above current v" + currentVersion + " — bump the current version first");
            while (steps.size() <= fromVersion) steps.add(null);
            steps.set(fromVersion, step);
            return this;
        }

        public SchemaMigration<T> build() {
            // Not List.copyOf — the list is intentionally sparse (null = no-op hop) and copyOf
            // rejects nulls.
            return new SchemaMigration<>(component, currentVersion,
                java.util.Collections.unmodifiableList(new ArrayList<>(steps)));
        }
    }
}
