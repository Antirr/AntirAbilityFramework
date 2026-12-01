package me.antir.abilityframework.builtin.ability3.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.function.predicate.BiIntPredicate;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.world.cluster.BlockCluster;
import me.antir.abilityframework.builtin.ability3.world.cluster.Clusters;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;
import org.joml.Vector3i;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /aaf cluster — test harness for {@link BlockCluster}s. Flow: look at a block and {@code pos1},
 * look at another and {@code pos2} (a yellow preview box draws), {@code create} TRACKS the boxed
 * blocks as a cluster — they stay ordinary, fully interactable world blocks (doors, chests, natural
 * place/break all keep working; placing a block against the cluster auto-joins it, breaking a member
 * auto-splits). {@code debug} shows per-block wireframes (green = world-supported, cyan = held only
 * by the cluster, red = falling). {@code break} removes the aimed member; unsupported pieces lift
 * into falling entities with tumble and re-anchor as a tracked cluster where they land. {@code drop}
 * fells a whole cluster; {@code split} re-checks support; {@code dissolve}/{@code clear} untrack.
 */
public class ClusterCommand extends AbstractCommandCollection
{
    /** Selection corners per player (world-thread access only). */
    private static final Map<UUID, Vector3i[]> SELECTIONS = new HashMap<>();
    private static final float PREVIEW_SECONDS = 5f;

    public ClusterCommand()
    {
        super("cluster", "Block cluster entities: selection, splitting, falling physics");
        this.addSubCommand(new PosCommand(1));
        this.addSubCommand(new PosCommand(2));
        this.addSubCommand(new CreateCommand());
        this.addSubCommand(new BreakCommand());
        this.addSubCommand(new DropCommand());
        this.addSubCommand(new SplitCommand());
        this.addSubCommand(new DissolveCommand());
        this.addSubCommand(new DebugCommand());
        this.addSubCommand(new ClearCommand());
        this.addSubCommand(new InfoCommand());
    }

    private static UUID uuidOf(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        UUIDComponent component = store.getComponent(ref, UUIDComponent.getComponentType());
        return component != null ? component.getUuid() : null;
    }

    /** Eye position + look direction, or null (message already sent). */
    private static Vector3d[] eyeRay(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref)
    {
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
        if (transform == null || head == null)
        {
            context.sendMessage(Message.raw("Missing transform/head rotation."));
            return null;
        }
        Vector3d eye = new Vector3d(transform.getPosition()).add(0, 1.6, 0);
        Vector3d dir = new Vector3d(head.getDirection());
        if (dir.lengthSquared() < 1.0e-9)
        {
            context.sendMessage(Message.raw("No look direction."));
            return null;
        }
        return new Vector3d[]{eye, dir.normalize()};
    }

    /** The solid world block you are looking at, or null (message already sent). */
    private static Vector3i targetWorldBlock(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, World world)
    {
        Vector3d[] ray = eyeRay(context, store, ref);
        if (ray == null) return null;
        int air = BlockOps.airBlockId();
        BiIntPredicate solid = (blockId, fluidId) -> blockId != air && blockId != 0;
        Vector3i hit = TargetUtil.getTargetBlock(world, solid,
            ray[0].x, ray[0].y, ray[0].z, ray[1].x, ray[1].y, ray[1].z, Clusters.RAY_DISTANCE);
        if (hit == null) context.sendMessage(Message.raw("No block in sight within " + (int) Clusters.RAY_DISTANCE + " blocks."));
        return hit;
    }

    /** The anchored cluster block you are looking at, or null (message already sent). */
    private static Clusters.ClusterHit targetCluster(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, World world)
    {
        Vector3d[] ray = eyeRay(context, store, ref);
        if (ray == null) return null;
        Clusters.ClusterHit hit = Clusters.raycast(world, ray[0], ray[1], Clusters.RAY_DISTANCE);
        if (hit == null) context.sendMessage(Message.raw("Not looking at a cluster block (falling clusters can't be targeted)."));
        return hit;
    }

    /** /aaf cluster pos1|pos2 — mark a selection corner on the block you are looking at. */
    public static class PosCommand extends AbstractPlayerCommand
    {
        private final int corner;

        public PosCommand(int corner)
        {
            super("pos" + corner, "Set selection corner " + corner + " to the block you are looking at");
            this.corner = corner;
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            if (uuid == null) return;
            Vector3i hit = targetWorldBlock(context, store, ref, world);
            if (hit == null) return;

            Vector3i[] corners = SELECTIONS.computeIfAbsent(uuid, k -> new Vector3i[2]);
            corners[corner - 1] = hit;
            context.sendMessage(Message.raw("pos" + corner + " = " + hit.x + " " + hit.y + " " + hit.z
                + (corners[0] != null && corners[1] != null ? " — selection ready, /aaf cluster create" : "")));
            if (corners[0] != null && corners[1] != null) Clusters.drawSelection(world, corners[0], corners[1], PREVIEW_SECONDS);
            else Clusters.drawSelection(world, hit, hit, PREVIEW_SECONDS);
        }
    }

    /** /aaf cluster create [collision] — lift the selected box into a cluster entity. */
    public static class CreateCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Boolean> collisionArg = this.withDefaultArg("collision",
            "Give each block hard collision so entities can stand on the cluster (default true)",
            ArgTypes.BOOLEAN, true, "true");

        public CreateCommand()
        {
            super("create", "Turn the pos1/pos2 selection into a block cluster entity");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            Vector3i[] corners = uuid != null ? SELECTIONS.get(uuid) : null;
            if (corners == null || corners[0] == null || corners[1] == null)
            {
                context.sendMessage(Message.raw("Set both corners first: /aaf cluster pos1 + pos2 (look at a block)."));
                return;
            }
            context.sendMessage(Message.raw(Clusters.create(world, store, corners[0], corners[1], collisionArg.get(context))));
        }
    }

    /** /aaf cluster break — remove the cluster block you aim at; unsupported pieces split off and fall. */
    public static class BreakCommand extends AbstractPlayerCommand
    {
        public BreakCommand()
        {
            super("break", "Break the cluster block you are looking at (splits + drops unsupported pieces)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            Clusters.ClusterHit hit = targetCluster(context, store, ref, world);
            if (hit == null) return;
            context.sendMessage(Message.raw(Clusters.removeBlock(world, hit)));
        }
    }

    /** /aaf cluster drop [tumble] — put the whole targeted cluster into free fall. */
    public static class DropCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Float> tumbleArg = this.withDefaultArg("tumble",
            "Tumble intensity in rad/s (0 = fall straight)", ArgTypes.FLOAT, Clusters.DEFAULT_TUMBLE,
            String.valueOf(Clusters.DEFAULT_TUMBLE));

        public DropCommand()
        {
            super("drop", "Drop the cluster you are looking at (gravity + tumble)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            Clusters.ClusterHit hit = targetCluster(context, store, ref, world);
            if (hit == null) return;
            context.sendMessage(Message.raw(Clusters.drop(world, store, hit.parent(), hit.cluster(), tumbleArg.get(context))));
        }
    }

    /** /aaf cluster split — re-check support on every anchored cluster (e.g. after terrain edits). */
    public static class SplitCommand extends AbstractPlayerCommand
    {
        public SplitCommand()
        {
            super("split", "Re-run the connectivity/support check on all anchored clusters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            List<Ref<EntityStore>> refs = List.copyOf(Clusters.active());
            if (refs.isEmpty())
            {
                context.sendMessage(Message.raw("No clusters."));
                return;
            }
            for (Ref<EntityStore> parent : refs)
            {
                BlockCluster cluster = store.getComponent(parent, BlockCluster.getComponentType());
                if (cluster == null || cluster.isFalling()) continue;
                context.sendMessage(Message.raw(Clusters.splitUnsupported(world, store, parent)));
            }
        }
    }

    /** /aaf cluster dissolve — stop tracking the targeted cluster (its blocks stay as normal world blocks). */
    public static class DissolveCommand extends AbstractPlayerCommand
    {
        public DissolveCommand()
        {
            super("dissolve", "Untrack the cluster you are looking at (blocks stay as normal world blocks)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            Clusters.ClusterHit hit = targetCluster(context, store, ref, world);
            if (hit == null) return;
            Clusters.dissolve(store, hit.parent());
            context.sendMessage(Message.raw("Cluster dissolved — its blocks are ordinary world blocks again."));
        }
    }

    /** /aaf cluster debug — toggle per-block wireframe rendering for all clusters. */
    public static class DebugCommand extends AbstractPlayerCommand
    {
        public DebugCommand()
        {
            super("debug", "Toggle cluster debug wireframes (green=supported cyan=anchored red=falling)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            context.sendMessage(Message.raw("Cluster debug " + (Clusters.toggleDebug() ? "on." : "off.")));
        }
    }

    /** /aaf cluster clear — untrack all anchored clusters (blocks stay), discard falling ones. */
    public static class ClearCommand extends AbstractPlayerCommand
    {
        public ClearCommand()
        {
            super("clear", "Untrack all anchored clusters (blocks stay) and discard falling ones");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            int dissolved = 0;
            int discarded = 0;
            for (Ref<EntityStore> parent : List.copyOf(Clusters.active()))
            {
                BlockCluster cluster = store.getComponent(parent, BlockCluster.getComponentType());
                if (cluster == null) continue;
                if (cluster.isFalling())
                {
                    Clusters.discard(parent, cluster, r -> store.removeEntity(r, RemoveReason.REMOVE));
                    discarded++;
                }
                else
                {
                    Clusters.dissolve(store, parent);
                    dissolved++;
                }
            }
            context.sendMessage(Message.raw("Cleared: " + dissolved + " dissolved (blocks kept), " + discarded + " falling discarded."));
        }
    }

    /** /aaf cluster info — list live clusters. */
    public static class InfoCommand extends AbstractPlayerCommand
    {
        public InfoCommand()
        {
            super("info", "List live clusters and their state");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            List<Ref<EntityStore>> refs = Clusters.active();
            if (refs.isEmpty())
            {
                context.sendMessage(Message.raw("No live clusters."));
                return;
            }
            int i = 0;
            for (Ref<EntityStore> parent : refs)
            {
                BlockCluster cluster = store.getComponent(parent, BlockCluster.getComponentType());
                TransformComponent transform = store.getComponent(parent, TransformComponent.getComponentType());
                if (cluster == null || transform == null) continue;
                Vector3d p = transform.getPosition();
                context.sendMessage(Message.raw("#" + i++ + ": " + cluster.size() + " blocks, "
                    + (cluster.isFalling() ? "FALLING" : "anchored") + " @ "
                    + String.format("%.1f %.1f %.1f", p.x, p.y, p.z)));
            }
        }
    }
}
