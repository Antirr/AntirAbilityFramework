package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Everything a formula or a filter can ask about a construct. Reads the per-victim subject when there
 * is one, else the caster (so a construct's own behaviour can ask about itself). Qualifiers compose in
 * any order; the {@code #} sigil is optional.
 *
 * <pre>
 * "Construct"                    1 when the subject is a construct at all
 * "Construct.Owned"              ...and this caster owns it
 * "Construct.Kin"                ...and it answers to whoever the asker answers to (alias Sibling)
 * "Construct.#Blue_Orb"          ...and it is one of those
 * "Construct.In.#Controlled"     ...and it is in that state (alias State.)
 * "Construct.Life"               seconds of lifetime left; 0 when it has none
 * "Construct.Age"                seconds since it spawned
 * "Construct.Charge"             steps of the ASKER's charge group standing in it
 * "Construct.Chant"              steps of the construct's OWN charge group standing in it
 * "Construct.IsOwner"            (asked by a construct) 1 when the subject owns it (alias Owner)
 * </pre>
 */
public final class ConstructTerm implements Term
{
    private static final int IS = 0;
    private static final int LIFE = 1;
    private static final int AGE = 2;

    /** Inverted: whether the subject owns the construct doing the asking (an aura sparing its caster). */
    private static final int IS_OWNER = 3;

    /**
     * Read against the asker's charge group, on the subject (a {@code ForEach} candidate). Unlike
     * {@code $Charge}, which always answers for the runner.
     */
    private static final int CHARGE = 4;

    /**
     * Read against the construct's own stamped group ({@link ConstructEntity#chargeGroup}), so it
     * works across techniques. No group recorded falls back to the asker's, like {@code Charge}.
     */
    private static final int CHANT = 5;

    public static final Term.Binder BINDER = ConstructTerm::bind;

    private final int question;

    private final boolean owned;

    /**
     * Must answer to whoever the asker answers to. Inside a construct, {@code Owned} asks what the
     * construct owns (nothing), so a volley uses this to not detonate on its siblings. A non-construct
     * asker answers for itself, matching {@code Owned}.
     */
    private final boolean kin;

    /** 0 for any. */
    private final int def;

    /** Null for any. */
    @Nullable
    private final String state;

    private ConstructTerm(int question, boolean owned, boolean kin, int def, @Nullable String state)
    {
        this.question = question;
        this.owned = owned;
        this.kin = kin;
        this.def = def;
        this.state = state;
    }

    @Nullable
    private static Term bind(String args)
    {
        int question = IS;
        boolean owned = false;
        boolean kin = false;
        int def = 0;
        String state = null;
        boolean expectingState = false;

        for (String part : args.split("\\."))
        {
            if (part.isEmpty()) continue;

            if (part.charAt(0) == '#') part = part.substring(1);

            if (expectingState)
            {
                if (state != null) return null;
                state = part;
                expectingState = false;
                continue;
            }

            switch (part)
            {
                case "Owned" -> owned = true;
                case "Kin", "Sibling" -> kin = true;
                case "Life" -> question = LIFE;
                case "Age" -> question = AGE;
                case "IsOwner", "Owner" -> question = IS_OWNER;
                case "Charge" -> question = CHARGE;
                case "Chant" -> question = CHANT;
                // The part after In. is a state; any other non-keyword is a definition.
                case "In", "State" -> expectingState = true;
                default ->
                {
                    if (def != 0) return null;
                    def = ConstructEntityRegistry.intern(part);
                }
            }
        }
        return expectingState ? null : new ConstructTerm(question, owned, kin, def, state);
    }

    @Override
    public Stage getStage() {
        // A filter asks it of each candidate in turn.
        return Stage.TARGET;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, true, entityRef);
        if (subject == null || !subject.isValid()) return 0.0f;

        // Inverted: the construct is the one ASKING, and the subject is the candidate being tested.
        if (this.question == IS_OWNER) return isOwner(context, subject) ? 1.0f : 0.0f;

        ConstructEntity construct = context.getStore()
            .getComponent(subject, ConstructEntity.getComponentType());
        if (construct == null || construct.ended) return 0.0f;

        if (this.def != 0 && construct.def != this.def) return 0.0f;
        if (this.owned && !ownedBy(context, construct, context.getCasterRef())) return 0.0f;
        if (this.kin && !isKin(context, construct)) return 0.0f;
        if (this.state != null && !inState(construct)) return 0.0f;

        return switch (this.question)
        {
            case LIFE -> secondsLeft(context, construct);
            case AGE -> Math.max(0.0f, (context.tick() - construct.spawnTick) / (float) Math.max(1, context.tps()));
            case CHARGE -> context.read(ChargeGroups.CHARGE, subject);
            case CHANT -> construct.chargeGroup >= 0
                ? ChargeGroups.count(context.getComponent(subject, AbilityDataComponent.getComponentType()), construct.chargeGroup)
                : context.read(ChargeGroups.CHARGE, subject);
            default -> 1.0f;
        };
    }

    /** Inside a construct's behaviour the caster is the construct; elsewhere this answers no. */
    private boolean isOwner(AbilityContext context, Ref<EntityStore> candidate)
    {
        ConstructEntity self = context.getStore()
            .getComponent(context.getCasterRef(), ConstructEntity.getComponentType());
        if (self == null) return false;

        return ownedBy(context, self, candidate);
    }

    /**
     * {@code Construct.Kin} as a plain Java question, for sweep occlusion (which is not authored), so
     * a caster's own stock does not shield their terrain damage.
     */
    public static boolean isOwnConstruct(AbilityContext context, @Nullable Ref<EntityStore> candidate)
    {
        if (candidate == null || !candidate.isValid()) return false;

        ConstructEntity construct = context.getStore()
            .getComponent(candidate, ConstructEntity.getComponentType());
        return construct != null && isKin(context, construct);
    }

    private static boolean isKin(AbilityContext context, ConstructEntity candidate)
    {
        Ref<EntityStore> caster = context.getCasterRef();
        // No test on candidate.owner: a restored construct has a null Ref but a live ownerUuid.
        if (caster == null || !caster.isValid()) return false;

        // A construct caster answers to its owner.
        ConstructEntity self = context.getStore().getComponent(caster, ConstructEntity.getComponentType());
        Ref<EntityStore> owner = self != null && self.owner != null ? self.owner : caster;

        return ownedBy(context, candidate, owner);
    }

    /**
     * Compares by owner UUID: {@link ConstructEntity#owner} is an unsaved Ref (null after restore,
     * and a different Ref per cast), so identity alone misses real owners. Ref identity is the fast
     * path; the index compare is the fallback for owners with no {@code UUIDComponent} (NPCs,
     * commands).
     */
    private static boolean ownedBy(AbilityContext context, ConstructEntity construct,
                                   @Nullable Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return false;
        if (construct.owner == entity) return true;

        UUIDComponent id = context.getStore().getComponent(entity, UUIDComponent.getComponentType());
        UUID uuid = id != null ? id.getUuid() : null;
        if (uuid != null && construct.ownerUuid != null) return uuid.equals(construct.ownerUuid);

        return construct.owner != null && construct.owner.isValid()
            && construct.owner.getIndex() == entity.getIndex();
    }

    /** Resolved by name each time: a memo on a shared flyweight term would race across threads. */
    private boolean inState(ConstructEntity construct)
    {
        ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
        return definition != null && definition.states().name(construct.state).equals(this.state);
    }

    private static float secondsLeft(AbilityContext context, ConstructEntity construct)
    {
        if (construct.expiryTick == Long.MAX_VALUE) return 0.0f;

        long left = construct.expiryTick - context.tick();
        return left <= 0L ? 0.0f : left / (float) Math.max(1, context.tps());
    }

    @Override
    public String toString() {
        return "construct[" + (this.owned ? "owned " : "") + (this.kin ? "kin " : "")
            + ConstructEntityRegistry.NAMES.name(this.def) + "]";
    }
}
