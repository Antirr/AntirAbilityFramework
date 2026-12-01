package me.antir.abilityframework.builtin.minigame.ui;

import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.minigame.data.MinigameInput;
import me.antir.abilityframework.builtin.minigame.data.MinigameSession;
import me.antir.abilityframework.builtin.minigame.systems.MinigameDriverSystem;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The generic timing-minigame overlay: a title, a sweeping bar (fill edge = the "indicator"), a target
 * band that MOVES each round to the round's randomised centre, a prompt showing which Ability key this
 * round demands (in that key's accent colour), and a round/hits status line. Built once from
 * {@code MinigameHud.ui}; values are pushed each tick by {@link MinigameDriverSystem} through
 * {@link #push} (which diffs against the last sent frame so unchanged fields emit nothing).
 */
public final class MinigameHud extends CustomUIHud
{
    public static final String HUD_IDENTIFIER = "AntirMinigameHud";
    private static final String HUD_UI = "AntirMinigame/MinigameHud.ui";

    /** Track width in px — MUST match {@code #MgTrack} Width in MinigameHud.ui (band position maths). */
    private static final int TRACK_W = 400;
    /** Width of the sweeping indicator marker in px. */
    private static final int MARKER_W = 4;

    private float lastValue = -1.0f;
    private String lastTitle = null;
    private String lastStatus = null;
    private float lastCenter = -1.0f;
    private float lastHalf = -1.0f;
    private MinigameInput lastKey = null;

    public MinigameHud(@Nonnull PlayerRef playerRef)
    {
        super(playerRef, HUD_IDENTIFIER);
    }

    @Override
    protected void build(@Nonnull UICommandBuilder builder)
    {
        builder.append(HUD_UI);
    }

    @Nullable
    public static MinigameHud get(@Nonnull PlayerRef playerRef)
    {
        Player player = playerRef.getComponent(Player.getComponentType());
        if (player == null) return null;
        CustomUIHud hud = player.getHudManager().getCustomHud(HUD_IDENTIFIER);
        return hud instanceof MinigameHud ? (MinigameHud) hud : null;
    }

    /** Adds the HUD (idempotent) and pushes the opening frame from {@code session}. */
    public static void show(@Nonnull Player player, @Nonnull PlayerRef playerRef, @Nonnull MinigameSession session)
    {
        if (player.getHudManager().getCustomHud(HUD_IDENTIFIER) == null)
            player.getHudManager().addCustomHud(playerRef, new MinigameHud(playerRef));
        push(playerRef, session.getTitle(), session.getIndicator(), session.getCenter(), session.getAcceptHalf(),
                session.getRequired(), status(session));
    }

    /** Removes the HUD if present. */
    public static void hide(@Nonnull Player player, @Nonnull PlayerRef playerRef)
    {
        player.getHudManager().removeCustomHud(playerRef, HUD_IDENTIFIER);
    }

    /** The standard "Round x/y   Hits: n" line. */
    public static String status(@Nonnull MinigameSession session)
    {
        return "Round " + Math.min(session.getRound() + 1, session.getRounds())
                + "/" + session.getRounds() + "   Hits: " + session.getHits();
    }

    /**
     * Pushes a changed frame. {@code key}/{@code center}/{@code half} may be null/negative to leave the
     * band + prompt untouched (used for the final "result" frame). Safe to call every tick.
     */
    public static void push(@Nonnull PlayerRef playerRef, @Nonnull String title, float value,
                            float center, float half, @Nullable MinigameInput key, @Nonnull String status)
    {
        MinigameHud hud = get(playerRef);
        if (hud == null) return;

        UICommandBuilder builder = null;

        if (!title.equals(hud.lastTitle))
        {
            builder = new UICommandBuilder();
            builder.set("#MgTitle.Text", title);
            hud.lastTitle = title;
        }
        if (value != hud.lastValue)
        {
            if (builder == null) builder = new UICommandBuilder();
            builder.setObject("#MgIndicator.Anchor", marker(value));
            hud.lastValue = value;
        }
        if (key != null && key != hud.lastKey)
        {
            if (builder == null) builder = new UICommandBuilder();
            builder.set("#MgKey.Text", "Press " + key.label());
            builder.set("#MgKey.Style.TextColor", key.color());
            hud.lastKey = key;
        }
        if (half >= 0f && (center != hud.lastCenter || half != hud.lastHalf))
        {
            if (builder == null) builder = new UICommandBuilder();
            builder.setObject("#MgZone.Anchor", band(center, half));
            hud.lastCenter = center;
            hud.lastHalf = half;
        }
        if (!status.equals(hud.lastStatus))
        {
            if (builder == null) builder = new UICommandBuilder();
            builder.set("#MgStatus.Text", status);
            hud.lastStatus = status;
        }

        if (builder != null) hud.update(false, builder);
    }

    /** Flashes a per-press hit/miss line under the track ({@code text}=="" clears it). Not diffed. */
    public static void feedback(@Nonnull PlayerRef playerRef, @Nonnull String text, boolean hit)
    {
        MinigameHud hud = get(playerRef);
        if (hud == null) return;
        UICommandBuilder b = new UICommandBuilder();
        b.set("#MgFeedback.Text", text);
        b.set("#MgFeedback.Style.TextColor", hit ? "#79e0a0" : "#e0796a");
        hud.update(false, b);
    }

    /** The moving target band's anchor for a centre/half-width (0..1) along the {@code TRACK_W}px track. */
    private static Anchor band(float center, float half)
    {
        int left = Math.round((center - half) * TRACK_W);
        int width = Math.max(2, Math.round(2f * half * TRACK_W));
        if (left < 0) left = 0;
        if (left + width > TRACK_W) left = TRACK_W - width;
        return hSpan(left, width);
    }

    /** The sweeping indicator marker's anchor for a 0..1 sweep position along the track. */
    private static Anchor marker(float value)
    {
        int left = Math.round(clamp01(value) * TRACK_W) - MARKER_W / 2;
        if (left < 0) left = 0;
        if (left + MARKER_W > TRACK_W) left = TRACK_W - MARKER_W;
        return hSpan(left, MARKER_W);
    }

    /** A full-height horizontal span anchor at {@code left} px with {@code width} px. */
    private static Anchor hSpan(int left, int width)
    {
        Anchor a = new Anchor();
        a.setLeft(Value.of(left));
        a.setTop(Value.of(0));
        a.setBottom(Value.of(0));
        a.setWidth(Value.of(width));
        return a;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : Math.min(1f, v); }
}
