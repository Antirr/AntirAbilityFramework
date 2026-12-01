package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.util.StatReads;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * Generic in-place target-buffer pruning (design doc docs/domain-barrier-design.md §3).
 * Chain several to AND the filters. Three orthogonal filter families, all optional:
 *
 * <ul>
 *   <li><b>Distance</b> — Endless Field's "everyone except within 2–3 blocks of the
 *       caster" is {@code {"Type": "FilterTargets", "MinDistance": 2.5}}.</li>
 *   <li><b>Stat</b> — sure-hit exemptions / attunement immunity: keep targets whose stat
 *       passes AtLeast/Below ({@code {"Stat": "SimpleDomainActive", "Below": 1}}).</li>
 *   <li><b>Construct</b> — split construct/entity branches inside Area pulses
 *       ({@code {"ExcludeConstructs": true}}) or keep only a rival's constructs
 *       ({@code {"OnlyGroup": "...", "NotOwnedByCaster": true}}).</li>
 * </ul>
 */
public class FilterTargetsAction implements Action
{
    public enum From
    {
        /** The owning caster (domain sure-hits measure from the domain's owner). */
        Caster,
        /** The spatial anchor — the construct itself for construct-driven lists. */
        Self;

        public static final EnumCodec<From> CODEC = new EnumCodec<>(From.class);
    }

    public static final BuilderCodec<FilterTargetsAction> CODEC = BuilderCodec.builder(FilterTargetsAction.class, FilterTargetsAction::new)
        .append(new KeyedCodec<>("MinDistance", ScaledFloat.CODEC), (a, v) -> a.minDistance = v, a -> a.minDistance)
        .documentation("Drop targets CLOSER than this (the safe ring around a domain caster).").add()
        .append(new KeyedCodec<>("MaxDistance", ScaledFloat.CODEC), (a, v) -> a.maxDistance = v, a -> a.maxDistance)
        .documentation("Drop targets farther than this.").add()
        .append(new KeyedCodec<>("From", From.CODEC), (a, v) -> a.from = v, a -> a.from)
        .documentation("Origin the distance filters measure from. Default Caster.").add()
        .append(new KeyedCodec<>("ExcludeCaster", Codec.BOOLEAN), (a, v) -> a.excludeCaster = v, a -> a.excludeCaster).add()
        .append(new KeyedCodec<>("Stat", Codec.STRING), (a, v) -> a.statId = v, a -> a.statId)
        .documentation("Keep targets whose stat value passes AtLeast/Below (missing stat reads 0).").add()
        .append(new KeyedCodec<>("Data", Codec.STRING), (a, v) -> a.data = v != null ? v : "", a -> a.data)
        .documentation("Keep targets whose AbilityData value for this key passes AtLeast/Below (the ability-flag counterpart of Stat).").add()
        .append(new KeyedCodec<>("Flag", Codec.STRING), (a, v) -> a.flagPresent = v != null ? v : "", a -> a.flagPresent)
        .documentation("Keep only targets that HAVE this boolean AbilityData flag.").add()
        .append(new KeyedCodec<>("NotFlag", Codec.STRING), (a, v) -> a.flagAbsent = v != null ? v : "", a -> a.flagAbsent)
        .documentation("Keep only targets that do NOT have this boolean AbilityData flag.").add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (a, v) -> a.atLeast = v, a -> a.atLeast).add()
        .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (a, v) -> a.below = v, a -> a.below).add()
        .append(new KeyedCodec<>("ExcludeConstructs", Codec.BOOLEAN), (a, v) -> a.excludeConstructs = v, a -> a.excludeConstructs).add()
        .append(new KeyedCodec<>("OnlyGroup", Codec.STRING), (a, v) -> a.onlyGroup = v, a -> a.onlyGroup)
        .documentation("Keep only constructs of this group.").add()
        .append(new KeyedCodec<>("NotOwnedByCaster", Codec.BOOLEAN), (a, v) -> a.notOwnedByCaster = v, a -> a.notOwnedByCaster)
        .documentation("With OnlyGroup: drop the caster's own constructs (rival filtering).").add()
        .build();

    private ScaledFloat minDistance;
    private ScaledFloat maxDistance;
    private From from = From.Caster;
    private boolean excludeCaster;
    private String statId;
    private int stat = Integer.MIN_VALUE;
    private String data = "";
    private String flagPresent = "";
    private String flagAbsent = "";
    private int dataIndex = -1;
    private int flagPresentIndex = -1;
    private int flagAbsentIndex = -1;
    private ScaledFloat atLeast;
    private ScaledFloat below;
    private boolean excludeConstructs;
    private String onlyGroup;
    private boolean notOwnedByCaster;

    @Override
    public void link(LinkContext ctx)
    {
        if (minDistance != null) minDistance.resolve(ctx, "MinDistance");
        if (maxDistance != null) maxDistance.resolve(ctx, "MaxDistance");
        if (statId != null)
        {
            stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
            if (atLeast == null && below == null)
                ctx.error("FilterTargets with a \"Stat\" needs \"AtLeast\" and/or \"Below\"");
        }
        if (!data.isEmpty() && atLeast == null && below == null)
            ctx.error("FilterTargets with a \"Data\" needs \"AtLeast\" and/or \"Below\"");
        if (!data.isEmpty()) dataIndex = DataKeys.intern(data);
        if (!flagPresent.isEmpty()) flagPresentIndex = DataKeys.intern(flagPresent);
        if (!flagAbsent.isEmpty()) flagAbsentIndex = DataKeys.intern(flagAbsent);
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (below != null) below.resolve(ctx, "Below");
        if (minDistance == null && maxDistance == null && !excludeCaster && statId == null && data.isEmpty()
            && flagPresent.isEmpty() && flagAbsent.isEmpty()
            && !excludeConstructs && (onlyGroup == null || onlyGroup.isEmpty()))
            ctx.error("FilterTargets needs at least one filter (distance, ExcludeCaster, Stat, Data, Flag, NotFlag, ExcludeConstructs or OnlyGroup)");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Vector3d origin = null;
        if (minDistance != null || maxDistance != null)
        {
            Ref<EntityStore> reference = from == From.Self ? ctx.self : ctx.caster;
            TransformComponent transform = reference != null && reference.isValid()
                ? ctx.commandBuffer.getComponent(reference, TransformComponent.getComponentType()) : null;
            if (transform == null)
            {
                ctx.targetCount = 0;
                return;
            }
            origin = transform.getPosition();
        }
        double min2 = minDistance != null ? square(ctx.scaled(minDistance)) : -1.0;
        double max2 = maxDistance != null ? square(ctx.scaled(maxDistance)) : Double.MAX_VALUE;

        UUID casterUuid = null;
        if (notOwnedByCaster)
        {
            UUIDComponent uuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
            casterUuid = uuid != null ? uuid.getUuid() : null;
        }

        int write = 0;
        for (int i = 0; i < ctx.targetCount; i++)
        {
            if (!keep(ctx, ctx.targets[i], origin, min2, max2, casterUuid)) continue;
            if (write != i)
            {
                ctx.targets[write] = ctx.targets[i];
                ctx.hitLocations[write].set(ctx.hitLocations[i]);
                ctx.hasHitLocation[write] = ctx.hasHitLocation[i];
            }
            write++;
        }
        ctx.targetCount = write;
    }

    private boolean keep(AbilityContext ctx, Ref<EntityStore> target, Vector3d origin, double min2, double max2, UUID casterUuid)
    {
        if (target == null || !target.isValid()) return false;
        if (excludeCaster && AbilityContext.sameEntity(target, ctx.caster)) return false;
        if (origin != null)
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
            if (transform == null) return false;
            double d2 = transform.getPosition().distanceSquared(origin);
            if (d2 < min2 || d2 > max2) return false;
        }
        if (excludeConstructs || (onlyGroup != null && !onlyGroup.isEmpty()))
        {
            Construct tag = ctx.commandBuffer.getComponent(target, Construct.getComponentType());
            if (excludeConstructs && tag != null) return false;
            if (onlyGroup != null && !onlyGroup.isEmpty())
            {
                if (tag == null || !onlyGroup.equalsIgnoreCase(tag.group)) return false;
                if (notOwnedByCaster && casterUuid != null && tag.isOwnedBy(casterUuid)) return false;
            }
        }
        if (!flagPresent.isEmpty() && !AbilityData.isActive(ctx.commandBuffer, target, flagPresentIndex)) return false;
        if (!flagAbsent.isEmpty() && AbilityData.isActive(ctx.commandBuffer, target, flagAbsentIndex)) return false;
        if (!data.isEmpty())
        {
            double value = AbilityData.read(ctx.commandBuffer, target, dataIndex, 0.0);
            if (atLeast != null && value < ctx.scaled(atLeast)) return false;
            if (below != null && value >= ctx.scaled(below)) return false;
        }
        if (stat != Integer.MIN_VALUE)
        {
            float value = StatReads.value(ctx.commandBuffer, target, stat, 0.0f);
            if (atLeast != null && value < ctx.scaled(atLeast)) return false;
            if (below != null && value >= ctx.scaled(below)) return false;
        }
        return true;
    }

    private static double square(float v) {
        return (double) v * v;
    }
}
