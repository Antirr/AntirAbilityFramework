package me.antir.abilityframework.builtin.ability7.runtime;

import javax.annotation.Nullable;

/**
 * Why a cast or an owned entity ended (D9, D11). Grouped: {@link #isSuccess()} or cancel.
 */
public enum EndReason
{
    // cast, success
    Released(true),
    Completed(true),
    // cast, cancel
    Fizzled(false),
    Cancelled(false),
    Interrupted(false),
    Damaged(false),
    Swapped(false),
    Died(false),
    OwnerLost(false),
    ServerFail(false),
    Replaced(false),
    ChainLost(false),
    // cast or owned entity: the whole cast was ended from outside (the Dispel op)
    Dispelled(false),
    // owned entity
    Expired(true),
    Killed(false),
    Despawned(false),
    Depleted(false),
    Recalled(false);

    public static final int COUNT = values().length;
    private static final EndReason[] VALUES = values();

    private final boolean success;

    EndReason(boolean success) {
        this.success = success;
    }

    public boolean isSuccess() {
        return success;
    }

    public static EndReason of(int ordinal) {
        return VALUES[ordinal];
    }

    @Nullable
    public static EndReason byName(String name)
    {
        for (EndReason r : VALUES)
        {
            if (r.name().equalsIgnoreCase(name)) return r;
        }
        return null;
    }
}
