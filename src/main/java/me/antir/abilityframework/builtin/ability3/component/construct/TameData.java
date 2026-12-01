package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.IDataExtension;

import java.util.function.BiConsumer;

/**
 * One owner↔summonable taming relationship — the prototype {@link IDataExtension}, replacing the
 * old {@code TamedSummons} component. Registered under type key {@value #TYPE_KEY} and attached to
 * the OWNER's {@link AbilityData} per summonable, keyed by its summon ability id (verbatim case
 * like every framework id): {@code "rock_golem_summon=Taming"}. The instance carries the full
 * relationship — tamed-or-not, how it is (being) tamed, the bond built so far, and per-pet config
 * like {@link #defendOwner} — and since instances are per-id, a special summonable can sit extra
 * bespoke data types beside it under the same id.
 *
 * <p>All state lives on the owner; a spawned NPC reads THROUGH the owner (its
 * {@code TamedSummonBehavior}), so there is one source of truth, xp/bond earned mid-fight persists
 * with the caster, and nothing is copied back when the summon dies. The static overloads taking an
 * {@link AbilityData} are the call-site conveniences (null-tolerant reads; writers require the
 * component, obtained via {@code ctx.ensureComponent}/{@code PendingComponents.ensure}).
 */
public class TameData implements IDataExtension
{
    /** The registered extension type key; instances store under {@code "<abilityId>=Taming"}. */
    public static final String TYPE_KEY = "Taming";

    /** How the taming step completes (informational — the live knobs stay on {@code SummonTaming}). */
    public static final String TYPE_CONQUER = "Conquer";
    public static final String TYPE_SUBDUE = "Subdue";
    public static final String TYPE_STOLEN = "Stolen";

    public static final BuilderCodec<TameData> CODEC = BuilderCodec.builder(TameData.class, TameData::new)
        .append(new KeyedCodec<>("Tamed", Codec.BOOLEAN), (e, v) -> e.tamed = v != null && v, e -> e.tamed)
        .documentation("Whether the taming step (Conquer/Subdue) has been completed.").add()
        .append(new KeyedCodec<>("Type", Codec.STRING), (e, v) -> e.tamingType = v, e -> e.tamingType)
        .documentation("How it was/is being tamed: Conquer, Subdue, Stolen.").add()
        .<Double>append(new KeyedCodec<>("Relationship", Codec.DOUBLE), (e, v) -> e.relationship = v, e -> e.relationship)
        .documentation("Bond between summoner and summon; grows with shared activity.").add()
        .<Double>append(new KeyedCodec<>("Xp", Codec.DOUBLE), (e, v) -> e.xp = v, e -> e.xp)
        .documentation("Companion experience.").add()
        .append(new KeyedCodec<>("DefendOwner", Codec.BOOLEAN), (e, v) -> e.defendOwner = v != null && v, e -> e.defendOwner)
        .documentation("Live summons of this kind aggro whoever attacks the summoner.").add()
        .build();

    /** True once the taming step is complete; the next summon of it spawns allied. */
    public boolean tamed;
    /** {@link #TYPE_CONQUER}/{@link #TYPE_SUBDUE}/{@link #TYPE_STOLEN}; null for a plain granted ally. */
    public String tamingType;
    /** Owner↔summon bond value; systems grow it however the game mode likes. */
    public double relationship;
    /** Companion experience, fed by whatever systems reward the pet. */
    public double xp;
    /** Defend config: live summons of this kind attack whoever attacks the summoner. */
    public boolean defendOwner;

    // ---- call-site conveniences over AbilityData ----------------------------

    /** The owner's relationship instance for a summonable, or null — the null-tolerant read. */
    public static TameData of(AbilityData data, String abilityId)
    {
        return data != null && abilityId != null ? data.getExtension(abilityId, TameData.class) : null;
    }

    public static boolean isTamed(AbilityData data, String abilityId)
    {
        TameData tame = of(data, abilityId);
        return tame != null && tame.tamed;
    }

    /**
     * Completes the taming step for a summonable: the instance (attached now if this is the first
     * contact) turns tamed with the given type, and defaults to defending its summoner — a freshly
     * won companion fights for you until configured otherwise. @return true if newly tamed.
     */
    public static boolean markTamed(AbilityData data, String abilityId, String tamingType)
    {
        if (abilityId == null || abilityId.isEmpty()) return false;
        TameData tame = data.ensureExtension(abilityId, TameData.class);
        if (tame.tamed) return false;
        tame.tamed = true;
        tame.tamingType = tamingType;
        tame.defendOwner = true;
        return true;
    }

    /** Drops a summonable's whole relationship — bond, xp, config (unlearn, ownership steal). */
    public static boolean forget(AbilityData data, String abilityId)
    {
        return data != null && abilityId != null && data.removeExtension(abilityId, TameData.class);
    }

    /** Visits every taming relationship the owner carries: (abilityId, instance). Enumeration/UI path. */
    public static void forEachTamed(AbilityData data, BiConsumer<String, TameData> consumer)
    {
        if (data != null) data.forEachExtension(TameData.class, consumer);
    }

    /**
     * Read-through from a spawned summon to its owner's relationship instance — the fallback for
     * anything running on the NPC without its {@code TamedSummonBehavior} in hand. Null when the
     * owner is gone, carries no data, or has no instance for this summonable.
     */
    public static TameData ownerEntry(Store<EntityStore> store, Ref<EntityStore> summon)
    {
        Construct tag = store.getComponent(summon, Construct.getComponentType());
        if (tag == null || tag.abilityId.isEmpty()) return null;
        return AbilityData.getExtension(store, tag.owner(store), tag.abilityId, TameData.class);
    }

    @Override
    public IDataExtension copy()
    {
        TameData copy = new TameData();
        copy.tamed = tamed;
        copy.tamingType = tamingType;
        copy.relationship = relationship;
        copy.xp = xp;
        copy.defendOwner = defendOwner;
        return copy;
    }
}
