package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Raises or drops a guard — the ability-side half of the native {@code Wielding} interaction.
 * {@code Guard} writes a {@link GuardState} onto the subject; {@code EndGuard} strips it. Both
 * verbs share this class the way {@code SetMoveSlot}/{@code ResetMoveSlot} do, because the drop
 * takes none of the raise's parameters.
 *
 * <p>Authored on a {@code Duration: 0} channel, one in {@code OnStart} and one in {@code OnEnd},
 * so the guard lives exactly as long as the hold. {@code OnEnd} is the correct home for the drop:
 * it runs when the channel stops for ANY reason — release, completion, or interrupt — whereas the
 * post-channel payload only runs on clean completion and would strand the guard on an interrupt.
 *
 * <p>JSON:
 * <pre>{@code
 * {"Type": "Guard", "ConeDegrees": 90, "ParrySeconds": 0.35,
 *  "DamageMultiplier": 0.5, "ParryDamageMultiplier": 0.0, "ReflectPercent": 0.15,
 *  "StaminaPerHit": 6, "OnParry": "Guard_Parried"}
 * {"Type": "EndGuard"}
 * }</pre>
 *
 * <p><b>Two dials, two owners.</b> Everything here is the STANCE — what this guard is, authored once.
 * What varies per FIGHTER belongs elsewhere: the parry window takes an attribute-driven
 * {@code ParryBonusSeconds} (resolved at raise time), and what the sustained block is worth for a
 * particular defender is a host mod's business through {@link GuardModifier}. Keeping those out of the
 * stance is what lets one {@code Combat_Block}-style ability serve a novice and a master without
 * being authored twice.
 */
public class GuardAction implements Action
{
    public static final BuilderCodec<GuardAction> CODEC = BuilderCodec.builder(GuardAction.class, GuardAction::new)
        .append(new KeyedCodec<>("ConeDegrees", ScaledFloat.CODEC), (a, v) -> a.coneDegrees = v, a -> a.coneDegrees)
        .documentation("Half-angle of the guarded arc in degrees. 90 (default) = the front hemisphere, matching the "
            + "native AngledWielding Angle 0 / AngleDistance 90; 180 = omnidirectional.").add()
        .append(new KeyedCodec<>("ParrySeconds", ScaledFloat.CODEC), (a, v) -> a.parrySeconds = v, a -> a.parrySeconds)
        .documentation("Length of the opening parry window, from the moment the guard is raised. "
            + "0 = no parry, plain blocking only. One raise buys one parry.").add()
        .append(new KeyedCodec<>("ParryBonusSeconds", ScaledFloat.CODEC), (a, v) -> a.parryBonusSeconds = v, a -> a.parryBonusSeconds)
        .documentation("Extra parry window ADDED to ParrySeconds, evaluated per raise rather than baked per level — "
            + "so it is where an attribute-driven window goes, while ParrySeconds stays the ability's own level curve. "
            + "Any calculator works:\n"
            + "  \"ParryBonusSeconds\": {\"Type\": \"Sum\", \"Of\": [\n"
            + "     {\"Type\": \"Attribute\", \"Attribute\": \"Speed\", \"Subject\": \"Caster\", \"Scale\": 0.008},\n"
            + "     {\"Type\": \"Attribute\", \"Attribute\": \"Reflexes\", \"Subject\": \"Caster\", \"Scale\": 0.014}]}\n"
            + "Bound it with MaxParrySeconds: an unbounded attribute would otherwise buy an unbounded window.").add()
        .append(new KeyedCodec<>("MaxParrySeconds", ScaledFloat.CODEC), (a, v) -> a.maxParrySeconds = v, a -> a.maxParrySeconds)
        .documentation("Ceiling on the total parry window after ParryBonusSeconds is added. 0 (default) = no ceiling.").add()
        .append(new KeyedCodec<>("SpamDecay", ScaledFloat.CODEC), (a, v) -> a.spamDecay = v, a -> a.spamDecay)
        .documentation("Fraction of the parry window kept per CONSECUTIVE re-raise (0.6 = each mashed guard reads at "
            + "60% of the last). 1 (default) disables the mechanic. This is what a guard has instead of a re-raise "
            + "cooldown: mashing still raises the guard exactly when asked, it is just progressively worse at reading, "
            + "so panicking costs the parry rather than dropping the input. See GuardRhythm.").add()
        .append(new KeyedCodec<>("SpamFloor", ScaledFloat.CODEC), (a, v) -> a.spamFloor = v, a -> a.spamFloor)
        .documentation("Smallest fraction the decay can reach, so a mashed guard keeps a sliver of a window rather "
            + "than none at all (default 0.15).").add()
        .append(new KeyedCodec<>("SpamRecoverSeconds", ScaledFloat.CODEC), (a, v) -> a.spamRecoverSeconds = v, a -> a.spamRecoverSeconds)
        .documentation("Quiet time between raises that clears the spam counter (default 1.5s). The counter clears by "
            + "RESTING rather than by a timer running out, so the way back to a full window is to stop mashing.").add()
        .append(new KeyedCodec<>("ParryOffAxisPenalty", ScaledFloat.CODEC), (a, v) -> a.parryOffAxisPenalty = v, a -> a.parryOffAxisPenalty)
        .documentation("How much of the parry window a strike arriving from the defender's SIDE loses, evaluated at "
            + "hit time (0 = default, direction does not matter; 1 = a dead-side strike cannot be parried). The BLOCK is "
            + "unaffected — a guard held sideways still absorbs, it just cannot read — which is what makes turning to "
            + "face the attack the skill and leaves blocking as the fallback for when you did not.").add()
        .append(new KeyedCodec<>("ParryOffAxisFloor", ScaledFloat.CODEC), (a, v) -> a.parryOffAxisFloor = v, a -> a.parryOffAxisFloor)
        .documentation("Smallest fraction of the window an off-axis strike can leave, so a steep angle is very hard "
            + "rather than exactly impossible. Default 0.").add()
        .append(new KeyedCodec<>("DamageMultiplier", ScaledFloat.CODEC), (a, v) -> a.damageMultiplier = v, a -> a.damageMultiplier)
        .documentation("Incoming-damage multiplier for a sustained block. Default 0.5 (halved); 0 fully negates.").add()
        .append(new KeyedCodec<>("ParryDamageMultiplier", ScaledFloat.CODEC), (a, v) -> a.parryDamageMultiplier = v, a -> a.parryDamageMultiplier)
        .documentation("Incoming-damage multiplier for a hit caught in the parry window. Default 0 (fully negated).").add()
        .append(new KeyedCodec<>("ReflectPercent", ScaledFloat.CODEC), (a, v) -> a.reflectPercent = v, a -> a.reflectPercent)
        .documentation("Fraction of the ORIGINAL hit returned to the attacker on a parry. 0 (default) disables it. "
            + "Reflected damage is never itself guardable, so two parrying defenders cannot ping-pong.").add()
        .append(new KeyedCodec<>("StaminaPerHit", ScaledFloat.CODEC), (a, v) -> a.staminaPerHit = v, a -> a.staminaPerHit)
        .documentation("Stamina drained per BLOCKED hit (parries are free, as in the native guard). A hit the "
            + "defender cannot pay for lands unreduced and breaks the guard. 0 = free blocking.").add()
        .append(new KeyedCodec<>("MaxSeconds", ScaledFloat.CODEC), (a, v) -> a.maxSeconds = v, a -> a.maxSeconds)
        .documentation("Safety expiry in seconds; the guard stops applying after this even if OnEnd never ran. "
            + "0 = no cap (rely on OnEnd). Default 60.").add()
        .append(new KeyedCodec<>("BlockSound", Codec.STRING), (a, v) -> a.blockSound = str(v), a -> a.blockSound)
        .documentation("Sound event played at the defender on a blocked hit (the native BlockedEffects).").add()
        .append(new KeyedCodec<>("BlockParticle", Codec.STRING), (a, v) -> a.blockParticle = str(v), a -> a.blockParticle).add()
        .append(new KeyedCodec<>("ParrySound", Codec.STRING), (a, v) -> a.parrySound = str(v), a -> a.parrySound).add()
        .append(new KeyedCodec<>("ParryParticle", Codec.STRING), (a, v) -> a.parryParticle = str(v), a -> a.parryParticle).add()
        .append(new KeyedCodec<>("BreakSound", Codec.STRING), (a, v) -> a.breakSound = str(v), a -> a.breakSound).add()
        .append(new KeyedCodec<>("OnBlock", Codec.STRING), (a, v) -> a.blockSignal = str(v), a -> a.blockSignal)
        .documentation("Signal fired at the defender on a blocked hit, seeded with the ATTACKER as the target — "
            + "react to it with an OnSignal move.").add()
        .append(new KeyedCodec<>("OnParry", Codec.STRING), (a, v) -> a.parrySignal = str(v), a -> a.parrySignal)
        .documentation("Signal fired at the defender on a successful parry, seeded with the attacker. This is where "
            + "counters, staggers and rewards are authored.").add()
        .append(new KeyedCodec<>("OnBreak", Codec.STRING), (a, v) -> a.breakSignal = str(v), a -> a.breakSignal)
        .documentation("Signal fired at the defender when a hit breaks the guard (stamina ran dry).").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    public static final BuilderCodec<GuardAction> END_CODEC = BuilderCodec.builder(GuardAction.class, GuardAction::end)
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    private static String str(String value) {
        return value != null ? value : "";
    }

    private boolean raise = true;
    private ScaledFloat coneDegrees = ScaledFloat.of(90.0f);
    private ScaledFloat parrySeconds = ScaledFloat.of(0.0f);
    private ScaledFloat parryBonusSeconds = ScaledFloat.of(0.0f);
    private ScaledFloat maxParrySeconds = ScaledFloat.of(0.0f);
    private ScaledFloat parryOffAxisPenalty = ScaledFloat.of(0.0f);
    private ScaledFloat parryOffAxisFloor = ScaledFloat.of(0.0f);
    private ScaledFloat spamDecay = ScaledFloat.of(1.0f);
    private ScaledFloat spamFloor = ScaledFloat.of(0.15f);
    private ScaledFloat spamRecoverSeconds = ScaledFloat.of(1.5f);
    private ScaledFloat damageMultiplier = ScaledFloat.of(0.5f);
    private ScaledFloat parryDamageMultiplier = ScaledFloat.of(0.0f);
    private ScaledFloat reflectPercent = ScaledFloat.of(0.0f);
    private ScaledFloat staminaPerHit = ScaledFloat.of(0.0f);
    private ScaledFloat maxSeconds = ScaledFloat.of(60.0f);
    private String blockSound = "";
    private String blockParticle = "";
    private String parrySound = "";
    private String parryParticle = "";
    private String breakSound = "";
    private String blockSignal = "";
    private String parrySignal = "";
    private String breakSignal = "";
    private Anchor target = Anchor.Self;

    public GuardAction() {}

    private static GuardAction end()
    {
        GuardAction action = new GuardAction();
        action.raise = false;
        return action;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (!raise) return;

        coneDegrees.resolve(ctx, "ConeDegrees");
        coneDegrees.validateRange(ctx, "ConeDegrees", 0.0f, 180.0f);
        parrySeconds.resolve(ctx, "ParrySeconds");
        parrySeconds.validateRange(ctx, "ParrySeconds", 0.0f, 60.0f);
        parryBonusSeconds.resolve(ctx, "ParryBonusSeconds");
        maxParrySeconds.resolve(ctx, "MaxParrySeconds");
        parryOffAxisPenalty.resolve(ctx, "ParryOffAxisPenalty");
        parryOffAxisPenalty.validateRange(ctx, "ParryOffAxisPenalty", 0.0f, 1.0f);
        parryOffAxisFloor.resolve(ctx, "ParryOffAxisFloor");
        parryOffAxisFloor.validateRange(ctx, "ParryOffAxisFloor", 0.0f, 1.0f);
        spamDecay.resolve(ctx, "SpamDecay");
        spamDecay.validateRange(ctx, "SpamDecay", 0.0f, 1.0f);
        spamFloor.resolve(ctx, "SpamFloor");
        spamFloor.validateRange(ctx, "SpamFloor", 0.0f, 1.0f);
        spamRecoverSeconds.resolve(ctx, "SpamRecoverSeconds");
        spamRecoverSeconds.validateRange(ctx, "SpamRecoverSeconds", 0.0f, 60.0f);
        damageMultiplier.resolve(ctx, "DamageMultiplier");
        damageMultiplier.validateRange(ctx, "DamageMultiplier", 0.0f, 1.0f);
        parryDamageMultiplier.resolve(ctx, "ParryDamageMultiplier");
        parryDamageMultiplier.validateRange(ctx, "ParryDamageMultiplier", 0.0f, 1.0f);
        reflectPercent.resolve(ctx, "ReflectPercent");
        reflectPercent.validateRange(ctx, "ReflectPercent", 0.0f, 10.0f);
        staminaPerHit.resolve(ctx, "StaminaPerHit");
        staminaPerHit.validateRange(ctx, "StaminaPerHit", 0.0f, Float.MAX_VALUE);
        maxSeconds.resolve(ctx, "MaxSeconds");
        maxSeconds.validateRange(ctx, "MaxSeconds", 0.0f, 3600.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster);
            case Self -> apply(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> subject)
    {
        if (subject == null || !subject.isValid()) return;

        if (!raise)
        {
            ctx.commandBuffer.tryRemoveComponent(subject, GuardState.getComponentType());
            return;
        }

        long tick = ctx.tick();
        // ensureComponent, never getComponent+addComponent: a second writer in the same tick
        // would otherwise double-add and kill the world thread.
        GuardState guard = ctx.ensureComponent(subject, GuardState.getComponentType());
        guard.startTick = tick;
        guard.parryUsed = false;

        // The window is the ability's own level curve PLUS whatever the host's attributes are worth,
        // capped. Resolved at RAISE time, which is the only moment that matters: a guard's window is
        // decided when you put your arms up, not when the hit arrives.
        float window = ctx.scaled(parrySeconds) + Math.max(0f, ctx.scaled(parryBonusSeconds));
        float ceiling = ctx.scaled(maxParrySeconds);
        if (ceiling > 0f) window = Math.min(window, ceiling);

        // ...and then shortened by how hard this guard is being MASHED. Applied after the cap so the
        // decay bites into the window the fighter actually earned, not into an uncapped one.
        float decay = ctx.scaled(spamDecay);
        if (decay < 1f)
        {
            float scale = GuardRhythm.onRaise(ctx.store, ctx.commandBuffer, subject, tick, ctx.tps(),
                ctx.scaled(spamRecoverSeconds), decay, ctx.scaled(spamFloor));
            window *= scale;
            guard.spamStep = GuardRhythm.step(ctx.commandBuffer, subject);
        }

        int parryTicks = ctx.secondsToTicks(window);
        // A zero-length window must not answer the raise tick itself, hence the -1.
        guard.parryEndTick = parryTicks > 0 ? tick + parryTicks - 1 : tick - 1;

        float cap = ctx.scaled(maxSeconds);
        guard.expireTick = cap > 0f ? tick + ctx.secondsToTicks(cap) : 0L;

        guard.coneHalfAngleDeg = ctx.scaled(coneDegrees);
        guard.parryOffAxisPenalty = ctx.scaled(parryOffAxisPenalty);
        guard.parryOffAxisFloor = ctx.scaled(parryOffAxisFloor);
        guard.damageMultiplier = ctx.scaled(damageMultiplier);
        guard.parryDamageMultiplier = ctx.scaled(parryDamageMultiplier);
        guard.reflectPercent = ctx.scaled(reflectPercent);
        guard.staminaPerHit = ctx.scaled(staminaPerHit);

        guard.blockSound = blockSound;
        guard.blockParticle = blockParticle;
        guard.parrySound = parrySound;
        guard.parryParticle = parryParticle;
        guard.breakSound = breakSound;
        guard.blockSignal = blockSignal;
        guard.parrySignal = parrySignal;
        guard.breakSignal = breakSignal;
    }
}
