package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Who an action acts on.
 *
 * <p>{@code Target} is the per-victim subject whatever raised the action seeded (damage handler, query
 * loop). Unseeded it resolves to null, never the caster, so "hit the victim" cannot silently become
 * "hit yourself".
 */
public enum Subject
{
    Caster,
    Target,

    /**
     * Whoever is responsible for the caster: a construct's owner (for area hooks, pulse rows and end
     * handlers, where the caster is the construct), or the caster itself when it is not a construct.
     */
    Owner;

    /** Reads a verb's subject field; an unrecognised spelling is a load error. */
    public static Subject of(@Nullable BsonDocument config, String field, AbilityCompile out, Subject fallback)
    {
        String authored = Bson.str(config, field, null);
        if (authored == null || authored.isEmpty()) return fallback;

        for (Subject subject : values())
        {
            if (subject.name().equalsIgnoreCase(authored)) return subject;
        }
        out.error(field, "'" + authored + "' is not a subject; write \"Caster\", \"Target\" or \"Owner\"");
        return fallback;
    }

    @Nullable
    public Ref<EntityStore> resolve(AbilityContext ctx)
    {
        Ref<EntityStore> ref = switch (this)
        {
            case Caster -> ctx.getCasterRef();
            case Target -> ctx.getSeededTarget();
            case Owner -> owner(ctx);
        };
        return ref != null && ref.isValid() ? ref : null;
    }

    /**
     * The construct's owner, verified or re-linked by saved UUID: {@code ConstructEntity.owner} is unsaved
     * and can name a different entity after a reload or relog. Null when the owner is not loaded.
     */
    @Nullable
    private static Ref<EntityStore> owner(AbilityContext ctx)
    {
        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return null;

        ConstructEntity construct = ctx.getComponent(caster, ConstructEntity.getComponentType());
        if (construct == null) return caster;

        if (construct.owner != null && construct.owner.isValid())
        {
            // A stale Ref can still be valid: it is an index now held by somebody else.
            UUIDComponent id = ctx.getComponent(construct.owner, UUIDComponent.getComponentType());
            if (id != null && id.getUuid() != null && id.getUuid().equals(construct.ownerUuid))
                return construct.owner;
        }

        // Same source as every ownership stamp, so they cannot disagree.
        UUID responsible = ctx.getResponsibleUuid();
        if (responsible == null) return caster;

        Ref<EntityStore> found = ctx.getStore().getExternalData().getRefFromUUID(responsible);
        return found != null && found.isValid() ? found : null;
    }
}
