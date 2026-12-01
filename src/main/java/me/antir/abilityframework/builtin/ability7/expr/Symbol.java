package me.antir.abilityframework.builtin.ability7.expr;

/**
 * A name resolved at compile time to where its value lives. The VM never sees a string: a load is a
 * switch on {@link #kind} in the environment, then an array read.
 *
 * @param kind    one of the {@code K_*} constants, or an extension term's kind
 * @param subject one of the {@code S_*} constants
 * @param index   slot within the kind (param slot, var slot, stat index, config slot, ...)
 * @param arg     a second operand where the kind needs one (a group id, an ability index, ...)
 */
public record Symbol(int kind, int subject, int index, int arg, DepClass dep, String name)
{
    // ---- subjects ----
    public static final int S_SELF = 0;
    public static final int S_OWNER = 1;
    public static final int S_TARGET = 2;
    public static final int S_CASTER = 3;

    // ---- kinds ----
    /** A baked param of the running ability instance or owned entity. */
    public static final int K_PARAM = 1;
    /** A var of the running ability instance or owned entity. */
    public static final int K_VAR = 2;
    public static final int K_LEVEL = 3;
    /** {@code Level(Other_Ability)}: index = ability asset index. */
    public static final int K_LEVEL_OF = 4;
    public static final int K_CHARGE = 5;
    public static final int K_CHARGE_TIME = 6;
    public static final int K_CHARGE_PROGRESS = 7;
    public static final int K_CHARGE_RATIO = 8;
    /** A stat's current value; index = engine stat index. */
    public static final int K_STAT = 9;
    public static final int K_STAT_MAX = 10;
    /** A server config value; index = config slot. */
    public static final int K_CONFIG = 11;
    /** {@code GroupCount(X)}: index = interned group id. */
    public static final int K_GROUP_COUNT = 12;
    /** An owned entity's state index. */
    public static final int K_STATE = 13;
    /** {@code Status(X)}: stacks of a status; index = interned status id. */
    public static final int K_STATUS = 14;
    /** Movement flags; index = one of the {@code M_*} constants. */
    public static final int K_MOVEMENT = 15;
    /** Relation of the current target to the caster; index = one of the {@code R_*} constants. */
    public static final int K_RELATION = 16;
    /** Seconds since the cast or entity began. */
    public static final int K_AGE = 17;
    /** Modifier stacks, only inside a modifier's own formulas. */
    public static final int K_STACKS = 18;
    /** Distance from self to the current target. */
    public static final int K_DISTANCE = 19;
    /** {@code Active(Move)}: 1 while that move of the running ability is charging or active; index = interned move name. */
    public static final int K_ACTIVE = 20;
    /** {@code AirTime}: seconds since the subject last stood on ground (0 while it does). */
    public static final int K_AIR_TIME = 21;
    /** {@code Random}: a fresh draw in [0, 1) from the run's seeded generator, each time it is read. */
    public static final int K_RANDOM = 22;
    /** {@code Found}: how many targets the running block holds (after its last Select). */
    public static final int K_FOUND = 23;
    /**
     * {@code Cooling(X)}: how many moves in scope are locked by a cooldown or a drained pool.
     * {@code arg} picks the scope: {@link #COOLING_LABEL} (index = label bit), {@link #COOLING_ABILITY}
     * (index = ability asset index) or {@link #COOLING_OTHERS} (every learned ability but this one).
     */
    public static final int K_COOLING = 24;
    /** {@code Effect(X)}: 1 while the subject has native entity effect X; index = effect index. */
    public static final int K_EFFECT = 25;
    /** {@code Hit.Amount} and friends, inside a defence's hooks; index = one of the {@code HIT_*} constants. */
    public static final int K_HIT = 26;
    /** {@code Chain}: which step of the move's {@code Chain} this release ran (0-based; 0 when it has none). */
    public static final int K_CHAIN = 27;
    /** {@code PosX}, {@code PosY}, {@code PosZ}: the subject's feet in world blocks; index = axis (0 x, 1 y, 2 z). */
    public static final int K_POSITION = 28;
    /** {@code Focused}: 1 while the running ability is the one the keys are focused on (FocusKeys). */
    public static final int K_FOCUSED = 29;
    /** Extension terms start here; {@code index} is the term's own slot. */
    public static final int K_TERM_BASE = 64;

    public static final int M_AIRBORNE = 0;
    public static final int M_SNEAKING = 1;
    public static final int M_RUNNING = 2;
    public static final int M_JUMPING = 3;
    public static final int M_SWIMMING = 4;
    public static final int M_FLYING = 5;
    public static final int M_GLIDING = 6;
    public static final int M_GROUNDED = 7;

    public static final int R_HOSTILE = 0;
    public static final int R_FRIENDLY = 1;
    public static final int R_PLAYER = 2;
    public static final int R_NPC = 3;
    public static final int R_SELF = 4;
    public static final int R_OWNER = 5;
    public static final int R_OWNED = 6;
    public static final int R_ALIVE = 7;

    /** What got through (or, for a deflect, what was prevented). */
    public static final int HIT_AMOUNT = 0;
    /** What the defence stopped. */
    public static final int HIT_REMOVED = 1;
    /** A parry's read quality: 1 on the opening tick, 0 at close. */
    public static final int HIT_TIMING = 2;
    /** Degrees off the defender's facing the hit came from. */
    public static final int HIT_ANGLE = 3;
    public static final int HIT_COUNT = 4;

    public static final int COOLING_LABEL = 0;
    public static final int COOLING_ABILITY = 1;
    public static final int COOLING_OTHERS = 2;

    public Symbol withSubject(int newSubject) {
        return new Symbol(kind, newSubject, index, arg, newSubject == S_TARGET ? dep.max(DepClass.TARGET) : dep, name);
    }

    public static String subjectName(int subject)
    {
        return switch (subject)
        {
            case S_OWNER -> "Owner";
            case S_TARGET -> "Target";
            case S_CASTER -> "Caster";
            default -> "Self";
        };
    }
}
