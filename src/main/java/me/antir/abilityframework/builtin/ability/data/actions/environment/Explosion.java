package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Knockback;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.BlockColumn;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.cast.CastDamage;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.world.BlastShape;
import me.antir.abilityframework.builtin.ability.data.world.BlockDamage;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.CraterShape;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.builtin.ability.data.world.Shelter;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * A blast at a point: damage and shove with linear falloff to the rim, optionally taking terrain.
 * One verb rather than a query plus loop so damage, shove and terrain agree on one distance from one
 * centre (the loop's bound block if any, else the caster).
 *
 * <pre>
 * { "Explosion": { "Radius": 5, "Damage": 30, "Knockback": 14 } }
 * { "Explosion": { "Radius": 5, "Damage": 30, "Knockback": 14, "NpcScale": 23 } }
 * { "Explosion": { "Radius": 3, "Damage": 12, "DestroyBlocks": true } }
 * { "Explosion": { "Radius": 5, "Damage": 30, "Types": [ "Fire", "Bludgeoning" ] } }
 * { "Explosion": { "Radius": 5, "Damage": 30,
 *                  "OnHit": [ { "ApplyEffect": { "Effect": "Fire_Buildup", "Stacks": 40 } } ] } }
 *
 * { "Explosion": { "Radius": 5, "DestroyBlocks": true } }                            // clean sphere
 * { "Explosion": { "Radius": 8, "BlockDamage": 0.5, "BlockFalloff": 2 } }            // scorch, no hole
 * { "Explosion": { "Radius": 8, "DestroyBlocks": true,                               // hole + ragged margin
 *                  "Crumble": 4, "BlockDamage": 1, "BlockFalloff": 2 } }
 * { "Explosion": { "Radius": 8, "DestroyBlocks": true,                               // shaped crater
 *                  "Crater": { "Depth": 4, "Platform": 3 } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Cause"}, {@code "Types"}, {@code "Metadata"}: as on {@code DealDamage}.</li>
 * <li>{@code "OnHit"}: runs once per victim hurt or shoved, after its damage and shove, with the
 *     victim bound as {@code ForEach} binds one. A refusal inside is rolled back per victim.</li>
 * <li>{@code "NpcScale"}: horizontal shove multiplier for non-players, as on {@code Knockback}.</li>
 * <li>{@code "DestroyBlocks"} removes the sphere; {@code "BlockDamage"} alone grades it on the
 *     engine's 0..1 health scale. Either turns terrain on; drops are suppressed.</li>
 * <li>{@code "Crumble"}: with {@code DestroyBlocks}, a shatter ring that many blocks past the hole
 *     where {@code BlockDamage} applies.</li>
 * <li>{@code "BlockFalloff"}: exponent on {@code 1 - (d/r)^curve} (the engine's explosion curve),
 *     separate from entity falloff. Absent is flat.</li>
 * <li>{@code "Crater"}: a {@link CraterShape} that replaces the sphere below its floor plane
 *     (including its zeroes). Its {@code Radius} defaults to the blast's. Requires
 *     {@code DestroyBlocks} or {@code BlockDamage}.</li>
 * <li>{@code "Shape"}: a {@link BlastShape}, the hole as a roughened solid around the centre with no
 *     floor plane. Exclusive with {@code Crater}; same requirement.</li>
 * <li>{@code "Protect": "Containers"} steps around block entities.</li>
 * <li>{@code "IncludeCaster"}: hit whoever ran the instruction. {@code "IgnoreOwner"} (default
 *     true): spare the owner of the construct running this.</li>
 * <li>{@code "Shelter"}: ground spared around the owner (or caster), see {@link Shelter}. Requires
 *     terrain damage.</li>
 * </ul>
 */
public final class Explosion implements IAction
{
    private final Value radius;
    @Nullable
    private final Value damage;
    @Nullable
    private final Value knockback;

    /**
     * Horizontal only, applied after falloff. {@code MotionControllerBase.addVelocity} damps a
     * non-player's horizontal by about 0.044, so about 23 restores the authored number.
     */
    @Nullable
    private final Value npcScale;
    private final int cause;
    /** Shared flyweight; every hit gets a copy. */
    private final DamageComposition types;
    /** Shared flyweights; CastDamage copies each onto every event. */
    @Nullable
    private final Map<String, IDamageMetadata> metadata;
    private final boolean destroyBlocks;
    private final boolean includeCaster;
    private final boolean ignoreOwner;

    /** Health lost at the centre on the 0..1 scale; null flattens outright. */
    @Nullable
    private final Value blockDamage;

    /** Exponent, or {@link BlockDamage#FLAT} when absent. */
    @Nullable
    private final Value blockFalloff;

    /** Shatter ring depth past {@link #radius}; only meaningful with {@code DestroyBlocks}. */
    @Nullable
    private final Value crumble;

    private final boolean protectContainers;

    /** Empty when none was authored. */
    private final ActionList onHit;

    /** Null for a plain sphere. */
    @Nullable
    private final CraterShape crater;

    /** Null for the sphere (or {@link #crater}); exclusive with it. */
    @Nullable
    private final BlastShape shape;

    @Nullable
    private final Shelter shelter;

    public Explosion(Value radius, @Nullable Value damage, @Nullable Value knockback,
                     @Nullable Value npcScale, int cause,
                     boolean destroyBlocks, boolean includeCaster, boolean ignoreOwner,
                     @Nullable Value blockDamage, @Nullable Value blockFalloff,
                     @Nullable Value crumble, boolean protectContainers,
                     @Nullable DamageComposition types, @Nullable Map<String, IDamageMetadata> metadata,
                     @Nullable ActionList onHit, @Nullable CraterShape crater, @Nullable BlastShape shape,
                     @Nullable Shelter shelter)
    {
        this.shelter = shelter;
        this.shape = shape;
        this.crater = crater;
        this.onHit = onHit != null ? onHit : ActionList.EMPTY;
        this.types = types;
        this.metadata = metadata;
        this.npcScale = npcScale;
        this.ignoreOwner = ignoreOwner;
        this.crumble = crumble;
        this.blockDamage = blockDamage;
        this.blockFalloff = blockFalloff;
        this.protectContainers = protectContainers;
        this.radius = radius;
        this.damage = damage;
        this.knockback = knockback;
        this.cause = cause;
        this.destroyBlocks = destroyBlocks;
        this.includeCaster = includeCaster;
    }

    public static final Fields<Explosion> F = Fields.of(Explosion.class, Explosion::create)
        .value("Radius").required("an explosion needs a radius")
        .optional("Damage")
        .optional("Knockback")
        .optional("NpcScale", 1.0f)
        .asset("Cause", Fields.DAMAGE_CAUSE)
        .bool("DestroyBlocks", false)
        .bool("IncludeCaster", false)
        .bool("IgnoreOwner", true)
        .optional("BlockDamage", 1.0f)
        .optional("BlockFalloff", BlockDamage.FLAT)
        .optional("Crumble")
        .word("Protect", "None", "Containers");

    @Nullable
    private static Explosion create(Fields.Read r)
    {
        BsonDocument config = r.body();
        DamageComposition types = CastDamage.parseTypes(config, "Types", r.out());
        if (Bson.has(config, "Types") && types == null) return null;

        Map<String, IDamageMetadata> metadata = CastDamage.parseMetadata(config, "Metadata", r.out());
        if (Bson.has(config, "Metadata") && metadata == null) return null;

        // Present-but-empty is a load error.
        ActionList onHit = null;
        if (Bson.has(config, "OnHit"))
        {
            onHit = r.out().block(Bson.get(config, "OnHit"), "OnHit");
            if (onHit.isEmpty())
            {
                r.out().error("OnHit", "a reaction with no body cannot do anything");
                return null;
            }
        }

        // Crater and Shelter without terrain damage would silently do nothing, so they are refused.
        CraterShape crater = CraterShape.parse(config, "Crater", "Explosion.Crater", r.out());
        if (crater != null && !r.bool("DestroyBlocks") && r.optional("BlockDamage") == null)
        {
            r.out().error("Crater", "shapes the terrain an explosion takes, so it needs one to take —"
                + " write DestroyBlocks: true for a hole, or BlockDamage for a graded bowl");
            return null;
        }

        BlastShape shape = BlastShape.parse(config, "Shape", "Explosion.Shape", r.out());
        if (shape != null && crater != null)
        {
            r.out().error("Shape", "and Crater are two answers to one question — Shape is a solid measured"
                + " from the centre, Crater a bowl measured from the ground; write one");
            return null;
        }
        if (shape != null && !r.bool("DestroyBlocks") && r.optional("BlockDamage") == null)
        {
            r.out().error("Shape", "shapes the terrain an explosion takes, so it needs one to take —"
                + " write DestroyBlocks: true or BlockDamage");
            return null;
        }

        Shelter shelter = Shelter.parse(config, "Shelter", "Explosion.Shelter", r.out());
        if (Bson.has(config, "Shelter") && shelter == null) return null;
        if (shelter != null && !r.bool("DestroyBlocks") && r.optional("BlockDamage") == null)
        {
            r.out().error("Shelter", "spares terrain an explosion takes, so it needs one to take —"
                + " write DestroyBlocks: true or BlockDamage");
            return null;
        }

        return new Explosion(
            r.value("Radius"),
            r.optional("Damage"),
            r.optional("Knockback"),
            r.optional("NpcScale"),
            r.asset("Cause"),
            r.bool("DestroyBlocks"),
            r.bool("IncludeCaster"),
            r.bool("IgnoreOwner"),
            r.optional("BlockDamage"),
            r.optional("BlockFalloff"),
            r.optional("Crumble"),
            "Containers".equals(r.word("Protect")),
            types,
            metadata,
            onHit,
            crater,
            shape,
            shelter);
    }

    @Override
    public void declare(IntConsumer out) {
        this.onHit.declare(out);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        double range = this.radius.get(ctx);
        if (range <= 0.0) return;

        Vector3d centre = centre(ctx);
        if (centre == null) return;

        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        float damageAt = this.damage == null ? 0.0f : this.damage.get(ctx);
        float shoveAt = this.knockback == null ? 0.0f : this.knockback.get(ctx);

        if (damageAt > 0.0f || shoveAt != 0.0f) blast(ctx, commands, centre, range, damageAt, shoveAt);
        if (this.destroyBlocks || this.blockDamage != null)
        {
            double crumbleAt = this.crumble == null ? 0.0 : this.crumble.get(ctx);
            float curve = this.blockFalloff == null ? BlockDamage.FLAT : this.blockFalloff.get(ctx);
            if (this.shape != null) carve(ctx, centre, range, crumbleAt, curve);
            else flatten(ctx, centre, range, crumbleAt, curve);
        }
    }

    /** The bound block if a loop put one in scope, else the caster's eye. Also Crater's centre. */
    @Nullable
    static Vector3d centre(AbilityContext ctx)
    {
        if (ctx.hasBlock()) return new Vector3d(ctx.blockX() + 0.5, ctx.blockY() + 0.5, ctx.blockZ() + 0.5);
        return Aim.origin(ctx);
    }

    private void blast(AbilityContext ctx, @Nullable CommandBuffer<EntityStore> commands,
                       Vector3d centre, double range, float damageAt, float shoveAt)
    {
        List<Ref<EntityStore>> caught = new ArrayList<>();
        Aim.nearby(ctx, centre, range, caught);

        Ref<EntityStore> caster = ctx.getCasterRef();

        int owner = this.ignoreOwner ? ownerIndex(ctx) : -1;
        for (int i = 0; i < caught.size(); i++)
        {
            Ref<EntityStore> victim = caught.get(i);
            if (!this.includeCaster && victim.getIndex() == caster.getIndex()) continue;
            if (owner >= 0 && victim.getIndex() == owner) continue;

            TransformComponent transform = ctx.getStore().getComponent(victim, TransformComponent.getComponentType());
            if (transform == null) continue;

            Vector3d away = new Vector3d(transform.getPosition()).sub(centre);
            double distance = away.length();
            if (distance > range) continue;

            // 1 at the centre, 0 at the rim; scales damage and shove alike.
            double falloff = 1.0 - distance / range;

            if (damageAt > 0.0f && commands != null)
            {
                float amount = (float) (damageAt * falloff);
                if (amount > 0.0f)
                {
                    CastDamage.dispatch(ctx, commands, victim, this.cause, amount, 1.0f, this.types, this.damage,
                        this.metadata);
                    ctx.worked = true;
                }
            }

            if (shoveAt != 0.0f) shove(ctx, victim, away, distance, shoveAt * (float) falloff);

            // Last, so the body reads a landed hit.
            if (!this.onHit.isEmpty()) react(ctx, victim);
        }
    }

    /**
     * Runs {@code OnHit} with one victim bound. A refusal inside is rolled back (as {@code ForEach}
     * does) so one victim's reaction cannot end the whole cast.
     */
    private void react(AbilityContext ctx, Ref<EntityStore> victim)
    {
        Ref<EntityStore> outer = ctx.beginTarget(victim);
        try
        {
            if (!this.onHit.run(ctx))
            {
                ctx.flow = AbilityContext.RUN;
                ctx.endReason = AbilityContext.END_COMPLETE;
                ctx.blocked = null;
            }
        }
        finally
        {
            ctx.endTarget(outer);
        }
    }

    /** Store index of the owner of the construct running this, or -1 outside a construct. */
    private static int ownerIndex(AbilityContext ctx)
    {
        Ref<EntityStore> owner = owner(ctx);
        return owner == null ? -1 : owner.getIndex();
    }

    @Nullable
    private static Ref<EntityStore> owner(AbilityContext ctx)
    {
        Ref<EntityStore> self = ctx.getCasterRef();
        if (self == null) return null;

        ConstructEntity construct = ctx.getStore().getComponent(self, ConstructEntity.getComponentType());
        return construct == null ? null : construct.owner;
    }

    /**
     * Whether the {@link #sorcerer} stands within {@code range} of the centre (the platform gate,
     * shared with Crater). The owner, not the construct, which is always at its own centre.
     */
    static boolean casterInside(AbilityContext ctx, Vector3d centre, double range)
    {
        Ref<EntityStore> who = sorcerer(ctx);
        if (who == null || !who.isValid()) return false;

        TransformComponent transform = ctx.getStore().getComponent(who, TransformComponent.getComponentType());
        if (transform == null) return false;

        return new Vector3d(transform.getPosition()).distanceSquared(centre) <= range * range;
    }

    /** The owner when a construct is asking, else the caster. */
    @Nullable
    static Ref<EntityStore> sorcerer(AbilityContext ctx)
    {
        Ref<EntityStore> who = owner(ctx);
        return who != null ? who : ctx.getCasterRef();
    }

    /** {@code packed} with room for one more past {@code count}: 64 to start, doubling when full. */
    static long[] room(@Nullable long[] packed, int count)
    {
        if (packed == null) return new long[64];
        return count == packed.length ? Arrays.copyOf(packed, count * 2) : packed;
    }

    private void shove(AbilityContext ctx, Ref<EntityStore> victim, Vector3d away,
                       double distance, float strength)
    {
        if (strength == 0.0f) return;

        // Dead centre has no direction: straight up.
        if (distance < 1.0e-6) away.set(0.0, 1.0, 0.0);
        else away.div(distance);

        away.mul(strength);

        // Horizontal only: the engine damps only a non-player's horizontal.
        if (this.npcScale != null && ctx.getComponent(victim, PlayerRef.getComponentType()) == null)
        {
            float scale = this.npcScale.get(ctx);
            away.x *= scale;
            away.z *= scale;
        }

        Knockback.lease(ctx, victim, away, ChangeVelocityType.Add);
    }

    /**
     * Takes the terrain and drains fluid, with drops suppressed.
     *
     * <ul>
     * <li>Inside {@code range}: the hole (removed with {@code DestroyBlocks}, else graded). Out to
     *     {@code range + crumble}: the shatter ring, graded by {@code BlockDamage}.</li>
     * <li>Clutter ({@code BlockMaterial.Empty}: grass, crops, torches) in the ring always goes: it is
     *     moved into the hole list.</li>
     * <li>With a {@code Crater}, the {@link CraterShape} profile decides per column at and below the
     *     floor plane; platform columns are skipped by both zones. Falloff radii stretch to cover
     *     the bowl, since the curve reaches zero at its radius.</li>
     * <li>Fluid is drained over the hole only, and reflows.</li>
     * <li>Positions are collected into packed arrays and written in grouped bulk passes.</li>
     * </ul>
     */
    private void flatten(AbilityContext ctx, Vector3d centre, double range, double crumble, float curve)
    {
        World world = ctx.world();
        if (world == null) return;

        // No ring without DestroyBlocks: the sphere is already graded.
        double outer = this.destroyBlocks && crumble > 0.0 ? range + crumble : range;

        // A profile that digs nothing this cast behaves as no Crater at all.
        CraterShape.Profile bowl = null;
        int floorY = 0;
        double craterRim = 0.0;
        double craterOuter = 0.0;
        if (this.crater != null)
        {
            boolean inside = this.crater.wantsPlatform() && casterInside(ctx, centre, range);
            CraterShape.Profile solved = this.crater.resolve(ctx, range, inside);
            if (solved.digs())
            {
                bowl = solved;
                floorY = this.crater.floorY(world, centre.x, centre.y, centre.z);
                craterRim = solved.radius();
                craterOuter = this.destroyBlocks && crumble > 0.0 ? craterRim + crumble : craterRim;
            }
        }

        int span = (int) Math.ceil(Math.max(outer, craterOuter));
        double rangeSq = range * range;
        double outerSq = outer * outer;
        double craterRimSq = craterRim * craterRim;
        double craterOuterSq = craterOuter * craterOuter;

        int baseX = (int) Math.floor(centre.x);
        int baseY = (int) Math.floor(centre.y);
        int baseZ = (int) Math.floor(centre.z);

        // Widened to whatever the bowl reaches below the sphere.
        int topY = baseY + span;
        int bottomY = baseY - span;
        // Falloff radii must reach the deepest collected position, or the pit floor grades to zero.
        double ringFall = outer;
        double holeFall = range;
        if (bowl != null)
        {
            topY = Math.max(topY, floorY);
            bottomY = Math.min(bottomY, floorY - bowl.maxDepth() - (int) Math.ceil(craterOuter - craterRim));
            double deepRing = centre.y - bottomY;
            ringFall = Math.max(ringFall, Math.sqrt(craterOuterSq + deepRing * deepRing));
            double deepHole = centre.y - (floorY - bowl.maxDepth());
            holeFall = Math.max(holeFall, Math.sqrt(craterRimSq + deepHole * deepHole));
        }

        // Clamped to what a packed position holds; each column then narrows to its loaded sections.
        bottomY = Math.max(bottomY, Blocks.MIN_PACKED_Y);
        topY = Math.min(topY, Blocks.MAX_PACKED_Y);

        // Null when unauthored, nobody is there, or its requirement is not met.
        Shelter.Placed ward = this.shelter == null ? null : this.shelter.place(ctx, sorcerer(ctx));

        long[] packed = null;
        int count = 0;
        // The shatter ring.
        long[] cracked = null;
        int crackedCount = 0;
        // Fluid is a separate layer: open water is air in the block palette.
        long[] wet = null;
        int wetCount = 0;

        // Column-major: one profile lookup and chunk resolve per column, not per voxel.
        for (int dx = -span; dx <= span; dx++)
        {
            int x = baseX + dx;
            for (int dz = -span; dz <= span; dz++)
            {
                int z = baseZ + dz;

                double flat = (double) dx * dx + (double) dz * dz;
                if (flat > outerSq && flat > craterOuterSq) continue;

                BlockColumn chunk = Blocks.columnAt(world, x, z);
                if (chunk == null) continue;

                // A shelf column differs from depth zero: below the floor it is untouchable.
                boolean shelf = bowl != null && bowl.onPlatform(flat);
                int dig = bowl == null || shelf ? 0 : bowl.depthAt(flat);

                // The bowl eases in beside the shelter; only columns it reaches pay the zone test.
                double wardD2 = ward == null ? Double.MAX_VALUE : ward.columnD2(x, z);
                if (ward != null && dig > 0) dig = (int) Math.round(dig * ward.depthScale(wardD2));
                boolean warded = ward != null && ward.touches(wardD2);

                // Only this column's loaded sections, at any height; past them nothing can be read.
                int columnTop = Math.min(topY, chunk.highestY());
                for (int y = Math.max(bottomY, chunk.lowestY()); y <= columnTop; y++)
                {
                    boolean inCrater;
                    boolean inRing;

                    if (bowl != null && y <= floorY)
                    {
                        // Below the floor only the profile decides, including its zeroes.
                        if (shelf) continue;

                        int under = floorY - y;
                        inCrater = under < dig;
                        inRing = !inCrater && flat <= craterOuterSq && under < dig + crumble;
                        if (!inCrater && !inRing) continue;
                    }
                    else
                    {
                        double lift = y - baseY;
                        double away = flat + lift * lift;
                        if (away > outerSq) continue;

                        inCrater = away <= rangeSq;
                        inRing = !inCrater;
                    }

                    if (warded)
                    {
                        // Inside the pocket nothing is touched; in its margin the hole becomes ring.
                        int zone = ward.zone(x, y, z, bottomY);
                        if (zone == Shelter.INSIDE) continue;
                        if (zone == Shelter.MARGIN && inCrater)
                        {
                            inCrater = false;
                            inRing = true;
                        }
                    }

                    if (Blocks.breakable(world, chunk, x, y, z)
                        && !(this.protectContainers && Blocks.hasBlockEntity(chunk, x, y, z)))
                    {
                        // Clutter in the ring joins the hole. Read off the chunk in hand, not Blocks.idAt.
                        boolean taken = inCrater
                            || Blocks.clutter(chunk.blockIdOrAir(x, y, z));

                        if (taken)
                        {
                            packed = room(packed, count);
                            packed[count++] = Blocks.pack(x, y, z);
                        }
                        else
                        {
                            cracked = room(cracked, crackedCount);
                            cracked[crackedCount++] = Blocks.pack(x, y, z);
                        }
                    }

                    if (inCrater && Fluids.present(world, x, y, z))
                    {
                        wet = room(wet, wetCount);
                        wet[wetCount++] = Blocks.pack(x, y, z);
                    }
                }
            }
        }

        commit(ctx, world, centre, curve, packed, count, holeFall, cracked, crackedCount, ringFall, wet, wetCount);
    }

    /**
     * Takes the terrain inside a {@link BlastShape}: every block judged by its own normalised distance
     * from the (lifted) centre against a noise-roughened surface, with no floor plane. The shatter ring
     * is the same solid grown by {@code crumble} along the radius; clutter, fluids and the shelter
     * follow {@link #flatten}'s rules, except that beside the shelter the floor rises to the sheltered
     * feet ({@link Shelter.Placed#floorAt}) so the pocket is left standing as a pillar.
     */
    private void carve(AbilityContext ctx, Vector3d centre, double range, double crumble, float curve)
    {
        World world = ctx.world();
        if (world == null) return;

        BlastShape.Solved hole = this.shape.resolve(ctx, range);

        // No ring without DestroyBlocks: the hole is already graded.
        double ring = this.destroyBlocks && crumble > 0.0 ? 1.0 + crumble / hole.radius : 1.0;
        double outermost = hole.widest() * ring;
        double inside = hole.narrowest();

        double cx = centre.x;
        double cy = centre.y + hole.lift;
        double cz = centre.z;

        int span = (int) Math.ceil(hole.radius * outermost);
        int baseX = (int) Math.floor(cx);
        int baseZ = (int) Math.floor(cz);
        // Clamped to what a packed position holds; each column then narrows to its loaded sections.
        int topY = Math.min((int) Math.floor(cy + hole.height * outermost), Blocks.MAX_PACKED_Y);
        int bottomY = Math.max((int) Math.floor(cy - hole.depth * outermost), Blocks.MIN_PACKED_Y);

        // Null when unauthored, nobody is there, or its requirement is not met.
        Shelter.Placed ward = this.shelter == null ? null : this.shelter.place(ctx, sorcerer(ctx));

        long[] packed = null;
        int count = 0;
        long[] cracked = null;
        int crackedCount = 0;
        long[] wet = null;
        int wetCount = 0;

        // Column-major: one chunk resolve and one shelter test per column.
        for (int dx = -span; dx <= span; dx++)
        {
            int x = baseX + dx;
            double ex = x + 0.5 - cx;
            for (int dz = -span; dz <= span; dz++)
            {
                int z = baseZ + dz;
                double across = hole.across(ex, z + 0.5 - cz);
                if (across > outermost * outermost) continue;

                BlockColumn chunk = Blocks.columnAt(world, x, z);
                if (chunk == null) continue;

                double wardD2 = ward == null ? Double.MAX_VALUE : ward.columnD2(x, z);
                boolean warded = ward != null && ward.touches(wardD2);
                int lowest = bottomY;
                if (ward != null)
                {
                    // The slope runs down to this column's own hole floor, not the blast's padded walk
                    // bottom: aimed past the floor, only its steep first stretch shows and the pocket
                    // stands as a sheer block column.
                    double floor = cy - hole.depth * Math.sqrt(Math.max(0.0, 1.0 - across));
                    double held = ward.floorAt(x, z, wardD2, floor);
                    if (held > floor) lowest = Math.max(bottomY, (int) Math.ceil(held));
                }

                // Only this column's loaded sections, at any height; past them nothing can be read.
                int columnTop = Math.min(topY, chunk.highestY());
                for (int y = Math.max(lowest, chunk.lowestY()); y <= columnTop; y++)
                {
                    double reach = hole.reach(across, y + 0.5 - cy);
                    if (reach > outermost) continue;

                    // Noise only where it can change the answer.
                    double surface = reach < inside ? 1.0 : hole.surface(x, y, z);
                    boolean inCrater = reach <= surface;
                    boolean inRing = !inCrater && reach <= surface * ring;
                    if (!inCrater && !inRing) continue;

                    if (warded)
                    {
                        // Inside the pocket nothing is touched; in its margin the hole becomes ring.
                        int zone = ward.zone(x, y, z, bottomY);
                        if (zone == Shelter.INSIDE) continue;
                        if (zone == Shelter.MARGIN && inCrater)
                        {
                            inCrater = false;
                            inRing = true;
                        }
                    }

                    if (Blocks.breakable(world, chunk, x, y, z)
                        && !(this.protectContainers && Blocks.hasBlockEntity(chunk, x, y, z)))
                    {
                        // Clutter in the ring joins the hole.
                        if (inCrater || Blocks.clutter(chunk.blockIdOrAir(x, y, z)))
                        {
                            packed = room(packed, count);
                            packed[count++] = Blocks.pack(x, y, z);
                        }
                        else
                        {
                            cracked = room(cracked, crackedCount);
                            cracked[crackedCount++] = Blocks.pack(x, y, z);
                        }
                    }

                    if (inCrater && Fluids.present(world, x, y, z))
                    {
                        wet = room(wet, wetCount);
                        wet[wetCount++] = Blocks.pack(x, y, z);
                    }
                }
            }
        }

        // Falloff radii reach the furthest the solid can wobble, measured from the real centre.
        double far = Math.max(hole.radius, Math.max(hole.height, hole.depth)) + Math.abs(hole.lift);
        commit(ctx, world, centre, curve, packed, count, far * hole.widest(),
            cracked, crackedCount, far * outermost, wet, wetCount);
    }

    /** Writes what a carve collected: the ring graded, the hole cleared (or graded), fluid drained. */
    private void commit(AbilityContext ctx, World world, Vector3d centre, float curve,
                        @Nullable long[] packed, int count, double holeFall,
                        @Nullable long[] cracked, int crackedCount, double ringFall,
                        @Nullable long[] wet, int wetCount)
    {
        if (crackedCount > 0 && this.blockDamage != null)
        {
            Arrays.sort(cracked, 0, crackedCount);
            // Over the outer radius, so the curve reaches zero where the ring ends.
            if (BlockDamage.damageAll(world, cracked, crackedCount, SetBlockSettings.NO_DROP_ITEMS,
                this.blockDamage.get(ctx), centre.x, centre.y, centre.z, ringFall, curve) > 0)
                ctx.worked = true;
        }

        if (count > 0)
        {
            Arrays.sort(packed, 0, count);
            // DestroyBlocks wins the hole; BlockDamage then only grades the ring.
            if (this.destroyBlocks)
            {
                if (Blocks.clearAll(world, packed, count, SetBlockSettings.NO_DROP_ITEMS) > 0)
                    ctx.worked = true;
            }
            else if (BlockDamage.damageAll(world, packed, count, SetBlockSettings.NO_DROP_ITEMS,
                this.blockDamage.get(ctx), centre.x, centre.y, centre.z, holeFall, curve) > 0)
            {
                ctx.worked = true;
            }
        }

        if (wetCount > 0)
        {
            Arrays.sort(wet, 0, wetCount);
            Fluids.clearAll(world, wet, wetCount, true);
        }
    }
}
