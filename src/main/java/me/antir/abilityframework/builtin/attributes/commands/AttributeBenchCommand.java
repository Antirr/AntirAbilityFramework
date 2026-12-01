package me.antir.abilityframework.builtin.attributes.commands;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchState;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchTag;
import me.antir.abilityframework.builtin.attributes.bench.AttributeLayoutBench;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;
import org.joml.Vector3d;

import java.util.List;
import java.util.UUID;

/**
 * {@code /attribute bench} — attribute performance harnesses:
 * <ul>
 *   <li>{@code layout <entities> …} — synthetic AoS-vs-SoA-vs-columnar layout comparison (pure CPU,
 *       no entities).</li>
 *   <li>{@code real <count> …} — spawns real entities with real {@link EntityAttributeMap}
 *       components, lets them settle, then samples the engine's per-system metric of an actual
 *       per-tick recalc/drain sweep. The honest absolute cost of the current system.</li>
 *   <li>{@code clear} — force-despawn a stuck/leftover real run.</li>
 * </ul>
 */
public class AttributeBenchCommand extends AbstractCommandCollection
{
    public AttributeBenchCommand()
    {
        super("bench", "Attribute performance benchmarks");
        this.addSubCommand(new LayoutCommand());
        this.addSubCommand(new RealCommand());
        this.addSubCommand(new ClearCommand());
    }

    // ── Synthetic layout comparison (pure CPU) ────────────────────────────────
    public static class LayoutCommand extends AbstractPlayerCommand
    {
        private static final int MAX_ENTITIES = 2_000_000;
        // entities * attrs guard: the AoS layout allocates ~90 B per cell, so ~5M cells ≈ 450 MB.
        private static final int MAX_CELLS = 5_000_000;

        private final RequiredArg<Integer> entitiesArg =
                this.withRequiredArg("entities", "How many entities to simulate", ArgTypes.INTEGER);
        private final DefaultArg<Integer> attrsArg =
                this.withDefaultArg("attrs", "Attributes per entity", ArgTypes.INTEGER, 6, "6");
        private final DefaultArg<Integer> modsArg =
                this.withDefaultArg("mods", "Modifiers per attribute", ArgTypes.INTEGER, 2, "2");
        private final DefaultArg<Integer> ticksArg =
                this.withDefaultArg("ticks", "Ticks measured per rep", ArgTypes.INTEGER, 120, "120");
        private final DefaultArg<Integer> scatterArg =
                this.withDefaultArg("scatter", "Filler bytes between AoS objects (mimics heap fragmentation; 0 = contiguous)",
                        ArgTypes.INTEGER, 0, "0");

        public LayoutCommand()
        {
            super("layout", "Synthetic AoS vs SoA vs columnar layout comparison (no entities)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int entities = entitiesArg.get(context);
            int attrs    = attrsArg.get(context);
            int mods     = modsArg.get(context);
            int ticks    = ticksArg.get(context);
            int scatter  = scatterArg.get(context);

            if (entities <= 0 || attrs <= 0)
            {
                context.sendMessage(Message.raw("entities and attrs must be positive."));
                return;
            }
            if (entities > MAX_ENTITIES)
            {
                context.sendMessage(Message.raw("entities capped at " + String.format("%,d", MAX_ENTITIES) + "."));
                return;
            }
            if ((long) entities * attrs > MAX_CELLS)
            {
                context.sendMessage(Message.raw("entities x attrs exceeds " + String.format("%,d", MAX_CELLS)
                        + " cells — would use too much heap. Lower one of them."));
                return;
            }

            context.sendMessage(Message.raw("Running synthetic layout bench (this briefly stalls the tick)…"));
            List<String> lines = AttributeLayoutBench.run(entities, attrs, mods, ticks, scatter);
            for (String l : lines) context.sendMessage(Message.raw(l));
        }
    }

    // ── Real-ECS bench (spawns entities, settles, samples engine metric) ───────
    public static class RealCommand extends AbstractPlayerCommand
    {
        private static final int MAX_COUNT = 50_000;

        private final RequiredArg<Integer> countArg =
                this.withRequiredArg("count", "How many entities to spawn", ArgTypes.INTEGER);
        private final DefaultArg<Integer> settleArg =
                this.withDefaultArg("settle", "Settle ticks before sampling (excludes spawn cost)", ArgTypes.INTEGER, 40, "40");
        private final DefaultArg<Integer> windowArg =
                this.withDefaultArg("window", "Sample window ticks (fills the 1s metric)", ArgTypes.INTEGER, 40, "40");
        private final DefaultArg<Integer> modsArg =
                this.withDefaultArg("mods", "Modifiers added per attribute", ArgTypes.INTEGER, 2, "2");

        public RealCommand()
        {
            super("real", "Spawn real entities and benchmark the actual attribute tick");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int count  = countArg.get(context);
            int settle = settleArg.get(context);
            int window = windowArg.get(context);
            int mods   = Math.max(0, modsArg.get(context));

            if (count <= 0)
            {
                context.sendMessage(Message.raw("count must be positive."));
                return;
            }
            if (count > MAX_COUNT)
            {
                context.sendMessage(Message.raw("count capped at " + String.format("%,d", MAX_COUNT)
                        + " (each entity allocates a full EntityAttributeMap)."));
                return;
            }

            AttributeBenchState state = store.getResource(AttributeBenchState.getResourceType());
            if (!state.isIdle())
            {
                context.sendMessage(Message.raw("A real bench is already running in this world (phase "
                        + state.getPhase() + "). Use /attribute bench clear to reset."));
                return;
            }

            TransformComponent ownerTransform = store.getComponent(ref, TransformComponent.getComponentType());
            if (ownerTransform == null)
            {
                context.sendMessage(Message.raw("Could not read your position to spawn bench entities."));
                return;
            }
            Vector3d base = new Vector3d(ownerTransform.getPosition()).add(0.0, 1.0, 0.0);

            if (count >= 20_000)
            {
                context.sendMessage(Message.raw("Heads up: spawning " + String.format("%,d", count)
                        + " entities will stall this tick briefly."));
            }

            int attrCount = -1;
            for (int i = 0; i < count; i++)
            {
                EntityAttributeMap map = new EntityAttributeMap();
                map.update(); // populate value slots from the registered attribute types
                int k = applyModifiers(map, mods);
                if (attrCount < 0) attrCount = k;

                Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
                holder.addComponent(TransformComponent.getComponentType(),
                        new TransformComponent(new Vector3d(base), new Rotation3f()));
                holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));
                holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);
                holder.addComponent(EntityAttributeMap.getComponentType(), map);
                holder.addComponent(AttributeBenchTag.getComponentType(), new AttributeBenchTag());
                holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());

                state.track(store.addEntity(holder, AddReason.SPAWN));
            }

            state.begin(settle, window, count, Math.max(0, attrCount),
                    line -> playerRef.sendMessage(Message.raw(line)));
            context.sendMessage(Message.raw(String.format(
                    "Spawned %,d entities (%d attrs each). Settling %d ticks, then sampling %d ticks…",
                    count, Math.max(0, attrCount), Math.max(1, settle), Math.max(1, window))));
        }

        /** Adds {@code mods} modifiers to every attribute so recalc has real work; returns attr count. */
        private static int applyModifiers(EntityAttributeMap map, int mods)
        {
            EntityAttributeValue[] values = map.getValues();
            int count = 0;
            for (int i = 0; i < values.length; i++)
            {
                if (values[i] == null) continue;
                count++;
                for (int m = 0; m < mods; m++)
                {
                    AttributeModifier mod = (m % 2 == 0)
                            ? AttributeModifier.additive(1.0 + m)
                            : AttributeModifier.multiplicative(0.05);
                    map.putModifier(i, "bench:" + m, mod);
                }
            }
            return count;
        }
    }

    // ── Force cleanup ─────────────────────────────────────────────────────────
    public static class ClearCommand extends AbstractPlayerCommand
    {
        public ClearCommand()
        {
            super("clear", "Force-despawn a leftover/stuck real bench run");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            AttributeBenchState state = store.getResource(AttributeBenchState.getResourceType());
            int removed = state.clear(store);
            context.sendMessage(Message.raw("Cleared " + removed + " bench entities; run reset to idle."));
        }
    }
}
