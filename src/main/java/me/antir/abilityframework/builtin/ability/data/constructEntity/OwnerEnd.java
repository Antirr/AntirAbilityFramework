package me.antir.abilityframework.builtin.ability.data.constructEntity;

/** What happens to a construct when the cast that spawned it ends ({@code OnOwnerEnd}). */
public final class OwnerEnd
{
    /** Removed with the cast's own end reason (Released, Cancelled, Depleted). */
    public static final byte DESPAWN = 0;
    /** Removed as {@link EndReason#EXPIRED}, so its full-life payoff still lands. */
    public static final byte EXPIRE = 1;
    /** Survives the cast (summons). */
    public static final byte KEEP = 2;

    private OwnerEnd() {}

    public static byte parse(String name)
    {
        if (name == null || name.isEmpty()) return DESPAWN;
        return switch (name)
        {
            case "Expire" -> EXPIRE;
            case "Keep" -> KEEP;
            default -> DESPAWN;
        };
    }
}
