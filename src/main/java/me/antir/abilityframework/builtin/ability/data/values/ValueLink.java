package me.antir.abilityframework.builtin.ability.data.values;

/**
 * What the value layer needs from its linker: a load-time error sink and move-name resolution. Kept
 * as an interface so the value layer does not depend on the compiler.
 */
public interface ValueLink
{
    void error(String message);

    /** The declaration index of a move on an ability, or negative when there is no such move. */
    int moveIndex(String abilityId, String moveName);
}
