package me.antir.abilityframework.builtin.ability3.core.registry;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonInit;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.spawn.AimStrategy;
import me.antir.abilityframework.builtin.ability3.core.spawn.CapPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.PlacementStrategy;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.data.calc.Calculator;
import me.antir.abilityframework.builtin.ability3.data.calc.Calculators;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.query.TargetQuery;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-plugin registration facade in the style of the engine's EntityRegistry /
 * TaskRegistry: obtain one bound to YOUR plugin, register vocabulary and abilities
 * through it. Action/condition/cost/query registrations ride the engine's
 * CodecMapRegistry, so they are automatically removed when your plugin unloads;
 * call {@link #shutdown()} from your plugin's shutdown() to also retire any
 * code-defined abilities.
 *
 * <pre>
 * // in your plugin's setup():
 * AbilityRegistry abilities = AbilityRegistry.of(this);
 * abilities.registerAction("Dash", DashAction.class, DashAction.CODEC)
 *          .registerAbility(AbilityAsset.code("dash").withExecute(new DashAction()));
 * </pre>
 */
public final class AbilityRegistry
{
    private final CodecMapRegistry<Action, BuilderCodec<? extends Action>> actions;
    private final CodecMapRegistry<IAbilityCost, BuilderCodec<? extends IAbilityCost>> costs;
    private final CodecMapRegistry<TargetQuery, Codec<? extends TargetQuery>> queries;
    private final CodecMapRegistry<Trigger, BuilderCodec<? extends Trigger>> triggers;
    private final CodecMapRegistry<Shape, BuilderCodec<? extends Shape>> shapes;
    private final CodecMapRegistry<ConstructBehavior, BuilderCodec<? extends ConstructBehavior>> behaviors;
    private final CodecMapRegistry<Calculator, BuilderCodec<? extends Calculator>> calculators;
    private final CodecMapRegistry<SummonInit, BuilderCodec<? extends SummonInit>> summonInits;
    private final CodecMapRegistry<UnlockRequirement, BuilderCodec<? extends UnlockRequirement>> unlockRequirements;
    private final List<String> codeAbilityIds = new ArrayList<>();
    private final List<String> namedCalculators = new ArrayList<>();
    private final List<String> damageMetadataIds = new ArrayList<>();
    private final List<ConstructSpawnComposers.Composer> spawnComposers = new ArrayList<>();
    private final List<Runnable> namedStrategyRemovals = new ArrayList<>();

    private AbilityRegistry(PluginBase plugin)
    {
        this.actions = plugin.getCodecRegistry(AbilityRegistries.ACTIONS);
        this.costs = plugin.getCodecRegistry(AbilityRegistries.COSTS);
        this.queries = plugin.getCodecRegistry(AbilityRegistries.QUERIES);
        this.triggers = plugin.getCodecRegistry(AbilityRegistries.TRIGGERS);
        this.shapes = plugin.getCodecRegistry(AbilityRegistries.SHAPES);
        this.behaviors = plugin.getCodecRegistry(AbilityRegistries.BEHAVIORS);
        this.calculators = plugin.getCodecRegistry(AbilityRegistries.CALCULATORS);
        this.summonInits = plugin.getCodecRegistry(AbilityRegistries.SUMMON_INITS);
        this.unlockRequirements = plugin.getCodecRegistry(AbilityRegistries.UNLOCK_REQUIREMENTS);
    }

    public static AbilityRegistry of(PluginBase plugin) {
        return new AbilityRegistry(plugin);
    }

    public AbilityRegistry registerAction(String id, Class<? extends Action> type, BuilderCodec<? extends Action> codec)
    {
        actions.register(id, type, codec);
        return this;
    }

    public AbilityRegistry registerCost(String id, Class<? extends IAbilityCost> type, BuilderCodec<? extends IAbilityCost> codec)
    {
        costs.register(id, type, codec);
        return this;
    }

    public AbilityRegistry registerQuery(String id, Class<? extends TargetQuery> type, Codec<? extends TargetQuery> codec)
    {
        queries.register(id, type, codec);
        return this;
    }

    public AbilityRegistry registerTrigger(String id, Class<? extends Trigger> type, BuilderCodec<? extends Trigger> codec)
    {
        triggers.register(id, type, codec);
        return this;
    }

    public AbilityRegistry registerShape(String id, Class<? extends Shape> type, BuilderCodec<? extends Shape> codec)
    {
        shapes.register(id, type, codec);
        return this;
    }

    public AbilityRegistry registerBehavior(String id, Class<? extends ConstructBehavior> type, BuilderCodec<? extends ConstructBehavior> codec)
    {
        behaviors.register(id, type, codec);
        return this;
    }

    /** Registers a JSON-composable calculator type (decoded via the "Type" key). */
    public AbilityRegistry registerCalculator(String id, Class<? extends Calculator> type, BuilderCodec<? extends Calculator> codec)
    {
        calculators.register(id, type, codec);
        return this;
    }

    /**
     * Registers a named calculator instance for the string reference form
     * ({@code "Calculator": "FireSpellDamage"}). Unregistered on {@link #shutdown()}.
     */
    public AbilityRegistry registerNamedCalculator(String name, Calculator calculator)
    {
        Calculators.register(name, calculator);
        namedCalculators.add(name);
        return this;
    }

    /** Registers a per-summon setup type applied at spawn ({@code "Init": [{"Type": "..."}]}). */
    public AbilityRegistry registerSummonInit(String id, Class<? extends SummonInit> type, BuilderCodec<? extends SummonInit> codec)
    {
        summonInits.register(id, type, codec);
        return this;
    }

    /** Registers an ability unlock requirement type ({@code "Unlock": [{"Type": "..."}]}). */
    public AbilityRegistry registerUnlockRequirement(String id, Class<? extends UnlockRequirement> type, BuilderCodec<? extends UnlockRequirement> codec)
    {
        unlockRequirements.register(id, type, codec);
        return this;
    }

    /** Registers a polymorphic damage descriptor ({@code "Metadata": { "<id>": {...} }}). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerDamageMetadata(String id, BuilderCodec<? extends IDamageMetadata> codec)
    {
        AbilityRegistries.registerDamageMetadata(id, codec);
        damageMetadataIds.add(id);
        return this;
    }

    /** Registers a construct spawn composer (behavior injection at spawn). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerSpawnComposer(ConstructSpawnComposers.Composer composer)
    {
        ConstructSpawnComposers.register(composer);
        spawnComposers.add(composer);
        return this;
    }

    /** Registers a named placement strategy ({@code "Placement": "<name>"}). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerPlacement(String name, PlacementStrategy placement)
    {
        return registerNamedStrategy(SpawnStrategies.PLACEMENTS, name, placement);
    }

    /** Registers a named aim strategy ({@code "Aim": "<name>"}). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerAim(String name, AimStrategy aim)
    {
        return registerNamedStrategy(SpawnStrategies.AIMS, name, aim);
    }

    /** Registers a named cap policy ({@code "CapPolicy": "<name>"}). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerCapPolicy(String name, CapPolicy policy)
    {
        return registerNamedStrategy(SpawnStrategies.CAP_POLICIES, name, policy);
    }

    /** Registers a named owner-lost policy ({@code "OnOwnerDeath": "<name>"}). Unregistered on {@link #shutdown()}. */
    public AbilityRegistry registerOwnerLostPolicy(String name, OwnerLostPolicy policy)
    {
        return registerNamedStrategy(SpawnStrategies.OWNER_LOST_POLICIES, name, policy);
    }

    private <T> AbilityRegistry registerNamedStrategy(NamedRegistry<T> registry, String name, T impl)
    {
        registry.register(name, impl);
        namedStrategyRemovals.add(() -> registry.unregister(name));
        return this;
    }

    /** Registers a code-defined ability (see {@link AbilityAsset#code}). */
    public AbilityRegistry registerAbility(AbilityAsset asset)
    {
        AbilityDefinitions.registerCodeAbility(asset);
        codeAbilityIds.add(asset.getId());
        return this;
    }

    /**
     * Retires everything the engine's codec registries don't unwind on their own: code-defined
     * abilities, named calculators, damage metadata, spawn composers, and named spawn
     * strategies (call from your plugin's shutdown()).
     */
    public void shutdown()
    {
        for (String id : codeAbilityIds) {
            AbilityDefinitions.removeCodeAbility(id);
        }
        codeAbilityIds.clear();
        for (String name : namedCalculators) {
            Calculators.unregister(name);
        }
        namedCalculators.clear();
        for (String id : damageMetadataIds) {
            AbilityRegistries.DAMAGE_METADATA.remove(id);
        }
        damageMetadataIds.clear();
        for (ConstructSpawnComposers.Composer composer : spawnComposers) {
            ConstructSpawnComposers.unregister(composer);
        }
        spawnComposers.clear();
        for (Runnable removal : namedStrategyRemovals) {
            removal.run();
        }
        namedStrategyRemovals.clear();
    }
}
