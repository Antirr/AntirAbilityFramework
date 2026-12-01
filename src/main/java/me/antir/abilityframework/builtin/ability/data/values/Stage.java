package me.antir.abilityframework.builtin.ability.data.values;

/**
 * When a number is allowed to become concrete. A value's stage is the maximum stage of every term it
 * reads; the compiler, not the author, decides where it binds.
 *
 * <table>
 *   <caption>The lattice</caption>
 *   <tr><th>Stage</th><th>Reads</th><th>Recomputed when</th></tr>
 *   <tr><td>{@link #CONST}</td><td>nothing</td><td>asset reload</td></tr>
 *   <tr><td>{@link #LEVEL}</td><td>level, curves, params</td><td>asset reload</td></tr>
 *   <tr><td>{@link #BUILD}</td><td>talents, sockets, scoped grants</td><td>the modifier generation moves</td></tr>
 *   <tr><td>{@link #CAST}</td><td>caster stats, charge tier, pools</td><td>activation, or an override version moves</td></tr>
 *   <tr><td>{@link #TICK}</td><td>phase fraction, world tick</td><td>every pulse</td></tr>
 *   <tr><td>{@link #TARGET}</td><td>distance, missing health, marker data</td><td>every victim</td></tr>
 * </table>
 *
 * <p>{@link #CONST} through {@link #BUILD} bake to a level table and are indistinguishable at
 * runtime. This enum is the compile and registration surface only; {@link Value} precomputes its
 * dispatch into a byte and never reads it per resolve.
 */
public enum Stage
{
    CONST,
    LEVEL,
    BUILD,
    CAST,
    TICK,
    TARGET;

    public static final Stage MAX_BAKED = BUILD;

    public boolean isBaked() {
        return ordinal() <= MAX_BAKED.ordinal();
    }

    /** The later of two stages; null counts as earliest. */
    public Stage max(Stage other) {
        return other == null || ordinal() >= other.ordinal() ? this : other;
    }
}
