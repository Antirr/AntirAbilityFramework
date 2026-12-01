package me.antir.abilityframework.builtin.ability7.ui;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.CastState;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The charge bar, drawn by the server: one bar for the whole charge, a mark at every stage, the last
 * reached stage's name above it. Replaces the engine's bar, which shows either one bar with no marks
 * (one Charging step) or a fresh bar per stage (one step per stage). Pushes only what changed.
 */
public final class ChargeHud extends CustomUIHud
{
    public static final String HUD_IDENTIFIER = "Ability7ChargeHud";
    private static final String HUD_UI = "Ability7/ChargeHud.ui";
    /** Must match {@code #A7ChargeTrack} Width in ChargeHud.ui. */
    private static final int TRACK_W = 240;
    private static final int MARKS = 8;

    /** Set by a host that draws a charge itself: this bar then stays hidden, so a charge has one readout. */
    private static volatile boolean hostDrawn;

    private boolean shown;
    private int lastFill = -1;
    private String lastName = "";
    private int lastMarksFor = -1;

    /** A host that draws charges itself turns this bar off (and back on). */
    public static void setHostDrawn(boolean drawn) {
        hostDrawn = drawn;
    }

    public static boolean hostDrawn() {
        return hostDrawn;
    }

    public ChargeHud(@Nonnull PlayerRef playerRef) {
        super(playerRef, HUD_IDENTIFIER);
    }

    @Override
    protected void build(@Nonnull UICommandBuilder builder) {
        builder.append(HUD_UI);
    }

    /**
     * Draws a charging lane, or hides the bar when {@code lane} is null. Called every tick for players
     * with something to show or something to hide; cheap when nothing changed.
     */
    public static void update(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable CastState.Lane lane,
                              @Nullable CompiledMove move, long now)
    {
        Player player = access.getComponent(ref, Player.getComponentType());
        PlayerRef playerRef = access.getComponent(ref, PlayerRef.getComponentType());
        if (player == null || playerRef == null) return;
        CustomUIHud existing = player.getHudManager().getCustomHud(HUD_IDENTIFIER);
        ChargeHud hud = existing instanceof ChargeHud c ? c : null;
        boolean charging = lane != null && move != null && move.hasCharge() && lane.phase == CastState.CHARGE;
        if (!charging)
        {
            if (hud != null && hud.shown)
            {
                UICommandBuilder b = new UICommandBuilder();
                b.set("#A7Charge.Visible", false);
                hud.update(false, b);
                hud.shown = false;
                hud.lastFill = -1;
                hud.lastName = "";
                hud.lastMarksFor = -1;
            }
            return;
        }
        if (hud == null)
        {
            hud = new ChargeHud(playerRef);
            player.getHudManager().addCustomHud(playerRef, hud);
        }

        UICommandBuilder b = null;
        int n = move.stages.length;
        long total = 0;
        for (int i = 0; i < n && i < lane.stageLen.length; i++) total += lane.stageLen[i];
        if (total <= 0) total = 1;

        if (!hud.shown)
        {
            b = new UICommandBuilder();
            b.set("#A7Charge.Visible", true);
            hud.shown = true;
        }
        // Marks at every stage boundary but the last (the end of the bar is the last).
        if (hud.lastMarksFor != lane.castId)
        {
            if (b == null) b = new UICommandBuilder();
            long at = 0;
            for (int i = 0; i < MARKS; i++)
            {
                boolean visible = i < n - 1;
                if (visible)
                {
                    at += lane.stageLen[i];
                    b.setObject("#A7Mark" + i + ".Anchor", span(Math.round(at / (float) total * TRACK_W) - 1, 2));
                }
                b.set("#A7Mark" + i + ".Visible", visible);
            }
            hud.lastMarksFor = lane.castId;
        }

        // Fill: the stages done, plus how far into the current one (pushback stretches its span).
        long done = 0;
        for (int i = 0; i < lane.stage && i < lane.stageLen.length; i++) done += lane.stageLen[i];
        float frac = 0f;
        if (lane.stage < n && lane.nextStageTick != Long.MAX_VALUE)
        {
            long span = Math.max(1, lane.nextStageTick - lane.stageStartTick);
            frac = Math.min(1f, Math.max(0f, (now - lane.stageStartTick) / (float) span));
        }
        float filled = lane.stage >= n ? 1f : (done + frac * lane.stageLen[Math.min(lane.stage, lane.stageLen.length - 1)]) / total;
        int px = Math.round(Math.min(1f, filled) * TRACK_W);
        if (px != hud.lastFill)
        {
            if (b == null) b = new UICommandBuilder();
            b.setObject("#A7ChargeFill.Anchor", span(0, px));
            hud.lastFill = px;
        }

        String name = lane.stage > 0 ? move.stages[Math.min(lane.stage, n) - 1].name() : "";
        if (!name.equals(hud.lastName))
        {
            if (b == null) b = new UICommandBuilder();
            b.set("#A7ChargeName.Text", name);
            hud.lastName = name;
        }
        if (b != null) hud.update(false, b);
    }

    private static Anchor span(int left, int width)
    {
        Anchor a = new Anchor();
        a.setLeft(Value.of(Math.max(0, left)));
        a.setTop(Value.of(0));
        a.setBottom(Value.of(0));
        a.setWidth(Value.of(Math.max(0, width)));
        return a;
    }
}
