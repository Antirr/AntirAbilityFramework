package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.TetherKeys;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * A segmented line drawn between two entities and kept taut every tick — the rope of a grappling
 * hook, a chain between a caster and what they have hooked, a beam pinned at both ends.
 *
 * <p>The construct carrying this behavior is the ROPE ITSELF: model-less, positioned nowhere in
 * particular, existing only to own the segments. Its two endpoints come from the construct
 * relationships that already exist — {@link Construct#ownerUuid} is the near end (offset to the
 * owner's hand) and {@link Construct#parentUuid} the far end (the anchor the hook is embedded in).
 * Nothing new has to be threaded through to spawn one: hook the anchor, then spawn the tether as
 * its child.
 *
 * <p><b>Segments are plain model entities, not constructs.</b> A ten-per-block rope across twenty
 * blocks is two hundred of them; giving each a construct's program, sequencer and behavior array
 * would cost more than the entire rest of the grapple. They are built the way an afterimage husk is
 * — transform, model, network id, nothing else — and the behavior owns their lifetime outright.
 *
 * <p>The pool only ever GROWS during a span: shortening reuses the segments already alive by
 * redistributing them along the new line, so a rope that lengthens and shortens repeatedly (every
 * swing does) is not a spawn/despawn storm.
 *
 * <h2>Sag and tension</h2>
 * {@code Tension} runs 0 (slack) to 1 (taut) and scales the parabolic droop away to nothing. It is
 * read per tick from the construct's {@link AbilityData} under {@link TetherKeys#TENSION}, so an
 * ability can wind the rope tight as it takes the strain:
 * {@code {"Type": "CaptureValue", "Key": "Tether.Tension", "Value": 1, "Scope": "Targets"}}.
 *
 * <h2>Retracting</h2>
 * Setting {@link TetherKeys#RETRACT} to {@code 1} reels the rope in from the HAND end (the hook
 * stays put and the line disappears into it) or {@code 2} from the ANCHOR end (the hook is coming
 * back to you). Segments are dropped a few per tick over {@code RetractTicks} and the survivors
 * redistribute across the shrinking span, so the rope visibly reels rather than blinking out. When
 * the last one goes the tether sets {@link TetherKeys#DONE}, which is the ability's cue to despawn
 * it — the behavior never removes its own construct, because the program that spawned it owns when
 * the grapple is over.
 *
 * <h2>Breaking</h2>
 * With {@code Breakable} the segments are solid (hit-testable) instead of intangible, and the
 * behavior watches for one going missing. A severed segment is not detected through damage events
 * at all — the gap in the pool IS the detection, which is why anything that can delete an entity
 * cuts the rope. The two halves then unravel outward from the cut while the tether reports
 * {@link TetherKeys#BROKEN} for the ability to react to (drop the swing, fall).
 *
 * <pre>{ "Type": "Tether", "Model": "Rope_Part", "PartsPerBlock": 10, "Sag": 0.05,
 *   "HandUp": 0.75, "HandRight": -0.25, "HandForward": 0.15, "Breakable": true }</pre>
 */
public class TetherBehavior implements ConstructBehavior
{
    /** Retract is off. */
    private static final int RETRACT_NONE = 0;
    /** Reel in from the owner's hand — the hook stays where it struck. */
    private static final int RETRACT_FROM_HAND = 1;
    /** Reel in from the anchor — the hook is being pulled back to the owner. */
    private static final int RETRACT_FROM_ANCHOR = 2;

    /** Below this the two ends are effectively the same point and there is no rope to draw. */
    private static final double MIN_SPAN = 0.25;
    /** Rope parts scatter this far per tick when a break unravels them. */
    private static final int BREAK_PARTS_PER_TICK = 15;

    public static final BuilderCodec<TetherBehavior> CODEC = BuilderCodec.builder(TetherBehavior.class, TetherBehavior::new)
        .append(new KeyedCodec<>("Model", Codec.STRING), (b, v) -> b.model = v, b -> b.model)
        .documentation("Model asset drawn once per segment. A short, thin prop — it is repeated many times.").add()
        .<Float>append(new KeyedCodec<>("PartsPerBlock", Codec.FLOAT), (b, v) -> b.partsPerBlock = v != null ? v : 10.0f, b -> b.partsPerBlock)
        .documentation("Segment density (default 10). The single biggest cost knob: this times the span is "
            + "how many entities the rope is.").add()
        .<Integer>append(new KeyedCodec<>("MaxParts", Codec.INTEGER), (b, v) -> b.maxParts = v != null ? v : 256, b -> b.maxParts)
        .documentation("Hard ceiling on segments however long the span (default 256).").add()
        .<Float>append(new KeyedCodec<>("Scale", Codec.FLOAT), (b, v) -> b.scale = v != null ? v : 1.0f, b -> b.scale).add()
        .<Float>append(new KeyedCodec<>("Sag", Codec.FLOAT), (b, v) -> b.sag = v != null ? v : 0.05f, b -> b.sag)
        .documentation("Parabolic droop of a fully SLACK rope, as a fraction of its span (default 0.05). "
            + "Scaled away as Tether.Tension rises to 1.").add()
        .<Float>append(new KeyedCodec<>("HandUp", Codec.FLOAT), (b, v) -> b.handUp = v != null ? v : 0.75f, b -> b.handUp)
        .documentation("Near-end offset above the owner's feet — where the rope leaves the hand.").add()
        .<Float>append(new KeyedCodec<>("HandRight", Codec.FLOAT), (b, v) -> b.handRight = v != null ? v : -0.25f, b -> b.handRight)
        .documentation("Near-end offset across the owner's facing (negative = left hand).").add()
        .<Float>append(new KeyedCodec<>("HandForward", Codec.FLOAT), (b, v) -> b.handForward = v != null ? v : 0.15f, b -> b.handForward)
        .documentation("Near-end offset along the owner's facing.").add()
        .<Float>append(new KeyedCodec<>("TipExtension", Codec.FLOAT), (b, v) -> b.tipExtension = v != null ? v : 0.0f, b -> b.tipExtension)
        .documentation("Push the far end this much further along the line, so the rope disappears INTO the "
            + "hook's model instead of stopping short of it.").add()
        .<Float>append(new KeyedCodec<>("Lead", Codec.FLOAT), (b, v) -> b.lead = v != null ? v : 0.06f, b -> b.lead)
        .documentation("Seconds of the owner's own velocity added to the near end (default 0.06). The owner "
            + "sees themselves ahead of where the server has them; without this the rope trails visibly "
            + "behind their hand whenever they move fast — which on a grapple is always.").add()
        .<Float>append(new KeyedCodec<>("LeadMax", Codec.FLOAT), (b, v) -> b.leadMax = v != null ? v : 2.5f, b -> b.leadMax)
        .documentation("Cap in blocks on that lead, so a huge velocity cannot fling the rope end off the owner.").add()
        .<Integer>append(new KeyedCodec<>("RetractTicks", Codec.INTEGER), (b, v) -> b.retractTicks = v != null ? v : 15, b -> b.retractTicks)
        .documentation("Ticks a full retract takes (default 15). Segments leave in even batches over it.").add()
        .<Boolean>append(new KeyedCodec<>("Breakable", Codec.BOOLEAN), (b, v) -> b.breakable = v != null && v, b -> b.breakable)
        .documentation("Segments are solid and hit-testable, and losing one severs the rope. Off (default) "
            + "makes them intangible pure VFX that nothing can interact with.").add()
        .build();

    private String model = "";
    private float partsPerBlock = 10.0f;
    private int maxParts = 256;
    private float scale = 1.0f;
    private float sag = 0.05f;
    private float handUp = 0.75f;
    private float handRight = -0.25f;
    private float handForward = 0.15f;
    private float tipExtension;
    private float lead = 0.06f;
    private float leadMax = 2.5f;
    private int retractTicks = 15;
    private boolean breakable;

    /**
     * Built once at link and shared by every segment of every rope. Models are effectively immutable
     * (the engine hands the same instance to cloned entities too), and resolving plus scaling one per
     * segment per tick would be the most expensive thing this behavior does.
     */
    private transient Model segmentModel;

    private transient int keyTension;
    private transient int keyRetract;
    private transient int keyDone;
    private transient int keyBroken;

    /** Live segments, hand end first. Per-spawn state; never shared with the prototype. */
    private final transient ObjectArrayList<Ref<EntityStore>> parts = new ObjectArrayList<>();
    /** Segments at the moment a retract began — the divisor for the per-tick batch size. */
    private transient int retractStartCount;
    /** Index the rope was severed at, or {@code -1}. Set on detection, drives the unravel. */
    private transient int breakIndex = -1;
    private transient boolean broken;
    private transient boolean finished;
    /** The near end, remembered so a retracting rope keeps reeling toward the right place. */
    private final transient Vector3d handScratch = new Vector3d();
    private final transient Vector3d anchorScratch = new Vector3d();
    private final transient Vector3d positionScratch = new Vector3d();

    /** Endpoints are entities that MOVE, so the rope is redrawn after everything else has moved. */
    @Override
    public Stage stage() {
        return Stage.PostMotion;
    }

    /**
     * After FollowOwner, so a rope anchored to a construct that trails its owner is drawn to where
     * that construct ended the tick, not where it started. The projectile is NOT named here even
     * though the hook end is usually one: a system-backed behavior has no per-type system to depend
     * on, and the edge would be silently dropped. The PostMotion stage already runs after Motion,
     * which is the group the projectile integrates in — the ordering is real, it just comes from the
     * stage rather than a class edge.
     */
    @Override
    public Class<?>[] runsAfter() {
        return new Class<?>[] {FollowOwnerBehavior.class};
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (model == null || model.isEmpty())
        {
            ctx.error("Tether is missing its \"Model\"");
        }
        else
        {
            ModelAsset asset = ModelAsset.getAssetMap().getAsset(model);
            if (asset == null) ctx.error("Tether Model \"" + model + "\" does not resolve to a model asset");
            else segmentModel = Model.createScaledModel(asset, scale);
        }
        if (partsPerBlock <= 0.0f) ctx.error("Tether PartsPerBlock must be positive");
        if (maxParts <= 0) ctx.error("Tether MaxParts must be positive");
        if (retractTicks <= 0) ctx.error("Tether RetractTicks must be positive");
        keyTension = DataKeys.intern(TetherKeys.TENSION);
        keyRetract = DataKeys.intern(TetherKeys.RETRACT);
        keyDone = DataKeys.intern(TetherKeys.DONE);
        keyBroken = DataKeys.intern(TetherKeys.BROKEN);
    }

    @Override
    public Component<EntityStore> clone()
    {
        TetherBehavior copy = new TetherBehavior();
        copy.model = model;
        copy.segmentModel = segmentModel;
        copy.partsPerBlock = partsPerBlock;
        copy.maxParts = maxParts;
        copy.scale = scale;
        copy.sag = sag;
        copy.handUp = handUp;
        copy.handRight = handRight;
        copy.handForward = handForward;
        copy.tipExtension = tipExtension;
        copy.lead = lead;
        copy.leadMax = leadMax;
        copy.retractTicks = retractTicks;
        copy.breakable = breakable;
        copy.keyTension = keyTension;
        copy.keyRetract = keyRetract;
        copy.keyDone = keyDone;
        copy.keyBroken = keyBroken;
        // Runtime state (parts, cursors, flags) deliberately NOT copied — a fresh rope owns nothing.
        return copy;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {
        if (finished || segmentModel == null) return;

        AbilityData data = commandBuffer.getComponent(construct, AbilityData.getComponentType());
        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        if (tag == null) return;

        if (breakable && breakIndex < 0 && !parts.isEmpty()) detectSever();

        if (breakIndex >= 0)
        {
            unravel(commandBuffer, store, data);
            return;
        }

        Ref<EntityStore> owner = tag.owner(store);
        Ref<EntityStore> anchor = anchorRef(store, tag);
        boolean haveHand = resolveHandEnd(commandBuffer, store, owner, handScratch);
        boolean haveAnchor = resolveAnchorEnd(commandBuffer, anchor, anchorScratch);

        int retract = data != null ? (int) data.getNumber(keyRetract, RETRACT_NONE) : RETRACT_NONE;
        // A lost endpoint is a retract whether the ability asked for one or not — a rope hanging off
        // nothing is worse than one that reels itself in.
        if (!haveHand || !haveAnchor)
        {
            if (retract == RETRACT_NONE) retract = RETRACT_FROM_HAND;
            if (!haveAnchor && haveHand) anchorScratch.set(handScratch);
            else if (!haveHand && haveAnchor) handScratch.set(anchorScratch);
            else { destroyParts(commandBuffer); finish(data); return; }
        }

        if (retract != RETRACT_NONE)
        {
            reel(commandBuffer, store, data, retract);
            return;
        }

        float tension = data != null ? (float) data.getNumber(keyTension, 0.0) : 0.0f;
        build(commandBuffer, store, handScratch, anchorScratch, tension);
    }

    // ======================== ENDPOINTS ========================
    /**
     * The far end: the construct's parent (the hook), falling back to the tether's own transform so a
     * tether spawned without a parent still draws to a fixed point rather than vanishing.
     */
    private Ref<EntityStore> anchorRef(Store<EntityStore> store, Construct tag)
    {
        if (tag.parentUuid == null) return null;
        Ref<EntityStore> parent = store.getExternalData().getRefFromUUID(tag.parentUuid);
        return parent != null && parent.isValid() ? parent : null;
    }

    /**
     * Where the rope leaves the owner: their position, offset into the hand, and nudged forward along
     * their own motion to meet the client's view of where they are (see the {@code Lead} doc).
     */
    private boolean resolveHandEnd(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store,
                                   Ref<EntityStore> owner, Vector3d out)
    {
        if (owner == null || !owner.isValid()) return false;
        TransformComponent transform = commandBuffer.getComponent(owner, TransformComponent.getComponentType());
        if (transform == null) return false;

        Vector3d position = transform.getPosition();
        out.set(position.x, position.y + handUp, position.z);

        float yaw = transform.getRotation().yaw();
        double facingX = -Math.sin(yaw);
        double facingZ = -Math.cos(yaw);
        // Right-hand vector of the facing on the level plane.
        out.x += -facingZ * handRight + facingX * handForward;
        out.z += facingX * handRight + facingZ * handForward;

        if (lead > 0.0f)
        {
            Velocity velocity = commandBuffer.getComponent(owner, Velocity.getComponentType());
            if (velocity != null)
            {
                Vector3d motion = velocity.getClientVelocity();
                double leadX = motion.x * lead;
                double leadY = motion.y * lead;
                double leadZ = motion.z * lead;
                double lengthSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
                if (lengthSq > (double) leadMax * leadMax)
                {
                    double clamp = leadMax / Math.sqrt(lengthSq);
                    leadX *= clamp;
                    leadY *= clamp;
                    leadZ *= clamp;
                }
                out.add(leadX, leadY, leadZ);
            }
        }
        return true;
    }

    /** The hook end, pushed {@code TipExtension} further along the line so the rope enters the model. */
    private boolean resolveAnchorEnd(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> anchor, Vector3d out)
    {
        if (anchor == null || !anchor.isValid()) return false;
        TransformComponent transform = commandBuffer.getComponent(anchor, TransformComponent.getComponentType());
        if (transform == null) return false;
        out.set(transform.getPosition());
        if (tipExtension != 0.0f)
        {
            double toX = out.x - handScratch.x;
            double toY = out.y - handScratch.y;
            double toZ = out.z - handScratch.z;
            double length = Math.sqrt(toX * toX + toY * toY + toZ * toZ);
            if (length > 0.1)
            {
                double extend = tipExtension / length;
                out.add(toX * extend, toY * extend, toZ * extend);
            }
        }
        return true;
    }

    // ======================== BUILD ========================
    /**
     * Grows the pool to the length the current span wants and lays every segment along the line,
     * drooping by a parabola that {@code tension} flattens.
     *
     * <p>Sag is applied along the component of gravity PERPENDICULAR to the rope, not straight down:
     * a vertical rope has no perpendicular to droop into and correctly stays straight, where a naive
     * downward offset would bow it sideways into nothing.
     */
    private void build(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store,
                       Vector3d start, Vector3d end, float tension)
    {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        double span = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (span < MIN_SPAN)
        {
            shrinkTo(commandBuffer, 0);
            return;
        }

        int target = Math.min(Math.max(1, Math.round((float) span * partsPerBlock)), maxParts);
        shrinkTo(commandBuffer, target);

        double invSpan = 1.0 / span;
        double ropeX = dx * invSpan;
        double ropeY = dy * invSpan;
        double ropeZ = dz * invSpan;
        // Gravity with the along-rope component removed, renormalized: the direction a slack rope bows.
        double alongGravity = -ropeY;
        double sagX = -alongGravity * ropeX;
        double sagY = -1.0 - alongGravity * ropeY;
        double sagZ = -alongGravity * ropeZ;
        double sagLength = Math.sqrt(sagX * sagX + sagY * sagY + sagZ * sagZ);
        if (sagLength > 1.0e-8)
        {
            sagX /= sagLength;
            sagY /= sagLength;
            sagZ /= sagLength;
        }
        else
        {
            sagX = 0.0;
            sagY = 0.0;
            sagZ = 0.0;
        }
        float strength = sag * (1.0f - Math.min(1.0f, Math.max(0.0f, tension)));

        for (int i = parts.size(); i < target; i++)
        {
            Ref<EntityStore> part = spawnPart(commandBuffer, store);
            if (part == null) break;
            parts.add(part);
        }

        int placed = Math.min(target, parts.size());
        for (int i = 0; i < placed; i++)
        {
            double t = (double) (i + 1) / (placed + 1);
            double droop = -4.0 * strength * t * (1.0 - t) * span;
            double px = start.x + dx * t + sagX * droop;
            double py = start.y + dy * t + sagY * droop;
            double pz = start.z + dz * t + sagZ * droop;
            // Aim each segment at where the NEXT one sits, so the chain reads as one continuous line
            // through the curve instead of every link pointing at the far anchor.
            double nextT = Math.min(1.0, (double) (i + 2) / (placed + 1));
            double nextDroop = -4.0 * strength * nextT * (1.0 - nextT) * span;
            double nx = start.x + dx * nextT + sagX * nextDroop - px;
            double ny = start.y + dy * nextT + sagY * nextDroop - py;
            double nz = start.z + dz * nextT + sagZ * nextDroop - pz;
            place(commandBuffer, parts.get(i), px, py, pz, nx, ny, nz);
        }
    }

    // ======================== RETRACT ========================
    /**
     * Reels segments away a batch per tick and spreads the survivors over the shrinking span. When
     * the last one goes, {@link TetherKeys#DONE} is raised — the ability owns the despawn.
     */
    private void reel(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store,
                      AbilityData data, int direction)
    {
        if (parts.isEmpty())
        {
            finish(data);
            return;
        }
        if (retractStartCount == 0) retractStartCount = parts.size();

        boolean fromHand = direction != RETRACT_FROM_ANCHOR;
        int batch = Math.max(1, (int) Math.ceil((double) retractStartCount / retractTicks));
        for (int i = 0; i < batch && !parts.isEmpty(); i++)
            removePart(commandBuffer, fromHand ? 0 : parts.size() - 1);

        if (parts.isEmpty())
        {
            finish(data);
            return;
        }

        // Reeling from the hand leaves the hook where it is and the rope shortens toward it; reeling
        // from the anchor drags the far end back along the line toward the hand.
        Vector3d far = anchorScratch;
        if (!fromHand)
        {
            double fraction = (double) parts.size() / retractStartCount;
            far = positionScratch.set(
                handScratch.x + (anchorScratch.x - handScratch.x) * fraction,
                handScratch.y + (anchorScratch.y - handScratch.y) * fraction,
                handScratch.z + (anchorScratch.z - handScratch.z) * fraction);
        }
        redistribute(commandBuffer, handScratch, far);
    }

    /** Spreads the surviving segments evenly along a straight line — no sag while reeling. */
    private void redistribute(CommandBuffer<EntityStore> commandBuffer, Vector3d start, Vector3d end)
    {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        if (dx * dx + dy * dy + dz * dz <= 1.0e-4) return;
        int total = parts.size();
        for (int i = 0; i < total; i++)
        {
            double t = (double) (i + 1) / (total + 1);
            place(commandBuffer, parts.get(i), start.x + dx * t, start.y + dy * t, start.z + dz * t, dx, dy, dz);
        }
    }

    // ======================== BREAK ========================
    /**
     * Looks for a segment that has left the store. Nothing reports a cut rope to us — whatever
     * removed the entity (a hit, a despawn, a chunk unload) simply leaves a dead ref in the pool,
     * and finding it IS the detection. Cheap enough to run every tick: refs validate on an int.
     */
    private void detectSever()
    {
        for (int i = 0; i < parts.size(); i++)
        {
            if (!parts.get(i).isValid())
            {
                breakIndex = i;
                return;
            }
        }
    }

    /**
     * Unravels both halves outward from the cut, a batch per tick, so a severed rope falls apart from
     * the middle rather than blinking away.
     */
    private void unravel(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store, AbilityData data)
    {
        if (!broken)
        {
            broken = true;
            if (data != null) data.setNumber(keyBroken, 1.0);
        }
        // The severed segment itself is already gone; drop its slot so the halves are contiguous.
        if (breakIndex < parts.size() && !parts.get(breakIndex).isValid()) parts.remove(breakIndex);

        for (int i = 0; i < BREAK_PARTS_PER_TICK && !parts.isEmpty(); i++)
        {
            boolean headLeft = breakIndex > 0;
            boolean tailLeft = breakIndex < parts.size();
            if (!headLeft && !tailLeft) break;
            // Tail first: removing it does not shift the head indices below the cut.
            if (tailLeft) removePart(commandBuffer, parts.size() - 1);
            if (headLeft && !parts.isEmpty())
            {
                removePart(commandBuffer, 0);
                breakIndex--;
            }
        }

        if (parts.isEmpty()) finish(data);
    }

    // ======================== SEGMENT PLUMBING ========================
    /**
     * A segment: transform, model, network id and nothing else — the afterimage-husk recipe. Solid
     * only when {@code Breakable}, since an intangible segment is invisible to everything that could
     * cut it.
     */
    private Ref<EntityStore> spawnPart(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        holder.addComponent(TransformComponent.getComponentType(),
            new TransformComponent(new Vector3d(), new Rotation3f()));
        holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));
        holder.addComponent(NetworkId.getComponentType(),
            new NetworkId(store.getExternalData().takeNextNetworkId()));
        holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(segmentModel));
        if (breakable && segmentModel.getBoundingBox() != null)
            holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(segmentModel.getBoundingBox()));
        else holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);
        // A rope is rebuilt from its endpoints every tick; persisting one would restore a rope with
        // no grapple behind it.
        holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
        return commandBuffer.addEntity(holder, AddReason.SPAWN);
    }

    /** Moves a segment and points it down the rope. Yaw/pitch only — a link has no meaningful roll. */
    private void place(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> part,
                       double x, double y, double z, double dirX, double dirY, double dirZ)
    {
        if (part == null || !part.isValid()) return;
        TransformComponent transform = commandBuffer.getComponent(part, TransformComponent.getComponentType());
        if (transform == null) return;
        transform.setPosition(positionScratch.set(x, y, z));

        double flat = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (flat > 1.0e-6 || Math.abs(dirY) > 1.0e-6)
        {
            float yaw = (float) Math.atan2(-dirX, -dirZ);
            float pitch = (float) -Math.atan2(dirY, flat);
            transform.setRotation(new Rotation3f(pitch, yaw, 0.0f));
        }
    }

    /** Drops the pool to {@code target} segments, removing from the anchor end. */
    private void shrinkTo(CommandBuffer<EntityStore> commandBuffer, int target)
    {
        while (parts.size() > target) removePart(commandBuffer, parts.size() - 1);
    }

    /**
     * Drops a segment from the pool and queues its removal.
     *
     * <p>{@code tryRemoveEntity}, never {@code removeEntity}: a command buffer validates the ref when
     * it CONSUMES the queued removal, not when we enqueue it, so an {@code isValid} check here proves
     * nothing about the moment it actually runs. A rope has several ways to lose a segment between
     * those two points — a Breakable segment being destroyed, its chunk unloading, the whole tether
     * being torn down in the same tick — and the plain call turns every one of them into an
     * "Invalid entity reference!" that kills the world thread. The try variant re-checks at consume
     * time and skips.
     */
    private void removePart(CommandBuffer<EntityStore> commandBuffer, int index)
    {
        if (index < 0 || index >= parts.size()) return;
        Ref<EntityStore> part = parts.remove(index);
        if (part != null) commandBuffer.tryRemoveEntity(part, RemoveReason.REMOVE);
    }

    private void destroyParts(CommandBuffer<EntityStore> commandBuffer)
    {
        for (int i = parts.size() - 1; i >= 0; i--) removePart(commandBuffer, i);
    }

    /** The rope is spent. Reported, not acted on: the ability decides when the construct dies. */
    private void finish(AbilityData data)
    {
        finished = true;
        if (data != null) data.setNumber(keyDone, 1.0);
    }

    /**
     * The tether construct left the store by any path. Segments are ours alone and nothing else will
     * collect them, so they go with it — a leaked rope is 200 permanent entities.
     */
    @Override
    public void onRemoved(Store<EntityStore> store, Holder<EntityStore> holder)
    {
        // Immediate store removal (no command buffer is offered here), so isValid IS authoritative at
        // the point of the call — unlike the queued path in removePart. The pool is the single source
        // of truth for what we own: removePart pops before it queues, so nothing already on its way
        // out can still be in this list and be removed a second time.
        for (int i = 0; i < parts.size(); i++)
        {
            Ref<EntityStore> part = parts.get(i);
            if (part != null && part.isValid()) store.removeEntity(part, RemoveReason.REMOVE);
        }
        parts.clear();
        finished = true;
    }
}
