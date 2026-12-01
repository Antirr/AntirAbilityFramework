package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

/**
 * A projectile's catch hook, asked before anything freezes it so it is caught once even when the shell,
 * the impact hook and the damage filter all see it in the same tick.
 */
interface Claimable
{
    /** True the first time only: the caller gets to freeze it. */
    boolean claim();

    /** Whether something already froze it. */
    boolean claimed();
}
