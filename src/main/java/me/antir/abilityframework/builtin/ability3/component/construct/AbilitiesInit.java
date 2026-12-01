package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.component.NpcCaster;

/**
 * SummonInit that arms a summon with abilities of its own: attaches an
 * {@link NpcCaster} beside the NPC's Role AI, so the summon casts through the same
 * ability runtime as its owner. Composable with taming and any other init.
 *
 * <pre>"Init": [{ "Type": "Abilities", "Abilities": ["arcane_dismantle"],
 *              "IntervalSeconds": 4, "JitterSeconds": 2, "UseChance": 0.8 }]</pre>
 */
public class AbilitiesInit implements SummonInit
{
    public static final BuilderCodec<AbilitiesInit> CODEC = BuilderCodec.builder(AbilitiesInit.class, AbilitiesInit::new)
        .append(new KeyedCodec<>("Abilities", new ArrayCodec<>(Codec.STRING, String[]::new), true), (i, v) -> i.abilityIds = v, i -> i.abilityIds)
        .documentation("Ability ids the summon learns and fires autonomously.").add()
        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER), (i, v) -> i.level = v != null ? v : 0, i -> i.level)
        .documentation("Book level for the learned abilities; 0 (default) = the summoner's level at spawn.").add()
        .<Float>append(new KeyedCodec<>("IntervalSeconds", Codec.FLOAT), (i, v) -> i.intervalSeconds = v != null ? v : 3.0f, i -> i.intervalSeconds)
        .add()
        .<Float>append(new KeyedCodec<>("JitterSeconds", Codec.FLOAT), (i, v) -> i.jitterSeconds = v != null ? v : 1.0f, i -> i.jitterSeconds)
        .documentation("Extra random delay in [0, this) per cast, so packs don't fire in sync.").add()
        .<Float>append(new KeyedCodec<>("UseChance", Codec.FLOAT), (i, v) -> i.useChance = v != null ? v : 1.0f, i -> i.useChance)
        .documentation("Chance a due cast actually fires.").add()
        .build();

    private String[] abilityIds = new String[0];
    private int level;
    private float intervalSeconds = 3.0f;
    private float jitterSeconds = 1.0f;
    private float useChance = 1.0f;

    public AbilitiesInit() {}

    /** Programmatic factory for code/command-driven summons (e.g. the /aaf grabber test dummy). */
    public static AbilitiesInit of(String[] abilityIds, int level, float intervalSeconds, float jitterSeconds, float useChance)
    {
        AbilitiesInit init = new AbilitiesInit();
        init.abilityIds = abilityIds;
        init.level = level;
        init.intervalSeconds = intervalSeconds;
        init.jitterSeconds = jitterSeconds;
        init.useChance = useChance;
        return init;
    }

    @Override
    public void initHolder(SummonContext ctx)
    {
        NpcCaster caster = new NpcCaster();
        caster.abilityIds = abilityIds.clone();
        caster.level = level > 0 ? level : Math.max(1, ctx.casterLevel);
        caster.intervalSeconds = intervalSeconds;
        caster.jitterSeconds = jitterSeconds;
        caster.useChance = useChance;
        ctx.holder.addComponent(NpcCaster.getComponentType(), caster);
    }
}
