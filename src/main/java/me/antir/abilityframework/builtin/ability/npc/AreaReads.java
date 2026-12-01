package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Construct reads behind {@code ConstructActive} and {@code InsideArea} (sensor and condition forms).
 * Constructs are found by a nearby spatial query rather than an owner-side registry, which also covers
 * other entities' constructs.
 */
public final class AreaReads
{
    public enum Owner
    {
        ANY,
        /** Raised by the entity asking. */
        SELF,
        /** Raised by the evaluation target. */
        TARGET,
        /** Raised by anybody but the entity asking. */
        OTHER;

        /** {@code "Enemy"} aliases {@link #OTHER}; default {@link #ANY}. */
        public static Owner of(@Nullable String name)
        {
            if (name == null || name.isEmpty()) return ANY;
            if (name.equalsIgnoreCase("Self")) return SELF;
            if (name.equalsIgnoreCase("Target")) return TARGET;
            if (name.equalsIgnoreCase("Other") || name.equalsIgnoreCase("Enemy")) return OTHER;
            return ANY;
        }
    }

    public static final int UNKNOWN_DEFINITION = -2;

    public static final int ANY_DEFINITION = -1;

    private AreaReads() {}

    /**
     * {@link #ANY_DEFINITION} for an absent name, {@link #UNKNOWN_DEFINITION} for an unloaded one (never
     * "any", so a typo does not make a condition always true).
     */
    public static int definitionOf(@Nullable String constructId)
    {
        if (constructId == null || constructId.isEmpty()) return ANY_DEFINITION;

        // Interned rather than looked up: an Ability7 entity id (a barrier) is matched by this same name, and need not be
        // a gen-4 construct the registry has seen.
        return ConstructEntityRegistry.NAMES.intern(constructId);
    }

    /** Whether a matching construct at least {@code minAgeSeconds} old stands within {@code range} of {@code self}. */
    public static boolean constructActive(ComponentAccessor<EntityStore> access, Ref<EntityStore> self,
                                          @Nullable Ref<EntityStore> target, int definition, Owner owner,
                                          double range, double minAgeSeconds)
    {
        if (definition == UNKNOWN_DEFINITION) return false;
        return !matching(access, self, self, target, definition, owner, range, minAgeSeconds).isEmpty();
    }

    /**
     * How many matching construct areas {@code subject} is inside (two overlapping domes is a clash).
     * Read off each area's occupant set, not the geometry, so it agrees with the area's enter/leave hooks.
     */
    public static int areasContaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> self,
                                      Ref<EntityStore> subject, @Nullable Ref<EntityStore> target,
                                      int definition, Owner owner, double range)
    {
        return areasContaining(access, self, subject, target, definition, owner, range, 0.0);
    }

    /** As above; {@code minAgeSeconds} is the author's stand-in for "finished forming". */
    public static int areasContaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> self,
                                      Ref<EntityStore> subject, @Nullable Ref<EntityStore> target,
                                      int definition, Owner owner, double range, double minAgeSeconds)
    {
        if (definition == UNKNOWN_DEFINITION) return 0;
        if (subject == null || !subject.isValid()) return 0;

        // Search around the subject, not the asking NPC.
        int count = 0;
        for (Ref<EntityStore> candidate : matching(access, subject, self, target, definition, owner, range, minAgeSeconds))
        {
            if (a7Inside(access, candidate, subject))
            {
                count++;
                continue;
            }
            Area area = access.getComponent(candidate, Area.getComponentType());
            if (area == null || area.released) continue;

            for (Ref<EntityStore> occupant : area.occupants.values())
            {
                if (occupant != null && occupant.isValid() && occupant.getIndex() == subject.getIndex())
                {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    /** Matching constructs at least {@code minAgeSeconds} old within {@code range} of {@code center}. */
    private static List<Ref<EntityStore>> matching(ComponentAccessor<EntityStore> access, Ref<EntityStore> center,
                                                   Ref<EntityStore> self, @Nullable Ref<EntityStore> target,
                                                   int definition, Owner owner, double range, double minAgeSeconds)
    {
        TransformComponent transform = access.getComponent(center, TransformComponent.getComponentType());
        if (transform == null) return List.of();

        Ref<EntityStore> wanted = owner == Owner.TARGET ? target : self;
        if ((owner == Owner.SELF || owner == Owner.TARGET) && (wanted == null || !wanted.isValid())) return List.of();

        long tick = access.getExternalData().getWorld().getTick();
        int tps = Math.max(1, access.getExternalData().getWorld().getTps());
        long minAgeTicks = (long) Math.ceil(Math.max(0.0, minAgeSeconds) * tps);

        List<Ref<EntityStore>> nearby = new ArrayList<>();
        Aim.nearby(access, new Vector3d(transform.getPosition()), range, nearby);

        List<Ref<EntityStore>> found = new ArrayList<>();
        for (Ref<EntityStore> candidate : nearby)
        {
            ConstructEntity entity = access.getComponent(candidate, ConstructEntity.getComponentType());
            if (entity == null)
            {
                // An Ability7 owned entity (a barrier, a ward): the same three questions of its Owned.
                if (a7Matches(access, candidate, definition, owner, self, wanted, tick, minAgeTicks)) found.add(candidate);
                continue;
            }
            if (!matches(entity, definition, owner, self, wanted)) continue;
            if (minAgeTicks > 0L && tick - entity.spawnTick < minAgeTicks) continue;
            found.add(candidate);
        }

        // Bodiless Ability7 areas (a barrier) are not in the engine's spatial index: the world keeps them apart.
        if (me.antir.abilityframework.builtin.ability7.Ability7.worldType() != null)
        {
            var a7 = access.getResource(me.antir.abilityframework.builtin.ability7.Ability7.worldType());
            Vector3d at = transform.getPosition();
            double r2 = range * range;
            for (Ref<EntityStore> holder : a7 != null ? a7.areaHolders() : List.<Ref<EntityStore>>of())
            {
                if (contains(found, holder)) continue;
                TransformComponent t = access.getComponent(holder, TransformComponent.getComponentType());
                if (t == null || t.getPosition().distanceSquared(at) > r2) continue;
                if (a7Matches(access, holder, definition, owner, self, wanted, tick, minAgeTicks)) found.add(holder);
            }
        }
        return found;
    }

    private static boolean contains(List<Ref<EntityStore>> list, Ref<EntityStore> ref)
    {
        for (Ref<EntityStore> r : list)
        {
            if (sameEntity(r, ref)) return true;
        }
        return false;
    }

    private static boolean matches(@Nullable ConstructEntity entity, int definition, Owner owner,
                                   Ref<EntityStore> self, @Nullable Ref<EntityStore> wanted)
    {
        if (entity == null || entity.ended) return false;
        if (definition >= 0 && entity.def != definition) return false;

        return switch (owner)
        {
            case ANY -> true;
            case OTHER -> !sameEntity(entity.owner, self);
            default -> sameEntity(entity.owner, wanted);
        };
    }

    private static boolean a7Matches(ComponentAccessor<EntityStore> access, Ref<EntityStore> candidate, int definition, Owner owner,
                                     Ref<EntityStore> self, @Nullable Ref<EntityStore> wanted, long tick, long minAgeTicks)
    {
        if (me.antir.abilityframework.builtin.ability7.Ability7.ownedType() == null) return false;
        var o = access.getComponent(candidate, me.antir.abilityframework.builtin.ability7.Ability7.ownedType());
        if (o == null || !o.live() || o.def == null) return false;
        if (definition >= 0 && ConstructEntityRegistry.NAMES.indexOf(o.def.id) != definition) return false;
        if (minAgeTicks > 0L && tick - o.birthTick < minAgeTicks) return false;
        return switch (owner)
        {
            case ANY -> true;
            case OTHER -> !sameEntity(o.ownerRef, self);
            default -> sameEntity(o.ownerRef, wanted);
        };
    }

    /** Whether an Ability7 owned entity's Area holds {@code subject}. */
    private static boolean a7Inside(ComponentAccessor<EntityStore> access, Ref<EntityStore> candidate, Ref<EntityStore> subject)
    {
        if (me.antir.abilityframework.builtin.ability7.Ability7.areaType() == null) return false;
        var area = access.getComponent(candidate, me.antir.abilityframework.builtin.ability7.Ability7.areaType());
        return area != null && area.contains(subject);
    }

    private static boolean sameEntity(@Nullable Ref<EntityStore> left, @Nullable Ref<EntityStore> right)
    {
        return left != null && right != null && left.isValid() && right.isValid()
            && left.getIndex() == right.getIndex();
    }
}
