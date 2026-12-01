package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;

/**
 * Combo chains: stages compile to hint-chained {@code timeline[]} moves with their own
 * wind-up/payload/recovery (moves-runners-dispatch design 6.3); per-entity state is the
 * pressed slot's next-hint on ResolvedSlots. The next click within the window runs the
 * next stage.
 *
 * <pre>"Combo": { "WindowSeconds": 0.8, "Stages": [
 *   { "Duration": 0.15, "Execute": [...], "RecoverySeconds": 0.2 }, ... ] }</pre>
 */
public class ComboDef
{
    public static class StageDef
    {
        public static final BuilderCodec<StageDef> CODEC = BuilderCodec.builder(StageDef.class, StageDef::new)
            .append(new KeyedCodec<>("Duration", ScaledFloat.CODEC), (s, v) -> s.castSeconds = v, s -> s.castSeconds)
            .documentation("Wind-up before the stage's payload.")
            .add()
            .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (s, v) -> s.onStart = v, s -> s.onStart)
            .documentation("This stage's GATE: pure guards and IAbilityCost checks (compile-enforced), run when the "
                + "stage is pressed, before its wind-up.")
            .add()
            .append(new KeyedCodec<>("OnExecute", ActionList.CODEC), (s, v) -> s.onExecute = v, s -> s.onExecute)
            .documentation("This stage's payload.")
            .add()
            .append(new KeyedCodec<>("Execute", ActionList.CODEC), (s, v) -> s.legacyExecute = v, s -> s.legacyExecute)
            .documentation("LEGACY, being migrated out: one list whose gate/payload boundary the compiler INFERS. "
                + "Author OnStart/OnExecute instead.")
            .add()
            .append(new KeyedCodec<>("RecoverySeconds", ScaledFloat.CODEC), (s, v) -> s.recoverySeconds = v, s -> s.recoverySeconds)
            .add()
            .build();

        private ScaledFloat castSeconds = ScaledFloat.of(0.0f);
        private ActionList onStart = ActionList.EMPTY;
        private ActionList onExecute = ActionList.EMPTY;
        /** The legacy one-list form; normalized into the pair above by the compiler, then empty. */
        private ActionList legacyExecute = ActionList.EMPTY;
        private ScaledFloat recoverySeconds = ScaledFloat.of(0.0f);

        public ScaledFloat castSeconds() {
            return castSeconds;
        }

        public ActionList onStart() {
            return onStart;
        }

        public ActionList onExecute() {
            return onExecute;
        }

        public ActionList legacyExecute() {
            return legacyExecute;
        }

        /** Compiler: installs the normalized (gate, payload) pair and retires the legacy list. */
        public void setBody(ActionList onStart, ActionList onExecute)
        {
            this.onStart = onStart != null ? onStart : ActionList.EMPTY;
            this.onExecute = onExecute != null ? onExecute : ActionList.EMPTY;
            this.legacyExecute = ActionList.EMPTY;
        }

        public ScaledFloat recoverySeconds() {
            return recoverySeconds;
        }
    }

    public static final BuilderCodec<ComboDef> CODEC = BuilderCodec.builder(ComboDef.class, ComboDef::new)
        .append(new KeyedCodec<>("WindowSeconds", ScaledFloat.CODEC), (c, v) -> c.windowSeconds = v, c -> c.windowSeconds)
        .documentation("Time after a stage completes to chain the next one.")
        .add()
        .append(new KeyedCodec<>("Stages", new ArrayCodec<>(StageDef.CODEC, StageDef[]::new), true),
            (c, v) -> c.stages = v, c -> c.stages)
        .add()
        .build();

    private ScaledFloat windowSeconds = ScaledFloat.of(0.8f);
    private StageDef[] stages = new StageDef[0];

    public void link(LinkContext ctx)
    {
        ctx.push("Combo");
        windowSeconds.resolve(ctx, "WindowSeconds");
        windowSeconds.validateRange(ctx, "WindowSeconds", 0.05f, 30.0f);
        if (stages.length == 0) ctx.error("Combo needs at least one stage");
        for (int i = 0; i < stages.length; i++) {
            ctx.push("Stages[" + i + "]");
            stages[i].castSeconds.resolve(ctx, "Duration");
            stages[i].recoverySeconds.resolve(ctx, "RecoverySeconds");
            stages[i].onStart.link(ctx, "OnStart");
            stages[i].onExecute.link(ctx, "OnExecute");
            ctx.pop();
        }
        ctx.pop();
    }

    public void compile(ProgramBuilder builder)
    {
        for (StageDef stage : stages)
        {
            stage.onStart.compile(builder);
            stage.onExecute.compile(builder);
        }
    }

    public ScaledFloat windowSeconds() {
        return windowSeconds;
    }

    public StageDef[] stages() {
        return stages;
    }
}
