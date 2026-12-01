package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.common.util.PathUtil;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation;
import com.hypixel.hytale.server.core.prefab.PrefabRotation;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.buffer.PrefabBufferCall;
import com.hypixel.hytale.server.core.prefab.selection.buffer.PrefabBufferUtil;
import com.hypixel.hytale.server.core.prefab.selection.buffer.impl.IPrefabBuffer;
import me.antir.abilityframework.builtin.ability.data.world.BlockPlan;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Decoration;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Decorators;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.Random;

/**
 * Reads a prefab off disk into a decoration's {@link BlockPlan}, so it is ledger-captured and undone
 * with the structure like any other decoration.
 */
public final class Prefabs
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final String SUFFIX = ".prefab.json";

    /** Roots a path may be relative to, as a decoration writes them. */
    private static final String SERVER = "Server:";
    private static final String WORLDGEN = "Worldgen:";
    private static final String ASSET = "Asset:";

    private Prefabs() {}

    /**
     * Pastes one prefab into a plan, centred horizontally on the anchor with its minimum Y on it (an
     * anchor grounded by {@link me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Anchor}
     * has already found the surface).
     */
    public static void paste(Decoration decoration, Decorators.Frame frame, BlockPlan plan)
    {
        IPrefabBuffer buffer = load(decoration.reference());
        if (buffer == null) return;

        PrefabRotation rotation = PrefabRotation.fromRotation(Rotation.None);

        int baseX = frame.anchorX() - (buffer.getMinX(rotation) + buffer.getMaxX(rotation)) / 2;
        int baseY = frame.anchorY() - buffer.getMinY();
        int baseZ = frame.anchorZ() - (buffer.getMinZ(rotation) + buffer.getMaxZ(rotation)) / 2;

        // Seeded from the anchor, so random variants do not reroll when the structure is re-planned.
        Random random = new Random(frame.anchorX() * 31L + frame.anchorZ() * 17L + frame.anchorY());

        buffer.forEach(IPrefabBuffer.iterateAllColumns(),
            (xi, yi, zi, blockId, holder, supportValue, blockRotation, filler, call, fluidId, fluidLevel) ->
            {
                // A filler cell is part of a multi-cell block; the origin cell brings the whole block.
                if (filler != 0) return;
                Decorations.add(plan, baseX + xi, baseY + yi, baseZ + zi, blockId);
            },
            // Entities and nested prefabs are dropped: an entity has no ledger row to undo. Spawn one
            // from OnBuilt instead, where Dismiss can reach it.
            (xi, zi, entityWrappers, t) -> {},
            (xi, yi, zi, path, fitHeightmap, inheritSeed, inheritHeightCondition, weights, prefabRotation, t) -> {},
            new PrefabBufferCall(random, rotation));
    }

    /**
     * Resolves a path and loads the buffer, or null with a log line. {@code PathUtil.resolvePathWithinDir}
     * refuses paths escaping their root.
     */
    @Nullable
    private static IPrefabBuffer load(String reference)
    {
        PrefabStore store = PrefabStore.get();
        if (store == null)
        {
            LOGGER.atWarning().log("no prefab store; decoration prefab '%s' skipped", reference);
            return null;
        }

        String path = reference;
        Path root = store.getServerPrefabsPath();

        if (reference.startsWith(SERVER))
        {
            path = reference.substring(SERVER.length());
        }
        else if (reference.startsWith(WORLDGEN))
        {
            path = reference.substring(WORLDGEN.length());
            root = store.getWorldGenPrefabsPath();
        }
        else if (reference.startsWith(ASSET))
        {
            path = reference.substring(ASSET.length());
            root = store.getAssetPrefabsPath();
        }

        Path resolved = PathUtil.resolvePathWithinDir(root, path.endsWith(SUFFIX) ? path : path + SUFFIX);
        if (resolved == null)
        {
            LOGGER.atWarning().log("decoration prefab path '%s' does not resolve inside its root", reference);
            return null;
        }

        try
        {
            return PrefabBufferUtil.getCached(resolved);
        }
        catch (Throwable error)
        {
            LOGGER.atWarning().withCause(error).log("failed to load decoration prefab '%s'", reference);
            return null;
        }
    }
}
