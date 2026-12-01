package me.antir.abilityframework.builtin.ability7.core;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.protocol.InteractionType;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressionConfig;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The server config (file {@code mods/me.antir_Ability7/config.json}). {@code Values} is what
 * {@code Config.<Key>} reads in formulas: a BAKE-class value, rebaked when the config reloads, so one
 * edit retimes every stage that reads it.
 *
 * <pre>
 * { "ShellDriver": "Chained", "LoadoutSize": 4, "CancelOnOtherClick": false,
 *   "Values": { "ChantTime": 0.6, "BlueDrainInterval": 1.0, "Domain.Radius": 20 } }
 * </pre>
 */
public final class Ability7Config
{
    public static final BuilderCodec<Ability7Config> CODEC = BuilderCodec.builder(Ability7Config.class, Ability7Config::new)
        .append(new KeyedCodec<>("ShellDriver", Codec.STRING), (c, v) -> c.shellDriver = v, c -> c.shellDriver)
        .documentation("Retired: every charge now runs one native step per stage (shared chains), and the bar is ability7's HUD.").add()
        .append(new KeyedCodec<>("ChainLostTicks", Codec.INTEGER), (c, v) -> c.chainLostTicks = v, c -> c.chainLostTicks)
        .documentation("A charging cast whose chain has not ticked for this many ticks ends with ChainLost.").add()
        .append(new KeyedCodec<>("ReleaseGraceSeconds", Codec.FLOAT), (c, v) -> c.releaseGrace = v, c -> c.releaseGrace)
        .documentation("How far ahead of the server's clock a client's release may claim a stage.").add()
        .append(new KeyedCodec<>("ClickQueueSeconds", Codec.FLOAT), (c, v) -> c.clickQueue = v, c -> c.clickQueue)
        .documentation("A press made while the key's chain still runs (a Chain step's RunTime) is held this long and fired when it ends, as native weapons queue a click (0.2).").add()
        .append(new KeyedCodec<>("RecoverGraceSeconds", Codec.FLOAT), (c, v) -> c.recoverGrace = v, c -> c.recoverGrace)
        .documentation("A press arriving this close to the end of a Recover ends it and starts, instead of being refused: the client's chain and the server's Recover never end on the same tick.").add()
        .append(new KeyedCodec<>("LoadoutSize", Codec.INTEGER), (c, v) -> c.loadoutSize = v, c -> c.loadoutSize)
        .documentation("Slots per loadout bar: how many equipped abilities a bar holds (the SlotKeys reach the first ones).").add()
        .append(new KeyedCodec<>("Bars", new com.hypixel.hytale.codec.codecs.array.ArrayCodec<>(Bar.CODEC, Bar[]::new)), (c, v) -> c.bars = v, c -> c.bars)
        .documentation("Loadout bars, each LoadoutSize slots: [{ \"Name\": \"Techniques\", \"Accepts\": [\"Technique\"] }]. One bar is active at a time (cycled with the CycleKey, Pick by default, or the CycleBar op); only its abilities bind keys. Accepts lists labels (a label also accepts its children); empty accepts anything. Absent: the host's bars, else one unnamed bar.").add()
        .append(new KeyedCodec<>("FocusKeys", Codec.BOOLEAN), (c, v) -> c.focusKeys = v, c -> c.focusKeys)
        .documentation("The slot keys (SlotKeys) focus the equipped ability in that loadout slot and press its Use moves; the other keys (Primary, Secondary, Pick, Ability4, Dodge) run the focused ability's moves. A second tap of the focused slot key puts it down. Off: the last equipped ability claiming a key owns it.").add()
        .append(new KeyedCodec<>("SlotKeys", Codec.STRING_ARRAY), (c, v) -> c.setSlotKeys(v), c -> c.slotKeyNames())
        .documentation("The keys that press loadout slots 1..n of the active bar, in order (default Ability1, Ability2, Ability3, Use). A key left off the list (Ability4 by default, the Alt key) is an ordinary move key the focused ability may claim.").add()
        .append(new KeyedCodec<>("CycleKey", Codec.STRING), (c, v) -> c.setCycleKey(v), c -> c.cycleKey != null ? c.cycleKey.name() : "")
        .documentation("The key that steps to the next loadout bar when no ability offers a move on it (default Pick; \"\" for none). Crouching steps back.").add()
        .append(new KeyedCodec<>("CancelOnOtherClick", Codec.BOOLEAN), (c, v) -> c.cancelOnOtherClick = v, c -> c.cancelOnOtherClick)
        .documentation("Default for moves that do not say: pressing another key cancels the running cast.").add()
        .append(new KeyedCodec<>("DodgeSettleStill", Codec.FLOAT), (c, v) -> c.dodgeSettleStill = v, c -> c.dodgeSettleStill)
        .documentation("Dodge key from a stop: seconds to wait for the sprint flag before calling it a dodge.").add()
        .append(new KeyedCodec<>("DodgeSettleMoving", Codec.FLOAT), (c, v) -> c.dodgeSettleMoving = v, c -> c.dodgeSettleMoving)
        .documentation("Dodge key in motion: seconds before the first look at the sprint flag.").add()
        .append(new KeyedCodec<>("DodgePollEvery", Codec.FLOAT), (c, v) -> c.dodgePollEvery = v, c -> c.dodgePollEvery).add()
        .append(new KeyedCodec<>("DodgePolls", Codec.INTEGER), (c, v) -> c.dodgePolls = v, c -> c.dodgePolls)
        .documentation("Dodge key in motion: how many more looks before a still-lit sprint flag means it was a run.").add()
        .append(new KeyedCodec<>("ClientChargeBar", Codec.BOOLEAN), (c, v) -> c.clientChargeBar = v, c -> c.clientChargeBar)
        .documentation("Show the engine's own charge bar too. Off: only ability7's HUD bar (one bar, a mark per stage, the stage name).").add()
        .append(new KeyedCodec<>("Debug", Codec.BOOLEAN), (c, v) -> c.debug = v, c -> c.debug)
        .documentation("Log every press, refusal, Dodge-key verdict, activation and end to the server log ([ability7] trace).").add()
        .append(new KeyedCodec<>("TapWindow", Codec.FLOAT), (c, v) -> c.tapWindow = v, c -> c.tapWindow)
        .documentation("Seconds between two presses of a key for a Taps: 2 move to take the second.").add()
        .append(new KeyedCodec<>("SlotHoldSeconds", Codec.FLOAT), (c, v) -> c.slotHold = v, c -> c.slotHold)
        .documentation("FocusKeys: how long a slot key is held before a CHARGED move on it (a chant) shows. Shorter is a tap, which only focuses or puts the ability down (and counts toward a Taps: 2 move). The hold is taken out of the first stage, never added to it. Uncharged slot moves, abilities whose moves are all on the slot key, and a move whose SlotHold is false press at once. 0 turns it off (0.35).").add()
        .append(new KeyedCodec<>("DodgeAllowance", Codec.INTEGER), (c, v) -> c.dodgeAllowance = v, c -> c.dodgeAllowance)
        .documentation("Dodge key: more presses than this within DodgeMemory of each other is a held key (the client repeats the press while held), not a dodge.").add()
        .append(new KeyedCodec<>("DodgeMemory", Codec.FLOAT), (c, v) -> c.dodgeMemory = v, c -> c.dodgeMemory).add()
        .append(new KeyedCodec<>("Values", new MapCodec<>(Codec.FLOAT, LinkedHashMap::new, false)), (c, v) -> c.values = v, c -> c.values)
        .documentation("Numbers formulas read as Config.<Key>.").add()
        .append(new KeyedCodec<>("Progression", ProgressionConfig.CODEC), (c, v) -> c.progression = v, c -> c.progression)
        .documentation("Experience, levels, unlocks and their notices (see ProgressionConfig).").add()
        .build();

    private static final Object2IntOpenHashMap<String> SLOTS = new Object2IntOpenHashMap<>();
    // Volatile: published from a config save on another thread, read by every world tick.
    private static volatile float[] slotValues = new float[0];

    static
    {
        SLOTS.defaultReturnValue(-1);
    }

    private String shellDriver = "Chained";
    private boolean clientChargeBar;
    private int loadoutSize = 4;
    @javax.annotation.Nullable
    private Bar[] bars;
    /** The bars a host mod ships as its default, used when the config authors none. */
    private static Bar[] hostBars = { new Bar("Loadout", new String[0]) };
    private boolean cancelOnOtherClick;
    private boolean focusKeys = true;
    private static final InteractionType[] DEFAULT_SLOT_KEYS = {
        InteractionType.Ability1, InteractionType.Ability2, InteractionType.Ability3, InteractionType.Use
    };
    private InteractionType[] slotKeys = DEFAULT_SLOT_KEYS;
    @javax.annotation.Nullable
    private InteractionType cycleKey = InteractionType.Pick;
    private float dodgeSettleStill = 0.20f;
    private float dodgeSettleMoving = 0.07f;
    private float dodgePollEvery = 0.034f;
    private int dodgePolls = 6;
    private int dodgeAllowance = 4;
    private float tapWindow = 0.4f;
    private float slotHold = 0.35f;
    private boolean debug = true;
    private float dodgeMemory = 0.45f;
    private int chainLostTicks = 20;
    private float releaseGrace = 0.25f;
    private float clickQueue = 0.2f;
    private float recoverGrace = 0.12f;
    private Map<String, Float> values = defaults();
    private ProgressionConfig progression = new ProgressionConfig();

    private static Map<String, Float> defaults()
    {
        Map<String, Float> m = new LinkedHashMap<>();
        m.put("ChantTime", 0.6f);
        m.put("BlueDrainInterval", 1.0f);
        return m;
    }

    public boolean chainedShell() {
        return "Chained".equalsIgnoreCase(shellDriver);
    }

    public int loadoutSize() {
        return Math.max(1, loadoutSize);
    }

    /** One loadout bar: a name the HUD shows and the labels it accepts (empty = anything). */
    public static final class Bar
    {
        public static final BuilderCodec<Bar> CODEC = BuilderCodec.builder(Bar.class, Bar::new)
            .append(new KeyedCodec<>("Name", Codec.STRING), (b, v) -> b.name = v, b -> b.name).add()
            .append(new KeyedCodec<>("Accepts", Codec.STRING_ARRAY), (b, v) -> b.accepts = v != null ? v : new String[0], b -> b.accepts).add()
            .build();

        private String name = "";
        private String[] accepts = new String[0];

        private Bar() {}

        public Bar(String name, String[] accepts)
        {
            this.name = name;
            this.accepts = accepts;
        }

        public String name() {
            return name != null ? name : "";
        }

        /** Whether an ability carrying {@code labels} may sit on this bar. */
        public boolean accepts(@javax.annotation.Nullable String[] labels)
        {
            if (accepts == null || accepts.length == 0) return true;
            if (labels == null) return false;
            for (String want : accepts)
                for (String have : labels)
                    if (have.equals(want) || have.startsWith(want + ".")) return true;
            return false;
        }
    }

    /** A host mod's default bars (ArcaneContent: two technique bars and a utility bar), when the config authors none. */
    public static void hostBars(Bar... defaults)
    {
        if (defaults != null && defaults.length > 0) hostBars = defaults;
    }

    public Bar[] bars() {
        return bars != null && bars.length > 0 ? bars : hostBars;
    }

    public int barCount() {
        return bars().length;
    }

    /** Every slot of every bar: what the saved loadout array is sized to. */
    public int loadoutTotal() {
        return loadoutSize() * barCount();
    }

    /** The bar a loadout slot belongs to. */
    public int barOf(int loadoutSlot) {
        return loadoutSlot < 0 ? -1 : loadoutSlot / loadoutSize();
    }

    public float dodgeSettleStill() {
        return dodgeSettleStill;
    }

    public float dodgeSettleMoving() {
        return dodgeSettleMoving;
    }

    public boolean clientChargeBar() {
        return clientChargeBar;
    }

    public boolean debug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public String shellDriver() {
        return chainedShell() ? "Chained" : "Single";
    }

    public void setShellDriver(String driver) {
        this.shellDriver = driver;
    }

    public float tapWindow() {
        return tapWindow;
    }

    public float slotHold() {
        return Math.max(0f, slotHold);
    }

    public int dodgeAllowance() {
        return Math.max(1, dodgeAllowance);
    }

    public float dodgeMemory() {
        return dodgeMemory;
    }

    public float dodgePollEvery() {
        return dodgePollEvery;
    }

    public int dodgePolls() {
        return Math.max(0, dodgePolls);
    }

    public boolean focusKeys() {
        return focusKeys;
    }

    /** The keys pressing loadout slots 1..n of the active bar. */
    public InteractionType[] slotKeys() {
        return slotKeys;
    }

    /** The key that cycles the loadout bar when nothing claims it, or null. */
    @javax.annotation.Nullable
    public InteractionType cycleKey() {
        return cycleKey;
    }

    private void setSlotKeys(@javax.annotation.Nullable String[] names)
    {
        if (names == null || names.length == 0)
        {
            slotKeys = DEFAULT_SLOT_KEYS;
            return;
        }
        java.util.List<InteractionType> keys = new java.util.ArrayList<>();
        for (String name : names)
        {
            InteractionType key = keyNamed(name);
            if (key != null && !keys.contains(key)) keys.add(key);
        }
        slotKeys = keys.isEmpty() ? DEFAULT_SLOT_KEYS : keys.toArray(InteractionType[]::new);
    }

    private String[] slotKeyNames()
    {
        String[] out = new String[slotKeys.length];
        for (int i = 0; i < out.length; i++) out[i] = slotKeys[i].name();
        return out;
    }

    private void setCycleKey(@javax.annotation.Nullable String name) {
        cycleKey = name == null ? InteractionType.Pick : keyNamed(name);
    }

    @javax.annotation.Nullable
    private static InteractionType keyNamed(String name)
    {
        for (InteractionType t : InteractionType.VALUES)
        {
            if (t.name().equalsIgnoreCase(name.trim())) return t;
        }
        return null;
    }

    public boolean cancelOnOtherClick() {
        return cancelOnOtherClick;
    }

    public int chainLostTicks() {
        return Math.max(2, chainLostTicks);
    }

    public float releaseGrace() {
        return releaseGrace;
    }

    public float clickQueue() {
        return Math.max(0f, clickQueue);
    }

    public float recoverGrace() {
        return Math.max(0f, recoverGrace);
    }

    public Map<String, Float> values() {
        return values != null ? values : Map.of();
    }

    public ProgressionConfig progression() {
        return progression != null ? progression : new ProgressionConfig();
    }

    /**
     * Values a host mod owns (its own config file), readable as {@code Config.<Key>} like this config's
     * {@code Values}; a key in both reads this config's. Publish before abilities compile (a plugin's
     * setup), and again whenever the host's config reloads, then call {@code Ability7Module.hostConfigChanged()} so
     * what was baked from the old values is baked again.
     */
    private static final Map<String, Float> HOST = new java.util.concurrent.ConcurrentHashMap<>();

    public static void host(String key, float value)
    {
        HOST.put(key, value);
        me.antir.abilityframework.builtin.ability7.Ability7.config().publish();
    }

    /** Publishes this config's values to the slot table formulas read. Call on load and reload. */
    public synchronized void publish()
    {
        for (String k : HOST.keySet())
        {
            if (SLOTS.getInt(k) < 0) SLOTS.put(k, SLOTS.size());
        }
        for (Map.Entry<String, Float> e : values().entrySet())
        {
            if (SLOTS.getInt(e.getKey()) < 0) SLOTS.put(e.getKey(), SLOTS.size());
        }
        float[] next = new float[SLOTS.size()];
        for (it.unimi.dsi.fastutil.objects.Object2IntMap.Entry<String> e : SLOTS.object2IntEntrySet())
        {
            Float v = values().get(e.getKey());
            if (v == null) v = HOST.get(e.getKey());
            next[e.getIntValue()] = v != null ? v : 0f;
        }
        slotValues = next;
    }

    /** Slot of a key, or -1 when the config does not define it (a load error at the formula). */
    public static int slot(String key) {
        return SLOTS.getInt(key);
    }

    public static float value(int slot)
    {
        float[] v = slotValues;
        return slot >= 0 && slot < v.length ? v[slot] : 0f;
    }
}
