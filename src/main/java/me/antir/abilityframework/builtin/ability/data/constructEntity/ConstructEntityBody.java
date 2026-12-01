package me.antir.abilityframework.builtin.ability.data.constructEntity;

import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.PersistentModel;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The entity a construct puts in the world: model, hitbox and mount.
 *
 * <pre>
 * "Body": { "Model": "Orb_Blue", "Scale": 1.2, "HitBox": 0.6, "Intangible": false }
 * "Body": { "Model": "Flame_Arrow", "Nose": true, "Yaw": 90 }
 * "Body": { "Variants": [ { "Model": "Piranha", "Scale": 1.5, "Weight": 5 },
 *                         { "Model": "Shark_Hammerhead", "Scale": 1.1, "Weight": 2 } ] }
 * </pre>
 *
 * <ul>
 * <li>{@code Model}: model asset name, validated at load. Beside {@code Variants} it is the fallback;
 *     absent, the first variant is.</li>
 * <li>{@code Scale}: per-spawn expression. {@code Model.createScaledModel} also scales the model's
 *     {@code Particles}, the reliable way to size model-borne VFX per cast.</li>
 * <li>{@code Variants}: weighted roster drawn per spawn via {@link AbilityContext#rng()}, so each shot
 *     of a volley draws separately. An entry's {@code Scale} (mesh correction) multiplies the body's;
 *     weight 0 benches an entry.</li>
 * <li>{@code HitBox}: half-extent of a centred cube for a model-less construct that must be targetable
 *     (only entities with a bounding box enter the tangible tree). A model's own box wins.</li>
 * <li>{@code Intangible}, {@code Networked} (default true).</li>
 * <li>{@code Yaw}/{@code Pitch}/{@code Roll}: degrees of mesh mount correction, applied to the drawn body
 *     only; the construct's heading ({@link Facing}) is unaffected.</li>
 * <li>{@code Nose}: body also takes the heading's pitch every tick (arrows). Otherwise travel re-points
 *     yaw only, so orbs stay upright.</li>
 * </ul>
 */
public final class ConstructEntityBody
{
    /** Nothing to draw and nothing to hit: pure behaviour at a position. */
    public static final ConstructEntityBody NONE = new ConstructEntityBody(null, null, 0.0f, false, true,
        0.0f, 0.0f, 0.0f, false, null);

    @Nullable
    private final String model;

    /** Resolved per spawn; null means 1.0. */
    @Nullable
    private final Value scale;
    /** Half-extent of the fallback box when there is no model. Zero = none. */
    private final float hitBox;
    private final boolean intangible;
    private final boolean networked;

    /** Mount correction in radians. */
    private final float mountYaw;
    private final float mountPitch;
    private final float mountRoll;

    private final boolean nose;

    /** {@code scale} is a constant mesh correction, multiplied onto the body's per-cast scale. */
    private record Variant(String model, float scale, float weight) {}

    /** Null when a single {@code Model} is named. */
    @Nullable
    private final Variant[] variants;
    private final float variantTotal;

    private ConstructEntityBody(@Nullable String model, @Nullable Value scale, float hitBox, boolean intangible,
                                boolean networked, float mountYaw, float mountPitch, float mountRoll,
                                boolean nose, @Nullable Variant[] variants)
    {
        this.variants = variants;
        float total = 0.0f;
        if (variants != null) for (Variant variant : variants) total += variant.weight();
        this.variantTotal = total;
        this.mountYaw = mountYaw;
        this.mountPitch = mountPitch;
        this.mountRoll = mountRoll;
        this.nose = nose;
        this.model = model;
        this.scale = scale;
        this.hitBox = hitBox;
        this.intangible = intangible;
        this.networked = networked;
    }

    public static ConstructEntityBody compile(@Nullable BsonValue authored, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null) return NONE;

        String model = Bson.str(config, "Model", null);
        // Reported at load: a missing model otherwise looks like a spawn that silently failed.
        if (model != null && !model.isEmpty() && !known(model))
        {
            out.error("Model", "'" + model + "' is not a model");
        }

        Variant[] variants = variants(config, out);
        // Fallback for a bare spawn: the first entry, which an author reads as the default.
        if (model == null && variants != null) model = variants[0].model();

        return new ConstructEntityBody(model,
            Bson.has(config, "Scale") ? out.value(Bson.get(config, "Scale"), "Body.Scale", 1.0f) : null,
            Math.max(0.0f, Bson.f(config, "HitBox", 0.0f)),
            Bson.bool(config, "Intangible", false),
            Bson.bool(config, "Networked", true),
            // Authored in degrees, stored in radians.
            (float) Math.toRadians(Bson.f(config, "Yaw", 0.0f)),
            (float) Math.toRadians(Bson.f(config, "Pitch", 0.0f)),
            (float) Math.toRadians(Bson.f(config, "Roll", 0.0f)),
            Bson.bool(config, "Nose", false),
            variants);
    }

    /**
     * Whether the model map knows this name; true when there is no map to ask
     * ({@code ModelAsset.getAssetMap()} throws before the asset store exists, e.g. offline compiles).
     */
    private static boolean known(String model)
    {
        try
        {
            var models = ModelAsset.getAssetMap();
            return models == null || models.getAsset(model) != null;
        }
        catch (RuntimeException absent)
        {
            return true;
        }
    }

    /** Reads {@code Variants}. Bad entries are dropped (reported); an empty roster is null. */
    @Nullable
    private static Variant[] variants(BsonDocument config, AbilityCompile out)
    {
        List<BsonValue> authored = Bson.list(config, "Variants");
        if (authored.isEmpty()) return null;

        List<Variant> variants = new ArrayList<>(authored.size());
        out.push("Variants");
        for (int i = 0; i < authored.size(); i++)
        {
            BsonDocument entry = Bson.asDoc(authored.get(i));
            String model = entry == null ? Bson.asString(authored.get(i)) : Bson.str(entry, "Model", null);
            if (model == null || model.isEmpty())
            {
                out.error(String.valueOf(i), "names no Model");
                continue;
            }
            if (!known(model))
            {
                out.error(String.valueOf(i), "'" + model + "' is not a model");
                continue;
            }
            float weight = entry == null ? 1.0f : Math.max(0.0f, Bson.f(entry, "Weight", 1.0f));
            float scale = entry == null ? 1.0f : Math.max(0.001f, Bson.f(entry, "Scale", 1.0f));
            variants.add(new Variant(model, scale, weight));
        }
        out.pop();

        if (variants.isEmpty()) return null;
        return variants.toArray(new Variant[0]);
    }

    /**
     * Deals one entry off the roster. {@link AbilityContext#rng()} is seeded per cast, caster and tick,
     * so a same-tick volley varies per shot and a re-entered volley does not re-deal. All weights zero
     * takes the first entry.
     */
    private Variant deal(AbilityContext ctx)
    {
        if (this.variantTotal <= 0.0f) return this.variants[0];

        float roll = ctx.rng().nextFloat() * this.variantTotal;
        for (Variant variant : this.variants)
        {
            roll -= variant.weight();
            if (roll < 0.0f) return variant;
        }
        // Only reachable on float drift at the very top of the range.
        return this.variants[this.variants.length - 1];
    }

    public boolean noses() {
        return this.nose;
    }

    /**
     * Adds the mount correction to a body rotation that has just been pointed. Must be called at every
     * place the body is aimed (spawn and each travel re-point), or the model drifts or snaps.
     */
    public void mount(Rotation3f body)
    {
        if (this.mountYaw == 0.0f && this.mountPitch == 0.0f && this.mountRoll == 0.0f) return;

        body.setYaw(body.yaw() + this.mountYaw);
        body.setPitch(body.pitch() + this.mountPitch);
        body.setRoll(body.roll() + this.mountRoll);
    }

    public boolean isNetworked() {
        return this.networked;
    }

    /** Attaches model and/or bounding box. The model's own box wins over the fallback cube. */
    public void attach(Holder<EntityStore> holder, AbilityContext ctx)
    {
        if (this.intangible) holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);

        Variant variant = this.variants != null ? deal(ctx) : null;
        String model = variant != null ? variant.model() : this.model;

        ModelAsset asset = model == null || model.isEmpty() || ModelAsset.getAssetMap() == null
            ? null : ModelAsset.getAssetMap().getAsset(model);

        if (asset != null)
        {
            // Clamped: createScaledModel throws on a scale <= 0, which an authored expression can reach.
            float scale = this.scale != null ? Math.max(0.001f, this.scale.get(ctx)) : 1.0f;
            if (variant != null) scale = Math.max(0.001f, scale * variant.scale());
            Model built = Model.createScaledModel(asset, scale);
            holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(built));
            holder.addComponent(PersistentModel.getComponentType(), new PersistentModel(built.toReference()));
            if (built.getBoundingBox() != null)
                holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(built.getBoundingBox()));
            return;
        }

        if (this.hitBox > 0.0f)
        {
            float h = this.hitBox;
            holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(new Box(-h, -h, -h, h, h, h)));
        }
    }

    @Override
    public String toString() {
        return "ConstructEntityBody{" + (this.model != null ? this.model : "bodiless")
            + (this.variants != null ? " +" + (this.variants.length - 1) + " variants" : "") + "}";
    }
}
