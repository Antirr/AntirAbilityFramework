package me.antir.abilityframework.builtin.ability.data.keys;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.Stage;

/**
 * The keys the framework itself ships. Host projects register theirs the same way; there is no
 * privileged set. Static fields because a key id is baked into compiled programs and construct carry
 * lists. The charge keys live in {@link ChargeGroups}.
 */
public final class Keys
{
    /**
     * How strongly an end handler should pay out, published before its actions run, so one handler
     * can scale by how the thing ended ({@code "30 * $EndScale"}).
     */
    public static DataKey END_SCALE;

    /** The {@code EndReason} ordinal an end handler is running for. */
    public static DataKey END_REASON;

    /**
     * The look {@code TakeAim} last captured, as a world-axis unit vector ({@code $AimX/Y/Z}). Exists
     * because a launch delayed past its press (e.g. a tap-vs-hold settle) must not follow the live
     * {@code HeadRotation}. CAST scope; all-zero means nothing was taken and readers fall back to the
     * live look.
     */
    public static DataKey AIM_X;
    public static DataKey AIM_Y;
    public static DataKey AIM_Z;

    /**
     * Cosine of the remembered look's pitch ({@code $AimLevel}): 1 level, 0 straight up/down. Published
     * because the linear value layer cannot express {@code sqrt(AimX² + AimZ²)}. Identity 1 since it is
     * almost always a multiplier.
     */
    public static DataKey AIM_LEVEL;

    /**
     * {@link #AIM_Y} split by sign, each clamped at zero ({@code $AimUp}, {@code $AimDown}), because the
     * value layer cannot express {@code max}. Use these, not {@code $AimLevel}, to condition on lean:
     * the cosine barely moves near the horizon.
     */
    public static DataKey AIM_UP;
    public static DataKey AIM_DOWN;

    /**
     * The place {@code TakeAim} last looked at ({@code $SpotX/Y/Z}), written only when it authored a
     * {@code Spot}. Captured once so a staggered volley converges on one point instead of following
     * the crosshair. All-zero is a sentinel for "no spot taken".
     */
    public static DataKey SPOT_X;
    public static DataKey SPOT_Y;
    public static DataKey SPOT_Z;

    /**
     * Progress (0..1), elapsed and total seconds of the {@code Task} row whose body is running, written
     * before every start, completion and cancellation body so a refund can scale by work left. A
     * cancel cannot use {@code Task.<Id>.Progress}: the row is already out of the queue. These names
     * shadow the {@code Task} term family; outside a body they read 0.
     */
    public static DataKey TASK_PROGRESS;
    public static DataKey TASK_ELAPSED;
    public static DataKey TASK_SECONDS;

    private Keys() {}

    /** Registers the built-ins. Called once, from module setup, before anything compiles. */
    public static void register()
    {
        ChargeGroups.registerSentinels();
        // Read through the sentinel so the term resolves the reader's own group. The subject is
        // deliberately discarded (the only entity-scoped terms that do): "$Charge" inside a ForEach
        // must mean the caster's charge, not the candidate's. Others' charge: Construct.Charge,
        // Held.<Ref>.Charge.
        AbilityVocabulary.registerTerm("Charge", Stage.TICK,
            (ctx, target) -> ctx.read(ChargeGroups.CHARGE, null));
        AbilityVocabulary.registerTerm("ChargeLeft", Stage.TICK,
            (ctx, target) -> ctx.read(ChargeGroups.CHARGE_LEFT, null));
        AbilityVocabulary.registerTerm("ChargeStep", Stage.TICK,
            (ctx, target) -> ctx.read(ChargeGroups.CHARGE_STEP, null));

        END_SCALE = AbilityVocabulary.registerNumberKey("EndScale", DataKey.Scope.CAST, 1.0f, Stage.TICK);
        END_REASON = AbilityVocabulary.registerNumberKey("EndReason", DataKey.Scope.CAST, -1.0f, Stage.TICK);

        AIM_X = AbilityVocabulary.registerNumberKey("AimX", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        AIM_Y = AbilityVocabulary.registerNumberKey("AimY", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        AIM_Z = AbilityVocabulary.registerNumberKey("AimZ", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        AIM_LEVEL = AbilityVocabulary.registerNumberKey("AimLevel", DataKey.Scope.CAST, 1.0f, Stage.TICK);
        AIM_UP = AbilityVocabulary.registerNumberKey("AimUp", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        AIM_DOWN = AbilityVocabulary.registerNumberKey("AimDown", DataKey.Scope.CAST, 0.0f, Stage.TICK);

        SPOT_X = AbilityVocabulary.registerNumberKey("SpotX", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        SPOT_Y = AbilityVocabulary.registerNumberKey("SpotY", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        SPOT_Z = AbilityVocabulary.registerNumberKey("SpotZ", DataKey.Scope.CAST, 0.0f, Stage.TICK);

        TASK_PROGRESS = AbilityVocabulary.registerNumberKey("Task.Progress", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        TASK_ELAPSED = AbilityVocabulary.registerNumberKey("Task.Elapsed", DataKey.Scope.CAST, 0.0f, Stage.TICK);
        TASK_SECONDS = AbilityVocabulary.registerNumberKey("Task.Seconds", DataKey.Scope.CAST, 0.0f, Stage.TICK);
    }
}
