package me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;

/**
 * Actions run when the reservoir value crosses a mark in a given direction. Edge-triggered: fires once
 * per crossing, not every tick below the mark. A block, since it runs on {@code Program.EMPTY}.
 */
public final class Threshold
{
    public static final Threshold[] EMPTY_ARRAY = new Threshold[0];

    private final float at;
    private final boolean falling;
    private final ActionList actions;

    public Threshold(float at, boolean falling, ActionList actions)
    {
        this.at = at;
        this.falling = falling;
        this.actions = actions != null ? actions : ActionList.EMPTY;
    }

    public float at() {
        return this.at;
    }

    /** True (default) fires on the way down, false on the way up. */
    public boolean falling() {
        return this.falling;
    }

    public ActionList actions() {
        return this.actions;
    }

    public boolean crossed(float was, float now)
    {
        if (Float.isNaN(was)) return false;
        return this.falling ? was > this.at && now <= this.at : was < this.at && now >= this.at;
    }
}
