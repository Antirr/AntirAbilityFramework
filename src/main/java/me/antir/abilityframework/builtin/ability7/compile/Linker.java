package me.antir.abilityframework.builtin.ability7.compile;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7BundleAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprCompiler;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Node;
import me.antir.abilityframework.builtin.ability7.expr.Scope;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.op.OpSpec;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Link time: raw hook documents become {@link Hook}s, formulas become {@link Expr}s in the right scope,
 * asset names become indices, and bundle calls are inlined. Every problem is collected with its path,
 * so one bad file reports everything wrong with it at once (principle 7).
 */
public final class Linker
{
    private static final int MAX_BUNDLE_DEPTH = 8;

    private final String owner;
    private Scope scope;
    private final List<String> errors;
    private final List<String> path = new ArrayList<>();
    /** Ref slot names ({@code Held}, {@code Domain}) on the ability being linked; null inside entities. */
    @Nullable
    private final Object2IntOpenHashMap<String> refSlots;
    private int bundleDepth;
    /** Bundle params of non-number type, substituted by name into op fields. */
    private Map<String, BsonValue> textParams = Map.of();
    /** The ability's modes, for Mode/Toggle ops; null inside entities and abilities without modes. */
    @Nullable
    private ModeTable modes;
    /** Bank slots (an op's running remainder on the ability instance) by op path; null inside entities. */
    @Nullable
    private Object2IntOpenHashMap<String> bankSlots;

    public Linker(String owner, Scope scope, List<String> errors, @Nullable Object2IntOpenHashMap<String> refSlots)
    {
        this.owner = owner;
        this.scope = scope;
        this.errors = errors;
        this.refSlots = refSlots;
    }

    /** What is being linked, as reported in errors: {@code "Ability <id>"}, {@code "Entity <id>"} or {@code "Modifier <id>"}. */
    public String owner() {
        return owner;
    }

    /** The id of the ability being linked, or null when linking an entity or a modifier. */
    @Nullable
    public String abilityId() {
        return owner.startsWith("Ability ") ? owner.substring("Ability ".length()) : null;
    }

    public Scope scope() {
        return scope;
    }

    /** Runs {@code body} with an extra scope in front. */
    public <T> T withScope(Scope front, java.util.function.Supplier<T> body)
    {
        Scope saved = scope;
        scope = front.then(saved);
        try
        {
            return body.get();
        }
        finally
        {
            scope = saved;
        }
    }

    // ======================== ERRORS ========================
    public void error(String message) {
        errors.add(owner + (path.isEmpty() ? "" : " @ " + String.join(".", path)) + ": " + message);
    }

    public void push(String segment) {
        path.add(segment);
    }

    public void pop() {
        path.remove(path.size() - 1);
    }

    // ======================== FORMULAS ========================
    public Expr expr(@Nullable Formula formula, Expr fallback)
    {
        if (formula == null) return fallback;
        try
        {
            return formula.compile(scope);
        }
        catch (ExprException e)
        {
            error(e.getMessage());
            return fallback;
        }
    }

    public Expr expr(@Nullable Formula formula) {
        return expr(formula, Expr.ZERO);
    }

    @Nullable
    public Expr optionalExpr(@Nullable Formula formula) {
        return formula == null ? null : expr(formula, Expr.ZERO);
    }

    public Expr expr(@Nullable String text, Expr fallback)
    {
        if (text == null || text.isBlank()) return fallback;
        try
        {
            return ExprCompiler.compile(text, scope);
        }
        catch (ExprException e)
        {
            error(e.getMessage());
            return fallback;
        }
    }

    @Nullable
    public Node node(Formula formula)
    {
        try
        {
            return formula.parse(scope);
        }
        catch (ExprException e)
        {
            error(e.getMessage());
            return null;
        }
    }

    // ======================== NAMES ========================
    /** A non-number bundle param's value when {@code text} names one, else {@code text}. */
    /** Declares an ability param of text type, substituted by name like a non-number bundle param. */
    public void textParam(String name, BsonValue value)
    {
        Map<String, BsonValue> texts = new HashMap<>(textParams);
        texts.put(name, value);
        textParams = texts;
    }

    public String text(@Nullable String text)
    {
        if (text == null) return null;
        BsonValue v = textParams.get(text);
        return v != null && v.isString() ? v.asString().getValue() : text;
    }

    public int intern(String name) {
        return Symbols.intern(text(name));
    }

    public int refSlot(String name)
    {
        if (refSlots == null)
        {
            error("named ref '" + name + "' only exists on an ability");
            return -1;
        }
        int slot = refSlots.getInt(name);
        if (slot >= 0) return slot;
        slot = refSlots.size();
        refSlots.put(name, slot);
        return slot;
    }

    void modes(@Nullable ModeTable modes) {
        this.modes = modes;
    }

    @Nullable
    public ModeTable modes() {
        return modes;
    }

    void bankSlots(Object2IntOpenHashMap<String> slots) {
        this.bankSlots = slots;
    }

    /**
     * A float on the ability instance an op keeps a running remainder in (one per op, by its path),
     * or -1 with an error inside an entity.
     */
    public int bankSlot()
    {
        if (bankSlots == null)
        {
            error("this only works in an ability's own hooks (it keeps a remainder on the ability)");
            return -1;
        }
        String key = String.join(".", path);
        int slot = bankSlots.getInt(key);
        if (slot >= 0) return slot;
        slot = bankSlots.size();
        bankSlots.put(key, slot);
        return slot;
    }

    public int entityIndex(String id)
    {
        id = text(id);
        int index = A7EntityAsset.getAssetMap().getIndex(id);
        if (index < 0 || index == Integer.MIN_VALUE) error("unknown entity '" + id + "'");
        return index;
    }

    public int statIndex(String id)
    {
        id = text(id);
        int index = EntityStatType.getAssetMap().getIndex(id);
        if (index < 0 || index == Integer.MIN_VALUE) error("unknown stat '" + id + "'");
        return index;
    }

    public int causeIndex(@Nullable String id)
    {
        id = text(id);
        if (id == null || id.isEmpty()) id = "Physical";
        int index = DamageCause.getAssetMap().getIndex(id);
        if (index < 0 || index == Integer.MIN_VALUE)
        {
            error("unknown damage cause '" + id + "'");
            return 0;
        }
        return index;
    }

    public int effectIndex(String id)
    {
        id = text(id);
        int index = EntityEffect.getAssetMap().getIndex(id);
        if (index < 0 || index == Integer.MIN_VALUE) error("unknown entity effect '" + id + "'");
        return index;
    }

    public int soundIndex(String id)
    {
        id = text(id);
        int index = SoundEvent.getAssetMap().getIndex(id);
        if (index < 0 || index == Integer.MIN_VALUE) error("unknown sound event '" + id + "'");
        return index;
    }

    // ======================== HOOKS ========================
    /**
     * A hook value: a map of named blocks, or a bare list (one block named {@code Main}). A block is a
     * list of ops, or {@code { "Run": [...], "After": "X", "Before": "Y", "Targets": "Z" }}.
     */
    public Hook hook(@Nullable BsonValue value)
    {
        if (value == null || value.isNull()) return Hook.EMPTY;
        if (value.isArray()) return new Hook(new Hook.Block[] { block("Main", value.asArray(), -1) });
        if (!value.isDocument())
        {
            error("a hook is a map of blocks or a list of ops");
            return Hook.EMPTY;
        }

        // Placement first, then compile in final order so Targets can reference earlier blocks.
        BsonDocument doc = value.asDocument();
        List<String> order = new ArrayList<>();
        Map<String, BsonValue> bodies = new LinkedHashMap<>();
        Map<String, String> after = new HashMap<>(), before = new HashMap<>();
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (e.getValue().isNull() || e.getKey().startsWith("$")) continue;
            bodies.put(e.getKey(), e.getValue());
            order.add(e.getKey());
            if (e.getValue().isDocument())
            {
                BsonDocument d = e.getValue().asDocument();
                if (d.isString("After")) after.put(e.getKey(), d.getString("After").getValue());
                if (d.isString("Before")) before.put(e.getKey(), d.getString("Before").getValue());
            }
        }
        for (String name : List.copyOf(order))
        {
            String anchor = after.get(name);
            boolean isAfter = anchor != null;
            if (anchor == null) anchor = before.get(name);
            if (anchor == null) continue;
            if (!order.contains(anchor))
            {
                error("block '" + name + "' is placed relative to unknown block '" + anchor + "'");
                continue;
            }
            order.remove(name);
            int at = order.indexOf(anchor);
            order.add(isAfter ? at + 1 : at, name);
        }

        Hook.Block[] blocks = new Hook.Block[order.size()];
        for (int i = 0; i < blocks.length; i++)
        {
            String name = order.get(i);
            BsonValue body = bodies.get(name);
            int reuse = -1;
            BsonArray ops;
            if (body.isArray()) ops = body.asArray();
            else if (body.isDocument() && body.asDocument().isArray("Run"))
            {
                ops = body.asDocument().getArray("Run");
                if (body.asDocument().isString("Targets"))
                {
                    String from = body.asDocument().getString("Targets").getValue();
                    reuse = order.subList(0, i).indexOf(from);
                    if (reuse < 0) error("block '" + name + "' reuses targets of '" + from + "', which is not an earlier block");
                }
            }
            else
            {
                error("block '" + name + "' must be a list of ops or { \"Run\": [...] }");
                ops = new BsonArray();
            }
            blocks[i] = block(name, ops, reuse);
        }
        return new Hook(blocks);
    }

    private Hook.Block block(String name, BsonArray list, int reuse)
    {
        push(name);
        List<Op> ops = new ArrayList<>();
        ops(list, ops);
        pop();
        return new Hook.Block(name, ops.toArray(Op[]::new), reuse);
    }

    /** Decodes and links a list of ops into {@code out}, inlining bundle calls. */
    public void ops(BsonArray list, List<Op> out)
    {
        for (int i = 0; i < list.size(); i++)
        {
            push(Integer.toString(i));
            BsonValue v = list.get(i);
            if (!v.isDocument() || v.asDocument().size() != 1) error("an op is a one-key object: { \"Damage\": { ... } }");
            else
            {
                Map.Entry<String, BsonValue> e = v.asDocument().entrySet().iterator().next();
                op(e.getKey(), substitute(e.getValue()), out);
            }
            pop();
        }
    }

    private void op(String name, BsonValue body, List<Op> out)
    {
        AbilityExtensions.OpType type = Ability7.extensions().op(name);
        if (type != null)
        {
            Op op = decodeAndLink(type, body);
            if (op != null) out.add(op);
            return;
        }
        int bundle = A7BundleAsset.getAssetMap().getIndex(name);
        if (bundle >= 0 && bundle != Integer.MIN_VALUE)
        {
            inline(A7BundleAsset.getAssetMap().getAsset(bundle), body, out);
            return;
        }
        error("unknown op or bundle '" + name + "'");
    }

    @Nullable
    private Op decodeAndLink(AbilityExtensions.OpType type, BsonValue body)
    {
        BsonValue doc = body;
        if (type.wrapDocuments() && body.isDocument() && !body.asDocument().containsKey(type.bareField()))
            doc = new BsonDocument(type.bareField(), body);
        else if (!body.isDocument())
        {
            if (type.bareField() == null)
            {
                error(type.name() + " takes an object");
                return null;
            }
            doc = new BsonDocument(type.bareField(), body);
        }
        try
        {
            OpSpec spec = type.codec().decode(doc, EmptyExtraInfo.EMPTY);
            if (spec == null)
            {
                error(type.name() + ": empty");
                return null;
            }
            push(type.name());
            try
            {
                return spec.link(this);
            }
            finally
            {
                pop();
            }
        }
        catch (RuntimeException e)
        {
            error(type.name() + ": " + e.getMessage());
            return null;
        }
    }

    // ======================== BUNDLES ========================
    private void inline(A7BundleAsset bundle, BsonValue body, List<Op> out)
    {
        if (bundleDepth >= MAX_BUNDLE_DEPTH)
        {
            error("bundles nest deeper than " + MAX_BUNDLE_DEPTH + " (a bundle calling itself?)");
            return;
        }
        if (Ability7.extensions().op(bundle.getId()) != null)
        {
            error("bundle '" + bundle.getId() + "' is named like a built-in op");
            return;
        }
        BsonDocument args = body.isDocument() ? body.asDocument() : new BsonDocument();
        BsonDocument declared = bundle.params();
        for (String key : args.keySet())
        {
            if (!declared.containsKey(key)) error("bundle '" + bundle.getId() + "' has no param '" + key + "'");
        }

        Map<String, Node> numbers = new HashMap<>();
        Map<String, BsonValue> texts = new HashMap<>(textParams);
        for (Map.Entry<String, BsonValue> p : declared.entrySet())
        {
            String name = p.getKey();
            BsonValue decl = p.getValue();
            BsonValue given = args.get(name);
            if (isText(decl))
            {
                BsonValue value = given != null ? given : decl;
                if (value.isNull()) error("bundle '" + bundle.getId() + "' needs param '" + name + "'");
                else texts.put(name, value.isString() ? new BsonString(text(value.asString().getValue())) : value);
                continue;
            }
            BsonValue value = given != null ? given : decl;
            try
            {
                Node n = node(Formula.from(value));
                if (n != null) numbers.put(name, n);
            }
            catch (ExprException e)
            {
                error("bundle param '" + name + "': " + e.getMessage());
            }
        }

        Scope savedScope = scope;
        Map<String, BsonValue> savedTexts = textParams;
        scope = Scopes.nodes(numbers).then(savedScope);
        textParams = texts;
        bundleDepth++;
        push(bundle.getId());
        try
        {
            ops(bundle.run(), out);
        }
        finally
        {
            pop();
            bundleDepth--;
            scope = savedScope;
            textParams = savedTexts;
        }
    }

    /**
     * A bundle param is text when its default is neither a number, a level table nor a formula that
     * parses here: {@code "Cause": "Physical"} is text, {@code "Radius": "3 + Level"} a number.
     * {@code null} declares a required text param.
     */
    private boolean isText(BsonValue decl)
    {
        if (decl.isNull()) return true;
        if (!decl.isString()) return false;
        try
        {
            Formula.from(decl).parse(scope);
            return false;
        }
        catch (ExprException e)
        {
            return true;
        }
    }

    /** Replaces string values equal to a non-number bundle param's name with its value. */
    private BsonValue substitute(BsonValue v)
    {
        if (textParams.isEmpty()) return v;
        if (v.isString())
        {
            BsonValue r = textParams.get(v.asString().getValue());
            return r != null ? r : v;
        }
        if (v.isArray())
        {
            BsonArray out = new BsonArray();
            for (BsonValue x : v.asArray()) out.add(substitute(x));
            return out;
        }
        if (v.isDocument())
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> e : v.asDocument().entrySet()) out.put(e.getKey(), substitute(e.getValue()));
            return out;
        }
        return v;
    }
}
