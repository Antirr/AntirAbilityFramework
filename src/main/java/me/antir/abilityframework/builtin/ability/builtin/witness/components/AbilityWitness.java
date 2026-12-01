package me.antir.abilityframework.builtin.ability.builtin.witness.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.builtin.witness.WitnessModule;
import me.antir.abilityframework.builtin.ability.builtin.witness.Witnessing;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessKind;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessRule;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.UUID;

/**
 * Witness progress on an observer (the victim): in-flight studies and met requirements. Attached by
 * the first matching sighting; holds any number of studies at once.
 *
 * <ul>
 * <li>A study is progress against one {@link WitnessRule}; a completion is a met requirement,
 *     recorded by name.</li>
 * <li>Completions always persist. A study persists only with {@link WitnessRule#persistProgress()},
 *     and is restored dormant (neither accumulating nor decaying, though it still reflects) until
 *     sighted again. World-tick stamps are never saved.</li>
 * <li>Lifetime is {@link MarkerLifetime#TICK} only: {@code CLEAR_ON_DEATH} would wipe completions, so
 *     {@code WitnessSystems.Death} clears studies per rule instead.</li>
 * </ul>
 */
public final class AbilityWitness implements IMarker
{
    /** Dormant: restored from disk and not yet sighted this session. */
    private static final long NEVER = Long.MIN_VALUE;

    private static final Study[] NO_STUDIES = new Study[0];
    private static final String[] NO_NAMES = new String[0];
    private static final int[] NO_PROGRESS = new int[0];

    private Study[] studies = NO_STUDIES;
    private int studyCount;

    /** Met requirements by rule name. Append-only within a session. */
    private String[] completed = NO_NAMES;
    private int completedCount;

    /** Drained by {@link #resolveDecoded()}. */
    private String[] decodedStudies = NO_NAMES;
    private int[] decodedProgress = NO_PROGRESS;

    public static ComponentType<EntityStore, AbilityWitness> getComponentType() {
        return WitnessModule.get().getAbilityWitnessComponentType();
    }

    // ======================== STUDY STATE ========================
    /**
     * One requirement in flight. {@link #progress} counts in the rule's {@link WitnessKind} unit:
     * ticks of exposure for STUDY, distinct sightings for TALLY.
     */
    public static final class Study
    {
        @Nonnull
        WitnessRule rule;
        /** Set only for a {@link WitnessRule#perCaster()} rule. */
        @Nullable
        UUID caster;
        int progress;
        /** World tick, or {@link #NEVER} while dormant. Never persisted. */
        long lastSightedTick = NEVER;
        /** World tick the next TALLY sighting may count on. Never persisted. */
        long nextCountableTick;
        /** Reflection below one whole unit, carried between ticks. Never persisted. */
        float reflectCarry;

        Study(@Nonnull WitnessRule rule, @Nullable UUID caster)
        {
            this.rule = rule;
            this.caster = caster;
        }

        @Nonnull
        public WitnessRule rule() {
            return this.rule;
        }

        @Nullable
        public UUID caster() {
            return this.caster;
        }

        public int progress() {
            return this.progress;
        }

        public float fraction()
        {
            int target = this.rule.target();
            return target <= 0 ? 1.0f : Math.min(1.0f, (float) this.progress / target);
        }

        public boolean dormant() {
            return this.lastSightedTick == NEVER;
        }

        Study copy()
        {
            Study copy = new Study(this.rule, this.caster);
            copy.progress = this.progress;
            copy.lastSightedTick = this.lastSightedTick;
            copy.nextCountableTick = this.nextCountableTick;
            copy.reflectCarry = this.reflectCarry;
            return copy;
        }

        /** Whole units of reflection earned this tick, keeping the fraction for the next. */
        int reflect(float perTick)
        {
            if (perTick <= 0.0f) return 0;
            this.reflectCarry += perTick;
            int whole = (int) this.reflectCarry;
            this.reflectCarry -= whole;
            return whole;
        }
    }

    // ======================== READING ========================
    public int studyCount() {
        return this.studyCount;
    }

    public Study studyAt(int index) {
        return this.studies[index];
    }

    public int completedCount() {
        return this.completedCount;
    }

    public String completedAt(int index) {
        return this.completed[index];
    }

    public boolean isComplete(@Nonnull WitnessRule rule) {
        return isComplete(rule.name());
    }

    /** By name, so completions recorded while the rule's plugin was absent still count. */
    public boolean isComplete(@Nonnull String ruleName)
    {
        for (int i = 0; i < this.completedCount; i++)
        {
            if (this.completed[i].equals(ruleName)) return true;
        }
        return false;
    }

    /**
     * The live study for a rule, or null. Matched by name and re-pointed at the given rule, since a
     * reload re-registers rules as new instances; identity matching would orphan in-flight progress.
     */
    @Nullable
    public Study studyFor(@Nonnull WitnessRule rule, @Nullable UUID caster)
    {
        UUID scope = rule.perCaster() ? caster : null;
        for (int i = 0; i < this.studyCount; i++)
        {
            Study study = this.studies[i];
            if (study.rule != rule)
            {
                if (!study.rule.name().equals(rule.name())) continue;
                study.rule = rule;
            }
            if (scope == null ? study.caster == null : scope.equals(study.caster)) return study;
        }
        return null;
    }

    // ======================== SIGHTING ========================
    /**
     * Opens or refreshes the study for one rule. The caller has checked the rule accepts the source
     * and is not met. A GLIMPSE finishes here and a TALLY may; a STUDY only stamps freshness and is
     * measured by {@link #onTick}.
     */
    public void sight(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands,
                      @Nonnull Ref<EntityStore> observer, @Nonnull WitnessRule rule, @Nullable UUID caster, long tick)
    {
        Study study = studyFor(rule, caster);
        if (study == null) study = open(rule, rule.perCaster() ? caster : null);

        study.lastSightedTick = tick;

        if (rule.kind() == WitnessKind.GLIMPSE || rule.target() <= 0)
        {
            finish(store, commands, observer, study, rule);
            return;
        }

        if (rule.kind() != WitnessKind.TALLY) return;

        // The cooldown makes sightings distinct; a per-tick source would otherwise finish at once.
        if (tick < study.nextCountableTick) return;

        study.nextCountableTick = tick + rule.repeatCooldownTicks();
        int before = study.progress++;
        if (study.progress >= rule.requiredCount())
        {
            finish(store, commands, observer, study, rule);
            return;
        }

        int band = rule.reportBand(study.progress);
        if (band > rule.reportBand(before)) Witnessing.reportProgress(store, commands, observer, rule, band * rule.reportStep());
    }

    @Nonnull
    private Study open(@Nonnull WitnessRule rule, @Nullable UUID caster)
    {
        if (this.studyCount == this.studies.length)
        {
            int capacity = this.studyCount == 0 ? 2 : this.studyCount * 2;
            this.studies = Arrays.copyOf(this.studies, capacity);
        }

        Study study = new Study(rule, caster);
        this.studies[this.studyCount++] = study;
        return study;
    }

    /** Swap-with-tail removal; order is meaningless. */
    private void dropAt(int index)
    {
        int last = --this.studyCount;
        this.studies[index] = this.studies[last];
        this.studies[last] = null;
    }

    private int indexOf(@Nonnull Study study)
    {
        for (int i = 0; i < this.studyCount; i++)
        {
            if (this.studies[i] == study) return i;
        }
        return -1;
    }

    private void finish(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands,
                        @Nonnull Ref<EntityStore> observer, @Nonnull Study study, @Nonnull WitnessRule rule)
    {
        markComplete(rule.name());

        int index = indexOf(study);
        if (index >= 0) dropAt(index);

        Witnessing.fire(store, commands, observer, rule);
    }

    /** Records a requirement as met without a study (host grants, commands). Idempotent; fires nothing. */
    public void markComplete(@Nonnull String ruleName)
    {
        if (isComplete(ruleName)) return;

        if (this.completedCount == this.completed.length)
        {
            int capacity = this.completedCount == 0 ? 4 : this.completedCount * 2;
            this.completed = Arrays.copyOf(this.completed, capacity);
        }
        this.completed[this.completedCount++] = ruleName;
    }

    // ======================== UPKEEP ========================
    /**
     * Advances running studies: accumulates while exposure is fresh, decays once it lapses, and
     * reflects ({@link WitnessRule#passiveSeconds}) whether or not anything is in view, dormant
     * studies included. Completions and progress reports fire after the loop, since either may report
     * a sighting back into this component.
     */
    @Override
    public void onTick(float deltaTime, @Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (this.studyCount == 0) return;

        long tick = store.getExternalData().getWorld().getTick();
        WitnessRule[] finished = null;
        int finishedCount = 0;
        WitnessRule[] reported = null;
        int[] reportedPercent = null;
        int reportedCount = 0;

        for (int i = this.studyCount - 1; i >= 0; i--)
        {
            Study study = this.studies[i];
            WitnessRule rule = study.rule;
            int before = study.progress;

            if (!study.dormant())
            {
                boolean fresh = !rule.lapses() || tick - study.lastSightedTick <= rule.graceTicks();
                // Only a STUDY measures time; the other kinds finish inside the sighting.
                if (fresh && rule.kind() == WitnessKind.STUDY) study.progress++;
                else if (!fresh && rule.decayPerTick() != 0)
                {
                    int decay = rule.decayPerTick();
                    study.progress = decay >= study.progress ? 0 : study.progress - decay;
                    if (study.progress <= 0)
                    {
                        dropAt(i);
                        continue;
                    }
                }
            }

            study.progress += study.reflect(rule.passivePerTick());
            if (study.progress <= before) continue;

            if (rule.kind() == WitnessKind.STUDY && study.progress >= rule.requiredTicks())
            {
                markComplete(rule.name());
                dropAt(i);

                if (finished == null) finished = new WitnessRule[this.studyCount + 1];
                else if (finishedCount == finished.length) finished = Arrays.copyOf(finished, finishedCount * 2);
                finished[finishedCount++] = rule;
                continue;
            }

            int band = rule.reportBand(study.progress);
            if (band <= rule.reportBand(before)) continue;

            if (reported == null)
            {
                reported = new WitnessRule[this.studyCount];
                reportedPercent = new int[this.studyCount];
            }
            reported[reportedCount] = rule;
            reportedPercent[reportedCount++] = band * rule.reportStep();
        }

        for (int i = 0; i < reportedCount; i++)
            Witnessing.reportProgress(store, commands, carrier, reported[i], reportedPercent[i]);

        for (int i = 0; i < finishedCount; i++)
            Witnessing.fire(store, commands, carrier, finished[i]);
    }

    /** Drops the studies whose rule clears on death; completions are untouched. */
    public void clearOnDeath()
    {
        for (int i = this.studyCount - 1; i >= 0; i--)
        {
            if (this.studies[i].rule.clearOnDeath()) dropAt(i);
        }
    }

    // ======================== PERSISTENCE ========================
    /**
     * Saved studies: {@link WitnessRule#persistProgress()} and not per-caster (the caster UUID is not
     * written, so saving would pool progress).
     */
    public String[] savedStudies()
    {
        String[] out = new String[countSavable()];
        int at = 0;
        for (int i = 0; i < this.studyCount; i++)
        {
            Study study = this.studies[i];
            if (savable(study)) out[at++] = study.rule.name();
        }
        return out;
    }

    public int[] savedProgress()
    {
        int[] out = new int[countSavable()];
        int at = 0;
        for (int i = 0; i < this.studyCount; i++)
        {
            Study study = this.studies[i];
            if (savable(study)) out[at++] = study.progress;
        }
        return out;
    }

    private boolean savable(@Nonnull Study study) {
        return study.rule.persistProgress() && !study.rule.perCaster();
    }

    private int countSavable()
    {
        int count = 0;
        for (int i = 0; i < this.studyCount; i++)
        {
            if (savable(this.studies[i])) count++;
        }
        return count;
    }

    public String[] savedCompleted() {
        return Arrays.copyOf(this.completed, this.completedCount);
    }

    public void setSavedStudies(String[] value) {
        this.decodedStudies = value != null ? value : NO_NAMES;
    }

    public void setSavedProgress(int[] value) {
        this.decodedProgress = value != null ? value : NO_PROGRESS;
    }

    /**
     * Restored verbatim, including names nothing registers this session: rule names are authored and
     * stable (unlike interned ids), and disabling a plugin must not un-earn its requirements.
     */
    public void setSavedCompleted(String[] value)
    {
        this.completed = value != null && value.length != 0 ? value.clone() : NO_NAMES;
        this.completedCount = this.completed.length;
    }

    /** Re-binds decoded study names to live rules; unregistered names are dropped. */
    public void resolveDecoded()
    {
        int length = Math.min(this.decodedStudies.length, this.decodedProgress.length);
        for (int i = 0; i < length; i++)
        {
            WitnessRule rule = Witnessing.byName(this.decodedStudies[i]);
            if (rule == null || isComplete(rule.name())) continue;

            Study study = open(rule, null);
            study.progress = this.decodedProgress[i];
            // lastSightedTick stays NEVER: dormant until sighted again.
        }
        this.decodedStudies = NO_NAMES;
        this.decodedProgress = NO_PROGRESS;
    }

    public static final BuilderCodec<AbilityWitness> CODEC =
        BuilderCodec.builder(AbilityWitness.class, AbilityWitness::new)
            .append(new KeyedCodec<>("Completed", Codec.STRING_ARRAY),
                AbilityWitness::setSavedCompleted, AbilityWitness::savedCompleted).add()
            .append(new KeyedCodec<>("Studies", Codec.STRING_ARRAY),
                AbilityWitness::setSavedStudies, AbilityWitness::savedStudies).add()
            .append(new KeyedCodec<>("Progress", Codec.INT_ARRAY),
                AbilityWitness::setSavedProgress, AbilityWitness::savedProgress).add()
            .afterDecode(AbilityWitness::resolveDecoded)
            .build();

    @Nullable
    @Override
    public Component<EntityStore> clone()
    {
        AbilityWitness copy = new AbilityWitness();
        copy.completed = Arrays.copyOf(this.completed, this.completed.length);
        copy.completedCount = this.completedCount;

        if (this.studyCount != 0)
        {
            copy.studies = new Study[this.studyCount];
            for (int i = 0; i < this.studyCount; i++)
                copy.studies[i] = this.studies[i].copy();
            copy.studyCount = this.studyCount;
        }
        return copy;
    }
}
