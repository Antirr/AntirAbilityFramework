package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Emits a named ability SIGNAL — the generic cross-ability event: any ability can fire one;
 * other abilities listen with an {@code OnSignal} trigger on the same id, constructs listen
 * with a {@code SignalListener} behavior. The numeric {@code Data} entries (level-scaled,
 * &#64;Param-capable) land in each recipient's {@code AbilityData} numbers under their verbatim
 * key spellings, so the reacting side reads them with FetchValue/&#64;Param; the emitting entity
 * seeds the reacting cast's target buffer. The emitting ability itself never reacts to its own
 * signal. Scopes:
 *
 * <pre>{ "Type": "FireSignal", "Id": "PackHunt", "Data": { "packPower": 5.0 } }       // Caster: own abilities
 * { "Type": "FireSignal", "Id": "MarkPrey", "Target": "Targets" }                  // the struck/queried entities
 * { "Type": "FireSignal", "Id": "Detonate", "Target": "OwnedConstructs" }          // every construct the caster owns
 * { "Type": "FireSignal", "Id": "RaidHorn", "Target": "Global" }                   // every online player's abilities</pre>
 */
public class FireSignalAction implements Action
{
    public static final BuilderCodec<FireSignalAction> CODEC = BuilderCodec.builder(FireSignalAction.class, FireSignalAction::new)
        .append(new KeyedCodec<>("Id", Codec.STRING, true), (a, v) -> a.id = v, a -> a.id)
        .documentation("The signal id (verbatim, case-sensitive) — OnSignal triggers / SignalListener behaviors match on it.").add()
        .append(new KeyedCodec<>("Data", new MapCodec<>(ScaledFloat.CODEC, LinkedHashMap::new)), (a, v) -> a.data = v, a -> a.data)
        .documentation("Named numeric payload; each value is level-scaled/@Param-capable and written into the recipient's AbilityData numbers under its key.").add()
        .append(new KeyedCodec<>("Target", Codec.STRING), (a, v) -> a.target = v, a -> a.target)
        .documentation("Who receives the signal: Caster (default — the emitter's own other abilities react), Targets (the action's current targets), "
            + "OwnedConstructs (every living construct the caster owns, via the caster's AbilityData refs) or Global (every online player).").add()
        .build();

    private enum Scope { CASTER, TARGETS, OWNED_CONSTRUCTS, GLOBAL }

    private String id;
    private Map<String, ScaledFloat> data = Map.of();
    private String target = "Caster";

    private transient Scope scope = Scope.CASTER;

    @Override
    public void link(LinkContext ctx)
    {
        if (id == null || id.isBlank()) ctx.error("FireSignal is missing its \"Id\"");
        scope = switch (target)
        {
            case "Caster" -> Scope.CASTER;
            case "Targets" -> Scope.TARGETS;
            case "OwnedConstructs" -> Scope.OWNED_CONSTRUCTS;
            case "Global" -> Scope.GLOBAL;
            default ->
            {
                ctx.error("Target must be Caster, Targets, OwnedConstructs or Global (got \"" + target + "\")");
                yield Scope.CASTER;
            }
        };
        for (Map.Entry<String, ScaledFloat> entry : data.entrySet())
            entry.getValue().resolve(ctx, "Data." + entry.getKey());
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Map<String, Double> resolved;
        if (data.isEmpty())
        {
            resolved = Map.of();
        }
        else
        {
            resolved = new LinkedHashMap<>(data.size());
            for (Map.Entry<String, ScaledFloat> entry : data.entrySet())
                resolved.put(entry.getKey(), (double) ctx.scaled(entry.getValue()));
        }
        AbilitySignalEvent event = new AbilitySignalEvent(id, resolved, ctx.caster,
                ctx.program != null ? ctx.program.id : null);

        switch (scope)
        {
            case CASTER -> emit(ctx, ctx.caster, event);
            case TARGETS ->
            {
                for (int i = 0; i < ctx.targetCount; i++) emit(ctx, ctx.targets[i], event);
            }
            case OWNED_CONSTRUCTS -> emitToOwnedConstructs(ctx, event);
            case GLOBAL -> emitGlobal(ctx, event);
        }
    }

    /**
     * Every living construct the caster owns: the caster's AbilityData entity refs are the
     * ledger (constructs land there at spawn), filtered to refs that carry a {@link Construct}
     * whose owner IS the caster — a LastHit/grab ref never qualifies. De-duped: a construct
     * stored under several keys is signalled once.
     */
    private void emitToOwnedConstructs(AbilityContext ctx, AbilitySignalEvent event)
    {
        AbilityData refs = ctx.store.getComponent(ctx.caster, AbilityData.getComponentType());
        if (refs == null) return;
        UUIDComponent casterUuid = ctx.store.getComponent(ctx.caster, UUIDComponent.getComponentType());
        if (casterUuid == null) return;
        UUID owner = casterUuid.getUuid();

        Set<Ref<EntityStore>> seen = new LinkedHashSet<>();
        refs.forEachRefAllKeys(ctx.store, ctx.tick(), ref ->
        {
            Construct construct = ctx.store.getComponent(ref, Construct.getComponentType());
            if (construct == null || !construct.isOwnedBy(owner)) return;
            if (seen.add(ref)) emit(ctx, ref, event);
        });
    }

    /**
     * Every online player, any world — cross-world recipients are marshalled onto their own
     * world thread (component writes belong there). World NPCs are not swept; point a
     * Targets-scoped signal at them instead.
     */
    private void emitGlobal(AbilityContext ctx, AbilitySignalEvent event)
    {
        for (PlayerRef player : Universe.get().getPlayers())
        {
            Ref<EntityStore> ref = player.getReference();
            if (ref == null || !ref.isValid()) continue;
            if (ref.getStore() == ctx.store)
            {
                emit(ctx, ref, event);
            }
            else
            {
                Store<EntityStore> store = ref.getStore();
                store.getExternalData().getWorld().execute(() -> store.invoke(ref, event));
            }
        }
    }

    private void emit(AbilityContext ctx, Ref<EntityStore> recipient, AbilitySignalEvent event)
    {
        if (recipient == null || !recipient.isValid()) return;
        ctx.commandBuffer.invoke(recipient, event);
    }
}
