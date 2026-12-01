package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Modifier asset to {@link CompiledModifier}: targets resolved, fold formulas compiled. */
final class ModifierCompiler
{
    private ModifierCompiler() {}

    static CompiledModifier compile(Definitions defs, A7ModifierAsset asset, int index, List<String> errors)
    {
        Linker l = new Linker("Modifier " + asset.getId(), Scopes.STACKS.then(defs.builtins()), errors, null);

        IntArrayList abilities = new IntArrayList();
        for (String id : asset.targetAbilities())
        {
            int a = A7AbilityAsset.getAssetMap().getIndex(id);
            if (a < 0 || a == Integer.MIN_VALUE) l.error("targets unknown ability '" + id + "'");
            else abilities.add(a);
        }
        long labels = Symbols.exactMask(asset.targetLabels());
        if (abilities.isEmpty() && labels == 0L) l.error("reaches nothing: set TargetAbilities or TargetLabels");

        List<CompiledModifier.Fold> folds = new ArrayList<>();
        BsonDocument params = asset.params();
        for (Map.Entry<String, BsonValue> e : params.entrySet())
        {
            l.push(e.getKey());
            BsonValue v = e.getValue();
            if (v.isNumber() || v.isString()) fold(l, folds, e.getKey(), CompiledModifier.ADD, v);
            else if (v.isDocument())
            {
                for (Map.Entry<String, BsonValue> b : v.asDocument().entrySet())
                {
                    int bucket = switch (b.getKey())
                    {
                        case "Override" -> CompiledModifier.OVERRIDE;
                        case "Add" -> CompiledModifier.ADD;
                        case "Increase" -> CompiledModifier.INCREASE;
                        case "More" -> CompiledModifier.MORE;
                        default -> -1;
                    };
                    if (bucket < 0) l.error("unknown bucket '" + b.getKey() + "' (Override, Add, Increase, More)");
                    else fold(l, folds, e.getKey(), bucket, b.getValue());
                }
            }
            else l.error("a param fold is a number, a formula or { Add | Increase | More | Override }");
            l.pop();
        }

        return new CompiledModifier(index, asset.getId(), asset, abilities.toIntArray(), labels, asset.targetMoves(),
            asset.maxStacks(), asset.isStructural(), folds.toArray(CompiledModifier.Fold[]::new));
    }

    private static void fold(Linker l, List<CompiledModifier.Fold> out, String param, int bucket, BsonValue value)
    {
        try
        {
            Expr e = l.expr(Formula.from(value));
            if (!e.dep().atMost(DepClass.BAKE)) l.error("a fold may read only Stacks, Level and Config");
            out.add(new CompiledModifier.Fold(param, bucket, e));
        }
        catch (ExprException ex)
        {
            l.error(ex.getMessage());
        }
    }
}
