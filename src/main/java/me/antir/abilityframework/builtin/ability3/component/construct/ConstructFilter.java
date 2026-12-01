package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Provenance filter for target queries (design doc 9): match constructs by ownership
 * and group. "Raycast that only hits my own projectiles" is pure data:
 *
 * <pre>"Filter": { "OwnedByCaster": true, "IsConstruct": true, "Group": "watchers" }</pre>
 */
public class ConstructFilter
{
    public static final BuilderCodec<ConstructFilter> CODEC;

    private boolean isConstruct;
    private boolean ownedByCaster;
    private boolean notOwnedByCaster;
    private String group;
    private String requireData;
    private String notData;

    private transient int requireDataIndex = Integer.MIN_VALUE;
    private transient int notDataIndex = Integer.MIN_VALUE;

    private int requireDataIndex() {
        if (requireDataIndex == Integer.MIN_VALUE)
            requireDataIndex = (requireData == null || requireData.isEmpty()) ? -1 : DataKeys.intern(requireData);
        return requireDataIndex;
    }

    private int notDataIndex() {
        if (notDataIndex == Integer.MIN_VALUE)
            notDataIndex = (notData == null || notData.isEmpty()) ? -1 : DataKeys.intern(notData);
        return notDataIndex;
    }

    public ConstructFilter() {}

    // ---- code-authoring fluent setters ----------
    public ConstructFilter requireData(String key) { this.requireData = key; return this; }
    public ConstructFilter notData(String key) { this.notData = key; return this; }
    public ConstructFilter group(String group) { this.group = group; return this; }
    public ConstructFilter ownedByCaster(boolean owned) { this.ownedByCaster = owned; return this; }
    public ConstructFilter isConstruct(boolean isConstruct) { this.isConstruct = isConstruct; return this; }

    public ConstructFilter(boolean isConstruct, boolean ownedByCaster, String group)
    {
        this.isConstruct = isConstruct;
        this.ownedByCaster = ownedByCaster;
        this.group = group;
    }

    public boolean test(AbilityContext ctx, Ref<EntityStore> target)
    {
        return test(ctx.commandBuffer, ctx.caster, target);
    }

    /** Context-free form for systems (projectile hits) that have no AbilityContext. */
    public boolean test(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> caster, Ref<EntityStore> target)
    {
        // AbilityData-flag gates apply to ANY entity (a projectile's HitFilter / a reaction's Filter uses
        // these to phase through or only affect tagged entities) — they don't require construct provenance.
        if (requireData != null && !AbilityData.isActive(accessor, target, requireDataIndex())) return false;
        if (notData != null && AbilityData.isActive(accessor, target, notDataIndex())) return false;

        boolean needsTag = isConstruct || ownedByCaster || notOwnedByCaster || group != null;
        if (!needsTag) return true;

        Construct tag = accessor.getComponent(target, Construct.getComponentType());
        if (tag == null) return !isConstruct && !ownedByCaster && group == null; // no provenance: only notOwnedByCaster can still pass

        if (ownedByCaster || notOwnedByCaster)
        {
            UUIDComponent casterUuid = caster != null ? accessor.getComponent(caster, UUIDComponent.getComponentType()) : null;
            boolean owned = casterUuid != null && tag.isOwnedBy(casterUuid.getUuid());
            if (ownedByCaster && !owned) return false;
            if (notOwnedByCaster && owned) return false;
        }
        return group == null || group.equalsIgnoreCase(tag.group);
    }

    static
    {
        CODEC = BuilderCodec.builder(ConstructFilter.class, ConstructFilter::new)
                .append(new KeyedCodec<>("IsConstruct", Codec.BOOLEAN), (f, v) -> f.isConstruct = v, f -> f.isConstruct).add()
                .append(new KeyedCodec<>("OwnedByCaster", Codec.BOOLEAN), (f, v) -> f.ownedByCaster = v, f -> f.ownedByCaster).add()
                .append(new KeyedCodec<>("NotOwnedByCaster", Codec.BOOLEAN), (f, v) -> f.notOwnedByCaster = v != null && v, f -> f.notOwnedByCaster)
                .documentation("Match only entities NOT owned by the caster (e.g. a deflect that ignores your own shots).").add()
                .append(new KeyedCodec<>("Group", Codec.STRING), (f, v) -> f.group = v, f -> f.group).add()
                .append(new KeyedCodec<>("RequireData", Codec.STRING), (f, v) -> f.requireData = v, f -> f.requireData)
                .documentation("Match only entities whose AbilityData flag of this key is >= 1.").add()
                .append(new KeyedCodec<>("NotData", Codec.STRING), (f, v) -> f.notData = v, f -> f.notData)
                .documentation("Match only entities WITHOUT this AbilityData flag — a projectile with this as its HitFilter phases through tagged entities.").add()
                .build();
    }
}
