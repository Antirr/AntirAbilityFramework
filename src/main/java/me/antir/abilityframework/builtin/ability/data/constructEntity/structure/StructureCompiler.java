package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles an authored {@code Structure} block into a {@link StructureDefinition} at load.
 *
 * <pre>
 * "Structure": {
 *   "Figures": [
 *     { "Shell": { "Radius": "@Radius", "Thickness": 2, "Block": "Domain_Shell" } },
 *     { "Disk":  { "Radius": "@Radius", "YOffset": 1, "Depth": 1, "Block": "Domain_Floor",
 *                  "Replace": "All", "Overlap": "Skip", "Clip": "Sphere" } },
 *     { "Fill":  { "Radius": "@Radius", "Floor": 0, "Block": "Air", "Replace": "Occupied" } },
 *     { "Fill":  { "Radius": "@Radius", "Fluids": "Clear" } }
 *   ],
 *   "BuildSeconds": 2.0,
 *   "ClearSeconds": 1.5,
 *   "Restore":      "OnEnd",     // OnEnd (default) | Saved | Never
 *   "Containers":   "Skip",      // Skip (default) | Allow
 *   "Facing":       "World",     // World (default) | Caster
 *   "Sweep":        "None",      // None (default) | Aim
 *   "ClearSweep":   "Match",     // Match (default) | Reverse | Up | Down | World
 *   "Claim":        "Auto"       // Auto (default) | Always | Never
 * }
 * </pre>
 *
 * <ul>
 * <li>Figures build in list order by default, and it matters: a hollowing air {@code Fill} before the
 *     shell would carve the shell out. {@code Stage}/{@code StartAt} override it ({@link Schedule}).</li>
 * <li>{@code Claim}: whether written blocks are unbreakable while the structure stands ({@code BlockClaims}).
 *     {@code Auto} claims when the structure restores ({@code OnEnd}), not when it keeps its blocks.</li>
 * <li>{@code Facing} turns the figures toward the caster; {@code Sweep} only changes write order. Both
 *     snap to eighth turns (see {@link Orientation}).</li>
 * <li>{@code ClearSweep}: the teardown's direction, since a ledger has no walk order of its own.</li>
 * <li>{@code Replace}: {@code Air} (air + clutter, default), {@code Empty} (literal air),
 *     {@code Solid} (only where something stands: re-theme), {@code Occupied} (solid + clutter:
 *     hollowing, claiming), {@code All}. No "natural terrain" mask: the engine cannot tell.</li>
 * <li>{@code Surface}: the block written where the cell above is open (ground vs wall).</li>
 * <li>{@code Floor}: lowest offset a figure reaches, so a carve stops above the floor.</li>
 * <li>{@code Fluids}: {@code Auto} drains cells written into, {@code Clear} drains everything covered
 *     (with no {@code Block}: a pure drain), {@code Keep}. Drained fluid is ledgered and restored.</li>
 * <li>{@code States}/{@code State}: pick one of {@code Block}'s engine states at spawn.</li>
 * </ul>
 */
public final class StructureCompiler
{
    private static final Set<String> KNOWN = Set.of(
        "Figures", "Decorations", "BuildSeconds", "ClearSeconds", "Restore", "Containers", "Facing",
        "Sweep", "ClearSweep", "Claim");

    private static final Set<String> FIGURE_KNOWN = Set.of(
        "Radius", "Height", "Length", "Thickness", "YOffset", "Depth", "Floor", "Block", "Replace",
        "Overlap", "Clip", "Fluids", "Stage", "StartAt", "Skip", "Layer", "Surface", "States",
        "State");

    private static final Set<String> DECOR_KNOWN = Set.of(
        "Generate", "Prefab", "Figures", "Layer", "Stage", "StartAt", "Anchor", "Figure",
        "BackOffset", "OffsetX", "OffsetY", "OffsetZ", "Skip", "Replace", "Fluids", "Params",
        "Blocks");

    private static final Figure[] NO_FIGURES = new Figure[0];

    private StructureCompiler() {}

    /**
     * What the compiler needs from its host: numbers, errors and the path errors are reported under.
     * Gen-4 constructs hand their open {@link AbilityCompile}; ability7 entities hand a front end whose
     * numbers are its own formulas (each {@link #value} a fresh placeholder it maps back at spawn).
     */
    public interface Out
    {
        Value value(@Nullable BsonValue authored, String fieldName, float fallback);

        void error(String field, String message);

        void push(String segment);

        void pop();
    }

    /**
     * Compiles on the caller's open compiler, keeping the host construct's param scope.
     *
     * @return null when the block declares no figures
     */
    @Nullable
    public static StructureDefinition compile(String name, @Nullable BsonValue authored, AbilityCompile out)
    {
        return compile(name, authored, new Out()
        {
            @Override
            public Value value(@Nullable BsonValue authored, String fieldName, float fallback) {
                return out.value(authored, fieldName, fallback);
            }

            @Override
            public void error(String field, String message) {
                out.error(field, message);
            }

            @Override
            public void push(String segment) {
                out.push(segment);
            }

            @Override
            public void pop() {
                out.pop();
            }
        });
    }

    @Nullable
    public static StructureDefinition compile(String name, @Nullable BsonValue authored, Out out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error("Structure", "is an object — see Figures, BuildSeconds, Restore");
            return null;
        }

        for (String key : config.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something a structure declares — see Figures, BuildSeconds,"
                + " ClearSeconds, Restore, Containers");
        }

        out.push("Structure");
        try
        {
            List<Figure> figures = new ArrayList<>();
            List<BsonValue> authoredFigures = Bson.list(config, "Figures");

            for (int i = 0; i < authoredFigures.size(); i++)
            {
                out.push("Figures[" + i + "]");
                try
                {
                    Figure figure = figure(authoredFigures.get(i), i, out);
                    if (figure != null) figures.add(figure);
                }
                finally
                {
                    out.pop();
                }
            }

            if (figures.isEmpty())
            {
                out.error("Figures", "a structure with no figures writes nothing; give it at least one"
                    + " of Shell, Fill, Disk, Box or Cube");
                return null;
            }

            Value build = Bson.has(config, "BuildSeconds")
                ? out.value(Bson.get(config, "BuildSeconds"), "BuildSeconds", 0.0f) : Value.constant(0.0f);
            Value clear = Bson.has(config, "ClearSeconds")
                ? out.value(Bson.get(config, "ClearSeconds"), "ClearSeconds", 0.0f) : Value.constant(0.0f);

            String restoreSpelled = Bson.str(config, "Restore", "OnEnd");
            byte restore = switch (restoreSpelled)
            {
                case "Never" -> StructureDefinition.RESTORE_NEVER;
                case "Saved" -> StructureDefinition.RESTORE_SAVED;
                case "OnEnd" -> StructureDefinition.RESTORE_ON_END;
                default -> unknownRestore(restoreSpelled, out);
            };

            String containers = Bson.str(config, "Containers", "Skip");
            if (!"Skip".equals(containers) && !"Allow".equals(containers))
            {
                out.error("Containers", "'" + containers + "' is not a policy — write Skip or Allow");
                containers = "Skip";
            }

            String facing = Bson.str(config, "Facing", "World");
            if (!"World".equals(facing) && !"Caster".equals(facing))
            {
                out.error("Facing", "'" + facing + "' is not a frame — write World (the default) or"
                    + " Caster to turn the figures to the eighth turn nearest whoever raised this."
                    + " Eighths and not free angles: 45 degrees samples to a clean staircase because"
                    + " every figure is a difference of solids, and an arbitrary angle does not");
                facing = "World";
            }

            String sweep = Bson.str(config, "Sweep", "None");
            if (!"None".equals(sweep) && !"Aim".equals(sweep))
            {
                out.error("Sweep", "'" + sweep + "' is not a formation order — write None (the"
                    + " default) or Aim to have the build advance along the caster's aim instead of"
                    + " always along +Z");
                sweep = "None";
            }

            List<Decoration> decorations = new ArrayList<>();
            List<BsonValue> authoredDecor = Bson.list(config, "Decorations");

            for (int i = 0; i < authoredDecor.size(); i++)
            {
                out.push("Decorations[" + i + "]");
                try
                {
                    Decoration decoration = decoration(authoredDecor.get(i), i, figures.size(), out);
                    if (decoration != null) decorations.add(decoration);
                }
                finally
                {
                    out.pop();
                }
            }

            boolean restores = restore != StructureDefinition.RESTORE_NEVER;
            if (!restores)
            {
                reportSkipsNeedingLedger(figures, decorations, out);
                reportPaintNeedingLedger(figures, out);
            }

            return new StructureDefinition(name, StructureDefs.id(name), figures.toArray(new Figure[0]),
                decorations.toArray(new Decoration[0]),
                build, clear, restore, "Skip".equals(containers),
                "Caster".equals(facing), "Aim".equals(sweep), clearSweep(config, out), claim(config, out));
        }
        finally
        {
            out.pop();
        }
    }

    // ======================== DECORATIONS ========================
    /** One decoration, named by its source key: {@code Generate}, {@code Prefab} or {@code Figures}. */
    @Nullable
    private static Decoration decoration(@Nullable BsonValue authored, int index, int figureCount,
                                         Out out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error("Decorations", "each decoration is an object naming its source, like"
                + " {\"Generate\": \"Shrine\", …} or {\"Prefab\": \"Domain/Altar\", …}");
            return null;
        }

        for (String key : config.keySet())
        {
            if (DECOR_KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something a decoration declares — see Generate, Prefab, Figures,"
                + " Layer, Stage, StartAt, Anchor, Figure, BackOffset, OffsetX, OffsetY, OffsetZ,"
                + " Skip, Replace, Fluids, Params, Blocks");
        }

        byte source;
        String reference = "";
        Figure[] figures = NO_FIGURES;

        if (Bson.has(config, "Generate"))
        {
            source = Decoration.GENERATE;
            reference = Bson.str(config, "Generate", "");
            // Generators register at bootstrap, before asset compile, so a miss here is real.
            if (!Decorators.has(reference))
            {
                out.error("Generate", "'" + reference + "' is not a registered generator — the ones"
                    + " this server knows are " + String.join(", ", Decorators.ids()));
                return null;
            }
        }
        else if (Bson.has(config, "Prefab"))
        {
            source = Decoration.PREFAB;
            reference = Bson.str(config, "Prefab", "");
            if (reference.isEmpty())
            {
                out.error("Prefab", "needs a path");
                return null;
            }
        }
        else if (Bson.has(config, "Figures"))
        {
            source = Decoration.FIGURES;
            List<BsonValue> inline = Bson.list(config, "Figures");
            List<Figure> made = new ArrayList<>();

            for (int i = 0; i < inline.size(); i++)
            {
                out.push("Figures[" + i + "]");
                try
                {
                    // Stage 0: the decoration's own schedule is the one that applies.
                    Figure figure = figure(inline.get(i), 0, out);
                    // Decorations are planned before writing, so Surface could never apply.
                    if (figure != null && figure.resurfaces())
                        out.error("Surface", "a Surface decides its block against the world at the"
                            + " moment of writing, and a decoration's figures are planned before"
                            + " anything is written. Put a resurfacing figure in the structure's own"
                            + " Figures list");
                    if (figure != null) made.add(figure);
                }
                finally
                {
                    out.pop();
                }
            }

            if (made.isEmpty())
            {
                out.error("Figures", "a decoration made of figures needs at least one");
                return null;
            }
            figures = made.toArray(new Figure[0]);
        }
        else
        {
            out.error("Decorations", "a decoration names one source — Generate, Prefab or Figures");
            return null;
        }

        int layer = Layers.intern(Bson.str(config, "Layer", "Decorations"));
        if (layer < 0)
        {
            out.error("Layer", "this server has run out of structure layers; reuse one of the"
                + " existing names rather than inventing another");
            return null;
        }

        byte anchor = Anchor.of(Bson.str(config, "Anchor", "Centre"));
        if (anchor < 0)
        {
            out.error("Anchor", "is not a point — write Centre, Floor, Behind, Stage or Figure");
            anchor = Anchor.CENTRE;
        }

        int figureIndex = Bson.i(config, "Figure", -1);
        if (anchor == Anchor.FIGURE && (figureIndex < 0 || figureIndex >= figureCount))
        {
            out.error("Figure", "Anchor: \"Figure\" reads one figure's resolved extents, so it needs"
                + " a Figure index into this structure's own Figures list (0.." + (figureCount - 1)
                + ")");
            anchor = Anchor.CENTRE;
        }

        return new Decoration(source, reference, figures, (byte) layer,
            schedule(config, index, out), anchor, figureIndex,
            Math.max(0, Bson.i(config, "BackOffset", 6)),
            Bson.i(config, "OffsetX", 0), Bson.i(config, "OffsetY", 0), Bson.i(config, "OffsetZ", 0),
            skip(config, out), replace(Bson.str(config, "Replace", "All"), out),
            fluids(Bson.str(config, "Fluids", "Auto"), out),
            params(config), blocks(config, out));
    }

    /** {@code Skip}: layers a row declines to write over ({@code Any}, {@code None}, a name or a list). */
    private static int skip(@Nullable BsonDocument config, Out out)
    {
        if (config == null) return Layers.NONE;

        BsonValue authored = Bson.get(config, "Skip");
        if (authored == null) return Layers.NONE;

        if (Bson.isScalar(authored))
        {
            String spelled = Bson.asString(authored);
            if ("Any".equals(spelled)) return Layers.ANY;
            if ("None".equals(spelled)) return Layers.NONE;

            int named = Layers.indexOf(spelled);
            if (named >= 0) return Layers.mask(named);

            out.error("Skip", "'" + spelled + "' is not a layer this structure declares — write Any"
                + " to stop at everything this structure has already written, None (the default) to"
                + " stop at nothing, or name a layer a row above this one declared");
            return Layers.NONE;
        }

        int mask = Layers.NONE;
        for (BsonValue entry : Bson.asList(authored))
        {
            String spelled = Bson.asString(entry);
            int named = Layers.indexOf(spelled);
            if (named >= 0)
            {
                mask |= Layers.mask(named);
                continue;
            }
            out.error("Skip", "'" + spelled + "' is not a layer this structure declares. A layer has"
                + " to be named by the row that WRITES it before a row can decline it, so a Skip"
                + " naming a decoration must come after that decoration in the file");
        }
        return mask;
    }

    /** A {@code Skip} is a ledger lookup, which a {@code Restore: "Never"} structure never keeps. */
    private static void reportSkipsNeedingLedger(List<Figure> figures, List<Decoration> decorations,
                                                 Out out)
    {
        boolean any = false;
        for (Figure figure : figures) any |= figure.skip() != Layers.NONE;
        for (Decoration decoration : decorations) any |= decoration.skip() != Layers.NONE;
        if (!any) return;

        out.error("Restore", "a Skip consults the ledger to find out what is already here, and"
            + " Restore: \"Never\" deliberately keeps none — so every Skip in this structure would do"
            + " nothing. Give it a Restore that keeps a ledger, or express the exclusion with Replace,"
            + " which asks about the world rather than about this structure's own rows");
    }

    /**
     * Without a ledger, undo means clearing to air, which deletes terrain a {@code Solid}/{@code Occupied}
     * figure painted over; a raze also matches one block id, so a {@code Surface} figure would half-remain.
     */
    private static void reportPaintNeedingLedger(List<Figure> figures, Out out)
    {
        boolean any = false;
        for (Figure figure : figures)
        {
            any |= figure.replace() == Figure.REPLACE_SOLID
                || figure.replace() == Figure.REPLACE_OCCUPIED || figure.resurfaces();
        }
        if (!any) return;

        out.error("Restore", "a figure that writes over terrain — Replace: \"Solid\" or \"Occupied\","
            + " or a Surface — can only be undone from a ledger, and Restore: \"Never\" keeps none."
            + " Its undo would be"
            + " to clear what it painted, which deletes the ground it painted onto. Give this"
            + " structure Restore: \"OnEnd\" or \"Saved\"");
    }

    private static Map<String, Float> params(BsonDocument config)
    {
        BsonDocument authored = Bson.doc(config, "Params");
        if (authored == null || authored.isEmpty()) return Map.of();

        Map<String, Float> made = new LinkedHashMap<>();
        for (Map.Entry<String, BsonValue> entry : authored.entrySet())
        {
            if (Bson.isComment(entry.getKey())) continue;
            made.put(entry.getKey(), Bson.asFloat(entry.getValue(), 0.0f));
        }
        return made;
    }

    private static Map<String, Integer> blocks(BsonDocument config, Out out)
    {
        BsonDocument authored = Bson.doc(config, "Blocks");
        if (authored == null || authored.isEmpty()) return Map.of();

        Map<String, Integer> made = new LinkedHashMap<>();
        for (Map.Entry<String, BsonValue> entry : authored.entrySet())
        {
            if (Bson.isComment(entry.getKey())) continue;

            String block = Bson.asString(entry.getValue());
            int id = "Air".equals(block) ? Blocks.air() : Blocks.id(block);
            if (id == Integer.MIN_VALUE)
            {
                out.error("Blocks", "'" + block + "' is not a block type (role " + entry.getKey() + ")");
                continue;
            }
            made.put(entry.getKey(), id);
        }
        return made;
    }

    /** {@code Claim}: {@code Auto} (default), {@code Always}/{@code On}/true, {@code Never}/{@code Off}/false. */
    private static byte claim(BsonDocument config, Out out)
    {
        BsonValue value = Bson.get(config, "Claim");
        if (value == null) return StructureDefinition.CLAIM_AUTO;
        if (value.isBoolean())
        {
            return value.asBoolean().getValue()
                ? StructureDefinition.CLAIM_ALWAYS : StructureDefinition.CLAIM_NEVER;
        }

        String spelled = Bson.str(config, "Claim", "Auto");
        return switch (spelled)
        {
            case "Auto" -> StructureDefinition.CLAIM_AUTO;
            case "Always", "On" -> StructureDefinition.CLAIM_ALWAYS;
            case "Never", "Off" -> StructureDefinition.CLAIM_NEVER;
            default ->
            {
                out.error("Claim", "'" + spelled + "' is not a claim policy — write Auto (the default:"
                    + " a structure that restores defends its blocks until it does, one that keeps"
                    + " them does not), Always to defend them whatever it restores, or Never to leave"
                    + " them as breakable as anything else in the world");
                yield StructureDefinition.CLAIM_AUTO;
            }
        };
    }

    /**
     * {@code ClearSweep}: {@code Match}/{@code Reverse} transform the build sweep (so stay aim-relative);
     * {@code Up}/{@code Down}/{@code World} are absolute.
     */
    private static byte clearSweep(BsonDocument config, Out out)
    {
        String spelled = Bson.str(config, "ClearSweep", "Match");
        return switch (spelled)
        {
            case "Match" -> StructureDefinition.CLEAR_MATCH;
            case "Reverse" -> StructureDefinition.CLEAR_REVERSE;
            case "Up" -> Orientation.PLUS_Y;
            case "Down" -> Orientation.MINUS_Y;
            case "World" -> Orientation.NONE;
            default ->
            {
                out.error("ClearSweep", "'" + spelled + "' is not a collapse order — write Match (the"
                    + " default: it comes down the way it went up), Reverse to unwind it, or Up, Down"
                    + " or World to name the direction outright. Whatever it is, the collapse advances"
                    + " as ONE wavefront across the whole structure — the alternative is not another"
                    + " order, it is the chunk-by-chunk teardown this key exists to prevent");
                yield StructureDefinition.CLEAR_MATCH;
            }
        };
    }

    private static byte unknownRestore(String spelled, Out out)
    {
        out.error("Restore", "'" + spelled + "' is not a policy. OnEnd undoes when it ends and is"
            + " undone at load; Saved also survives a restart; Never keeps the blocks and records"
            + " nothing");
        return StructureDefinition.RESTORE_ON_END;
    }

    /** One figure: a single-key object naming the shape, e.g. {@code {"Shell": {…}}}. */
    @Nullable
    private static Figure figure(@Nullable BsonValue authored, int index, Out out)
    {
        BsonDocument wrapper = Bson.asDoc(authored);
        if (wrapper == null)
        {
            out.error("Figures", "each figure is an object naming its shape, like {\"Shell\": {…}}");
            return null;
        }

        for (Map.Entry<String, BsonValue> entry : wrapper.entrySet())
        {
            if (Bson.isComment(entry.getKey())) continue;

            byte kind = kindOf(entry.getKey());
            if (kind < 0)
            {
                out.error(entry.getKey(), "is not a shape — write Shell, Fill, Disk, Box or Cube");
                return null;
            }
            return body(kind, Bson.asDoc(entry.getValue()), index, out);
        }

        out.error("Figures", "a figure names one shape — Shell, Fill, Disk, Box or Cube");
        return null;
    }

    /** Reads {@code Stage}/{@code StartAt} for any scheduled row; defaults to sequential by index. */
    static Schedule schedule(@Nullable BsonDocument config, int index, Out out)
    {
        if (config == null) return Schedule.sequential(index);

        int stage = Bson.i(config, "Stage", index);
        if (stage < 0)
        {
            out.error("Stage", "a stage cannot be negative — stage 0 is the first thing built,"
                + " and a row that must precede everything else belongs there");
            stage = 0;
        }

        float startAt = Bson.f(config, "StartAt", Schedule.ON_COMPLETE);
        if (startAt < 0.0f || startAt > 1.0f)
        {
            out.error("StartAt", "is a fraction of the previous stage's progress, between 0 and 1"
                + " — 1 (the default) waits for it to finish, 0.5 starts halfway through");
            startAt = Schedule.ON_COMPLETE;
        }

        if (stage == 0 && startAt < Schedule.ON_COMPLETE)
        {
            out.error("StartAt", "stage 0 has nothing before it to be a fraction of; it always"
                + " starts immediately");
            startAt = Schedule.ON_COMPLETE;
        }

        return new Schedule(stage, startAt);
    }

    @Nullable
    private static Figure body(byte kind, @Nullable BsonDocument config, int index, Out out)
    {
        if (config == null)
        {
            out.error(Figure.nameOf(kind), "needs a Radius and a Block");
            return null;
        }

        for (String key : config.keySet())
        {
            if (FIGURE_KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something a figure declares — see Radius, Height, Length,"
                + " Thickness, YOffset, Depth, Floor, Block, Surface, States, State, Replace,"
                + " Overlap, Clip, Fluids, Stage, StartAt");
        }

        byte fluids = fluids(Bson.str(config, "Fluids", "Auto"), out);

        String block = Bson.str(config, "Block", null);
        int blockId;

        if (block == null || block.isEmpty())
        {
            // No block is legal only for a drain.
            if (fluids != Figure.FLUIDS_CLEAR)
            {
                out.error("Block", "a figure needs a block to write, or Fluids: \"Clear\" if it is"
                    + " there to drain the volume rather than to build in it");
                return null;
            }
            blockId = Figure.NO_BLOCK;
        }
        else
        {
            blockId = "Air".equals(block) ? Blocks.air() : Blocks.id(block);
            if (blockId == Integer.MIN_VALUE)
            {
                out.error("Block", "'" + block + "' is not a block type");
                return null;
            }
        }

        if (!Bson.has(config, "Radius"))
        {
            out.error("Radius", "a figure needs a radius");
            return null;
        }

        Value radius = out.value(Bson.get(config, "Radius"), "Radius", 0.0f);
        boolean rectangular = kind == Figure.BOX || kind == Figure.CUBE;
        Value height = rectangular && Bson.has(config, "Height")
            ? out.value(Bson.get(config, "Height"), "Height", 0.0f) : null;
        Value length = rectangular && Bson.has(config, "Length")
            ? out.value(Bson.get(config, "Length"), "Length", 0.0f) : null;
        if (!rectangular && Bson.has(config, "Length"))
            out.error("Length", "only a Box or a Cube has a second horizontal extent — a "
                + Figure.nameOf(kind) + " takes its whole footprint from Radius");

        byte replace = replace(Bson.str(config, "Replace", "Air"), out);

        // Requires a Block to contrast with.
        String surface = Bson.str(config, "Surface", null);
        int surfaceId = Figure.NO_BLOCK;

        if (surface != null && !surface.isEmpty())
        {
            if (blockId == Figure.NO_BLOCK)
            {
                out.error("Surface", "a Surface is the block this figure writes where the cell above"
                    + " is open, and needs a Block to be the one it writes everywhere else — a figure"
                    + " with only a Surface is a drain that also paints half a volume");
                return null;
            }
            surfaceId = "Air".equals(surface) ? Blocks.air() : Blocks.id(surface);
            if (surfaceId == Integer.MIN_VALUE)
            {
                out.error("Surface", "'" + surface + "' is not a block type");
                return null;
            }
        }

        String overlapSpelled = Bson.str(config, "Overlap", "Overwrite");
        byte overlap = switch (overlapSpelled)
        {
            case "Skip" -> Figure.OVERLAP_SKIP;
            case "Overwrite" -> Figure.OVERLAP_OVERWRITE;
            default ->
            {
                out.error("Overlap", "'" + overlapSpelled + "' is not a policy — write Overwrite"
                    + " (the default) or Skip to stop at what this structure already built");
                yield Figure.OVERLAP_OVERWRITE;
            }
        };

        String clipSpelled = Bson.str(config, "Clip", "None");
        byte clip = switch (clipSpelled)
        {
            case "Sphere" -> Figure.CLIP_SPHERE;
            case "None" -> Figure.CLIP_NONE;
            default ->
            {
                out.error("Clip", "'" + clipSpelled + "' is not a bound — write None (the default)"
                    + " or Sphere to cut this figure against the sphere of its own radius, which is"
                    + " what a floor inside a dome wants so it stops at the shell rather than poking"
                    + " out of it");
                yield Figure.CLIP_NONE;
            }
        };

        int layer = Layers.intern(Bson.str(config, "Layer", "Figures"));
        if (layer < 0)
        {
            out.error("Layer", "this server has run out of structure layers");
            layer = Layers.FIGURES;
        }

        Figure built = new Figure(kind, replace, radius,
            Math.max(0, Bson.i(config, "Thickness", 0)),
            Bson.i(config, "YOffset", 0),
            Math.max(1, Bson.i(config, "Depth", 1)),
            height, blockId, blockId == Figure.NO_BLOCK ? null : Blocks.type(block), overlap, clip,
            length, fluids, schedule(config, index, out), (byte) layer, skip(config, out),
            surfaceId, surfaceId == Figure.NO_BLOCK ? null : Blocks.type(surface),
            Bson.has(config, "Floor") ? Bson.i(config, "Floor", 0) : Figure.NO_FLOOR);

        palette(built, config, block, blockId, out);
        return built;
    }

    /**
     * {@code States} lists engine states of {@code Block} (e.g. veil colours) and {@code State} is a
     * value indexing them, read once at spawn. Resolved to ids here, so a missing state is a load error.
     * {@code "default"} names the block's untouched form.
     */
    private static void palette(Figure figure, BsonDocument config, String block, int blockId,
                                Out out)
    {
        boolean hasStates = Bson.has(config, "States");
        boolean hasState = Bson.has(config, "State");

        if (!hasStates && !hasState) return;

        // Either half alone would be silently ignored at runtime.
        if (!hasStates || !hasState)
        {
            out.error(hasStates ? "States" : "State", hasStates
                ? "lists the blocks this figure may write and needs a State to say WHICH — a"
                    + " palette nothing indexes is a list the build never reads"
                : "is the index into a States list this figure does not have — add States, or drop"
                    + " this and let Block stand on its own");
            return;
        }

        if (blockId == Figure.NO_BLOCK)
        {
            out.error("States", "names states of a Block this figure does not have — a palette is a"
                + " choice between the forms of one block, so there has to be a block to take the"
                + " forms of");
            return;
        }

        List<BsonValue> listed = Bson.list(config, "States");
        if (listed.isEmpty())
        {
            out.error("States", "is empty — a figure that picks its block needs something to pick"
                + " from");
            return;
        }

        BlockType type = Blocks.type(block);
        int[] ids = new int[listed.size()];

        for (int i = 0; i < listed.size(); i++)
        {
            BsonValue entry = listed.get(i);
            String state = entry != null && entry.isString() ? entry.asString().getValue() : "";
            if (state.isEmpty())
            {
                out.error("States", "entry " + i + " is not the name of a state");
                return;
            }

            String key = type != null ? type.getBlockKeyForState(state) : null;
            int id = key != null ? Blocks.id(key) : Integer.MIN_VALUE;
            if (id == Integer.MIN_VALUE)
            {
                out.error("States", "'" + block + "' has no state called '" + state + "' — a"
                    + " figure's palette names states the block itself declares, and \"default\" is"
                    + " the block's own untouched form");
                return;
            }
            ids[i] = id;
        }

        figure.palette(ids, out.value(Bson.get(config, "State"), "State", 0.0f));
    }

    private static byte replace(String spelled, Out out)
    {
        return switch (spelled)
        {
            case "All" -> Figure.REPLACE_ALL;
            case "Air" -> Figure.REPLACE_AIR;
            case "Empty" -> Figure.REPLACE_EMPTY;
            case "Solid" -> Figure.REPLACE_SOLID;
            case "Occupied" -> Figure.REPLACE_OCCUPIED;
            default ->
            {
                out.error("Replace", "'" + spelled + "' is not a mask — write Air (air and"
                    + " clutter such as grass, flowers and torches), Empty (literally air only),"
                    + " Solid (only where something already stands, which re-themes a place rather"
                    + " than building one), Occupied (the same, with the clutter — what a carve takes"
                    + " and what a claim wants) or All. There is deliberately no 'Terrain': nothing"
                    + " tells natural blocks from built ones");
                yield Figure.REPLACE_AIR;
            }
        };
    }

    private static byte fluids(String spelled, Out out)
    {
        return switch (spelled)
        {
            case "Clear" -> Figure.FLUIDS_CLEAR;
            case "Keep" -> Figure.FLUIDS_KEEP;
            case "Auto" -> Figure.FLUIDS_AUTO;
            default ->
            {
                out.error("Fluids", "'" + spelled + "' is not a policy — write Auto (the"
                    + " default) to drain only the cells this row writes into, Clear to drain"
                    + " everything it covers, or Keep to leave the water alone");
                yield Figure.FLUIDS_AUTO;
            }
        };
    }

    private static byte kindOf(String name)
    {
        return switch (name)
        {
            case "Shell" -> Figure.SHELL;
            case "Fill" -> Figure.FILL;
            case "Disk" -> Figure.DISK;
            case "Box" -> Figure.BOX;
            case "Cube" -> Figure.CUBE;
            default -> -1;
        };
    }
}
