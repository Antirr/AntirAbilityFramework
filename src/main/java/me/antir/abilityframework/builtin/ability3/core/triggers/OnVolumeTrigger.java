package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * Activates the ability when its learner enters (or exits) an engine trigger volume,
 * matched by volume tag and/or id — the ability-owned inverse of the volume-owned
 * {@code AafCastAbility} effect. Fed by {@code VolumeTriggerBridge} off the engine's
 * world-bus {@code TriggerVolumeEvent}, which fires on ENTER/EXIT only (never TICK —
 * periodic while-inside logic belongs on the volume as an {@code AafRunActions} effect).
 *
 * <pre>"Triggers": [{ "Type": "OnVolume", "Event": "Enter", "TagKey": "Zone", "TagValue": "Cursed" }]</pre>
 */
public class OnVolumeTrigger extends EventTrigger<OnVolumeTrigger.Volume>
{
    /** The fired payload: the volume's identity + raw tags, and which edge this was. */
    public record Volume(String volumeId, java.util.Map<String, String> tags, boolean entered) {}

    public static final BuilderCodec<OnVolumeTrigger> CODEC = BuilderCodec.builder(OnVolumeTrigger.class, OnVolumeTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Event", Codec.STRING, false), (t, v) -> t.event = v, t -> t.event)
        .documentation("\"Enter\" (default) or \"Exit\".")
        .add()
        .append(new KeyedCodec<>("VolumeId", Codec.STRING, false), (t, v) -> t.volumeId = v, t -> t.volumeId)
        .documentation("Match one specific volume by id; empty = any.")
        .add()
        .append(new KeyedCodec<>("TagKey", Codec.STRING, false), (t, v) -> t.tagKey = v, t -> t.tagKey)
        .documentation("Match volumes carrying this tag key; empty = any.")
        .add()
        .append(new KeyedCodec<>("TagValue", Codec.STRING, false), (t, v) -> t.tagValue = v, t -> t.tagValue)
        .documentation("With TagKey: also require this tag value; empty = any value.")
        .add()
        .build();

    private String event = "Enter";
    private String volumeId = "";
    private String tagKey = "";
    private String tagValue = "";

    @Override
    public TriggerFamily<OnVolumeTrigger.Volume> family() {
        return TriggerFamily.ON_VOLUME;
    }

    @Override
    public boolean matches(int level, Volume volume)
    {
        boolean wantEnter = !"Exit".equalsIgnoreCase(event);
        if (volume.entered() != wantEnter) return false;
        if (volumeId != null && !volumeId.isEmpty() && !volumeId.equalsIgnoreCase(volume.volumeId())) return false;
        if (tagKey != null && !tagKey.isEmpty())
        {
            String value = volume.tags().get(tagKey);
            if (value == null) return false;
            if (tagValue != null && !tagValue.isEmpty() && !tagValue.equalsIgnoreCase(value)) return false;
        }
        return true;
    }
}
