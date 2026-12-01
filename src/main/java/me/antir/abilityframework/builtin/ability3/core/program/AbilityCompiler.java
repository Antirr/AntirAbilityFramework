package me.antir.abilityframework.builtin.ability3.core.program;

import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnTickIntervalTrigger;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChanneledAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChargeableAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;
import me.antir.abilityframework.builtin.ability3.data.asset.*;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.data.asset.*;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.modifier.ModifierSet;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.ParamValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Link + flatten (design doc 4.1). Walks the decoded asset, resolves every smart field
 * once, flattens nested action trees into one instruction array, and bakes per-level
 * numbers. All errors carry their JSON path and fail the load, not the runtime.
 *
 * <p>Action-only gate model: there is no condition/cost pre-pass — a program's guards ARE
 * the gate. The boundary is AUTHORED, not inferred: {@code OnStart} runs at activation and
 * must be side-effect-free throughout (hard-errored here, so a misplaced effect is a load
 * failure with a path and an index rather than a silently shortened gate), {@code OnExecute}
 * is the payload the timeline runs. A root {@code Chargeable}/{@code Channeled} closes the
 * gate — it declares the shape of the cast, so it is the last thing in {@code OnStart}.
 *
 * <p>The legacy one-list {@code Execute} spelling is normalized into that pair by
 * {@link #splitLegacy}, using the boundary it always inferred; both go together when the
 * content is re-authored.
 */
public final class AbilityCompiler
{
    private AbilityCompiler() {}

    /**
     * Sorts one non-binding trigger by KIND into the event/tick lists — the only place
     * the compiler distinguishes trigger kinds; a kind it doesn't know can't fire and
     * fails the load.
     */
    private static void sortTrigger(LinkContext ctx, Trigger trigger,
                                    List<EventTrigger<?>> events, List<OnTickIntervalTrigger> ticks)
    {
        if (trigger instanceof OnTickIntervalTrigger tick) ticks.add(tick);
        else if (trigger instanceof EventTrigger<?> event) events.add(event);
        else ctx.error("unsupported trigger kind (" + trigger.getClass().getSimpleName()
                + ") — extend EventTrigger, or a binding/tick door");
    }

    /** Concatenates two requirement arrays (the default state's gate = ability-level ++ that state's own). */
    private static UnlockRequirement[] joinRequirements(UnlockRequirement[] a, UnlockRequirement[] b)
    {
        if (a.length == 0) return b;
        if (b.length == 0) return a;
        UnlockRequirement[] joined = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, joined, a.length, b.length);
        return joined;
    }

    /** Returns the compiled program, or null with the errors appended to {@code errorsOut}. */
    public static AbilityProgram compile(AbilityAsset asset, List<String> errorsOut) {
        return compile(asset, errorsOut, null);
    }

    /**
     * Variant compile (design doc 4.5): {@code modifiers} re-bakes params and scales the
     * cooldown. The asset MUST be a clone — compiled programs alias the decoded objects.
     */
    public static AbilityProgram compile(AbilityAsset asset, List<String> errorsOut, ModifierSet modifiers)
    {
        LinkContext ctx = new LinkContext(asset.getId(), asset.getMaxLevel(), modifiers);
        // The whole pass runs with the ctx installed (LinkResolve): deferred action decode
        // can trigger anywhere a pending list is first read (root scans, sideEffectFree
        // probes into nested blocks), and @Param field codecs need the ctx right there.
        LinkContext previous = LinkResolve.swap(ctx);
        try
        {
            return compileLinked(asset, errorsOut, modifiers, ctx);
        }
        finally
        {
            LinkResolve.swap(previous);
        }
    }

    private static AbilityProgram compileLinked(AbilityAsset asset, List<String> errorsOut, ModifierSet modifiers, LinkContext ctx)
    {
        // Actions with an ability-level fallback (SpawnBarrier's top-level "Barrier") validate
        // the full chain at link through this hint.
        ctx.defineHint("Barrier", asset.barrierId());

        // Params bake first so "@Name" references resolve everywhere else. A string-form
        // param is stored raw (used as text / an asset id, or parsed lazily as a formula);
        // a numeric one bakes to a per-level float[] now.
        for (Map.Entry<String, ParamValue> entry : asset.params().entrySet())
        {
            ParamValue pv = entry.getValue();
            if (pv.isString())
            {
                ctx.defineStringParam(entry.getKey(), pv.string());
                continue;
            }
            ScaledFloat numeric = pv.numeric();
            ctx.push("Params");
            numeric.resolve(ctx, entry.getKey());
            ctx.pop();
            float[] baked = new float[ctx.maxLevel()];
            for (int level = 1; level <= ctx.maxLevel(); level++)
                baked[level - 1] = numeric.get(level);

            ctx.defineParam(entry.getKey(), baked);
        }

        // Ability-level unlock requirements gate slottability/usability (the default state),
        // not the cast — linked here so their asset ids intern. Merged into stateUnlock[0] below.
        UnlockRequirement[] abilityUnlock = asset.unlock();
        ctx.push("Unlock");
        for (int i = 0; i < abilityUnlock.length; i++)
        {
            ctx.push("[" + i + "]");
            abilityUnlock[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();

        CooldownDef cooldown = asset.cooldown();
        ScaledFloat cooldownSeconds;
        if (cooldown != null)
        {
            cooldown.link(ctx);
            cooldownSeconds = cooldown.seconds();
        }
        else
        {
            cooldownSeconds = ScaledFloat.of(0.0f);
            cooldownSeconds.resolve(ctx, "Cooldown");
        }
        if (modifiers != null && modifiers.cooldownScale() != 1.0f)
            cooldownSeconds.scaleBaked(modifiers.cooldownScale());

        ChargeBankDef chargeBank = asset.chargeBank();
        if (chargeBank != null) chargeBank.link(ctx);

        // Flat timeline keys (the old Phases.Cast/Recovery): plain numbers on the asset.
        ScaledFloat windupSeconds = asset.windupSeconds();
        if (windupSeconds != null)
        {
            windupSeconds.resolve(ctx, "WindupSeconds");
            windupSeconds.validateRange(ctx, "WindupSeconds", 0.0f, Float.MAX_VALUE);
        }
        asset.onWindupStart().link(ctx, "OnWindupStart");
        if (asset.buffer() != null) asset.buffer().link(ctx, "Buffer");
        ScaledFloat recoverySeconds = asset.recoverySeconds();
        if (recoverySeconds != null)
        {
            recoverySeconds.resolve(ctx, "RecoverySeconds");
            recoverySeconds.validateRange(ctx, "RecoverySeconds", 0.0f, Float.MAX_VALUE);
        }

        // Lifecycle hooks: plain blocks run by AbilityHooks, outside any timeline — no gate
        // split and no commit marker, so nothing to scan or validate beyond the link itself.
        asset.onLearn().link(ctx, "OnLearn");
        asset.onUnlearn().link(ctx, "OnUnlearn");

        // Ability-level triggers link, then sort by KIND (never by concrete class): binding
        // doors are move-only, tick doors get their own array, event doors the other.
        Trigger[] triggers = asset.triggers();
        java.util.List<EventTrigger<?>> abilityEvents = new java.util.ArrayList<>(triggers.length);
        java.util.List<OnTickIntervalTrigger> abilityTicks = new java.util.ArrayList<>(0);
        ctx.push("Triggers");
        for (int i = 0; i < triggers.length; i++)
        {
            ctx.push("[" + i + "]");
            triggers[i].linkAll(ctx);
            if (triggers[i].moveOnly())
                ctx.error(triggers[i].getClass().getSimpleName()
                    + " belongs on a move (its \"Triggers\"), not the ability's top-level \"Triggers\"");
            else
                sortTrigger(ctx, triggers[i], abilityEvents, abilityTicks);
            ctx.pop();
        }
        ctx.pop();
        boolean passive = asset.activation() == AbilityAsset.Activation.Passive;
        if (passive && triggers.length == 0) ctx.error("Passive abilities need at least one trigger");

        ctx.push("States");
        for (Map.Entry<String, StateDef> entry : asset.states().entrySet())
        {
            StateDef def = entry.getValue();
            Body stateBody = body(ctx, def.onStart(), def.onExecute(), def.legacyExecute(), entry.getKey());
            def.setBody(stateBody.onStart(), stateBody.onExecute());
            def.link(ctx, entry.getKey());
        }
        ctx.pop();

        // THE dispatch-order move list, flattened once and used by both the link pass below and
        // the compile pass further down so the two can never disagree about order or membership.
        //
        // A move's STATES come from its own "States" key when it declares one, else from where it
        // was declared — nested under a state means that state, top level means SHARED (live in
        // every state). Placement is therefore just the common spelling, not the mechanism, which
        // is what lets a modifier inject into one stance through the ordinary top-level AddMoves.
        //
        // Order is grouped by state (declaration order) and then the shared ones, and WITHIN a
        // state the keyed top-level moves come before that state's nested ones. That order IS the
        // specialisation rule: bind dispatch takes the first candidate whose slot, variants and
        // state all match, so an injected move pre-empts the base move sharing its bind, and a
        // state's move pre-empts a shared one and falls through to it when the state binds nothing
        // there. An asset with no states at all keeps its moves in declaration order, unshifted.
        List<String> stateNames = new ArrayList<>(asset.states().keySet());
        List<ScopedMove> allMoves = new ArrayList<>(asset.moves().size());
        boolean hasStateMoves = false;

        // Resolved ONCE per top-level move, ahead of the grouping loop that reads it |states|+1
        // times — an unknown state name is reported here, so a typo is one error and not one per
        // state the ability happens to declare.
        Map<String, Integer> sharedMasks = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, MoveDef> entry : asset.moves().entrySet())
            sharedMasks.put(entry.getKey(), declaredMask(ctx, entry.getKey(), entry.getValue(), stateNames));

        for (int i = 0; i < stateNames.size(); i++)
        {
            String stateName = stateNames.get(i);
            int ownBit = 1 << i;
            // Keyed top-level moves first (injection lands at the front of that map), then nested.
            for (Map.Entry<String, MoveDef> entry : asset.moves().entrySet())
            {
                int mask = sharedMasks.get(entry.getKey());
                if (mask == 0 || (mask & ownBit) == 0) continue;
                if (firstBit(mask) != i) continue; // placed with its FIRST state; listed once only
                allMoves.add(new ScopedMove(entry.getKey(), entry.getValue(), mask, stateName));
                hasStateMoves = true;
            }
            for (Map.Entry<String, MoveDef> entry : asset.states().get(stateName).moves().entrySet())
            {
                // A nested move may still widen itself with an explicit States key; absent one it
                // simply belongs to the state it sits in.
                int declared = declaredMask(ctx, entry.getKey(), entry.getValue(), stateNames);
                int mask = declared != 0 ? declared : ownBit;
                if (firstBit(mask) != i) continue;
                allMoves.add(new ScopedMove(entry.getKey(), entry.getValue(), mask, stateName));
                hasStateMoves = true;
            }
        }
        for (Map.Entry<String, MoveDef> entry : asset.moves().entrySet())
            if (sharedMasks.get(entry.getKey()) == 0)
                allMoves.add(new ScopedMove(entry.getKey(), entry.getValue(), 0, ""));

        // Move NAMES address a move from outside (SetMoveSlot, combo chains, RunToolMove), so the
        // name must identify ONE move wherever it is dispatchable. Two stances may each own a
        // "Stance" because their masks are disjoint; a shared move (mask 0) overlaps everything.
        for (int i = 0; i < allMoves.size(); i++)
        {
            for (int j = i + 1; j < allMoves.size(); j++)
            {
                ScopedMove a = allMoves.get(i), b = allMoves.get(j);
                if (!a.name.equalsIgnoreCase(b.name)) continue;
                if (a.stateMask != 0 && b.stateMask != 0 && (a.stateMask & b.stateMask) == 0) continue;
                ctx.error("two moves named \"" + a.name + "\" are dispatchable in the same state ("
                    + describeScope(a, stateNames) + " and " + describeScope(b, stateNames) + "); rename one");
            }
        }

        ctx.push("Moves");
        for (ScopedMove scoped : allMoves)
        {
            // Root Chargeables/Channeleds hoist BEFORE link (an unhoisted one is mis-nested
            // and errors there); the gate they close must be pure.
            MoveDef def = scoped.def;
            Body moveBody = body(ctx, def.onStart(), def.onExecute(), def.legacyExecute(), scoped.name);
            def.setBody(moveBody.onStart(), moveBody.onExecute());
            def.link(ctx, scoped.name);
        }
        ctx.pop();
        // State AND move unlock flags pack into one int on AbilityStates (32 bits):
        // state bits first (the base/ability gate always owns bit 0), move bits after.
        // State-scoped moves each carry their OWN bit exactly like a top-level one — living
        // under a state changes when a move dispatches, never how it is gated or paced.
        // THE DEFAULT MOVE (design: everything is a move). An ability's top-level "Execute", and a
        // state's, are the SHORT SPELLING of a move named Default — so the plain program stops being
        // a thing apart from the move system and becomes addressable like anything else: nameable in
        // a CastMove, retargetable by SetMoveSlot, and bindable to an input. Authors who want the
        // name write "Moves": { "Default": {...} } instead and this synthesis stands aside.
        //
        // A state's Default REPLACES the shared one rather than appending to it: state-scoped moves
        // are matched first, so the state's own answer to being cast wins wherever it declares one,
        // and falls through to the shared body where it does not.
        // The ability's own body, resolved before the Default-move synthesis below asks whether
        // there is one at all.
        Body mainBody = body(ctx, asset.effectiveOnStart(), asset.effectiveOnExecute(), asset.legacyExecute(), "");
        asset.setBody(mainBody.onStart(), mainBody.onExecute());

        boolean sharedDefault = !asset.isBodyEmpty() && !hasMoveNamed(asset.moves(), DEFAULT_MOVE);
        List<String> defaultStates = new ArrayList<>(0);
        for (Map.Entry<String, StateDef> entry : asset.states().entrySet())
            if (!entry.getValue().isBodyEmpty() && !hasMoveNamed(entry.getValue().moves(), DEFAULT_MOVE))
                defaultStates.add(entry.getKey());
        int defaultCount = (sharedDefault ? 1 : 0) + defaultStates.size();

        int moveBitBase = Math.max(1, asset.states().size());
        if (moveBitBase + allMoves.size() + defaultCount > 32)
            ctx.error("too many states+moves (" + asset.states().size() + "+" + (allMoves.size() + defaultCount)
                + ", counting state-scoped and synthesized Default moves); max 32 unlock flags");

        ActionList onStart = mainBody.onStart();
        ActionList execute = mainBody.onExecute();
        onStart.link(ctx, "OnStart");
        execute.link(ctx, "OnExecute");
        asset.onFail().link(ctx, "OnFail");

        ComboDef combo = asset.combo();
        if (combo != null)
        {
            ctx.push("Combo");
            ComboDef.StageDef[] stages = combo.stages();
            for (int i = 0; i < stages.length; i++)
            {
                Body stageBody = body(ctx, stages[i].onStart(), stages[i].onExecute(),
                    stages[i].legacyExecute(), "Stages[" + i + "]");
                stages[i].setBody(stageBody.onStart(), stageBody.onExecute());
            }
            ctx.pop();
            combo.link(ctx);
        }
        AIHintsDef aiHints = asset.aiHints();
        if (aiHints != null) aiHints.link(ctx);

        // Ability-level concurrency declaration (applied to the timeline moves below);
        // validated HERE, before the error gate.
        if (Lanes.parseBand(asset.band(), 0) == Integer.MIN_VALUE)
            ctx.error("unknown Band \"" + asset.band() + "\" (named tier or integer)");
        if (!asset.lanePolicy().isEmpty() && !asset.lanePolicy().equals("Reject") && !asset.lanePolicy().equals("Replace"))
            ctx.error("unknown LanePolicy \"" + asset.lanePolicy() + "\" (Reject|Replace)");

        LevelingDef leveling = asset.leveling() != null ? asset.leveling() : new LevelingDef();
        leveling.link(ctx);

        if (ctx.hasErrors())
        {
            errorsOut.addAll(ctx.errors());
            return null;
        }

        ProgramBuilder builder = new ProgramBuilder();
        asset.onWindupStart().compile(builder);
        asset.onLearn().compile(builder);
        asset.onUnlearn().compile(builder);
        leveling.compileLevelUp(builder);
        onStart.compile(builder);
        execute.compile(builder);
        asset.onFail().compile(builder);
        if (combo != null) combo.compile(builder);
        // DontUseWhen guards compile so the AI can probe them per entry (runAt).
        if (aiHints != null) aiHints.dontUseWhen().compile(builder);

        java.util.Map<String, AbilityProgram.State> states = new java.util.HashMap<>();
        String defaultStateName = "";
        // Per-state one-shot unlock requirements, indexed by state (declaration order); [0] = the
        // default/base state, which also carries the ability-level Unlock. The unlock layer reads
        // these to drive AbilityStates' unlock flags.
        java.util.List<UnlockRequirement[]> stateUnlockList = new java.util.ArrayList<>();
        int stateRequirementMask = 0;
        int stateIndex = 0;
        for (Map.Entry<String, StateDef> entry : asset.states().entrySet())
        {
            StateDef def = entry.getValue();
            def.onStart().compile(builder);
            def.onExecute().compile(builder);
            def.onEnter().compile(builder);
            def.onExit().compile(builder);
            ScaledFloat sChargeMin = null, sChargeMax = null, sCooldown = null;
            int sCharges = -1;
            Boolean sPersistent = null;
            if (def.charge() != null)
            {
                sChargeMin = def.charge().minSeconds();
                sChargeMax = def.charge().maxSeconds();
            }
            if (def.cooldown() != null)
            {
                sCooldown = def.cooldown().seconds();
                sCharges = def.cooldown().charges();
                sPersistent = def.cooldown().persistent();
            }
            AbilityProgram.State compiledState = new AbilityProgram.State(def.onExecute(), def.onEnter(), def.onExit(), sChargeMin, sChargeMax, sCooldown, sCharges, sPersistent);
            compiledState.onStart = def.onStart();
            compiledState.displayName = def.displayName();
            compiledState.description = def.description();
            compiledState.icon = def.icon();
            compiledState.hidden = def.hidden();
            compiledState.betweenSeconds = def.cooldown() != null ? def.cooldown().betweenSeconds() : null;
            compiledState.maxChargesScaled = def.cooldown() != null ? def.cooldown().chargesScaled() : null;
            compiledState.index = stateIndex;
            // The default state (index 0) also gates on the ability-level Unlock.
            UnlockRequirement[] reqs = stateIndex == 0 ? joinRequirements(abilityUnlock, def.unlock()) : def.unlock();
            stateUnlockList.add(reqs);
            if (reqs.length > 0) stateRequirementMask |= 1 << stateIndex;
            states.put(entry.getKey(), compiledState);
            if (defaultStateName.isEmpty()) defaultStateName = entry.getKey();
            stateIndex++;
        }
        // A stateless ability with an ability-level Unlock has a single base gate at index 0.
        if (states.isEmpty() && abilityUnlock.length > 0) {
            stateUnlockList.add(abilityUnlock);
            stateRequirementMask = 1;
        }

        // Moves: compile each payload and append its unlock gate PAST the state bits (bit 0
        // — the base/ability gate — is always reserved, so a stateless ability's moves start
        // at bit 1 and never collide with it).
        List<AbilityProgram.Move> moves = new ArrayList<>(allMoves.size() + defaultCount);
        java.util.List<String> moveBinds = new java.util.ArrayList<>(2);
        if (!allMoves.isEmpty() || defaultCount > 0)
        {
            while (stateUnlockList.size() < moveBitBase) stateUnlockList.add(new UnlockRequirement[0]);
            int moveIndex = 0;
            for (ScopedMove scoped : allMoves)
            {
                MoveDef def = scoped.def;
                def.onStart().compile(builder);
                def.onExecute().compile(builder);
                def.onFail().compile(builder);
                ScaledFloat moveCooldown = def.cooldown() != null ? def.cooldown().seconds() : ScaledFloat.of(0.0f);
                AbilityProgram.Move move = new AbilityProgram.Move(scoped.name, def.onExecute(), moveCooldown, def.recoverySeconds());
                setGate(move, def.onStart());
                move.stateMask = scoped.stateMask;
                if (def.cooldown() != null)
                {
                    move.maxCharges = Math.max(1, def.cooldown().charges());
                    move.maxChargesScaled = def.cooldown().chargesScaled();
                    move.betweenSeconds = def.cooldown().betweenSeconds();
                }
                move.index = moveIndex;
                move.unlockIndex = moveBitBase + moveIndex;
                String bindSlot = def.effectiveSlot();
                if (!bindSlot.isEmpty())
                {
                    int bind = moveBinds.indexOf(bindSlot);
                    if (bind < 0)
                    {
                        bind = moveBinds.size();
                        moveBinds.add(bindSlot);
                    }
                    move.bindIndex = bind;
                }
                stateUnlockList.add(def.unlock());
                if (def.unlock().length > 0) stateRequirementMask |= 1 << move.unlockIndex;
                bakeMovePlan(builder, move, def);
                // Move-level triggers sort by KIND: the binding door folded into
                // bindIndex/variantMask above and is dropped here; tick and event doors
                // keep their own arrays; the bits fold into program.triggerMask after
                // construction.
                java.util.List<EventTrigger<?>> moveEvents = new java.util.ArrayList<>(0);
                java.util.List<OnTickIntervalTrigger> moveTicks = new java.util.ArrayList<>(0);
                ctx.push("Moves");
                ctx.push(scoped.name);
                for (Trigger trigger : def.triggers())
                {
                    if (trigger instanceof Trigger.Binding) continue;
                    sortTrigger(ctx, trigger, moveEvents, moveTicks);
                }
                ctx.pop();
                ctx.pop();
                if (!moveEvents.isEmpty())
                {
                    move.eventTriggers = moveEvents.toArray(new EventTrigger<?>[0]);
                    for (Trigger trigger : move.eventTriggers) move.triggerMask |= trigger.typeBit();
                }
                if (!moveTicks.isEmpty())
                {
                    move.tickTriggers = moveTicks.toArray(new OnTickIntervalTrigger[0]);
                    for (Trigger trigger : move.tickTriggers) move.triggerMask |= trigger.typeBit();
                }
                moveIndex++;
                moves.add(move);
            }
        }
        UnlockRequirement[][] stateUnlock = stateUnlockList.toArray(new UnlockRequirement[0][]);

        // TIMELINE unification (moves-runners-dispatch design 3): the plain single-program
        // ability becomes ONE synthetic move; a Combo becomes N hint-chained stage moves.
        AbilityProgram.Move[] timeline;
        ChanneledAction mainChanneled = null;
        if (combo != null && combo.stages().length > 0)
        {
            ComboDef.StageDef[] stages = combo.stages();
            timeline = new AbilityProgram.Move[stages.length];
            for (int i = 0; i < stages.length; i++)
            {
                AbilityProgram.Move stage = new AbilityProgram.Move("#stage" + i, stages[i].onExecute(),
                    ScaledFloat.of(0.0f), stages[i].recoverySeconds());
                setGate(stage, stages[i].onStart());
                stage.synthetic = true;
                stage.index = i;
                stage.usesSlotCharges = true;
                stage.windupSeconds = stages[i].castSeconds();
                stage.windupInterruptible = asset.windupInterruptible();
                stage.nextMoveIndex = (i + 1) % stages.length;
                stage.nextWindowSeconds = combo.windowSeconds();
                bakeTimelineLanes(asset, stage);
                timeline[i] = stage;
            }
        }
        else
        {
            AbilityProgram.Move main = new AbilityProgram.Move("#main", execute, ScaledFloat.of(0.0f), recoverySeconds);
            setGate(main, onStart);
            main.onFail = asset.onFail();
            main.synthetic = true;
            main.index = 0;
            main.usesSlotCharges = true;
            main.runStateExecute = !asset.states().isEmpty();
            main.windupSeconds = windupSeconds;
            main.onWindupStart = asset.onWindupStart();
            main.windupInterruptible = asset.windupInterruptible();
            mainChanneled = findRootChanneled(onStart);
            if (mainChanneled != null) main.channel = mainChanneled.toSpec();
            applyRootChargeable(main, onStart);
            bakeTimelineLanes(asset, main);
            timeline = new AbilityProgram.Move[] {main};

            // The Default move(s): the same body, the same timeline plan, now wearing a name and an
            // index so everything that addresses a move can address this one. usesSlotCharges stays
            // TRUE, so it is paced by the ability's (or the entered state's) Cooldown exactly as the
            // plain cast always was — it gains a name, not a pool.
            //
            // A state's Default carries the state's own body and, where the state overrides them, its
            // own charge window; everything else is inherited from the main plan so a stance behaves
            // like the ability it belongs to rather than like a bare action list.
            if (sharedDefault)
                moves.add(bakeDefault(asset, main, onStart, execute, 0, moveBitBase + moves.size(),
                    moves.size(), stateUnlockList));
            for (String stateName : defaultStates)
            {
                StateDef def = asset.states().get(stateName);
                AbilityProgram.Move stateDefault = bakeDefault(asset, main, def.onStart(), def.onExecute(),
                    1 << indexOfIgnoreCase(stateNames, stateName), moveBitBase + moves.size(), moves.size(), stateUnlockList);
                if (def.charge() != null)
                {
                    stateDefault.chargeMinSeconds = def.charge().minSeconds();
                    stateDefault.chargeMaxSeconds = def.charge().maxSeconds();
                }
                moves.add(stateDefault);
            }
            // A synthesized per-state Default IS a state-scoped move, so the program has to say so.
            // Only AUTHORED scoped moves used to set this, which left a stance whose modes carry
            // nothing but an Execute reporting "no state moves": AbilityStates.stateBit then collapses
            // to 0 for every slot, a name lookup for "Default" matches none of these masks (they all
            // carry a state bit, and with no top-level Execute there is no shared one to fall back
            // to), and RecastState reads as UNKNOWN_ABILITY.
            if (!defaultStates.isEmpty()) hasStateMoves = true;
            // Bound to Use only when nothing else claims it — an ability whose Use is already an
            // authored move (Reinforcement's Focus, Pull Orb's) keeps that binding, and its
            // Default stays reachable by name and by the plain cast, exactly as before.
            if (defaultCount > 0 && !moveBinds.contains(USE_SLOT))
            {
                int bind = moveBinds.size();
                moveBinds.add(USE_SLOT);
                for (AbilityProgram.Move move : moves)
                    if (DEFAULT_MOVE.equals(move.name)) move.bindIndex = bind;
            }
        }

        // Engine-interned category tags (native "Tags" / withTags) as the live expanded set; the
        // program keeps it raw. Authored filters (Tags) test membership against it; all read
        // the same global table, so indexes line up verbatim (case-sensitive).
        IntSet tagSet = asset.tagSet();

        AbilityProgram program = new AbilityProgram(asset.getId(), asset.getMaxLevel(), tagSet, builder.build(),
            execute, cooldownSeconds, cooldown != null ? cooldown.charges() : 1,
            cooldown != null && cooldown.persistent(), passive,
            abilityEvents.toArray(new EventTrigger<?>[0]), abilityTicks.toArray(new OnTickIntervalTrigger[0]),
            states, defaultStateName, leveling.xpToNext(), combo, aiHints);
        // Opt-in XP sources (empty when the ability declares none): set post-construction
        // so the AbilityProgram positional constructor (and the ConstructDefinitions call site) stay stable.
        program.xpSources = leveling.compileExperience();
        for (AbilityProgram.XpSource source : program.xpSources)
            program.xpSourceMask |= source.kind;

        // Lifecycle/level-up hooks (same post-construction convention as the XP sources).
        program.onLearn = asset.onLearn();
        program.onUnlearn = asset.onUnlearn();
        program.levelHooks = leveling.compileHooks();
        program.betweenSeconds = cooldown != null ? cooldown.betweenSeconds() : null;
        program.maxChargesScaled = cooldown != null ? cooldown.chargesScaled() : null;
        program.hasChargeBank = chargeBank != null;
        program.chargeBankMax = chargeBank != null ? chargeBank.max() : 1.0f;
        program.chargeBankDecay = chargeBank != null ? chargeBank.decayPerSecond() : 0.0f;
        program.chargeBankHold = chargeBank != null ? chargeBank.holdSeconds() : 0.0f;
        program.barrierId = asset.barrierId();
        program.channelFork = mainChanneled != null ? mainChanneled.fork() : "";
        program.previewCosts = harvestPreviewCosts(timeline[0].onStart, timeline[0].execute);
        program.stateUnlock = stateUnlock;
        program.stateRequirementMask = stateRequirementMask;
        program.timeline = timeline;
        if (!moves.isEmpty())
        {
            program.moves = moves.toArray(new AbilityProgram.Move[0]);
            // Move-level event triggers gate the same event systems as top-level ones — their
            // bits must be visible on the program (and thus the book's passive mask).
            for (AbilityProgram.Move move : moves)
                program.triggerMask |= move.triggerMask;
            program.moveBinds = moveBinds.toArray(new String[0]);
            // Interned once here; the press path matches slots as int compares only.
            int[] bindOrdinals = new int[program.moveBinds.length];
            for (int i = 0; i < bindOrdinals.length; i++)
                bindOrdinals[i] = SlotRegistry.id(program.moveBinds[i]);
            program.bindOrdinals = bindOrdinals;
            program.moveUnlockBase = moveBitBase;
            program.hasStateMoves = hasStateMoves;
        }
        // ONE lowering pass over every move, whichever path built it — the synthetic timeline, a
        // combo stage, an authored move, a baked Default. Placed here rather than at each
        // construction site so a future move-building path cannot ship without a segment plan.
        for (AbilityProgram.Move move : program.timeline)
            move.segments = Segments.lower(move);
        for (AbilityProgram.Move move : program.moves)
            move.segments = Segments.lower(move);
        return program;
    }

    /**
     * One entry of the flattened move list: the move plus WHICH states it lives in
     * ({@code stateMask} 0 = shared/top-level). Carries the owning state name purely so a
     * collision error can say where the duplicate came from.
     */
    private record ScopedMove(String name, MoveDef def, int stateMask, String state) {}

    /** The name an unnamed {@code Execute} compiles to, and the one a state's Default shadows. */
    private static final String DEFAULT_MOVE = "Default";
    /** The input a synthesized Default claims when no authored move already binds it. */
    private static final String USE_SLOT = "Use";

    private static boolean hasMoveNamed(Map<String, MoveDef> moves, String name)
    {
        for (String key : moves.keySet())
            if (key.equalsIgnoreCase(name)) return true;

        return false;
    }

    /**
     * Builds one Default move over {@code body}, mirroring the main timeline move's plan so the
     * named move and the plain cast are the same cast by construction — windup, channel, charge
     * window, lanes and gate split all come from the one place they were already computed.
     *
     * <p>Not {@code synthetic}: that flag means "indexes into timeline, not moves", and this one
     * genuinely lives in moves with a real index and a real unlock bit.
     */
    private static AbilityProgram.Move bakeDefault(AbilityAsset asset, AbilityProgram.Move main,
                                                   ActionList onStart, ActionList payload,
                                                   int stateMask, int unlockIndex, int index,
                                                   java.util.List<UnlockRequirement[]> stateUnlockList)
    {
        AbilityProgram.Move move = new AbilityProgram.Move(DEFAULT_MOVE, payload, ScaledFloat.of(0.0f), main.recoverySeconds);
        setGate(move, onStart);
        move.onFail = main.onFail;
        move.index = index;
        move.unlockIndex = unlockIndex;
        move.stateMask = stateMask;
        move.usesSlotCharges = true;
        move.windupSeconds = main.windupSeconds;
        move.onWindupStart = main.onWindupStart;
        move.windupInterruptible = main.windupInterruptible;
        move.channel = main.channel;
        move.chargeMinSeconds = main.chargeMinSeconds;
        move.chargeMaxSeconds = main.chargeMaxSeconds;
        move.chargeThresholds = main.chargeThresholds;
        move.chargeStepNames = main.chargeStepNames;
        move.chargeReadout = main.chargeReadout;
        move.chargeOnTier = main.chargeOnTier;
        move.chargeCastAtFull = main.chargeCastAtFull;
        move.chargeBoostVarKey = main.chargeBoostVarKey;
        move.chargeBoostPerUnit = main.chargeBoostPerUnit;
        move.chargeBankConsume = main.chargeBankConsume;
        bakeTimelineLanes(asset, move);
        stateUnlockList.add(new UnlockRequirement[0]);
        return move;
    }

    /**
     * The mask a move's own {@code States}/{@code State} key asks for, or 0 when it declares none
     * (SHARED — deliberately not "the first state": for an ability with modes, silently confining
     * an unqualified move to mode 0 would strand the very moves meant to span all of them).
     * An unknown state name is an error rather than an empty mask, which would quietly turn a
     * typo'd stance move into a shared one.
     */
    private static int declaredMask(LinkContext ctx, String moveName, MoveDef def, List<String> stateNames)
    {
        int mask = 0;
        for (String name : def.declaredStates())
        {
            int index = indexOfIgnoreCase(stateNames, name);
            if (index < 0) ctx.error("move \"" + moveName + "\" names unknown state \"" + name + "\"");
            else mask |= 1 << index;
        }
        return mask;
    }

    private static int indexOfIgnoreCase(List<String> names, String name)
    {
        for (int i = 0; i < names.size(); i++)
            if (names.get(i).equalsIgnoreCase(name)) return i;

        return -1;
    }

    /** Lowest set bit's index, or -1 — where a multi-state move is PLACED in the flattened order. */
    private static int firstBit(int mask) {
        return mask == 0 ? -1 : Integer.numberOfTrailingZeros(mask);
    }

    /** "shared" or "state X[, Y]", for collision errors. */
    private static String describeScope(ScopedMove move, List<String> stateNames)
    {
        if (move.stateMask == 0) return "shared";
        StringBuilder out = new StringBuilder("state ");
        for (int i = 0, first = 0; i < stateNames.size(); i++)
            if ((move.stateMask & 1 << i) != 0) out.append(first++ > 0 ? ", " : "").append(stateNames.get(i));

        return out.toString();
    }

    /**
     * Bakes an authored move's timeline plan (moves own full programs — design 3) and its
     * concurrency declaration (lanes/bands interned to ints here, never at runtime).
     * Validation happened at link (before the error gate); bake parses with safe defaults.
     */
    private static void bakeMovePlan(ProgramBuilder builder, AbilityProgram.Move move, MoveDef def)
    {
        if (def.windupSeconds() != null) move.windupSeconds = def.windupSeconds();
        move.windupInterruptible = def.windupInterruptible();
        move.onWindupStart = def.onWindupStart();
        def.onWindupStart().compile(builder);
        ChanneledAction channeled = findRootChanneled(def.onStart());
        if (channeled != null) move.channel = channeled.toSpec();
        applyRootChargeable(move, def.onStart());
        move.onFail = def.onFail();
        move.lane = def.lane().isEmpty() ? defaultLane(move) : Lanes.id(def.lane());
        int band = Lanes.parseBand(def.band(), Lanes.BAND_DEFAULT);
        move.band = band == Integer.MIN_VALUE ? Lanes.BAND_DEFAULT : band;
        move.lanePolicy = def.lanePolicy().equals("Replace")
            ? RunnerOps.POLICY_REPLACE
            : RunnerOps.POLICY_REJECT;
        if (def.buffer() != null) move.bufferSeconds = def.buffer().seconds();
        int variantMask = 0;
        for (String variant : def.effectiveVariants())
            variantMask |= Variants.bit(variant);
        move.variantMask = variantMask;
    }

    /**
     * The lane an unauthored move lands on. A lane means EXCLUSION and nothing else, so having
     * one is the exception: only CAST-SHAPED work — a move that suspends, i.e. one that holds a
     * runner through a wind-up, channel or recovery — gets {@code Cast} without asking, which is
     * the "one cast at a time" rule everything already relied on. A state, buff or timer gets
     * nothing, so it can never evict the caster's cast just by existing.
     */
    private static int defaultLane(AbilityProgram.Move move)
    {
        boolean castShaped = move.channel != null || move.windupSeconds != null || move.recoverySeconds != null;
        return castShaped ? Lanes.CAST : Lanes.NONE;
    }

    private static int[] internLanes(String[] names)
    {
        if (names.length == 0) return new int[0];
        int[] ids = new int[names.length];
        for (int i = 0; i < names.length; i++)
            ids[i] = Lanes.id(names[i]);
        return ids;
    }

    /**
     * Pre-link root scan (moves-runners-dispatch design 4.4): marks a root Chargeable
     * hoisted (an unhoisted one errors in its own link — mis-nested input charge) and
     * validates the one-window rule.
     */
    private static void scanRootChargeable(LinkContext ctx, ActionList list, String where)
    {
        ChargeableAction found = null;
        for (Action action : list.actions())
        {
            if (action instanceof ChargeableAction chargeable)
            {
                if (found != null) ctx.error(where + ": only one root Chargeable per program");
                chargeable.markHoisted();
                found = chargeable;
            }
        }
    }

    /** Root scan for the Channeled marker: marks it hoisted, enforces one per program. */
    private static void scanRootChanneled(LinkContext ctx, ActionList list, String where)
    {
        ChanneledAction found = null;
        for (Action action : list.actions())
        {
            if (action instanceof ChanneledAction channeled)
            {
                if (found != null) ctx.error(where + ": only one root Channeled per program");
                channeled.markHoisted();
                found = channeled;
            }
        }
    }

    /** The root Channeled marker of a program, or null. */
    private static ChanneledAction findRootChanneled(ActionList list)
    {
        for (Action action : list.actions())
            if (action instanceof ChanneledAction channeled) return channeled;
        return null;
    }

    /**
     * The AUTHORED gate/payload pair of one program body. The gate is {@code OnStart}, the
     * payload {@code OnExecute}; nothing is inferred.
     */
    private record Body(ActionList onStart, ActionList onExecute) {}

    /**
     * Installs a move's gate: the list itself plus the split costs harvested out of it. One place,
     * so a new Move-building path cannot acquire a gate and silently forget its deferred spends.
     */
    private static void setGate(AbilityProgram.Move move, ActionList onStart)
    {
        move.onStart = onStart;
        move.deferredCosts = harvestDeferredCosts(onStart);
    }

    /**
     * Resolves one program body to its (gate, payload) pair and validates it: materializes
     * both lists, folds a legacy {@code Execute} through {@link #splitLegacy}, then checks
     * the gate's purity and the marker placement rules.
     */
    private static Body body(LinkContext ctx, ActionList onStart, ActionList onExecute, ActionList legacy, String where)
    {
        // Deferred action decode: the raw arrays become live actions HERE (params are baked,
        // so @refs resolve in the field codecs), before the root scans peek at them.
        onStart.materialize(ctx, where);
        onExecute.materialize(ctx, where);
        legacy.materialize(ctx, where);
        Body body = new Body(onStart, onExecute);
        if (!legacy.isEmpty())
        {
            if (!onStart.isEmpty() || !onExecute.isEmpty())
                ctx.error(where + ": authors both the legacy \"Execute\" and \"OnStart\"/\"OnExecute\" — "
                    + "keep one, and prefer the pair");
            else body = splitLegacy(ctx, legacy, where);
        }
        validateGate(ctx, body.onStart(), where);
        validatePayload(ctx, body.onExecute(), where);
        scanRootChargeable(ctx, body.onStart(), where);
        scanRootChanneled(ctx, body.onStart(), where);
        return body;
    }

    /**
     * LEGACY {@code Execute} shim — delete this, {@link #splitLegacy} and the {@code Execute}
     * key together once the content is re-authored onto {@code OnStart}/{@code OnExecute}.
     *
     * <p>Reproduces the inferred boundary the one-list form has always had: the gate ends at
     * the first commit marker (a root Chargeable/Channeled) or, absent one, at the first
     * side-effecting action. The marker itself joins the GATE, because under the authored
     * shape it describes the cast rather than doing work — so a bare Chargeable's absorbed
     * continuation is lifted back out to become the payload.
     */
    private static Body splitLegacy(LinkContext ctx, ActionList legacy, String where)
    {
        Action[] actions = legacy.actions();
        int marker = -1;
        int cut = actions.length;
        for (int i = 0; i < actions.length; i++)
        {
            if (actions[i] instanceof ChanneledAction || actions[i] instanceof ChargeableAction)
            {
                marker = i;
                break;
            }
            if (!actions[i].sideEffectFree())
            {
                cut = i;
                break;
            }
        }
        if (marker < 0)
            return new Body(sublist(actions, 0, cut), sublist(actions, cut, actions.length));

        ActionList payload = sublist(actions, marker + 1, actions.length);
        if (actions[marker] instanceof ChargeableAction chargeable && !chargeable.payload().isEmpty())
        {
            if (!payload.isEmpty())
                ctx.error(where + ": root Chargeable carries its own \"Actions\" AND is followed by more actions — "
                    + "author OnStart/OnExecute instead");
            payload = chargeable.payload();
            chargeable.absorbContinuation(ActionList.EMPTY);   // lifted; it must not compile twice
        }
        return new Body(sublist(actions, 0, marker + 1), payload);
    }

    private static ActionList sublist(Action[] actions, int from, int to) {
        return from >= to ? ActionList.EMPTY : ActionList.of(java.util.Arrays.copyOfRange(actions, from, to));
    }

    /**
     * The purity link-check (invariant: gate before windup). EVERY action in {@code OnStart}
     * must be side-effect-free — an unaffordable or ineligible cast must abort before any
     * charge spend, cooldown arming or windup, and If/AI probes of the gate must be safe.
     * Markers may only trail: nothing but another marker may follow one, since the payload
     * they introduce is {@code OnExecute}.
     */
    private static void validateGate(LinkContext ctx, ActionList list, String where)
    {
        String at = where.isEmpty() ? "" : where + " ";
        Action[] actions = list.actions();
        boolean seenMarker = false;
        for (int i = 0; i < actions.length; i++)
        {
            boolean marker = actions[i] instanceof ChanneledAction || actions[i] instanceof ChargeableAction;
            if (marker)
            {
                // "Last" is enforced through the payload rather than the position, because a bare
                // Chargeable SWALLOWS what follows it (the flat transform) instead of sitting before it.
                if (actions[i] instanceof ChargeableAction chargeable && !chargeable.payload().isEmpty())
                    ctx.error(at + "OnStart[" + i + "]: a Chargeable in the gate must be the LAST action in it "
                        + "and carry no \"Actions\" of its own — the charged payload is OnExecute");
                seenMarker = true;
                continue;
            }
            if (!actions[i].sideEffectFree())
                ctx.error(at + "OnStart[" + i + "]: side-effecting action ("
                    + actions[i].getClass().getSimpleName() + ") in the gate — OnStart must be pure "
                    + "(guards, IAbilityCost checks); move it to OnExecute");
            else if (seenMarker)
                ctx.error(at + "OnStart[" + i + "]: " + actions[i].getClass().getSimpleName()
                    + " sits after a Chargeable/Channeled marker — the marker ends the gate; put this "
                    + "before it, or in OnExecute");
        }
    }

    /** Markers belong in the gate; one in the payload would never hoist (its link would say so opaquely). */
    private static void validatePayload(LinkContext ctx, ActionList list, String where)
    {
        String at = where.isEmpty() ? "" : where + " ";
        Action[] actions = list.actions();
        for (int i = 0; i < actions.length; i++)
            if (actions[i] instanceof ChanneledAction || actions[i] instanceof ChargeableAction)
                ctx.error(at + "OnExecute[" + i + "]: " + actions[i].getClass().getSimpleName()
                    + " belongs in OnStart — it declares the shape of the cast, and OnExecute IS the payload "
                    + "it introduces");
    }

    /**
     * RENDER-ONLY cost preview harvest (design stage 4): the {@code IAbilityCost} actions in the
     * program's leading GATE — up to the first commit marker (or first non-cost effect) —
     * become the HUD's "this ability costs X" hint. Only the gate check is harvested, so a
     * marker ability whose cost is split into a pre-marker check + a post-marker
     * {@code Consume} spend shows the cost ONCE. Never read by execution or the AI.
     */
    /**
     * The SPLIT costs of a gate: every {@code Cost} action in it carrying {@code When: OnExecute},
     * flattened. They are checked inline with the rest of the gate and spent by
     * {@code TimelineDriver.runPayload}, which is the one place every door's payload passes.
     */
    private static IAbilityCost[] harvestDeferredCosts(ActionList onStart)
    {
        java.util.List<IAbilityCost> found = null;
        for (Action action : onStart.actions())
        {
            if (!(action instanceof CostAction cost) || !cost.deferred()) continue;
            if (found == null) found = new java.util.ArrayList<>(2);
            java.util.Collections.addAll(found, cost.costs());
        }
        return found == null ? NO_DEFERRED : found.toArray(new IAbilityCost[0]);
    }

    private static final IAbilityCost[] NO_DEFERRED = new IAbilityCost[0];

    private static CostAction[] harvestPreviewCosts(ActionList onStart, ActionList payload)
    {
        java.util.List<CostAction> found = new java.util.ArrayList<>(2);
        for (Action action : onStart.actions())
            if (action instanceof CostAction cost) found.add(cost);

        // A gate cost is the whole answer: a move whose cost is a pre-marker CHECK plus a later
        // Consume spend must show that cost ONCE. Only a move that gates on nothing — the plain
        // one-shot whose single check-and-spend opens the payload — is read from the payload.
        if (found.isEmpty())
        {
            for (Action action : payload.actions())
            {
                if (!(action instanceof CostAction cost)) break;
                found.add(cost);
            }
        }
        return found.toArray(new CostAction[0]);
    }

    /** Ability-level Lane/Band/LanePolicy onto a synthetic timeline move. */
    private static void bakeTimelineLanes(AbilityAsset asset, AbilityProgram.Move move)
    {
        move.lane = asset.lane().isEmpty() ? defaultLane(move) : Lanes.id(asset.lane());
        int band = Lanes.parseBand(asset.band(), Lanes.BAND_DEFAULT);
        move.band = band == Integer.MIN_VALUE ? Lanes.BAND_DEFAULT : band;
        move.lanePolicy = asset.lanePolicy().equals("Replace")
            ? RunnerOps.POLICY_REPLACE
            : RunnerOps.POLICY_REJECT;
        if (asset.buffer() != null) move.bufferSeconds = asset.buffer().seconds();
    }

    /** The bake half of the hoist: the root Chargeable's window becomes the move's charge metadata. */
    private static void applyRootChargeable(AbilityProgram.Move move, ActionList list)
    {
        for (Action action : list.actions())
        {
            if (action instanceof ChargeableAction chargeable)
            {
                move.chargeMinSeconds = chargeable.minSeconds();
                move.chargeMaxSeconds = chargeable.maxSeconds();
                move.chargeThresholds = chargeable.thresholds();
                move.chargeStepNames = chargeable.stepNames();
                move.chargeReadout = chargeable.readout();
                move.chargeBoostVarKey = chargeable.boostVarKey();
                move.chargeBoostPerUnit = chargeable.boostPerUnit();
                move.chargeOnTier = chargeable.onTier();
                move.chargeCastAtFull = chargeable.castAtFull();
                move.chargeBankConsume = chargeable.consume();
                return;
            }
        }
    }
}
