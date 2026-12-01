package me.antir.abilityframework.builtin.ability.data.constructEntity.area;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * One compiled area: the region it covers, how often it sweeps, and what it runs on occupants. An
 * immutable flyweight; per-instance state lives on the
 * {@link me.antir.abilityframework.builtin.ability.components.constructEntities.Area} component.
 *
 * <ul>
 * <li>Hooks are blocks, not programs: {@code OnStay} repeats and {@code OnLeave} also runs while the
 *     carrier is being removed, so neither may park.</li>
 * <li>No position of its own: always at the carrier's transform (planted construct, moving construct,
 *     or the caster as an aura).</li>
 * <li>Membership is swept every {@link #interval} and diffed against the previous set; the hysteresis
 *     in {@link AreaShape} stops boundary jitter from strobing.</li>
 * </ul>
 */
public final class AreaDefinition
{
    private final String name;
    private final int id;

    private final byte shape;

    /** Resolved in the spawner's context. */
    private final Value radius;

    /** Half-height for a box or cylinder. */
    @Nullable
    private final Value height;

    /** Seconds between sweeps, resolved at attach. */
    private final Value interval;

    /** Whether the carrier (or its construct's owner) counts as an occupant. Default off. */
    private final boolean includeOwner;

    /** Null takes everyone. */
    @Nullable
    private final Predicate require;

    /** {@code Target} is the entrant. */
    private final ActionList onEnter;

    /** Also runs on every occupant when the area ends. */
    private final ActionList onLeave;

    /** Every sweep, on everyone still inside. */
    private final ActionList onStay;

    public AreaDefinition(String name, int id, byte shape, Value radius, @Nullable Value height,
                          Value interval, boolean includeOwner, @Nullable Predicate require,
                          ActionList onEnter, ActionList onLeave, ActionList onStay)
    {
        this.name = name;
        this.id = id;
        this.shape = shape;
        this.radius = radius;
        this.height = height;
        this.interval = interval;
        this.includeOwner = includeOwner;
        this.require = require;
        this.onEnter = onEnter != null ? onEnter : ActionList.EMPTY;
        this.onLeave = onLeave != null ? onLeave : ActionList.EMPTY;
        this.onStay = onStay != null ? onStay : ActionList.EMPTY;
    }

    public String name() {
        return this.name;
    }

    public int id() {
        return this.id;
    }

    public byte shape() {
        return this.shape;
    }

    public Value radius() {
        return this.radius;
    }

    @Nullable
    public Value height() {
        return this.height;
    }

    public Value interval() {
        return this.interval;
    }

    public boolean includeOwner() {
        return this.includeOwner;
    }

    @Nullable
    public Predicate require() {
        return this.require;
    }

    public ActionList onEnter() {
        return this.onEnter;
    }

    public ActionList onLeave() {
        return this.onLeave;
    }

    public ActionList onStay() {
        return this.onStay;
    }

    @Override
    public String toString() {
        return "AreaDefinition{" + this.name + ", " + AreaShape.nameOf(this.shape) + "}";
    }
}
