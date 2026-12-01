package me.antir.abilityframework.builtin.ability7.core.progression;

/**
 * The moments play pays experience at, keyed under {@code Progression.Experience}:
 *
 * <ul>
 *     <li>{@code Activate}: a move of the ability went off.</li>
 *     <li>{@code Dealt}: the ability's damage landed ({@code Hit.Amount} is the damage done).</li>
 *     <li>{@code Killed}: the ability's damage killed something.</li>
 *     <li>{@code Damaged}: the owner took a hit, from anything ({@code Hit.Amount}). Every learned ability with this tap earns.</li>
 *     <li>{@code Witnessed}: the owner was on the receiving end of this same ability from someone else.</li>
 * </ul>
 *
 * Anything else (a heal landing, a mode ticking) is a {@code GrantXp} op in the hook where it happens.
 */
public final class XpKinds
{
    public static final int ACTIVATE = 0;
    public static final int DEALT = 1;
    public static final int KILLED = 2;
    public static final int DAMAGED = 3;
    public static final int WITNESSED = 4;
    public static final int COUNT = 5;

    private static final String[] NAMES = { "Activate", "Dealt", "Killed", "Damaged", "Witnessed" };

    private XpKinds() {}

    public static String name(int kind) {
        return NAMES[kind];
    }

    /** @return the kind, or -1 */
    public static int of(String name)
    {
        for (int i = 0; i < NAMES.length; i++)
        {
            if (NAMES[i].equals(name)) return i;
        }
        return -1;
    }

    public static String names() {
        return String.join(", ", NAMES);
    }
}
