package me.antir.abilityframework.builtin.titles.config;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Controls where equipped titles are displayed.
 * Stored at {@code title-display.json} in the plugin data directory.
 *
 * <p>Format strings support {@code {title}} and {@code {name}} placeholders.
 */
public class TitleDisplayConfig
{
    @Nonnull
    public static final BuilderCodec<TitleDisplayConfig> CODEC = BuilderCodec.builder(TitleDisplayConfig.class, TitleDisplayConfig::new)
            .append(new KeyedCodec<>("ShowInNameplate", Codec.BOOLEAN), (cfg, value) -> cfg.showInNameplate = Boolean.TRUE.equals(value), cfg -> cfg.showInNameplate)
            .documentation("Whether an equipped title appears above a name at all. Off hides every title plate without taking titles away from anyone.").add()
            .append(new KeyedCodec<>("ShowInChat", Codec.BOOLEAN), (cfg, value) -> cfg.showInChat = Boolean.TRUE.equals(value), cfg -> cfg.showInChat)
            .documentation("Whether chat lines carry the speaker's title, using ChatPrefixFormat.").add()
            .append(new KeyedCodec<>("ShowTitlesOnPlayers", Codec.BOOLEAN), (cfg, value) -> cfg.showTitlesOnPlayers = value == null || value, cfg -> cfg.showTitlesOnPlayers)
            .documentation("With ShowInNameplate on, whether PLAYER nameplates carry the title line.").add()
            .append(new KeyedCodec<>("ShowTitlesOnNpcs", Codec.BOOLEAN), (cfg, value) -> cfg.showTitlesOnNpcs = value == null || value, cfg -> cfg.showTitlesOnNpcs)
            .documentation("With ShowInNameplate on, whether NPC nameplates carry the title line.").add()
            .append(new KeyedCodec<>("NameplateFormat", Codec.STRING), (cfg, value) -> cfg.nameplateFormat = value != null ? value : "{title}\n{name}", cfg -> cfg.nameplateFormat)
            .documentation("Nameplate layout, with the placeholders {title} and {name}. Default \"{title}\\n{name}\" puts the title one line above the name; \"{name} [{title}]\" is the single-line form.").add()
            .append(new KeyedCodec<>("ChatPrefixFormat", Codec.STRING), (cfg, value) -> cfg.chatPrefixFormat = value != null ? value : "[{title}] ", cfg -> cfg.chatPrefixFormat)
            .documentation("What is written before a speaker's username in chat, with {title} as the placeholder. An empty string silences the prefix without turning ShowInChat off.").add()
            .append(new KeyedCodec<>("DefaultMaxEquippedTitles", Codec.INTEGER), (cfg, value) -> cfg.defaultMaxEquippedTitles = value != null ? Math.max(1, value) : 1, cfg -> cfg.defaultMaxEquippedTitles)
            .documentation("How many titles a player may wear at once before anything grants them more slots. At least 1.").add()
            .append(new KeyedCodec<>("HologramNameplates", Codec.BOOLEAN), (cfg, value) -> cfg.hologramNameplates = value == null || value, cfg -> cfg.hologramNameplates)
            .documentation("Draw nameplates as a stack of mounted display entities rather than the engine's single line. This is what gives real multi-line plates, and what makes a player's own plate visible in third person. Off falls back to the plain engine plate.").add()
            .append(new KeyedCodec<>("HologramNameplatesOnNpcs", Codec.BOOLEAN), (cfg, value) -> cfg.hologramNameplatesOnNpcs = Boolean.TRUE.equals(value), cfg -> cfg.hologramNameplatesOnNpcs)
            .documentation("Whether NPCs get hologram stacks too. Off by default: there are far more of them, and each stack is a display entity.").add()
            .append(new KeyedCodec<>("HologramBaseHeight", Codec.FLOAT), (cfg, value) -> cfg.hologramBaseHeight = value != null ? value : 1.755f, cfg -> cfg.hologramBaseHeight)
            .documentation("Height of the LOWEST hologram line above the entity origin, in blocks (default 1.755, just over a player's head).").add()
            .append(new KeyedCodec<>("HologramLineHeight", Codec.FLOAT), (cfg, value) -> cfg.hologramLineHeight = value != null ? value : 0.32f, cfg -> cfg.hologramLineHeight)
            .documentation("Vertical gap between stacked hologram lines, in blocks (default 0.32).").add()
            .append(new KeyedCodec<>("MultiLineNameplates", Codec.BOOLEAN), (cfg, value) -> cfg.multiLineNameplates = value == null || value, cfg -> cfg.multiLineNameplates)
            .documentation("Give each contributor (grade, title, name) its own line. Off squashes them onto one line, as the engine nameplate does.").add()
            .append(new KeyedCodec<>("ShowOwnNameplateToOwner", Codec.BOOLEAN), (cfg, value) -> cfg.showOwnNameplateToOwner = value == null || value, cfg -> cfg.showOwnNameplateToOwner)
            .documentation("Whether a player can see their own nameplate. Turning this OFF forces single-line plates for players: the only thing that can hide a plate from its owner while keeping it for everyone else is the engine's own plate, and that is one string. Holograms cannot be hidden per viewer.").add()
            .build();

    private boolean showInNameplate = true;
    private boolean showInChat = true;
    /** When {@link #showInNameplate} is on, whether the title line shows on player nameplates. */
    private boolean showTitlesOnPlayers = true;
    /** When {@link #showInNameplate} is on, whether the title line shows on NPC nameplates. */
    private boolean showTitlesOnNpcs = true;

    /**
     * Nameplate text format. Defaults to {@code "{title}\n{name}"} which places the
     * title one line above the player name — swap to {@code "{name}\n{title}"} to
     * reverse, or {@code "{name} [{title}]"} for a single-line layout.
     */
    private int defaultMaxEquippedTitles = 1;
    private String nameplateFormat = "{title}\n{name}";

    /**
     * Chat prefix injected before the player's username. Defaults to {@code "[{title}] "}.
     * Set to an empty string to disable without turning off the feature globally.
     */
    private String chatPrefixFormat = "[{title}] ";

    /**
     * Render nameplates as a stack of mounted display entities instead of one line on the entity
     * itself. Gives real multi-line nameplates, and makes a player's own nameplate visible in third
     * person — the client hides the native one. Turn off to fall back to the plain engine plate.
     */
    private boolean hologramNameplates = true;

    /** Whether NPCs also get hologram stacks. Off by default — there are far more of them. */
    private boolean hologramNameplatesOnNpcs = false;

    /** Height of the lowest hologram line above the entity origin. */
    private float hologramBaseHeight = 1.755f;

    /** Vertical gap between stacked hologram lines. */
    private float hologramLineHeight = 0.32f;

    /**
     * Give each contributor (grade, title, name, ...) its own line. When off, they are squashed
     * onto a single line, as the engine nameplate does.
     */
    private boolean multiLineNameplates = true;

    /**
     * Whether a player can see their own nameplate.
     *
     * <p><b>Turning this off forces single-line for players.</b> The only mechanism that hides a
     * nameplate from its owner while keeping it visible to everyone else is the engine's own
     * nameplate, and that is a single string. Holograms cannot be hidden per-viewer — the engine's
     * hidden-entity filter only covers entities carrying a {@code PlayerRef}.
     */
    private boolean showOwnNameplateToOwner = true;

    public boolean isShowInNameplate() {
        return showInNameplate;
    }

    public boolean isShowInChat() {
        return showInChat;
    }

    public boolean isShowTitlesOnPlayers() {
        return showTitlesOnPlayers;
    }

    public boolean isShowTitlesOnNpcs() {
        return showTitlesOnNpcs;
    }

    public int getDefaultMaxEquippedTitles() {
        return defaultMaxEquippedTitles;
    }

    public boolean isHologramNameplates() {
        return hologramNameplates;
    }

    public boolean isHologramNameplatesOnNpcs() {
        return hologramNameplatesOnNpcs;
    }

    public float getHologramBaseHeight() {
        return hologramBaseHeight;
    }

    public float getHologramLineHeight() {
        return hologramLineHeight;
    }

    public boolean isMultiLineNameplates() {
        return multiLineNameplates;
    }

    public boolean isShowOwnNameplateToOwner() {
        return showOwnNameplateToOwner;
    }

    @Nonnull
    public String formatNameplate(@Nonnull String titleName, @Nonnull String playerName)
    {
        return nameplateFormat.replace("{title}", titleName).replace("{name}", playerName);
    }

    @Nonnull
    public String formatChatPrefix(@Nonnull String titleName)
    {
        return chatPrefixFormat.replace("{title}", titleName);
    }

    /**
     * Splits the chat prefix around {@code {title}}, returning it as a <b>flat</b> list of message
     * parts: the format's literal text (brackets, spacing) in the default colour, with
     * {@code titleParts} spliced in where the placeholder sat.
     *
     * <p>Returns a list rather than a single joined message because colour only renders on direct
     * children of the message that is actually sent. Callers splice these into one flat child list
     * so every coloured part stays a direct child.
     */
    @Nonnull
    public List<Message> chatPrefixParts(@Nonnull List<Message> titleParts)
    {
        int marker = chatPrefixFormat.indexOf("{title}");
        if (marker < 0)
        {
            return chatPrefixFormat.isEmpty() ? List.of() : List.of(Message.raw(chatPrefixFormat));
        }

        String before = chatPrefixFormat.substring(0, marker);
        String after = chatPrefixFormat.substring(marker + "{title}".length());

        List<Message> parts = new ArrayList<>(titleParts.size() + 2);
        if (!before.isEmpty()) parts.add(Message.raw(before));
        parts.addAll(titleParts);
        if (!after.isEmpty()) parts.add(Message.raw(after));
        return parts;
    }
}
