package me.antir.abilityframework.builtin.ability.data.constructEntity;

/** Why a construct stopped existing, which selects the {@link EndHandler}s that fire. */
public final class EndReason
{
    /** Reached its authored lifetime. */
    public static final byte EXPIRED = 0;
    /** An upkeep could not be paid. */
    public static final byte DEPLETED = 1;
    /** The owner let go. */
    public static final byte RELEASED = 2;
    /** The owner's cast was cancelled or interrupted. */
    public static final byte CANCELLED = 3;
    /** The owner died, logged out or unloaded. */
    public static final byte OWNER_LOST = 4;
    /** Something killed the construct itself. */
    public static final byte KILLED = 5;
    /** A travelling construct met a solid block. */
    public static final byte BLOCKED = 6;

    /** A travel given a destination (not a heading) reached it; possibly in open air. */
    public static final byte ARRIVED = 7;

    public static final int COUNT = 8;

    private EndReason() {}

    /** Parses an authored branch name; -1 when it names nothing. */
    public static byte parse(String name)
    {
        if (name == null) return -1;
        return switch (name)
        {
            case "Expired" -> EXPIRED;
            case "Depleted" -> DEPLETED;
            case "Released" -> RELEASED;
            case "Cancelled" -> CANCELLED;
            case "OwnerLost" -> OWNER_LOST;
            case "Killed" -> KILLED;
            case "Blocked" -> BLOCKED;
            case "Arrived" -> ARRIVED;
            default -> -1;
        };
    }
}
