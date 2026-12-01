package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Area;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.BlockStructure;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Reservoir;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructAsset;

import java.util.Map;

/**
 * Compiled construct flyweight (design doc 8): an AbilityProgram carrying the flattened
 * lifecycle action lists, plus the construct makeup (model pool, lifetime, behaviors,
 * Area/Reservoir/BlockStructure prototypes, initial data). SpawnConstruct holds a direct
 * reference; spawned constructs finish on the definition they launched with (hot-reload safe).
 */
public final class ConstructProgram
{
    public final String id;
    public final int maxLevel;
    /** Owns the instruction array the lifecycle lists index into. */
    public final AbilityProgram program;

    public String model;
    public String[] models = new String[0];
    public ConstructAsset.ModelVariant[] modelVariants = new ConstructAsset.ModelVariant[0];
    public float scale = 1.0f;
    public float scaleVariance = 0.0f;
    /** Half-extent (blocks) of a centred collision box for a MODEL-LESS construct, so a ray/scan can still
     *  target it (a model supplies its own box; without one the entity is absent from the tangible tree).
     *  0 = none. */
    public float hitBox = 0.0f;
    private float totalVariantWeight = 0.0f;

    public ScaledFloat lifetimeSeconds = ScaledFloat.of(30.0f);
    public boolean suspendable;

    public ActionList onSpawn = ActionList.EMPTY;
    public ActionList onTick = ActionList.EMPTY;
    public ScaledFloat tickIntervalSeconds = ScaledFloat.of(0.25f);
    public ActionList onHitEntity = ActionList.EMPTY;
    public ActionList onHitBlock = ActionList.EMPTY;
    public ActionList onExpire = ActionList.EMPTY;
    public ActionList onHitBy = ActionList.EMPTY;

    public ConstructBehavior[] behaviors = new ConstructBehavior[0];
    /**
     * True when some behavior's dedicated system owns lifetime + the OnTick heartbeat (Barrier,
     * Projectile). Folded once at bake time from {@code ConstructBehavior.ownsLifecycle()}, so the
     * spawn path reads a field instead of walking the prototype array per construct.
     */
    public boolean ownsLifecycle;
    public Area area;
    public BlockStructure blockStructure;
    public Reservoir reservoir;
    public Map<String, Double> initialData = Map.of();

    /** The model id chosen for one spawn plus the absolute scale to render it at. */
    public record ResolvedModel(String model, float scale) {}

    /** The first behavior prototype of this type, or null (how content finds a Barrier/SureHit sibling). */
    @SuppressWarnings("unchecked")
    public <T extends ConstructBehavior> T behavior(Class<T> type)
    {
        for (ConstructBehavior behavior : behaviors)
            if (type.isInstance(behavior)) return (T) behavior;
        return null;
    }

    public ConstructProgram(String id, int maxLevel, AbilityProgram program)
    {
        this.id = id;
        this.maxLevel = maxLevel;
        this.program = program;
    }

    /** Installs the weighted model pool + jitter, precomputing the total selection weight. */
    public void setModelPool(ConstructAsset.ModelVariant[] variants, float scaleVariance)
    {
        this.modelVariants = variants != null ? variants : new ConstructAsset.ModelVariant[0];
        this.scaleVariance = Math.max(0.0f, scaleVariance);
        float sum = 0.0f;
        for (ConstructAsset.ModelVariant variant : this.modelVariants) sum += Math.max(0.0f, variant.weight);
        this.totalVariantWeight = sum;
    }

    /** Whether this construct declares any model at all (pool, variants, or a single id). */
    public boolean hasModel() {
        return model != null || models.length > 0 || modelVariants.length > 0;
    }

    /** Picks one model id + absolute render scale for a spawn (weighted pool, else uniform pool, else the single Model). */
    public ResolvedModel resolveModel(XorShiftRandom rng)
    {
        String chosenId;
        float variantScale = 1.0f;
        if (modelVariants.length > 0)
        {
            ConstructAsset.ModelVariant chosen = modelVariants[modelVariants.length - 1];
            float roll = totalVariantWeight > 0.0f ? rng.nextFloat() * totalVariantWeight : 0.0f;
            for (ConstructAsset.ModelVariant variant : modelVariants)
            {
                roll -= Math.max(0.0f, variant.weight);
                if (roll < 0.0f) { chosen = variant; break; }
            }
            chosenId = chosen.model;
            variantScale = chosen.scale;
        }
        else if (models.length > 0) chosenId = models[rng.nextInt(models.length)];
        else chosenId = model;
        float jitter = scaleVariance > 0.0f ? 1.0f + (rng.nextFloat() * 2.0f - 1.0f) * scaleVariance : 1.0f;
        return new ResolvedModel(chosenId, scale * variantScale * jitter);
    }
}
