package me.antir.abilityframework.builtin.forge.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;

import javax.annotation.Nonnull;

/**
 * Per-item display tuning for how a piece sits on the anvil while forging — authored on the item's config
 * ({@code "Extensions": { "ForgeDisplay": { "Scale": 1.5, "Pitch": 90, "Yaw": 0, "Roll": 0, "YOffset": 0 } }})
 * so the ingot and the finished sword (and any host piece) can each declare their own orientation/scale,
 * tunable by reload — no rebuild. Angles are DEGREES; {@code Yaw} is an offset ADDED to the anvil block's
 * facing so the piece turns with the anvil. Display-only: no tooltip, no bearing on forge logic.
 */
public final class ForgeDisplayData implements IItemExtension
{
    public static final BuilderCodec<ForgeDisplayData> CODEC;
    public static final KeyedCodec<ForgeDisplayData> KEYED_CODEC;

    private float scale = 1.0f;
    private float pitch = 0f;   // degrees
    private float yaw = 0f;     // degrees, offset from the anvil facing
    private float roll = 0f;    // degrees
    private float yOffset = 0f; // extra vertical lift
    private float xOffset = 0f; // sideways nudge in the anvil's local frame (turns with the anvil)
    private float zOffset = 0f; // forward/back nudge in the anvil's local frame

    public ForgeDisplayData()
    {
    }

    /** Render scale (>0); 1.0 if unset. */
    public float getScale() { return scale > 0f ? scale : 1.0f; }

    public float getPitch() { return pitch; }

    public float getYaw() { return yaw; }

    public float getRoll() { return roll; }

    public float getYOffset() { return yOffset; }

    /** Sideways nudge in the anvil's local frame — used to re-centre a piece whose model pivot is off-centre. */
    public float getXOffset() { return xOffset; }

    /** Forward/back nudge in the anvil's local frame. */
    public float getZOffset() { return zOffset; }

    @Nonnull
    @Override
    public Message transformName(@Nonnull Message original) { return original; }

    @Nonnull
    @Override
    public Message transformDescription(@Nonnull Message description) { return description; }

    static
    {
        CODEC = BuilderCodec.builder(ForgeDisplayData.class, ForgeDisplayData::new)
            .append(new KeyedCodec<>("Scale", Codec.FLOAT, false), (e, v) -> e.scale = v != null ? v : 1.0f, e -> e.scale).add()
            .append(new KeyedCodec<>("Pitch", Codec.FLOAT, false), (e, v) -> e.pitch = v != null ? v : 0f, e -> e.pitch).add()
            .append(new KeyedCodec<>("Yaw", Codec.FLOAT, false), (e, v) -> e.yaw = v != null ? v : 0f, e -> e.yaw).add()
            .append(new KeyedCodec<>("Roll", Codec.FLOAT, false), (e, v) -> e.roll = v != null ? v : 0f, e -> e.roll).add()
            .append(new KeyedCodec<>("YOffset", Codec.FLOAT, false), (e, v) -> e.yOffset = v != null ? v : 0f, e -> e.yOffset).add()
            .append(new KeyedCodec<>("XOffset", Codec.FLOAT, false), (e, v) -> e.xOffset = v != null ? v : 0f, e -> e.xOffset).add()
            .append(new KeyedCodec<>("ZOffset", Codec.FLOAT, false), (e, v) -> e.zOffset = v != null ? v : 0f, e -> e.zOffset).add()
            .build();
        KEYED_CODEC = new KeyedCodec<>("ForgeDisplay", CODEC);
    }
}
