package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * {@code Level.[Target.]<AbilityId>}: the subject's level in a named ability. (The bare
 * {@code Level}, the running ability's own baked level, is registered separately.)
 *
 * <ul>
 * <li>A construct subject reads its owner's level (the same hop as {@code Subject.Owner}), so a
 *     construct's own file can gate on its thrower's progression.</li>
 * <li>An unlearned ability reads 0; a learned row is at least 1, so {@code Level.X >= 1} means
 *     "knows it".</li>
 * <li>The id is held as an {@link AbilityKey}, never interned: a typo must not burn an index, and
 *     the key binds by itself once the ability compiles.</li>
 * <li>Never baked, even for the caster: players level mid-fight.</li>
 * </ul>
 */
public final class LevelTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Binder BINDER = LevelTerm::bind;

    private final AbilityKey ability;
    private final boolean readTarget;
    private final Stage stage;

    private LevelTerm(String abilityId, boolean readTarget)
    {
        this.ability = AbilityKey.of(abilityId);
        this.readTarget = readTarget;
        this.stage = readTarget ? Stage.TARGET : Stage.TICK;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean target = args.startsWith(TARGET_PREFIX);
        String id = target ? args.substring(TARGET_PREFIX.length()) : args;

        // An optional '#' sigil is ignored, as in ConstructTerm.
        if (!id.isEmpty() && id.charAt(0) == '#') id = id.substring(1);

        return id.isEmpty() ? null : new LevelTerm(id, target);
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, this.readTarget, entityRef);

        Ref<EntityStore> holder = responsible(context, subject);
        // An ability that moved to Ability7 (a barrier track) answers from the set by the same id.
        if (holder != null && me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(this.ability.name()))
        {
            var type = me.antir.abilityframework.builtin.ability7.Ability7.abilitySetType();
            var set = type != null ? context.getComponent(holder, type) : null;
            int slot = set != null ? set.slotOf(this.ability.name()) : -1;
            return slot >= 0 ? set.get(slot).level : 0.0f;
        }
        AbilityStorageComponent storage = context.getComponent(holder, AbilityStorageComponent.getComponentType());
        if (storage == null) return 0.0f;

        LearnedAbility row = storage.getRow(this.ability);
        return row != null ? row.level() : 0.0f;
    }

    /**
     * A construct's owner, or the subject itself. Falls back to the saved UUID when the live owner
     * ref fails the UUID check: a stale ref is an index someone else may now occupy.
     */
    @Nullable
    private static Ref<EntityStore> responsible(AbilityContext context, @Nullable Ref<EntityStore> subject)
    {
        if (subject == null || !subject.isValid()) return null;

        ConstructEntity construct = context.getComponent(subject, ConstructEntity.getComponentType());
        if (construct == null) return subject;

        if (construct.owner != null && construct.owner.isValid())
        {
            UUIDComponent id = context.getComponent(construct.owner, UUIDComponent.getComponentType());
            if (id != null && id.getUuid() != null && id.getUuid().equals(construct.ownerUuid))
                return construct.owner;
        }

        UUID saved = construct.ownerUuid;
        if (saved == null) return null;

        Ref<EntityStore> found = context.getStore().getExternalData().getRefFromUUID(saved);
        return found != null && found.isValid() ? found : null;
    }
}
