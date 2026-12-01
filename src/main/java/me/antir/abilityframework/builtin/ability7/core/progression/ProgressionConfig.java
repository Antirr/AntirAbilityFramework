package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * The {@code "Progression"} section of ability7's config: the defaults an ability's own
 * {@code Progression} block falls back on, and the near-death rule behind the {@code NearDeath} trigger.
 *
 * <pre>
 * "Progression": {
 *   "XpToNext": "50 + 50 * Level",
 *   "Notify": { "Experience": ["Toast"], "LevelUp": ["Title"], "Learned": ["Chat", "Title"] },
 *   "XpToastSeconds": 4, "XpToastInterval": 0.25, "TitleSeconds": 3,
 *   "UnlockSweepSeconds": 5, "WitnessCooldownSeconds": 1,
 *   "NearDeath": { "Below": 0.05, "Seconds": 2, "Recover": 0.5, "NeedsAttacker": true, "AttackerWindow": 3 }
 * }
 * </pre>
 */
public final class ProgressionConfig
{
    public static final BuilderCodec<NearDeath> NEAR_DEATH_CODEC = BuilderCodec.builder(NearDeath.class, NearDeath::new)
        .append(new KeyedCodec<>("Below", Codec.FLOAT), (c, v) -> c.below = v, c -> c.below)
        .documentation("Health ratio (0..1) at or under which an entity is near death.").add()
        .append(new KeyedCodec<>("Seconds", Codec.FLOAT), (c, v) -> c.seconds = v, c -> c.seconds)
        .documentation("How long it must stay near death for the brush to count.").add()
        .append(new KeyedCodec<>("Recover", Codec.FLOAT), (c, v) -> c.recover = v, c -> c.recover)
        .documentation("Health ratio it must climb back to; reaching it raises the NearDeath trigger.").add()
        .append(new KeyedCodec<>("NeedsAttacker", Codec.BOOLEAN), (c, v) -> c.needsAttacker = v, c -> c.needsAttacker)
        .documentation("Only a brush another entity caused counts (not its own abilities, not a fall).").add()
        .append(new KeyedCodec<>("AttackerWindow", Codec.FLOAT), (c, v) -> c.attackerWindow = v, c -> c.attackerWindow)
        .documentation("Seconds before dropping near death in which a hit from another entity still counts as the cause.").add()
        .build();

    public static final BuilderCodec<Notices> NOTICES_CODEC = BuilderCodec.builder(Notices.class, Notices::new)
        .append(new KeyedCodec<>("Experience", Codec.STRING_ARRAY), (c, v) -> c.experience = v, c -> c.experience)
        .documentation("Channels for experience gained: any of Chat, Toast, Title.").add()
        .append(new KeyedCodec<>("LevelUp", Codec.STRING_ARRAY), (c, v) -> c.levelUp = v, c -> c.levelUp).add()
        .append(new KeyedCodec<>("Learned", Codec.STRING_ARRAY), (c, v) -> c.learned = v, c -> c.learned).add()
        .build();

    public static final BuilderCodec<ProgressionConfig> CODEC = BuilderCodec.builder(ProgressionConfig.class, ProgressionConfig::new)
        .append(new KeyedCodec<>("XpToNext", Codec.STRING), (c, v) -> c.xpToNext = v, c -> c.xpToNext)
        .documentation("Experience from one level to the next, for abilities that do not say. Reads Level, params and Config.").add()
        .append(new KeyedCodec<>("Notify", NOTICES_CODEC), (c, v) -> c.notify = v, c -> c.notify)
        .documentation("Default channels per event; an ability's Progression.Notify overrides them.").add()
        .append(new KeyedCodec<>("XpToastSeconds", Codec.FLOAT), (c, v) -> c.xpToastSeconds = v, c -> c.xpToastSeconds)
        .documentation("Experience gained within this many seconds of the last gain adds up on the same toast.").add()
        .append(new KeyedCodec<>("XpToastInterval", Codec.FLOAT), (c, v) -> c.xpToastInterval = v, c -> c.xpToastInterval)
        .documentation("At most one toast update per ability this often (a multi-hit gains every tick).").add()
        .append(new KeyedCodec<>("TitleSeconds", Codec.FLOAT), (c, v) -> c.titleSeconds = v, c -> c.titleSeconds).add()
        .append(new KeyedCodec<>("UnlockSweepSeconds", Codec.FLOAT), (c, v) -> c.unlockSweepSeconds = v, c -> c.unlockSweepSeconds)
        .documentation("How often a player's untriggered Unlock gates are re-checked on their own (0 = only on events).").add()
        .append(new KeyedCodec<>("WitnessCooldownSeconds", Codec.FLOAT), (c, v) -> c.witnessCooldownSeconds = v, c -> c.witnessCooldownSeconds)
        .documentation("One ability witnessed again within this many seconds counts once (a multi-hit is one sighting).").add()
        .append(new KeyedCodec<>("NearDeath", NEAR_DEATH_CODEC), (c, v) -> c.nearDeath = v, c -> c.nearDeath).add()
        .build();

    private String xpToNext = "50 + 50 * Level";
    private Notices notify = new Notices();
    private float xpToastSeconds = 4f;
    private float xpToastInterval = 0.25f;
    private float titleSeconds = 3f;
    private float unlockSweepSeconds = 5f;
    private float witnessCooldownSeconds = 1f;
    private NearDeath nearDeath = new NearDeath();

    public String xpToNext() {
        return xpToNext != null && !xpToNext.isBlank() ? xpToNext : "50 + 50 * Level";
    }

    public Notices notices() {
        return notify != null ? notify : new Notices();
    }

    public float xpToastSeconds() {
        return Math.max(0f, xpToastSeconds);
    }

    public float xpToastInterval() {
        return Math.max(0f, xpToastInterval);
    }

    public float titleSeconds() {
        return Math.max(0.5f, titleSeconds);
    }

    public float unlockSweepSeconds() {
        return Math.max(0f, unlockSweepSeconds);
    }

    public float witnessCooldownSeconds() {
        return Math.max(0f, witnessCooldownSeconds);
    }

    public NearDeath nearDeath() {
        return nearDeath != null ? nearDeath : new NearDeath();
    }

    /** Default notice channels, as names; {@link ProgressNotices#channels} reads them. */
    public static final class Notices
    {
        private String[] experience = { "Toast" };
        private String[] levelUp = { "Title" };
        private String[] learned = { "Chat", "Title" };

        public int experience() {
            return ProgressNotices.channels(experience);
        }

        public int levelUp() {
            return ProgressNotices.channels(levelUp);
        }

        public int learned() {
            return ProgressNotices.channels(learned);
        }
    }

    public static final class NearDeath
    {
        private float below = 0.05f;
        private float seconds = 2f;
        private float recover = 0.5f;
        private boolean needsAttacker = true;
        private float attackerWindow = 3f;

        public float below() {
            return below;
        }

        public float seconds() {
            return Math.max(0f, seconds);
        }

        public float recover() {
            return Math.max(below, recover);
        }

        public boolean needsAttacker() {
            return needsAttacker;
        }

        public float attackerWindow() {
            return Math.max(0f, attackerWindow);
        }
    }
}
