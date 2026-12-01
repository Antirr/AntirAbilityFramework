package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

/**
 * When one row of a structure builds, relative to the others.
 *
 * <ul>
 * <li>{@code Stage}: rows sharing a stage build concurrently, sharing the tick budget; the next stage
 *     opens when all rows finish. Defaults to the row's index (sequential), which matters: a hollowing
 *     {@code Fill} must run after its {@code Shell}.</li>
 * <li>{@code StartAt}: fraction of the previous stage's progress at which this row may start early
 *     (default 1 = at the boundary). Per row, so one row can run ahead of its siblings.</li>
 * </ul>
 */
public record Schedule(int stage, float startAt)
{
    public static final float ON_COMPLETE = 1.0f;

    /** Default for a row that says nothing: its own index, opening at the boundary. */
    public static Schedule sequential(int index) {
        return new Schedule(index, ON_COMPLETE);
    }

    public boolean startsEarly() {
        return this.startAt < ON_COMPLETE;
    }
}
