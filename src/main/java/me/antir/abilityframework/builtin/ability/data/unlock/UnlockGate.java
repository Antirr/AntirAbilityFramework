package me.antir.abilityframework.builtin.ability.data.unlock;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One compiled {@code Unlock} block: what must be true before an ability, or one of its moves, exists
 * for an entity. Immutable and shared, held on {@code ProgramRegistry.Compiled}.
 *
 * <ul>
 * <li>Gates latch: once met, the row moves into {@code AbilityStorageComponent} (or a move bit is set)
 *     and the gate is never consulted again. A condition that must stay true belongs in a
 *     {@code Require} action instead. Negation latches too, so a {@code Not} gate stays open once
 *     met.</li>
 * <li>Requirements are ANDed; {@code Any} ORs its children.</li>
 * </ul>
 */
public final class UnlockGate
{
    private static final int[] NO_SIGNALS = new int[0];
    private static final String[] NO_DESCRIPTIONS = new String[0];

    /** What an ability with no {@code Unlock} block compiles to. */
    public static final UnlockGate OPEN = new UnlockGate(IRequirement.EMPTY_ARRAY, NO_SIGNALS,
        NO_DESCRIPTIONS, false, false);

    private final IRequirement[] requirements;

    /** Union of the signal ids all requirements watch, deduped and ascending. */
    private final int[] signals;

    /** {@link IRequirement#describe} resolved once, nulls dropped. */
    private final String[] descriptions;

    private final boolean polled;

    private final boolean auto;

    private UnlockGate(IRequirement[] requirements, int[] signals, String[] descriptions,
                       boolean polled, boolean auto)
    {
        this.requirements = requirements;
        this.signals = signals;
        this.descriptions = descriptions;
        this.polled = polled;
        this.auto = auto;
    }

    /**
     * Builds a gate from its requirements. No requirements means {@link #OPEN} even with
     * {@code "Auto"} (which would otherwise grant to everybody).
     */
    public static UnlockGate of(List<IRequirement> requirements, boolean auto)
    {
        if (requirements == null || requirements.isEmpty()) return OPEN;

        IRequirement[] all = requirements.toArray(IRequirement.EMPTY_ARRAY);
        SignalCollector collector = new SignalCollector();
        List<String> descriptions = new ArrayList<>(all.length);
        for (IRequirement requirement : all)
        {
            requirement.collectSignals(collector);
            String description = requirement.describe();
            if (description != null && !description.isEmpty()) descriptions.add(description);
        }

        return new UnlockGate(all, collector.drain(), descriptions.toArray(NO_DESCRIPTIONS),
            collector.polled, auto);
    }

    // ======================== READING ========================
    public boolean isOpen() {
        return this.requirements.length == 0;
    }

    /** {@code "Auto": true}: the ability grants itself once the gate is met, with no claim needed. */
    public boolean isAuto() {
        return this.auto;
    }

    /** Whether some requirement has no signal and must be swept instead (not free). */
    public boolean isPolled() {
        return this.polled;
    }

    public int[] signals() {
        return this.signals;
    }

    /** Player-facing phrases for what this wants, in authored order. */
    public String[] descriptions() {
        return this.descriptions;
    }

    public int size() {
        return this.requirements.length;
    }

    // ======================== TESTING ========================
    /** Whether every requirement is met; short-circuits in authored order. */
    public boolean isMet(RequirementContext ctx)
    {
        for (IRequirement requirement : this.requirements)
        {
            if (!requirement.isMet(ctx)) return false;
        }
        return true;
    }

    /** The phrases for requirements not yet met, for a locked entry's tooltip. */
    public List<String> unmet(RequirementContext ctx)
    {
        List<String> unmet = new ArrayList<>(0);
        for (IRequirement requirement : this.requirements)
        {
            if (requirement.isMet(ctx)) continue;
            String description = requirement.describe();
            unmet.add(description != null && !description.isEmpty() ? description : "Locked");
        }
        return unmet;
    }

    @Override
    public String toString()
    {
        if (isOpen()) return "UnlockGate{open}";
        return "UnlockGate{" + this.requirements.length + " requirements, "
            + this.signals.length + " signals" + (this.polled ? ", polled" : "")
            + (this.auto ? ", auto" : "") + "}";
    }

    // ======================== BUILDING ========================
    /** Gathers signal ids by insertion sort into a small array: sorted and deduped without a set. */
    private static final class SignalCollector implements IRequirement.SignalSink
    {
        private int[] ids = new int[4];
        private int count;
        private boolean polled;

        @Override
        public void watch(String signal)
        {
            if (signal == null || signal.isEmpty()) return;
            insert(Signals.intern(signal));
        }

        @Override
        public void polled() {
            this.polled = true;
        }

        private void insert(int id)
        {
            int at = 0;
            while (at < this.count && this.ids[at] < id) at++;
            if (at < this.count && this.ids[at] == id) return;

            if (this.count == this.ids.length) this.ids = Arrays.copyOf(this.ids, this.count * 2);
            System.arraycopy(this.ids, at, this.ids, at + 1, this.count - at);
            this.ids[at] = id;
            this.count++;
        }

        private int[] drain() {
            return this.count == 0 ? NO_SIGNALS : Arrays.copyOf(this.ids, this.count);
        }
    }

    /** Null-safe: {@link #OPEN} for a gate nothing could compile. */
    static UnlockGate openOr(@Nullable UnlockGate gate) {
        return gate != null ? gate : OPEN;
    }
}
