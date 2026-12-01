package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.CombinedItemContainer;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.inventory.transaction.ItemStackTransaction;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Items: give, take, drop, and the framework's typed item extensions ({@code IItemExtension}) on a
 * held stack. {@code At} is Self (default), Owner, Caster, Target or {@code Targets} (each selected
 * target). Inventories are read hotbar first.
 */
public final class ItemOps
{
    private ItemOps() {}

    static boolean itemExists(String id) {
        return Item.getAssetMap() == null || Item.getAssetMap().getAsset(id) != null;
    }

    @Nullable
    static String item(Linker l, @Nullable String id)
    {
        String name = l.text(id);
        if (name == null || name.isEmpty()) l.error("needs an Item");
        else if (!itemExists(name)) l.error("unknown item '" + name + "'");
        return name;
    }

    /** One decoded extension value and the codec that stamps it. */
    record Stamp(KeyedCodec<?> codec, @Nullable Object value)
    {
        @SuppressWarnings("unchecked")
        ItemStack apply(ItemStack stack) {
            return stack.withMetadata((KeyedCodec<Object>) codec, value);
        }
    }

    /** Decodes {@code { "Curse": { ... } }} through each registered extension's own codec. */
    static List<Stamp> stamps(Linker l, @Nullable Map<String, BsonValue> extensions)
    {
        List<Stamp> out = new ArrayList<>();
        if (extensions == null) return out;
        for (Map.Entry<String, BsonValue> e : extensions.entrySet())
        {
            KeyedCodec<?> codec = ItemExtensions.codecForKey(e.getKey());
            if (codec == null)
            {
                l.error("no item extension is registered as '" + e.getKey() + "' (known: " + ItemExtensions.registeredKeys() + ")");
                continue;
            }
            try
            {
                Object value = codec.getOrNull(new BsonDocument(e.getKey(), e.getValue()));
                if (value == null) l.error("item extension '" + e.getKey() + "' decoded to nothing");
                else out.add(new Stamp(codec, value));
            }
            catch (RuntimeException ex)
            {
                l.error("item extension '" + e.getKey() + "': " + ex.getMessage());
            }
        }
        return out;
    }

    static final MapCodec<BsonValue, Map<String, BsonValue>> EXTENSIONS = new MapCodec<>(RawBsonArrayCodec.INSTANCE, LinkedHashMap::new, false);

    @Nullable
    static CombinedItemContainer inventory(EffectContext ctx, Ref<EntityStore> who)
    {
        if (who == null || !who.isValid()) return null;
        return InventoryComponent.getCombined(ctx.access, who, InventoryComponent.HOTBAR_FIRST);
    }

    // ======================== Item term ========================
    private static final List<String> COUNTED = new ArrayList<>();

    /**
     * {@code Item.<Id>} on any subject: how many of that item it carries, counted in the same combined container
     * {@code TakeItem} takes from, so a guard and the take cannot disagree. An unknown item is a load error.
     */
    static void registerTerms(me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions ext)
    {
        ext.term("Item", (rest, subject) -> counted(rest), (ctx, subject, index) ->
        {
            CombinedItemContainer inv = inventory(ctx, ctx.subject(subject));
            if (inv == null) return 0f;
            String id;
            synchronized (COUNTED)
            {
                id = COUNTED.get(index);
            }
            return inv.countItemStacks(stack -> id.equals(stack.getItemId()));
        });
    }

    private static int counted(String id)
    {
        if (id.isEmpty() || !itemExists(id)) return -1;
        synchronized (COUNTED)
        {
            int i = COUNTED.indexOf(id);
            if (i >= 0) return i;
            COUNTED.add(id);
            return COUNTED.size() - 1;
        }
    }

    // ======================== GiveItem ========================
    /**
     * {@code { "GiveItem": "Cursed_Talisman" }} or
     * {@code { "GiveItem": { "Item": "Ore_Iron", "Amount": "1 + Level", "At": "Targets", "Extensions": { "Curse": { "Grade": 2 } } } }}.
     * {@code Extensions} are stamped on the stack before it is given. What does not fit is dropped at
     * their feet when {@code DropExcess} (default false), else lost.
     */
    public static final class GiveSpec implements OpSpec
    {
        public static final BuilderCodec<GiveSpec> CODEC = BuilderCodec.builder(GiveSpec.class, GiveSpec::new)
            .append(new KeyedCodec<>("Item", Codec.STRING), (s, v) -> s.item = v, s -> s.item).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Extensions", EXTENSIONS), (s, v) -> s.extensions = v, s -> s.extensions).add()
            .append(new KeyedCodec<>("DropExcess", Codec.BOOLEAN), (s, v) -> s.dropExcess = v, s -> s.dropExcess).add()
            .build();

        String item, at;
        Formula amount;
        Map<String, BsonValue> extensions;
        boolean dropExcess;

        @Override
        public Op link(Linker l)
        {
            String id = item(l, item);
            Expr n = l.expr(amount, Expr.ONE);
            List<Stamp> stamp = stamps(l, extensions);
            int subject = VfxOps.at(l, at, Symbol.S_SELF);
            boolean excess = dropExcess;
            return ctx ->
            {
                if (id == null) return true;
                VfxOps.forEach(ctx, subject, who ->
                {
                    ctx.target = who;
                    int quantity = Math.round(n.eval(ctx));
                    CombinedItemContainer inv = inventory(ctx, who);
                    if (quantity <= 0 || inv == null) return;
                    ItemStack stack = new ItemStack(id, quantity);
                    for (Stamp s : stamp) stack = s.apply(stack);
                    if (!stamp.isEmpty()) stack = ItemExtensions.applyDisplay(stack);
                    ItemStackTransaction placed = inv.addItemStack(stack);
                    ItemStack left = placed.getRemainder();
                    if (excess && left != null && !left.isEmpty()) drop(ctx, who, left, 0f);
                });
                ctx.target = null;
                return true;
            };
        }
    }

    // ======================== TakeItem ========================
    /**
     * {@code { "TakeItem": { "Item": "Cursed_Talisman", "Amount": 1 } }}: a guard, like {@code Cost} —
     * takes all of it or nothing, and ends the block when it cannot. {@code "Partial": true} takes what
     * there is and carries on.
     */
    public static final class TakeSpec implements OpSpec
    {
        public static final BuilderCodec<TakeSpec> CODEC = BuilderCodec.builder(TakeSpec.class, TakeSpec::new)
            .append(new KeyedCodec<>("Item", Codec.STRING), (s, v) -> s.item = v, s -> s.item).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Partial", Codec.BOOLEAN), (s, v) -> s.partial = v, s -> s.partial).add()
            .build();

        String item, at;
        Formula amount;
        boolean partial;

        @Override
        public Op link(Linker l)
        {
            String id = item(l, item);
            Expr n = l.expr(amount, Expr.ONE);
            int subject = VfxOps.subject(l, at, Symbol.S_SELF);
            boolean some = partial;
            return ctx ->
            {
                Ref<EntityStore> who = ctx.subject(subject);
                CombinedItemContainer inv = inventory(ctx, who);
                int quantity = Math.round(n.eval(ctx));
                if (id == null || inv == null) return some;
                if (quantity <= 0) return true;
                ItemStackTransaction taken = inv.removeItemStack(new ItemStack(id, quantity), !some, true);
                return some || taken.succeeded();
            };
        }
    }

    // ======================== Drop ========================
    /**
     * {@code { "Drop": { "Item": "Ore_Iron", "Amount": 3, "At": "Targets" } }} spawns items on the ground;
     * {@code { "Drop": { "From": "Hand" } }} makes the subject drop what it holds ({@code Amount} of it,
     * default the whole stack). {@code Toss} is the upward kick (default 3.25, as the engine's own drops).
     */
    public static final class DropSpec implements OpSpec
    {
        public static final BuilderCodec<DropSpec> CODEC = BuilderCodec.builder(DropSpec.class, DropSpec::new)
            .append(new KeyedCodec<>("Item", Codec.STRING), (s, v) -> s.item = v, s -> s.item).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("From", Codec.STRING), (s, v) -> s.from = v, s -> s.from).add()
            .append(new KeyedCodec<>("Toss", Formula.CODEC), (s, v) -> s.toss = v, s -> s.toss).add()
            .append(new KeyedCodec<>("Extensions", EXTENSIONS), (s, v) -> s.extensions = v, s -> s.extensions).add()
            .build();

        String item, at, from;
        Formula amount, toss;
        Map<String, BsonValue> extensions;

        @Override
        public Op link(Linker l)
        {
            boolean hand = "Hand".equals(from);
            if (from != null && !hand) l.error("From is Hand");
            if (!hand && item == null) l.error("Drop needs an Item (or From: Hand)");
            String id = hand ? null : item(l, item);
            Expr n = l.optionalExpr(amount);
            Expr up = l.expr(toss, Expr.of(3.25f));
            List<Stamp> stamp = stamps(l, extensions);
            int subject = VfxOps.at(l, at, Symbol.S_SELF);
            return ctx ->
            {
                VfxOps.forEach(ctx, subject, who ->
                {
                    ctx.target = who;
                    if (hand) dropHeld(ctx, who, n, up.eval(ctx));
                    else if (id != null)
                    {
                        int quantity = n != null ? Math.round(n.eval(ctx)) : 1;
                        if (quantity <= 0) return;
                        ItemStack stack = new ItemStack(id, quantity);
                        for (Stamp s : stamp) stack = s.apply(stack);
                        if (!stamp.isEmpty()) stack = ItemExtensions.applyDisplay(stack);
                        drop(ctx, who, stack, up.eval(ctx));
                    }
                });
                ctx.target = null;
                return true;
            };
        }
    }

    private static void dropHeld(EffectContext ctx, Ref<EntityStore> who, @Nullable Expr amount, float toss)
    {
        Held held = Held.of(ctx, who);
        if (held == null) return;
        ItemStack stack = held.stack();
        int take = amount != null ? Math.min(stack.getQuantity(), Math.round(amount.eval(ctx))) : stack.getQuantity();
        if (take <= 0) return;
        held.put(take >= stack.getQuantity() ? null : stack.withQuantity(stack.getQuantity() - take));
        drop(ctx, who, stack.withQuantity(take), toss);
    }

    private static void drop(EffectContext ctx, Ref<EntityStore> at, ItemStack stack, float toss)
    {
        Vector3d where = new Vector3d();
        if (!ctx.position(at, where)) return;
        where.y += 0.5;
        Holder<EntityStore> holder = ItemComponent.generateItemDrop(ctx.access, stack, where, new Rotation3f(0f, 0f, 0f), 0f, toss, 0f);
        if (holder != null) ctx.access.addEntity(holder, AddReason.SPAWN);
    }

    // ======================== AddItemExtension / RemoveItemExtension ========================
    /** The stack in someone's hand (active hotbar slot) and how to write it back. */
    record Held(ItemContainer container, short slot, ItemStack stack)
    {
        @Nullable
        static Held of(EffectContext ctx, Ref<EntityStore> who)
        {
            if (who == null || !who.isValid()) return null;
            InventoryComponent.Hotbar hotbar = ctx.access.getComponent(who, InventoryComponent.Hotbar.getComponentType());
            if (hotbar == null || hotbar.getActiveSlot() < 0) return null;
            ItemContainer container = hotbar.getInventory();
            short slot = hotbar.getActiveSlot();
            ItemStack stack = container.getItemStack(slot);
            return stack == null || stack.isEmpty() ? null : new Held(container, slot, stack);
        }

        void put(@Nullable ItemStack next) {
            container.setItemStackForSlot(slot, next);
        }
    }

    /**
     * {@code { "AddItemExtension": { "Curse": { "Grade": 2 } } }} stamps typed item data (any extension a
     * mod registered with {@code ItemExtensions.register}) on the held stack, replacing what that key held;
     * {@code At} picks whose hand. The tooltip is refreshed.
     */
    public static final class AddExtensionSpec implements OpSpec
    {
        public static final BuilderCodec<AddExtensionSpec> CODEC = BuilderCodec.builder(AddExtensionSpec.class, AddExtensionSpec::new)
            .append(new KeyedCodec<>("Extensions", EXTENSIONS), (s, v) -> s.extensions = v, s -> s.extensions).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        Map<String, BsonValue> extensions;
        String at;

        @Override
        public Op link(Linker l)
        {
            // Written bare ({ "Curse": {...}, "At": "Targets" }), At lands among the extensions.
            BsonValue bareAt = extensions != null ? extensions.remove("At") : null;
            if (at == null && bareAt != null && bareAt.isString()) at = bareAt.asString().getValue();
            List<Stamp> stamp = stamps(l, extensions);
            if (stamp.isEmpty()) l.error("AddItemExtension names at least one extension: { \"Curse\": { ... } }");
            int subject = VfxOps.at(l, at, Symbol.S_SELF);
            return ctx ->
            {
                VfxOps.forEach(ctx, subject, who ->
                {
                    Held held = Held.of(ctx, who);
                    if (held == null) return;
                    ItemStack next = held.stack();
                    for (Stamp s : stamp) next = s.apply(next);
                    held.put(ItemExtensions.applyDisplay(next));
                });
                return true;
            };
        }
    }

    /** {@code { "RemoveItemExtension": "Curse" }} or {@code { "RemoveItemExtension": { "Keys": ["Curse", "SAO"], "At": "Targets" } }}. */
    public static final class RemoveExtensionSpec implements OpSpec
    {
        public static final BuilderCodec<RemoveExtensionSpec> CODEC = BuilderCodec.builder(RemoveExtensionSpec.class, RemoveExtensionSpec::new)
            .append(new KeyedCodec<>("Key", Codec.STRING), (s, v) -> s.key = v, s -> s.key).add()
            .append(new KeyedCodec<>("Keys", Codec.STRING_ARRAY), (s, v) -> s.keys = v, s -> s.keys).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        String key, at;
        String[] keys;

        @Override
        public Op link(Linker l)
        {
            String[] names = keys != null ? keys : key != null ? new String[] { key } : new String[0];
            List<Stamp> clears = new ArrayList<>();
            for (String name : names)
            {
                KeyedCodec<?> codec = ItemExtensions.codecForKey(l.text(name));
                if (codec == null) l.error("no item extension is registered as '" + name + "'");
                else clears.add(new Stamp(codec, null));
            }
            int subject = VfxOps.at(l, at, Symbol.S_SELF);
            return ctx ->
            {
                VfxOps.forEach(ctx, subject, who ->
                {
                    Held held = Held.of(ctx, who);
                    if (held == null) return;
                    ItemStack next = held.stack();
                    for (Stamp s : clears) next = s.apply(next);
                    held.put(ItemExtensions.applyDisplay(next));
                });
                return true;
            };
        }
    }
}
