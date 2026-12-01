package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * One declarative XP source inside {@code "Leveling": { "Experience": [...] }} — HOW an
 * ability earns its own experience, without authoring a trigger + GrantExperience pair:
 *
 * <pre>
 * "Experience": [
 *   { "On": "Cast", "Amount": 5 },
 *   { "On": "DealtDamage", "Amount": 0.5 },
 *   { "On": "DamageTaken", "Amount": 0.25 },
 *   { "On": "Kill", "Amount": 10 },
 *   { "On": "ConstructDealtDamage", "Amount": 0.3 },
 *   { "On": "ConstructKill", "Amount": 15, "To": "Companion" }
 * ]
 * </pre>
 *
 * <p>{@code "On"} names the earning moment (verbatim, like trigger types):
 * <ul>
 * <li>{@code Cast} — a successful manual/held activation (never a trigger-originated
 *     cast, mirroring OnCastOther's no-chain rule).</li>
 * <li>{@code DealtDamage} / {@code Kill} — damage/killing blow ATTRIBUTED to this ability
 *     (an AbilitySource hit) — the old {@code XpPerDamage}/{@code XpPerKill}.</li>
 * <li>{@code DamageTaken} — the learner takes real foreign damage; every learned ability
 *     declaring this earns, whether or not it caused anything.</li>
 * <li>{@code ConstructDealtDamage} / {@code ConstructKill} — a living construct of this
 *     ability (summon, barrier, …) lands a NATIVE hit/kill (its own attack, not an
 *     ability-attributed action — those are already {@code DealtDamage}).</li>
 * <li>{@code LevelUp} — this ability gains a level. MUST route elsewhere (an
 *     {@code "Archetype"}) — a self-grant on your own level-up is a feedback loop; for
 *     ability→ability use an OnLevelUp trigger + GrantExperience instead.</li>
 * </ul>
 *
 * <p>{@code "Amount"} is a {@link ScaledFloat} evaluated at the ability's current level:
 * for the damage kinds it is XP per 1.0 of finalized damage ({@code "PerHit": true}
 * flattens it to a per-qualifying-hit grant instead); for {@code LevelUp} it is per level
 * gained; for the other discrete kinds ({@code Cast}/{@code Kill}/{@code ConstructKill})
 * it is a flat grant.
 *
 * <p>{@code "To"} routes construct-kind earnings: {@code "Ability"} (default) grants the
 * OWNER's ability XP — construct experience lives on the caster; {@code "Companion"}
 * banks into the owner's {@code TameData.xp} for this ability instead (the companion's
 * own progression), so a summon levels itself while the ability curve stays untouched.
 *
 * <p>{@code "Archetype"} redirects ANY kind's earnings into archetype MASTERY XP
 * ({@code ArchetypeService.addXp}) instead of ability XP — how an ability feeds its
 * parent archetype (a ARCANE innate technique, a class, …):
 *
 * <pre>
 * { "On": "DealtDamage", "Amount": 10, "PerHit": true, "Archetype": "Limitless" },
 * { "On": "LevelUp", "Amount": 25, "Archetype": "Limitless" }
 * </pre>
 *
 * The grant no-ops unless the learner actually holds that archetype and it is masterable,
 * so shared abilities never leak mastery to entities without the archetype.
 */
public final class XpSourceDef
{
    public static final BuilderCodec<XpSourceDef> CODEC = BuilderCodec.builder(XpSourceDef.class, XpSourceDef::new)
        .append(new KeyedCodec<>("On", Codec.STRING), (d, v) -> d.on = v, d -> d.on)
        .documentation("Earning moment: Cast, DealtDamage, DamageTaken, Kill, ConstructDealtDamage, ConstructKill, LevelUp.")
        .add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (d, v) -> d.amount = v, d -> d.amount)
        .documentation("XP granted, evaluated at the ability's current level; per 1.0 finalized damage for the "
                + "damage kinds (unless PerHit), per level gained for LevelUp, flat for Cast/Kill/ConstructKill.")
        .add()
        .append(new KeyedCodec<>("To", Codec.STRING), (d, v) -> d.to = v, d -> d.to)
        .documentation("Construct kinds only: \"Ability\" (default) grants the owner's ability XP; \"Companion\" "
                + "banks into the owner's TameData companion XP for this ability instead.")
        .add()
        .append(new KeyedCodec<>("Archetype", Codec.STRING), (d, v) -> d.archetype = v, d -> d.archetype)
        .documentation("Redirects this source's XP into the named archetype's MASTERY experience (no-op unless the "
                + "learner holds that archetype and it is masterable). Required on the LevelUp kind.")
        .add()
        .append(new KeyedCodec<>("PerHit", Codec.BOOLEAN), (d, v) -> d.perHit = v != null && v, d -> d.perHit)
        .documentation("Damage kinds only: grant Amount flat per qualifying hit instead of per 1.0 finalized damage.")
        .add()
        .build();

    private String on = "";
    private ScaledFloat amount;
    private String to = "";
    private String archetype = "";
    private boolean perHit;

    private int kind;

    public void link(LinkContext ctx, int index)
    {
        ctx.push("[" + index + "]");
        kind = AbilityProgram.XpSource.kindOf(on);
        if (kind == 0)
            ctx.error("unknown Experience \"On\" \"" + on + "\" (Cast|DealtDamage|DamageTaken|Kill|ConstructDealtDamage|ConstructKill|LevelUp)");
        if (amount == null)
            ctx.error("Experience entry needs \"Amount\"");
        else
            amount.resolve(ctx, "Amount");
        boolean companion = to.equals("Companion");
        if (!companion && !to.isEmpty() && !to.equals("Ability"))
            ctx.error("unknown Experience \"To\" \"" + to + "\" (Ability|Companion)");
        if (companion && (kind & AbilityProgram.XpSource.CONSTRUCT_KINDS) == 0)
            ctx.error("\"To\": \"Companion\" is only legal on the Construct kinds");
        if (companion && !archetype.isEmpty())
            ctx.error("\"To\": \"Companion\" and \"Archetype\" are mutually exclusive routings");
        if (kind == AbilityProgram.XpSource.LEVEL_UP && archetype.isEmpty())
            ctx.error("the LevelUp kind must name an \"Archetype\" recipient (self level-up XP would feed back; "
                    + "use an OnLevelUp trigger + GrantExperience for ability-to-ability)");
        if (perHit && (kind & AbilityProgram.XpSource.DAMAGE_KINDS) == 0)
            ctx.error("\"PerHit\" is only legal on the damage kinds (DealtDamage|DamageTaken|ConstructDealtDamage)");
        ctx.pop();
    }

    /** The compiled form (kind interned at link, so the hot path never touches the name). */
    public AbilityProgram.XpSource compile()
    {
        return new AbilityProgram.XpSource(kind, amount, to.equals("Companion"), archetype, perHit);
    }

    // ---- code-authoring conveniences (mirror the codec fields) --------------

    public static XpSourceDef of(String on, ScaledFloat amount)
    {
        XpSourceDef def = new XpSourceDef();
        def.on = on;
        def.amount = amount;
        return def;
    }

    public XpSourceDef toCompanion()
    {
        this.to = "Companion";
        return this;
    }

    public XpSourceDef toArchetype(String archetypeId)
    {
        this.archetype = archetypeId;
        return this;
    }

    public XpSourceDef perHit()
    {
        this.perHit = true;
        return this;
    }
}
