package me.antir.abilityframework.builtin.ability7.shell;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.ChargingDelay;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionEffects;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionRules;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import it.unimi.dsi.fastutil.floats.Float2ObjectOpenHashMap;
import org.bson.BsonDocument;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.expr.ExprEnv;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Emits the native interaction chains the client runs (D1, D4).
 *
 * <p><b>Chains are named by what they look like, not by who uses them.</b> Every id is a hash of the
 * chain's content, and no step names an ability or a move (see {@link ShellInteractions}), so Lapse
 * Blue and Push Orb share every verb and differ only in the steps their own animations need; a
 * level that changes nothing the client sees adds nothing; a hundred players with the same setup
 * share one chain. What a chain needs:
 * <pre>
 * key root ─▶ [native conditions] ─▶ [Steer, Dodge key] ─▶ Gate(candidate i) ─▶ body
 * body = instant:  Release(activation animation)
 *        charged:  S1 { 0: Release, T1: S2 } ─▶ ... ─▶ Hang { 0: Release }     (Failed: Cancel)
 *        held:     Release ─▶ Hold { 0: Stop }
 *        SteerOnRelease: every Release above is entered through a Steer (the keys' report at the release)
 * </pre>
 * The server times the stages and decides fire or fizzle, so a step only has to switch the client's
 * animation and slow on time; the bar is the server's HUD.
 *
 * <p><b>All of it is made at startup</b> ({@link #prewarmAsync}), for every ability at every level,
 * while no world is ticking: to a client these are ordinary assets that arrive with the rest. Only a
 * modifier that gives a stage a look no level has (a new animation or slow) makes one at runtime, and
 * that is logged.
 */
public final class ShellCompiler
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    public static final String PREFIX = "ab:";
    private static final String PACK = "Hytale:Hytale";
    private static final String DENIED = PREFIX + "denied";
    private static final String CANCEL = PREFIX + "cancel";
    private static final String STOP = PREFIX + "stop";
    private static final String TOGGLE_OFF = PREFIX + "key/toggle-off";
    private static final String CYCLE = PREFIX + "cycle-bar";
    private static final String CYCLE_ROOT = PREFIX + "key/cycle-bar";

    /** Built and queued for registration. */
    private static final Set<String> REGISTERED = ConcurrentHashMap.newKeySet();
    /** Actually loaded into the asset stores; only these may be bound. */
    private static final Set<String> READY = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger INTERACTIONS = new AtomicInteger();
    private static final AtomicInteger ROOTS = new AtomicInteger();
    private static final AtomicInteger RUNTIME = new AtomicInteger();
    /** Set while the startup pass runs: everything made joins one batch. */
    private static final ThreadLocal<Batch> BATCH = new ThreadLocal<>();
    /**
     * Ids already made, by exactly what decides them, so a rebind that finds its chain here builds no
     * description and takes no lock. Making one stays synchronized: a root must queue after the steps it names.
     */
    private static final ConcurrentHashMap<BodyKey, String> BODIES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<List<Entry>, String> KEY_ROOTS = new ConcurrentHashMap<>();

    /**
     * Registration runs HERE, never on a world thread. A world tick holds the asset READ lock for its
     * whole duration and loadAssets takes the WRITE lock; a ReentrantReadWriteLock cannot upgrade, so
     * calling loadAssets from a tick deadlocks the world thread on itself. One thread keeps batches in
     * order, so a root never loads before the interactions it names.
     */
    private static final ExecutorService REGISTRAR = Executors.newSingleThreadExecutor(r ->
    {
        Thread t = new Thread(r, "ability7-shell-registrar");
        t.setDaemon(true);
        return t;
    });

    private ShellCompiler() {}

    private record Batch(List<Interaction> interactions, List<RootInteraction> roots, List<String> ready) {}

    /** Forgets everything registered, so the next bind or prewarm regenerates (assets reloaded). */
    public static synchronized void reset()
    {
        REGISTERED.clear();
        READY.clear();
        BODIES.clear();
        KEY_ROOTS.clear();
        FOCUS_ROOTS.clear();
        INTERACTIONS.set(0);
        ROOTS.set(0);
        RUNTIME.set(0);
    }

    /** Whether a generated id has finished loading and may be bound. */
    public static boolean isReady(String id) {
        return READY.contains(id);
    }

    /** Counts for {@code /a7 shells}. */
    public static String stats() {
        return INTERACTIONS.get() + " interactions, " + ROOTS.get() + " key roots (" + RUNTIME.get() + " made at runtime)";
    }

    // ======================== IDS ========================
    /** A content id: 64-bit FNV-1a of the description, so equal content is one asset. */
    private static String id(String kind, String description)
    {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < description.length(); i++)
        {
            h ^= description.charAt(i);
            h *= 0x100000001b3L;
        }
        return PREFIX + kind + "/" + Long.toHexString(h);
    }

    private static String describe(@Nullable CompiledMove.Anim a) {
        return a == null ? "-" : (a.set() == null ? "" : a.set()) + ":" + a.id();
    }

    // ======================== FIXED VERBS ========================
    private static synchronized String fixed(String id, java.util.function.Supplier<Interaction> make)
    {
        if (REGISTERED.add(id)) register(List.of(make.get()), List.of(), id);
        return id;
    }

    private static String cancel() {
        return fixed(CANCEL, () -> new ShellInteractions.Cancel(CANCEL));
    }

    private static String stop() {
        return fixed(STOP, () -> new ShellInteractions.Stop(STOP));
    }

    /** The fallthrough once every candidate on a key has failed: refused, reporting nothing. */
    public static String denied() {
        return fixed(DENIED, () -> new ShellInteractions.Denied(DENIED, -1));
    }

    /** A refused candidate: refused at once, reporting which move was refused. */
    public static synchronized String denied(int index)
    {
        String id = DENIED + "/" + index;
        return fixed(id, () -> new ShellInteractions.Denied(id, index));
    }

    /** The refused-candidate chain for a key whose ability also has a double tap on it. */
    public static synchronized String tapProbe(int index)
    {
        String id = PREFIX + "tap-probe/" + index;
        return fixed(id, () -> new ShellInteractions.TapProbe(id, index));
    }

    /** The one root every toggled move's key points at while it runs: pressing it again stops it. */
    public static String stopRoot() {
        return REGISTERED.contains(TOGGLE_OFF) ? TOGGLE_OFF : makeStopRoot();
    }

    private static synchronized String makeStopRoot()
    {
        String stop = stop();
        if (REGISTERED.add(TOGGLE_OFF)) register(List.of(), List.of(new KeyRoot(TOGGLE_OFF, stop)), TOGGLE_OFF);
        return TOGGLE_OFF;
    }

    /** The root the config's CycleKey points at while no ability offers a move on it: steps the loadout bar. */
    public static String cycleRoot() {
        return REGISTERED.contains(CYCLE_ROOT) ? CYCLE_ROOT : makeCycleRoot();
    }

    private static synchronized String makeCycleRoot()
    {
        String cycle = fixed(CYCLE, () -> new ShellInteractions.CycleBar(CYCLE));
        if (REGISTERED.add(CYCLE_ROOT)) register(List.of(), List.of(new KeyRoot(CYCLE_ROOT, cycle)), CYCLE_ROOT);
        return CYCLE_ROOT;
    }

    // ======================== MOVE BODIES ========================
    /**
     * What a move's chain looks like after its gate, at this bake ({@code env} reads its params and
     * level). Identical bodies are one set of assets whoever they belong to. {@code who} is the player, for
     * their deck's cards, whether their optional charge exists, and the special their next press would
     * complete; null for the startup pass (the decks' defaults, no specials).
     *
     * @return the body's first step
     */
    public static String body(CompiledMove move, ExprEnv env, float slowScale, @Nullable Decks.Owner who) {
        return body(move, env, slowScale, who, 0);
    }

    /**
     * @param lead ticks of the first stage the slot key's commit hold already spent (see {@link #slotHoldTicks}): that step is
     *             that much shorter, so the hold adds nothing to the charge
     */
    public static String body(CompiledMove move, ExprEnv env, float slowScale, @Nullable Decks.Owner who, int lead)
    {
        if (move.stages.length == 0) lead = 0;
        BodyKey key = personal(move) ? null : BodyKey.of(move, env, slowScale, lead);
        if (key != null)
        {
            String made = BODIES.get(key);
            if (made != null) return made;
        }
        return makeBody(key, move, env, slowScale, who, lead);
    }

    /** A move whose body reads the player's own cards or presses (a deck, a special): never cached. */
    private static boolean personal(CompiledMove move)
    {
        if (move.token != Tokens.NONE || (move.chain != null && move.chain.isDeck())) return true;
        for (CompiledMove.Stage s : move.stages)
        {
            if (s.chain() != null && s.chain().isDeck()) return true;
        }
        return false;
    }

    /**
     * Everything an impersonal body reads that is not fixed by its move: the speeds and stage times the
     * descriptions below round, and the config flag the charge bar's style reads. Equal keys make equal
     * descriptions, so the cached id is the one {@link #makeBody} would name.
     */
    private record BodyKey(CompiledMove move, int[] values)
    {
        static BodyKey of(CompiledMove move, ExprEnv env, float slowScale, int lead)
        {
            int n = Decks.charges(null, null, move) ? move.stages.length : 0;
            int[] v = new int[4 + 2 * n];
            v[0] = Ability7.config().clientChargeBar() ? 1 : 0;
            if (move.until == CompiledMove.Until.RELEASE) v[1] = Math.round(Math.max(0f, move.activeMoveSpeed.eval(env)) * 100f);
            if (move.hang && n > 0) v[2] = Math.round(Bake.stageSpeed(move.stages[n - 1].moveSpeed().eval(env), slowScale) * 100f);
            v[3] = lead;
            for (int k = 0; k < n; k++)
            {
                CompiledMove.Stage s = move.stages[k];
                v[4 + 2 * k] = Math.max(1, Math.round(Math.max(0.05f, s.time().eval(env)) * 30f));
                v[5 + 2 * k] = Math.round(Bake.stageSpeed(s.moveSpeed().eval(env), slowScale) * 100f);
            }
            return new BodyKey(move, v);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof BodyKey k && k.move == move && java.util.Arrays.equals(k.values, values);
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(move) * 31 + java.util.Arrays.hashCode(values);
        }
    }

    /**
     * Cached under the same lock as {@link #reset}, so a reload between making an id and caching it
     * cannot leave the cache naming an id the registry has forgotten.
     */
    private static synchronized String makeBody(@Nullable BodyKey key, CompiledMove move, ExprEnv env, float slowScale, @Nullable Decks.Owner who, int lead)
    {
        String made = makeBody(move, env, slowScale, who, lead);
        if (key != null) BODIES.put(key, made);
        return made;
    }

    private static synchronized String makeBody(CompiledMove move, ExprEnv env, float slowScale, @Nullable Decks.Owner who, int lead)
    {
        AbilitySet set = who != null ? who.set() : null;
        AbilitySet.Instance owner = who != null ? who.instance() : null;
        String cancel = cancel();
        boolean settles = Casts.settles(move);

        // A held move: activation, then one indefinite step that lasts while the key is down and holds
        // the activation animation for as long.
        String hold = null;
        if (move.until == CompiledMove.Until.RELEASE)
        {
            float speed = Math.max(0f, move.activeMoveSpeed.eval(env));
            ShellInteractions.Style style = style(move, null, false);
            Float2ObjectOpenHashMap<String> next = new Float2ObjectOpenHashMap<>();
            next.put(0f, stop());
            hold = stage("hold|" + Math.round(speed * 100f) + "|" + describe(move.activateAnimation) + "|" + describe(style), next, cancel, true, speed,
                ShellInteractions.effects(move.activateAnimation, null, true), style);
        }

        // The activation. A Dodge-key move animates from the server once the press settles.
        CompiledMove.Anim anim = hold != null || settles ? null : move.activateAnimation;
        String sound = settles ? null : move.activateSound;
        String camera = settles ? null : move.activateCamera;
        String release = id("r", "release|" + describe(anim) + "|" + sound + "|" + camera + "|" + move.activateMoveSpeed + "|" + move.activateRunTime + "|" + move.confirm + "|" + hold);
        if (REGISTERED.add(release))
            register(List.of(ShellInteractions.Release.of(release, move.confirm, hold, ShellInteractions.effects(anim, sound, camera, false),
                move.activateRunTime, move.activateMoveSpeed, -1, -1, -1)), List.of(), release);

        // Weapon strings: a native Chaining step per release bracket that has a Chain, so the client picks
        // the next swing and plays it the moment the key is let go, as a sword does. Bracket b = released
        // with b stages reached; a bracket without one plays the move's own activation. When the player's
        // presses so far plus this bracket's (a tap or a hold) would spell a pattern, the bracket plays that
        // special instead; the binder rebinds after every press and when the presses lapse.
        int n = Decks.charges(set, owner, move) ? move.stages.length : 0;
        String[] bracket = new String[n + 1];
        for (int b = 0; b <= n; b++)
        {
            Decks.SpecialCard sp = who != null ? Decks.match(set, owner, move.tokenFor(b), who.now(), who.tps()) : null;
            if (sp != null)
            {
                bracket[b] = special(sp, b, move.confirm);
                continue;
            }
            CompiledMove.Chain c = move.chainFor(b);
            String chained = c != null ? chain(c, b, move.confirm, set, owner) : null;
            bracket[b] = chained != null ? chained : release;
        }
        // SteerOnRelease: the engine's movement check runs in front of every release, so the client reports which
        // way its keys steer at the moment the move goes off (a charge's data slot is its own, never the keys').
        if (move.steerOnRelease)
        {
            for (int b = 0; b <= n; b++) bracket[b] = steer(bracket[b]);
        }
        if (n == 0) return bracket[0];

        // One step per stage, so each stage's animation and slow are the client's own; built back to
        // front so each step can name the next. The top holds there (Hang) with the hold animation.
        CompiledMove.Anim top = move.holdAnimation != null ? move.holdAnimation : move.chargeAnimation;
        String after = null;
        if (move.hang)
        {
            float speed = Bake.stageSpeed(move.stages[n - 1].moveSpeed().eval(env), slowScale);
            ShellInteractions.Style style = style(move, move.stages[n - 1], false);
            Float2ObjectOpenHashMap<String> next = new Float2ObjectOpenHashMap<>();
            next.put(0f, bracket[n]);
            after = stage("hang|" + Math.round(speed * 100f) + "|" + describe(top) + "|" + describe(style) + "|" + bracket[n], next, cancel, true, speed,
                ShellInteractions.effects(top, null, true), style);
        }
        for (int k = n; k >= 1; k--)
        {
            CompiledMove.Stage s = move.stages[k - 1];
            float seconds = Math.max(0.05f, s.time().eval(env));
            float speed = Bake.stageSpeed(s.moveSpeed().eval(env), slowScale);
            CompiledMove.Anim look = s.animation() != null ? s.animation() : move.chargeAnimation;
            ShellInteractions.Style style = style(move, s, true);
            // Let go during this step: k - 1 stages reached.
            String early = bracket[k - 1];
            Float2ObjectOpenHashMap<String> next = new Float2ObjectOpenHashMap<>();
            next.put(0f, early);
            // Whole ticks, so values that round to the same tick are one step.
            // The first step is short by what the slot key's commit hold already spent of it.
            float at = Math.max(1, Math.round(seconds * 30f) - (k == 1 ? lead : 0)) / 30f;
            next.put(at, after != null ? after : bracket[n]);
            after = stage("stage|" + Math.round(at * 30f) + "|" + Math.round(speed * 100f) + "|" + describe(look) + "|" + describe(style) + "|" + early + "|" + after,
                next, cancel, false, speed, ShellInteractions.effects(look, null, true), style);
        }
        return after;
    }

    /**
     * A Chain as a native Chaining step over one release per swing (each claiming {@code claim} stages and
     * naming its step), or null when it has nothing to play. A deck's swings are its playable cards'
     * activations for this player ({@code set}/{@code owner}; null = the deck's defaults, for the startup
     * pass), so the same deck is the same chain for everyone and a new deck is made when it is first bound.
     */
    @Nullable
    private static String chain(CompiledMove.Chain chain, int claim, boolean confirm, @Nullable AbilitySet set, @Nullable AbilitySet.Instance owner)
    {
        CompiledMove.ChainStep[] looks = chain.isDeck()
            ? Decks.cards(set, owner, chain).stream().map(c -> Decks.look(c.move())).toArray(CompiledMove.ChainStep[]::new)
            : chain.steps();
        if (looks.length == 0) return null;
        String[] steps = new String[looks.length];
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < steps.length; i++)
        {
            CompiledMove.ChainStep s = looks[i];
            steps[i] = id("r", "chain|" + claim + "|" + i + "|" + describe(s.animation()) + "|" + s.sound() + "|" + s.cameraEffect() + "|" + s.runTime() + "|" + s.moveSpeed() + "|" + confirm);
            if (REGISTERED.add(steps[i]))
                register(List.of(ShellInteractions.Release.of(steps[i], confirm, null, ShellInteractions.effects(s.animation(), s.sound(), s.cameraEffect(), false),
                    s.runTime(), s.moveSpeed(), claim, i, -1)), List.of(), steps[i]);
            sig.append(steps[i]).append(',');
        }
        String id = id("chain", "chain|" + chain.within() + "|" + sig);
        if (REGISTERED.add(id)) register(List.of(new ShellInteractions.Chain(id, chain.within(), steps)), List.of(), id);
        return id;
    }

    /** A special's swing: one release claiming {@code claim} stages and naming its pattern slot. */
    private static String special(Decks.SpecialCard sp, int claim, boolean confirm)
    {
        CompiledMove.ChainStep s = Decks.look(sp.card().move());
        String id = id("r", "special|" + claim + "|" + sp.slot() + "|" + describe(s.animation()) + "|" + s.sound() + "|" + s.cameraEffect() + "|" + s.runTime() + "|" + s.moveSpeed() + "|" + confirm);
        if (REGISTERED.add(id))
            register(List.of(ShellInteractions.Release.of(id, confirm, null, ShellInteractions.effects(s.animation(), s.sound(), s.cameraEffect(), false),
                s.runTime(), s.moveSpeed(), claim, -1, sp.slot())), List.of(), id);
        return id;
    }

    private static String stage(String description, Float2ObjectOpenHashMap<String> next, String failed, boolean indefinite, float speed,
                                @Nullable InteractionEffects effects, ShellInteractions.Style style)
    {
        String id = id("s", description);
        if (REGISTERED.add(id)) register(List.of(new ShellInteractions.Stage(id, next, failed, indefinite, speed, effects, style)), List.of(), id);
        return id;
    }

    /** A native movement check in front of {@code next}: the client reports its keys' steer and every branch continues there. */
    private static String steer(String next)
    {
        String id = id("steer", "steer|" + next);
        if (REGISTERED.add(id)) register(List.of(new ShellInteractions.Steer(id, next)), List.of(), id);
        return id;
    }

    /** A charge or hold step's behaviour: the move's interruption rules, the stage's mouse and camera. */
    private static ShellInteractions.Style style(CompiledMove move, @Nullable CompiledMove.Stage stage, boolean progress)
    {
        ChargingDelay delay = null;
        CompiledMove.Pushback p = move.pushback;
        if (p != null) delay = new ChargingDelay(p.minDelay(), p.maxDelay(), p.maxTotal(), p.minDamage(), p.maxDamage());
        return new ShellInteractions.Style(progress && Ability7.config().clientChargeBar(), move.failOnDamage, move.cancelOnOtherClick, delay,
            stage != null ? stage.mouseSensitivity() : 1f, stage != null ? stage.mouseSensitivityDuration() : 0.25f,
            stage != null ? stage.camera() : null);
    }

    private static String describe(ShellInteractions.Style s)
    {
        ChargingDelay d = s.delay();
        return s.displayProgress() + "," + s.failOnDamage() + "," + s.cancelOnOtherClick() + ","
            + (d == null ? "-" : d.minDelay + "/" + d.maxDelay + "/" + d.maxTotalDelay + "/" + d.minHealth + "/" + d.maxHealth) + ","
            + s.mouseTarget() + "/" + s.mouseDuration() + "," + (s.camera() == null ? "-" : Integer.toHexString(System.identityHashCode(s.camera())));
    }

    // ======================== KEY ROOTS ========================
    public enum EntryKind { GATE, DENIED, TAP }

    /**
     * One candidate on a key, most specific first: its body (or refused), the native conditions the
     * client checks first, whether the server must check more (a round trip, falling through when
     * false), whether it starts with the Dodge key's steer check, and whether it runs on the parallel lane.
     */
    public record Entry(EntryKind kind, @Nullable String body, int index, int[] movement, boolean[] movementValue, boolean server, boolean settles, boolean parallel)
    {
        /** By content, arrays included: entries are the key-root cache's key. */
        @Override
        public boolean equals(Object o)
        {
            return o instanceof Entry e && e.kind == kind && e.index == index && e.server == server && e.settles == settles && e.parallel == parallel
                && java.util.Objects.equals(e.body, body) && java.util.Arrays.equals(e.movement, movement) && java.util.Arrays.equals(e.movementValue, movementValue);
        }

        @Override
        public int hashCode()
        {
            int h = java.util.Objects.hash(kind, body, index, server, settles, parallel);
            return (h * 31 + java.util.Arrays.hashCode(movement)) * 31 + java.util.Arrays.hashCode(movementValue);
        }
    }

    /** @return the root id a key binds to: the candidates tried in order, falling through on failure */
    public static String keyRoot(List<Entry> entries)
    {
        String made = KEY_ROOTS.get(entries);
        if (made != null) return made;
        return cacheKeyRoot(entries);
    }

    /** Made and cached under {@link #reset}'s lock (see {@link #makeBody(BodyKey, CompiledMove, ExprEnv, float, Decks.Owner)}). */
    private static synchronized String cacheKeyRoot(List<Entry> entries)
    {
        String made = makeKeyRoot(entries);
        KEY_ROOTS.put(List.copyOf(entries), made);
        return made;
    }

    /**
     * A slot key's root under {@code FocusKeys}: a {@link ShellInteractions.Focus} step, then the key's
     * candidates as {@link #keyRoot} would run them (none: the press only focuses). With {@code holdTicks} (see
     * {@link #slotHoldTicks}) the candidates wait behind that hold: let go sooner and the press was a tap, which only
     * focuses or puts down and is counted for a double tap. Their bodies were made with that lead and their gates
     * date the charge back by it, so the charge takes exactly as long as it would have from the key-down.
     */
    public static String focusRoot(List<Entry> entries, int holdTicks)
    {
        int held = entries.isEmpty() ? 0 : Math.max(0, holdTicks);
        String made = FOCUS_ROOTS.get(new FocusKey(entries, held));
        if (made != null) return made;
        return cacheFocusRoot(entries, held);
    }

    /**
     * How long a slot key holds before pressing {@code first}, the move it would press, in ticks: 0 (it presses at once)
     * unless it charges ({@code charges}) and its {@code SlotHold} holds; never all of its first stage, so a stage is
     * left to show. Pull Orb's 1.5s step 1 shows from 0.35s and still lands at 1.5s.
     */
    public static int slotHoldTicks(@Nullable CompiledMove first, ExprEnv env, boolean charges) {
        return slotHoldTicks(first, env, charges, false);
    }

    /** @param assumeHeld take {@code SlotHold} as true (the startup pass, which cannot read a synced term) */
    public static int slotHoldTicks(@Nullable CompiledMove first, ExprEnv env, boolean charges, boolean assumeHeld)
    {
        float hold = Ability7.config().slotHold();
        if (first == null || !charges || first.stages.length == 0 || hold <= 0f) return 0;
        if (!assumeHeld && first.slotHold.eval(env) == 0f) return 0;
        int stage = Math.max(1, Math.round(Math.max(0.05f, first.stages[0].time().eval(env)) * 30f));
        return Math.max(0, Math.min(Math.max(1, Math.round(hold * 30f)), stage - 1));
    }

    private record FocusKey(List<Entry> entries, int held) {}

    private static final ConcurrentHashMap<FocusKey, String> FOCUS_ROOTS = new ConcurrentHashMap<>();

    private static synchronized String cacheFocusRoot(List<Entry> entries, int held)
    {
        String made = makeKeyRoot(entries, true, held);
        FOCUS_ROOTS.put(new FocusKey(List.copyOf(entries), held), made);
        return made;
    }

    private static synchronized String makeKeyRoot(List<Entry> entries) {
        return makeKeyRoot(entries, false, 0);
    }

    private static synchronized String makeKeyRoot(List<Entry> entries, boolean focus, int holdTicks)
    {
        StringBuilder sig = new StringBuilder(focus ? "F|" + holdTicks + "|" : "");
        for (Entry e : entries)
        {
            sig.append(e.kind()).append('|').append(e.parallel() ? "P|" : "").append(e.body()).append('|').append(e.index()).append('|').append(e.server()).append('|').append(e.settles()).append('|');
            for (int i = 0; i < e.movement().length; i++) sig.append(e.movement()[i]).append(e.movementValue()[i] ? '+' : '-');
            sig.append(';');
        }
        String rootId = id("key", sig.toString());
        if (REGISTERED.contains(rootId)) return rootId;

        List<Interaction> out = new ArrayList<>();
        // With no candidates the focus step is the whole chain.
        String fallthrough = entries.isEmpty() ? null : denied();
        // Back to front: each candidate's failure falls to the next one's first step.
        for (int c = entries.size() - 1; c >= 0; c--)
        {
            Entry e = entries.get(c);
            String step;
            if (e.kind() == EntryKind.DENIED) step = denied(e.index());
            else if (e.kind() == EntryKind.TAP) step = tapProbe(e.index());
            else
            {
                String failed = e.server() ? fallthrough : null;
                String gate = id("g", "gate|" + e.index() + "|" + e.server() + "|" + e.body() + "|" + failed + (holdTicks > 0 ? "|lead" + holdTicks : ""));
                if (REGISTERED.add(gate)) out.add(new ShellInteractions.Gate(gate, e.index(), e.server(), e.body(), failed, holdTicks));
                step = gate;
                if (e.settles())
                {
                    String steer = id("steer", "steer|" + gate);
                    if (REGISTERED.add(steer)) out.add(new ShellInteractions.Steer(steer, gate));
                    step = steer;
                }
            }
            for (int a = e.movement().length - 1; a >= 0; a--)
            {
                String key = conditionKey(e.movement()[a]);
                if (key == null) continue;
                String cond = id("c", "cond|" + key + "|" + e.movementValue()[a] + "|" + step + "|" + fallthrough);
                if (REGISTERED.add(cond)) out.add(ShellInteractions.Condition.of(cond, key, e.movementValue()[a], step, fallthrough));
                step = cond;
            }
            fallthrough = step;
        }
        if (holdTicks > 0)
        {
            // Held to the commit: the candidates. Let go before it: a tap, counted for the ability's double tap.
            String commit = id("commit", "commit|" + fallthrough);
            if (REGISTERED.add(commit)) out.add(new ShellInteractions.Commit(commit, fallthrough));
            Float2ObjectOpenHashMap<String> next = new Float2ObjectOpenHashMap<>();
            next.put(0f, tapProbe(0));
            next.put(holdTicks / 30f, commit);
            ShellInteractions.Style style = new ShellInteractions.Style(false, false, false, null, 1f, 0.25f, null);
            // Queued with the commit it names, not ahead of it as stage() would.
            String hold = id("s", "slot-hold|" + holdTicks + "|" + commit);
            if (REGISTERED.add(hold)) out.add(new ShellInteractions.Stage(hold, next, null, false, 1f, null, style));
            fallthrough = hold;
        }
        if (focus)
        {
            // Pressed at once and judged here: the cast being over already settles a tap (ShellInteractions.Focus#early).
            boolean early = holdTicks <= 0 && entries.stream().noneMatch(Entry::server);
            String step = id("focus", "focus|" + early + "|" + fallthrough);
            if (REGISTERED.add(step)) out.add(new ShellInteractions.Focus(step, fallthrough, early));
            fallthrough = step;
        }
        REGISTERED.add(rootId);
        boolean free = entries.stream().anyMatch(Entry::parallel);
        HEADS.put(rootId, new Head(fallthrough, free));
        register(out, List.of(new KeyRoot(rootId, fallthrough, free)), rootId);
        return rootId;
    }

    /** A generated key root's first step, and whether it is free of the engine's blocking rules. */
    private record Head(String first, boolean free) {}

    private static final ConcurrentHashMap<String, Head> HEADS = new ConcurrentHashMap<>();

    /**
     * {@code rootId} behind the engine's own Use steps: a press at a usable block (a door, a chest) or an entity (an NPC)
     * does that, and only a press that found neither runs the ability's chain. A root this did not make is returned as is.
     */
    public static String nativeUseFirst(String rootId)
    {
        String id = PREFIX + "use/" + rootId.substring(PREFIX.length());
        if (REGISTERED.contains(id)) return id;
        return makeNativeUseFirst(rootId, id);
    }

    private static synchronized String makeNativeUseFirst(String rootId, String id)
    {
        if (REGISTERED.contains(id)) return id;
        Head head = HEADS.get(rootId);
        if (head == null) return rootId;
        // Harvest last, as the engine's chain has it: it only takes blocks made to be picked up (rocks, sticks), so a
        // press at anything else still reaches the ability.
        String harvest = id("use-harvest", "use-harvest|" + head.first());
        String entity = id("use-entity", "use-entity|" + harvest);
        String block = id("use-block", "use-block|" + entity);
        // Led by a plain step, as the engine's own Use (Unarmed/Interactions/Empty.json) and every Use chain that keeps
        // doors working is: a root that opens on UseBlock itself lost the door to the ability.
        String lead = id("use-lead", "use-lead|" + block);
        List<Interaction> out = new ArrayList<>();
        if (REGISTERED.add(harvest)) out.add(ShellInteractions.UseHarvest.of(harvest, head.first()));
        if (REGISTERED.add(entity)) out.add(ShellInteractions.UseEntity.of(entity, harvest));
        if (REGISTERED.add(block)) out.add(ShellInteractions.UseBlock.of(block, entity));
        if (REGISTERED.add(lead)) out.add(ShellInteractions.UseLead.of(lead, block));
        REGISTERED.add(id);
        register(out, List.of(new KeyRoot(id, lead, head.free())), id);
        return id;
    }

    @Nullable
    private static String conditionKey(int movement)
    {
        return switch (movement)
        {
            case Symbol.M_SNEAKING -> "Crouching";
            case Symbol.M_RUNNING -> "Running";
            case Symbol.M_JUMPING -> "Jumping";
            case Symbol.M_SWIMMING -> "Swimming";
            case Symbol.M_FLYING -> "Flying";
            case Symbol.M_GLIDING -> "Gliding";
            default -> null;
        };
    }

    /**
     * A generated key root. {@code RequireNewClick}: without it the client re-runs a finished chain for as
     * long as the key is held, so one held press became a train of presses (a dodge, then an air dash
     * off its own hop; a bash, then the follow-up the rebind exposed).
     */
    private static final class KeyRoot extends RootInteraction
    {
        /** Blocked by nothing: the engine's default blocks Primary, Secondary, Use and Ability1-4 while any of them runs. */
        private static final InteractionRules UNBLOCKED = InteractionRules.CODEC.decode(BsonDocument.parse("{ \"BlockedBy\": [] }"), EmptyExtraInfo.EMPTY);

        /** @param free the key has a Parallel move, so it must start while another key's chain is held */
        KeyRoot(String id, String first, boolean free)
        {
            super(id, first);
            this.requireNewClick = true;
            // A click while this key's chain still runs (a Chain swing's RunTime) waits and fires when it
            // ends, as a weapon's does, instead of being lost.
            this.clickQueuingTimeout = Ability7.config().clickQueue();
            if (free) this.rules = UNBLOCKED;
        }

        KeyRoot(String id, String first) {
            this(id, first, false);
        }
    }

    // ======================== REGISTRATION ========================
    /**
     * Queues interactions and roots for the registrar thread (interactions first: a root compiles its
     * operations from interactions already loaded). {@code readyId} becomes bindable once it is in.
     * During the startup pass everything joins one batch instead.
     */
    private static void register(List<? extends Interaction> interactions, List<RootInteraction> roots, String readyId)
    {
        INTERACTIONS.addAndGet(interactions.size());
        ROOTS.addAndGet(roots.size());
        Batch batch = BATCH.get();
        if (batch != null)
        {
            batch.interactions().addAll(interactions);
            batch.roots().addAll(roots);
            batch.ready().add(readyId);
            return;
        }
        RUNTIME.addAndGet(interactions.size() + roots.size());
        Casts.trace("shell made at runtime: %s (%d interactions, %d roots)", readyId, interactions.size(), roots.size());
        List<Interaction> i = new ArrayList<>(interactions);
        List<RootInteraction> r = new ArrayList<>(roots);
        REGISTRAR.execute(() -> load(i, r, List.of(readyId)));
    }

    private static void load(List<Interaction> interactions, List<RootInteraction> roots, List<String> ready)
    {
        try
        {
            if (!interactions.isEmpty()) Interaction.getAssetStore().loadAssets(PACK, interactions);
            if (!roots.isEmpty()) RootInteraction.getAssetStore().loadAssets(PACK, roots);
            READY.addAll(ready);
        }
        catch (RuntimeException e)
        {
            LOGGER.atSevere().withCause(e).log("[ability7] registering generated interactions failed");
        }
    }

    /**
     * Makes every chain and key root the content can need, for every ability at every level, in one
     * batch on the registrar thread. Run at startup (no world ticks yet) and after an asset reload.
     */
    public static void prewarmAsync()
    {
        REGISTRAR.execute(() ->
        {
            long started = System.nanoTime();
            Batch batch = new Batch(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            BATCH.set(batch);
            try
            {
                stopRoot();
                cycleRoot();
                ShellPrewarm.run();
            }
            catch (RuntimeException e)
            {
                LOGGER.atSevere().withCause(e).log("[ability7] pre-generating chains failed; they will be made on first use");
            }
            finally
            {
                BATCH.remove();
            }
            load(batch.interactions(), batch.roots(), batch.ready());
            LOGGER.atInfo().log("[ability7] pre-generated %d interactions and %d key roots in %d ms",
                batch.interactions().size(), batch.roots().size(), (System.nanoTime() - started) / 1_000_000);
        });
    }
}
