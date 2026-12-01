package me.antir.abilityframework.builtin.titles.data.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;

/**
 * Satisfied when a player's attribute reaches or exceeds a threshold value.
 *
 * <p>Progress is binary (0 = not yet met, 1 = met). Once satisfied it is never
 * revoked — the requirement is an achievement gate, not a continuous stat check.
 *
 * <p>Requires AntirAttributes to be loaded. If it is not, this requirement type can
 * still be deserialised from JSON but will never be satisfied automatically.
 *
 * <p>JSON example:
 * <pre>{@code {"Type": "Attribute", "Attribute": "vitality", "Threshold": 50.0}}</pre>
 */
public class AttributeRequirement implements ITitleRequirement
{
    @Nonnull
    public static final BuilderCodec<AttributeRequirement> CODEC = BuilderCodec
            .builder(AttributeRequirement.class, AttributeRequirement::new)
            .append(new KeyedCodec<>("Attribute", Codec.STRING),
                    (r, v) -> r.typeId = v != null ? v : "", r -> r.typeId).add()
            .append(new KeyedCodec<>("Threshold", Codec.FLOAT),
                    (r, v) -> r.threshold = v != null ? v : 0f, r -> r.threshold).add()
            .build();

    private String typeId    = "";
    private float  threshold = 0f;

    public String getTypeId()    { return typeId; }
    public float  getThreshold() { return threshold; }

    @Override
    public int getTarget() { return 1; }

    @Override
    public String progressKey(String titleId, int requirementIndex)
    {
        return titleId + ":" + requirementIndex;
    }

    @Override
    public String getDescription()
    {
        return "Reach " + typeId + " ≥ " + threshold;
    }
}
