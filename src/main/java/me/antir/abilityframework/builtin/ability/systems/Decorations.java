package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.world.BlockPlan;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Anchor;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Decoration;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Decorators;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Figure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;

/**
 * Turns a decoration into the position list a structure writes, in one pass on the tick its stage
 * opens. The result is an ordinary {@link BlockPlan}, so the write is paced, ledger-captured and undone
 * like a planned structure. The plan is transient: cheap to recompute, impossible to derive from a
 * formula the way a figure's cursor is.
 */
public final class Decorations
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Cap on positions per decoration: generators are content code, and a bad loop bound would be an OOM. */
    private static final int MAX_POSITIONS = 250_000;

    private Decorations() {}

    /** Builds one decoration's plan. Never null; a decoration that places nothing comes back empty. */
    public static BlockPlan generate(World world, Structure structure, StructureDefinition definition,
                                     int index, float[] local)
    {
        Decoration decoration = definition.decoration(index);
        BlockPlan plan = new BlockPlan();
        plan.replace = decoration.replace();
        plan.fluids = decoration.fluids();

        Decorators.Frame frame = frame(world, structure, definition, decoration);

        switch (decoration.source())
        {
            case Decoration.FIGURES -> figures(structure, definition, decoration, index, frame, plan, local);
            case Decoration.PREFAB -> Prefabs.paste(decoration, frame, plan);
            default -> generated(decoration, frame, plan);
        }

        plan.types(types(plan));
        return plan;
    }

    /**
     * What the decoration is placed against: its anchor and the geometry of its reference figure (the
     * one {@code Anchor: "Figure"} names, else the widest, which for a dome is the shell).
     */
    private static Decorators.Frame frame(World world, Structure structure,
                                          StructureDefinition definition, Decoration decoration)
    {
        int reference = decoration.anchor() == Anchor.FIGURE ? decoration.figureIndex() : widest(structure, definition);

        float radius = 0.0f;
        float height = 0.0f;
        float length = 0.0f;
        int thickness = 1;

        if (reference >= 0 && reference < definition.figureCount())
        {
            radius = structure.radius(reference);
            height = structure.height(reference);
            length = structure.length(reference);
            thickness = definition.figure(reference).thicknessFor(radius);
        }

        int[] at = new int[3];
        Anchor.resolve(world, structure, decoration, radius, at);
        return new Decorators.Frame(at[0], at[1], at[2], radius, height, length, structure.centreY,
            thickness, structure.octant);
    }

    private static int widest(Structure structure, StructureDefinition definition)
    {
        int found = -1;
        float best = -1.0f;

        for (int i = 0; i < definition.figureCount(); i++)
        {
            float radius = structure.radius(i);
            if (radius <= best) continue;
            best = radius;
            found = i;
        }
        return found;
    }

    // ======================== SOURCES ========================
    private static void generated(Decoration decoration, Decorators.Frame frame, BlockPlan plan)
    {
        Decorators.Decorator decorator = Decorators.get(decoration.reference());
        if (decorator == null)
        {
            // Compile checked this; reaching it means a plugin unregistered a generator after load.
            LOGGER.atWarning().log("decoration generator '%s' is no longer registered", decoration.reference());
            return;
        }

        decorator.place(decoration, frame, (x, y, z, blockId) -> add(plan, x, y, z, blockId));
    }

    /**
     * An inline figure list, walked into the plan with the same membership test as structure figures
     * (extents stamped at spawn in the decoration's own slots), but enumerated rather than resumable.
     */
    private static void figures(Structure structure, StructureDefinition definition,
                                Decoration decoration, int index, Decorators.Frame frame,
                                BlockPlan plan, float[] local)
    {
        Figure[] inline = decoration.figures();
        int base = definition.decorFigureBase(index);
        boolean diagonal = Orientation.diagonal(structure.octant);

        for (int i = 0; i < inline.length; i++)
        {
            Figure figure = inline[i];
            int slot = base + i;
            float radius = structure.radius(slot);
            float height = structure.height(slot);
            float length = structure.length(slot);

            int extent = figure.extent(radius, height, length, diagonal);
            int side = extent * 2 + 1;
            // The unswept walk length for a cube of this side, matching what the figure walk uses.
            int total = side * side * side;

            for (int step = 0; step < total; step++)
            {
                long at = Orientation.offset(step, side, extent, Orientation.NONE);
                if (at == Orientation.SKIP) continue;

                Orientation.toLocal(at, structure.octant, local);
                if (!figure.contains(local[0], local[1], local[2], radius, height, length)) continue;

                // The stamped block from the decoration's own slot.
                add(plan, frame.anchorX() + Orientation.x(at), frame.anchorY() + Orientation.y(at),
                    frame.anchorZ() + Orientation.z(at), structure.block(slot, figure));
            }
        }
    }

    // ======================== THE SINK ========================
    /**
     * One generated position, bounds-checked against generator mistakes (a y the plan cannot pack,
     * runaway loops). No world-height check: a cubic world has no fixed one, and a position past the
     * loaded sections simply finds no section when it is written.
     */
    static void add(BlockPlan plan, int x, int y, int z, int blockId)
    {
        if (!Blocks.packable(y)) return;
        if (blockId < 0 || blockId == BlockPlan.NOT_PLACED) return;

        if (plan.size() >= MAX_POSITIONS)
        {
            if (plan.size() == MAX_POSITIONS) {
                LOGGER.atWarning().log("decoration produced more than %d positions; truncated", MAX_POSITIONS);
            }
            return;
        }

        // A position already in the plan keeps its first block.
        int existing = plan.entryAt(Blocks.pack(x, y, z));
        if (existing >= 0) return;

        plan.add(x, y, z, blockId, (byte) 0, (byte) 0);
    }

    /**
     * The asset for every id the plan mentions. Carried because {@code setBlock} requires a non-null
     * {@code BlockType} and the write runs in a deferred closure where a null would fail invisibly.
     */
    private static BlockType[] types(BlockPlan plan)
    {
        int highest = 0;
        for (int i = 0; i < plan.size(); i++) highest = Math.max(highest, plan.blockAt(i));

        BlockType[] byId = new BlockType[highest + 1];
        var assets = BlockType.getAssetMap();
        if (assets == null) return byId;

        for (int i = 0; i < plan.size(); i++)
        {
            int id = plan.blockAt(i);
            if (id >= 0 && byId[id] == null) byId[id] = assets.getAsset(id);
        }
        return byId;
    }
}
