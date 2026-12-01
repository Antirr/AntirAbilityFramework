package me.antir.abilityframework.builtin.skillTree.data.effect;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Unlocking the node teaches an ability.
 *
 * <pre>{@code
 * { "Type": "AbilityUnlock", "AbilityId": "Simple_Domain" }
 * { "Type": "AbilityUnlock", "AbilityId": "Pull_Orb", "Level": 2 }
 * }</pre>
 *
 * <h2>It learns into the gen-4 library</h2>
 * This used to call {@code ability3}'s {@code AbilityApi} and check {@code AbilityDefinitions}, which
 * meant a node naming an ability that exists only in {@code builtin/ability} spent the player's skill
 * point and granted nothing, with no diagnostic anywhere — the id was simply absent from the older
 * registry and the effect returned. The ids that appeared to work were the ones that exist in BOTH
 * generations, and even those fed the copy the player was not casting from.
 *
 * <p>{@link SkillEffects#effectTick} / {@link SkillEffects#effectTps} read the clock off the command
 * buffer, and every call goes through it rather than the store: this runs inside the unlock event's
 * dispatch, where {@code Store} has marked itself processing and a store-side structural write throws
 * {@code "Store is currently processing!"} — the node ends up bought with nothing granted.
 *
 * <h2>A gated ability is CLAIMED, not force-fed</h2>
 * {@code learn} routes through the unlock layer, so an ability whose own {@code Unlock} block the
 * player does not yet satisfy is recorded as a claim and appears nowhere until the gate opens. That
 * is the right reading of a tree node: buying it is the player's entitlement to the technique, and
 * the technique's own requirements are a separate question that the node has no business waiving.
 * {@code AbilityApi.grant} is the waiver, and it is deliberately not what this uses.
 *
 * <h2>Source-keyed, so the tree can take it back</h2>
 * Claimed under {@code skillnode:<node id>}, which gives this effect a real {@link #remove} — the
 * ability3 version had none. Revoking drops only this node's claim: a player who also earned the
 * ability another way keeps it, because the row goes only when nothing is left claiming it.
 */
public class AbilityUnlockEffect implements ISkillNodeEffect
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<AbilityUnlockEffect> CODEC;

    private String abilityId;
    private int level = 1;

    public AbilityUnlockEffect() {}

    public AbilityUnlockEffect(String abilityId)
    {
        this.abilityId = abilityId;
    }

    public String getAbilityId() { return abilityId; }

    public int getLevel() { return level; }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        if (this.abilityId == null || this.abilityId.isEmpty()) return;

        // An Ability7 ability by the same id is taught there, under the same node claim, so a technique tree
        // keeps working whichever framework its abilities live in.
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(this.abilityId))
        {
            me.antir.abilityframework.builtin.ability7.api.Ability7Api.learn(store, commandBuffer, ref, this.abilityId,
                Math.max(1, this.level), SkillEffects.sourceOf(node));
            return;
        }

        // Checked against the ASSET rather than the compiled program, and LOUDLY. A program that
        // failed to link is invisible from the asset's side, so asking the program map would refuse
        // to teach an ability that merely has a typo in it somewhere — and the player has already
        // paid for this node either way. Logged rather than returned silently, because a node that
        // charges a skill point and grants nothing is the exact failure this effect used to have.
        if (AbilityAsset.getAssetMap() == null || AbilityAsset.getAssetMap().getAsset(this.abilityId) == null)
        {
            LOGGER.atWarning().log("[SkillTree] node '%s' unlocks ability '%s', which no asset defines"
                + " — the point was spent and nothing was taught", SkillEffects.nodeName(node), this.abilityId);
            return;
        }

        // Idempotent: a node re-applied on rejoin never lowers a level and never duplicates a claim.
        AbilityApi.learn(commandBuffer, ref, SkillEffects.effectTick(commandBuffer), this.abilityId,
            Math.max(1, this.level), SkillEffects.sourceOf(node));
    }

    /**
     * Drops this node's claim when the whole tree is revoked.
     *
     * <p>Both the library and the waiting room, which {@code AbilityApi.revoke} does in one call — a
     * node that granted something still sitting behind its own unlock gate has to be able to take
     * that promise back too.
     */
    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        if (this.abilityId == null || this.abilityId.isEmpty()) return;
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(this.abilityId))
        {
            me.antir.abilityframework.builtin.ability7.api.Ability7Api.unclaim(store, commandBuffer, ref, this.abilityId, SkillEffects.sourceOf(node));
            return;
        }
        AbilityApi.revoke(commandBuffer, ref, this.abilityId, SkillEffects.sourceOf(node));
    }

    @Nullable
    @Override
    public String describe()
    {
        if (this.abilityId == null || this.abilityId.isEmpty()) return null;
        return this.level > 1
            ? "Unlocks " + this.abilityId + " at level " + this.level
            : "Unlocks " + this.abilityId;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityUnlockEffect.class, AbilityUnlockEffect::new)
                .append(new KeyedCodec<>("AbilityId", Codec.STRING), (e, v) -> e.abilityId = v, e -> e.abilityId)
                .documentation("Ability to teach, by its gen-4 asset id.").add()
                .append(new KeyedCodec<>("Level", Codec.INTEGER), (e, v) -> e.level = v != null ? v : 1, e -> e.level)
                .documentation("Level to teach it at (default 1). Never demotes an ability already higher.").add()
                .build();
    }
}
