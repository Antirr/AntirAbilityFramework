package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.Tags;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

import java.util.HashMap;
import java.util.Map;

/**
 * Puts every learned ability carrying one of the tags on cooldown for the given time
 * (design doc §10): the domain-collapse burnout — Combat/Technique abilities lock out
 * after a 4-way clash wipe. Applies to each gathered target's book.
 */
public class SetCooldownByTagAction implements Action
{
    public static final BuilderCodec<SetCooldownByTagAction> CODEC = BuilderCodec.builder(SetCooldownByTagAction.class, SetCooldownByTagAction::new)
        .append(new KeyedCodec<>("Tags", new MapCodec<>(Codec.STRING_ARRAY, HashMap::new), true), (a, v) -> a.tags = v, a -> a.tags)
        .documentation("Native-style tag map (e.g. {\"Ability\": [\"Technique\"]}); every learned ability carrying one of these tags goes on cooldown.").add()
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (a, v) -> a.seconds = v, a -> a.seconds).add()
        .build();

    private Map<String, String[]> tags = Map.of();
    private ScaledFloat seconds = ScaledFloat.of(30.0f);

    private transient Tags filter;

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        filter = Tags.ofTagMap(tags);
        if (tags.isEmpty()) ctx.error("SetCooldownByTag needs at least one tag");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        long cooldownTicks = Math.max(1, Math.round((double) ctx.scaled(seconds) * ctx.tps()));
        int generation = AbilityDefinitions.generation();
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            int slotCount = AbilityBooks.slotCount(ctx.commandBuffer, target);
            for (int slot = 0; slot < slotCount; slot++)
            {
                AbilityProgram program = AbilityBooks.program(ctx.commandBuffer, target, slot, generation);
                if (program == null || !filter.containsAny(program.tagSet)) continue;
                AbilityBooks.consumeCharge(ctx.commandBuffer, target,
                    AbilityBooks.abilityId(ctx.commandBuffer, target, slot), ctx.tick(), cooldownTicks, ctx.tps(), 0);
            }
        }
    }
}
