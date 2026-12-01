package me.antir.abilityframework.builtin.ability7.world;

import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Figure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureCompiler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefs;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.systems.StructureSystems;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * An owned entity's {@code Structure}: the framework's structure engine (figures, decorations, paced build and
 * collapse, ledger, claims) driven from ability7. The schema is the one gen-4 constructs author, compiled by the
 * same {@link StructureCompiler}; only its numbers are ability7 formulas, in the entity's scope (its params, vars
 * and the built-ins), resolved once at spawn into the {@link Structure} component the build loop reads.
 *
 * <pre>
 * "Names":     { "ShellBlock": "Domain_Wool_Red" },
 * "Structure": { "Figures": [ { "Shell": { "Radius": "Radius * Shell", "Block": "@ShellBlock" } } ],
 *                "BuildSeconds": "BuildTime", "Sweep": "Aim", "Restore": "OnEnd" }
 * </pre>
 *
 * <p>{@code Names} are text params: a string that is exactly {@code "@Name"} anywhere in the structure is
 * replaced before it compiles, so a child naming one block keeps the rest through {@code Parent}. A param named
 * {@code Formation}, when the entity declares one, overrides the build's direction at spawn: 0 the authored
 * {@code Sweep}, 1 along the look, 2 against it, 3 up, 4 down, 5 none.
 */
public final class EntityStructure
{
    /** {@code Formation} values. */
    public static final int FORMATION_AUTHORED = 0, FORMATION_AIM = 1, FORMATION_BACK = 2, FORMATION_UP = 3, FORMATION_DOWN = 4,
        FORMATION_WORLD = 5;

    public final StructureDefinition definition;
    /** Placeholder value (by identity) to the formula it stands for. */
    private final IdentityHashMap<Value, Expr> exprs;
    /** The {@code Formation} param's slot, or -1. */
    private final int formationSlot;

    private EntityStructure(StructureDefinition definition, IdentityHashMap<Value, Expr> exprs, int formationSlot)
    {
        this.definition = definition;
        this.exprs = exprs;
        this.formationSlot = formationSlot;
    }

    // ======================== COMPILE ========================
    /**
     * @param formationSlot the entity's {@code Formation} param slot, or -1
     * @return null when the block is absent or wrote nothing (the errors say why)
     */
    @Nullable
    public static EntityStructure compile(String entityId, @Nullable BsonDocument authored, BsonDocument names, Linker linker,
                                          int formationSlot)
    {
        if (authored == null) return null;
        BsonDocument named = names.isEmpty() ? authored : substitute(authored, names, linker).asDocument();
        IdentityHashMap<Value, Expr> exprs = new IdentityHashMap<>();
        StructureDefinition def = StructureCompiler.compile("Entity/" + entityId, named, new StructureCompiler.Out()
        {
            @Override
            public Value value(@Nullable BsonValue v, String fieldName, float fallback)
            {
                // A fresh placeholder per field: the build loop never reads it, the spawn maps it back.
                Value placeholder = Value.constant(fallback);
                Expr expr = Expr.of(fallback);
                if (v != null && !v.isNull())
                {
                    try
                    {
                        expr = linker.expr(Formula.from(v), expr);
                    }
                    catch (ExprException | IllegalArgumentException e)
                    {
                        linker.error(fieldName + ": " + e.getMessage());
                    }
                }
                exprs.put(placeholder, expr);
                return placeholder;
            }

            @Override
            public void error(String field, String message) {
                linker.error(field + ": " + message);
            }

            @Override
            public void push(String segment) {
                linker.push(segment);
            }

            @Override
            public void pop() {
                linker.pop();
            }
        });
        if (def == null) return null;
        StructureDefs.put(def);
        return new EntityStructure(def, exprs, formationSlot);
    }

    /** Every string that is exactly {@code "@Name"} becomes that name's text. */
    private static BsonValue substitute(BsonValue v, BsonDocument names, Linker linker)
    {
        if (v.isString())
        {
            String s = v.asString().getValue();
            if (s.length() < 2 || s.charAt(0) != '@') return v;
            BsonValue to = names.get(s.substring(1));
            if (to == null)
            {
                linker.error("Names: no name '" + s.substring(1) + "' for \"" + s + "\"");
                return v;
            }
            return to.isString() ? to : new BsonString(to.toString());
        }
        if (v.isDocument())
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> e : v.asDocument().entrySet()) out.put(e.getKey(), substitute(e.getValue(), names, linker));
            return out;
        }
        if (v.isArray())
        {
            BsonArray out = new BsonArray();
            for (BsonValue e : v.asArray()) out.add(substitute(e, names, linker));
            return out;
        }
        return v;
    }

    // ======================== SPAWN ========================
    /**
     * The component a spawn attaches: every extent, picked block, orientation and pace resolved now, in the
     * entity's frame, so the build may run on with nobody to ask.
     *
     * @param look the entity's facing at spawn (null: straight ahead along -Z)
     */
    public Structure resolve(EffectContext ctx, @Nullable Vector3d look)
    {
        Structure structure = new Structure();
        structure.def = definition.id();
        structure.radii = new float[definition.extentSlots()];
        structure.heights = new float[definition.extentSlots()];
        structure.lengths = new float[definition.extentSlots()];
        structure.blocks = new int[definition.extentSlots()];
        Arrays.fill(structure.blocks, Figure.NO_BLOCK);

        int formation = formationSlot >= 0 && ctx.params != null && formationSlot < ctx.params.length
            ? Math.round(ctx.params[formationSlot]) : FORMATION_AUTHORED;
        Vector3d heading = look != null ? look : new Vector3d(0, 0, -1);
        if (definition.facesCaster()) structure.octant = Orientation.octantOf(heading);
        structure.sweep = switch (formation)
        {
            case FORMATION_AIM -> Orientation.sweepOf(heading);
            case FORMATION_BACK -> Orientation.sweepOf(new Vector3d(-heading.x, -heading.y, -heading.z));
            case FORMATION_UP -> Orientation.PLUS_Y;
            case FORMATION_DOWN -> Orientation.MINUS_Y;
            case FORMATION_WORLD -> Orientation.NONE;
            default -> definition.sweepsAim() ? Orientation.sweepOf(heading) : structure.sweep;
        };

        for (int i = 0; i < definition.figureCount(); i++) stamp(ctx, structure, definition.figure(i), i);
        for (int d = 0; d < definition.decorationCount(); d++)
        {
            Figure[] inline = definition.decoration(d).figures();
            int base = definition.decorFigureBase(d);
            for (int j = 0; j < inline.length; j++) stamp(ctx, structure, inline[j], base + j);
        }

        structure.perTick = StructureSystems.pace(definition, structure, eval(ctx, definition.buildSeconds()), Math.max(1, ctx.tps));
        structure.clearSeconds = Math.max(0f, eval(ctx, definition.clearSeconds()));
        return structure;
    }

    private void stamp(EffectContext ctx, Structure structure, Figure figure, int slot)
    {
        structure.radii[slot] = Math.max(0f, eval(ctx, figure.radius()));
        structure.heights[slot] = figure.height() != null ? Math.max(0f, eval(ctx, figure.height())) : structure.radii[slot];
        structure.lengths[slot] = figure.length() != null ? Math.max(0f, eval(ctx, figure.length())) : structure.radii[slot];
        if (figure.picksBlock())
        {
            int[] palette = figure.states();
            int pick = Math.round(eval(ctx, figure.state()));
            structure.blocks[slot] = palette[Math.max(0, Math.min(palette.length - 1, pick))];
        }
    }

    /** A placeholder's formula; a value this front end did not make is a constant (the compiler's own defaults). */
    private float eval(EffectContext ctx, @Nullable Value v)
    {
        if (v == null) return 0f;
        Expr e = exprs.get(v);
        if (e != null) return e.eval(ctx);
        return v.isConstant() ? v.bakedAt(1) : 0f;
    }
}
