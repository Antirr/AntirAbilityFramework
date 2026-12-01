package me.antir.abilityframework.builtin.skillTree.data.effect;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.data.mod.ModGrant;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * Unlocking the node grants an ability MOD, source-keyed by the node so other grant sources — a
 * trait, a title, a kit — stay independent of the tree.
 *
 * <pre>{@code
 * { "Type": "ModifierUnlock", "ModId": "Burning_Fists" }
 * { "Type": "ModUnlock", "ModId": "Domain_Radius", "Stacks": true }
 * }</pre>
 *
 * <p>{@code ModUnlock}/{@code ModId} and {@code ModifierUnlock}/{@code ModifierId} are the same
 * effect under two spellings. The pair exists because this used to grant into ability3's modifier
 * ledger while a host project registered a gen-4 twin beside it, and a node had to say which
 * generation it meant. There is only one ledger now, so both names reach it and no tree file had to
 * be rewritten when they merged.
 *
 * <h2>Stacks are ranks, and the rank rides the source key</h2>
 * {@code Stacks} makes a levelable node buy one MORE stack per rank instead of re-granting the same
 * single one. Each rank is its own row of one stack, keyed {@code skilltree:<node>:<rank>}, and
 * {@link AbilityModsComponent} sums rows holding the same mod before applying that mod's authored
 * ceiling. So the tree never counts anything and neither does the consumer.
 *
 * <p>Keying the rank in is load bearing rather than tidy: a levelable node authors one effect
 * instance per rank but every instance sees the same {@link ISkillNode}, so a source key built from
 * the node alone would have rank 2 REPLACE rank 1's row instead of adding to it — one stack for
 * three ranks, silently.
 *
 * <h2>Why these rows are saved</h2>
 * A mod grant is not written to disk by default: an indefinite one is assumed to be held down by
 * something alive that will re-derive it on join, and saving it would leave a row nothing knows how
 * to lift. A purchased skill node is the exception the {@code persist} flag exists for. The tree's
 * own join sweep buys newly-affordable nodes; it does not re-run the effects of nodes bought in
 * earlier sessions, so without this a player would relog having lost every talent they own.
 */
public class ModifierUnlockEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<ModifierUnlockEffect> CODEC;

    /** The type name a tree JSON writes, and the ability3-era alias kept beside it. */
    public static final String TYPE = "ModifierUnlock";
    public static final String ALIAS = "ModUnlock";

    private String modId;
    private boolean stacks;

    public ModifierUnlockEffect() {}

    public ModifierUnlockEffect(String modId)
    {
        this.modId = modId;
    }

    public String getModId() {
        return this.modId;
    }

    // ======================== APPLY ========================
    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      ISkillNode node)
    {
        grant(ref, store, commandBuffer, source(node));
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      ISkillNode node, int level)
    {
        grant(ref, store, commandBuffer, this.stacks ? source(node, level) : source(node));
    }

    private void grant(Ref<EntityStore> ref, Store<EntityStore> store,
                       @Nullable CommandBuffer<EntityStore> commandBuffer, String source)
    {
        if (this.modId == null || this.modId.isEmpty()) return;

        // The buffer when there is one: this runs inside the unlock event's dispatch, and a store
        // write is illegal while the store is processing.
        ComponentAccessor<EntityStore> access = commandBuffer != null ? commandBuffer : store;
        ModGrant.of(source, this.modId)
            // One stack per row. A node that grants several at once would be a node authoring its
            // own ceiling, which is the mod file's job.
            .stacks(1)
            .persist(true)
            .grant(access, ref, tick(store), tps(store));
    }

    // ======================== REMOVE ========================
    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       ISkillNode node)
    {
        revoke(ref, store, commandBuffer, source(node));
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       ISkillNode node, int level)
    {
        revoke(ref, store, commandBuffer, this.stacks ? source(node, level) : source(node));
    }

    private void revoke(Ref<EntityStore> ref, Store<EntityStore> store,
                        @Nullable CommandBuffer<EntityStore> commandBuffer, String source)
    {
        if (this.modId == null || this.modId.isEmpty()) return;

        // Source-keyed, so revoking the tree cannot strip a grant the player also holds from a trait
        // or a title — those are separate sources and keep their own stacks.
        AbilityApi.revokeMods(commandBuffer != null ? commandBuffer : store, ref, source);
    }

    // ======================== DISPLAY ========================
    @Nullable
    @Override
    public String describe()
    {
        if (this.modId == null || this.modId.isEmpty()) return null;
        return (this.stacks ? "+1 rank of " : "Unlocks ") + this.modId.replace('_', ' ');
    }

    private static String source(ISkillNode node) {
        return "skilltree:" + node.getDisplayName();
    }

    private static String source(ISkillNode node, int level) {
        return source(node) + ":" + level;
    }

    private static long tick(Store<EntityStore> store)
    {
        World world = world(store);
        return world != null ? world.getTick() : 0L;
    }

    private static int tps(Store<EntityStore> store)
    {
        World world = world(store);
        return world != null ? world.getTps() : 20;
    }

    @Nullable
    private static World world(Store<EntityStore> store) {
        return store != null && store.getExternalData() != null ? store.getExternalData().getWorld() : null;
    }

    static
    {
        CODEC = BuilderCodec.builder(ModifierUnlockEffect.class, ModifierUnlockEffect::new)
                .append(new KeyedCodec<>("ModId", Codec.STRING), (e, v) -> { if (v != null && !v.isEmpty()) e.modId = v; }, e -> e.modId)
                .documentation("The ability mod this node grants.").add()
                // The ability3-era spelling of the field above, for the same reason the type has two
                // names. Applied only when it carries something, so a file writing both does not have
                // key order decide which one wins.
                .append(new KeyedCodec<>("ModifierId", Codec.STRING), (e, v) -> { if (v != null && !v.isEmpty() && e.modId == null) e.modId = v; }, e -> null)
                .documentation("Deprecated alias for ModId.").add()
                .append(new KeyedCodec<>("Stacks", Codec.BOOLEAN), (e, v) -> e.stacks = v != null && v, e -> e.stacks)
                .documentation("Grant one STACK per rank rather than one shared grant. Only meaningful on a mod with a Stacking block, bought by a levelable node.").add()
                .build();
    }
}
