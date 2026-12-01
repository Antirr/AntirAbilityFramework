package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.castbench.CastBenchComponents.ActiveCast;
import me.antir.abilityframework.castbench.CastBenchComponents.CastState;
import me.antir.abilityframework.castbench.CastBenchComponents.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * {@code /castbench}: measures a cast holder that is always present against one that is added per
 * cast (optionally lingering for a follow-up cast), on real spawned entities under a random,
 * overlapping cast load. Throwaway prototype for the ability redesign (docs/fused-design.md, D10).
 */
public final class CastBench
{
    private static ComponentType<EntityStore, Tag> tagType;
    private static ComponentType<EntityStore, CastState> castStateType;
    private static ComponentType<EntityStore, ActiveCast> activeCastType;
    private static ResourceType<EntityStore, CastBenchState> stateType;
    private static final List<BallastType<?>> ballastTypes = new ArrayList<>();

    private CastBench() {}

    public static void register(ComponentRegistryProxy<EntityStore> registry, CommandRegistry commands)
    {
        tagType = registry.registerComponent(Tag.class, Tag::new);
        castStateType = registry.registerComponent(CastState.class, CastState::new);
        activeCastType = registry.registerComponent(ActiveCast.class, ActiveCast::new);
        stateType = registry.registerResource(CastBenchState.class, CastBenchState::new);

        ballast(registry, CastBenchComponents.Ballast0.class, CastBenchComponents.Ballast0::new);
        ballast(registry, CastBenchComponents.Ballast1.class, CastBenchComponents.Ballast1::new);
        ballast(registry, CastBenchComponents.Ballast2.class, CastBenchComponents.Ballast2::new);
        ballast(registry, CastBenchComponents.Ballast3.class, CastBenchComponents.Ballast3::new);
        ballast(registry, CastBenchComponents.Ballast4.class, CastBenchComponents.Ballast4::new);
        ballast(registry, CastBenchComponents.Ballast5.class, CastBenchComponents.Ballast5::new);
        ballast(registry, CastBenchComponents.Ballast6.class, CastBenchComponents.Ballast6::new);
        ballast(registry, CastBenchComponents.Ballast7.class, CastBenchComponents.Ballast7::new);
        ballast(registry, CastBenchComponents.Ballast8.class, CastBenchComponents.Ballast8::new);
        ballast(registry, CastBenchComponents.Ballast9.class, CastBenchComponents.Ballast9::new);
        ballast(registry, CastBenchComponents.Ballast10.class, CastBenchComponents.Ballast10::new);
        ballast(registry, CastBenchComponents.Ballast11.class, CastBenchComponents.Ballast11::new);
        ballast(registry, CastBenchComponents.Ballast12.class, CastBenchComponents.Ballast12::new);
        ballast(registry, CastBenchComponents.Ballast13.class, CastBenchComponents.Ballast13::new);
        ballast(registry, CastBenchComponents.Ballast14.class, CastBenchComponents.Ballast14::new);
        ballast(registry, CastBenchComponents.Ballast15.class, CastBenchComponents.Ballast15::new);

        registry.registerWorldEventType(CastBenchDriver.StartEvent.class);
        registry.registerSystem(new CastBenchSystems.AlwaysTick());
        registry.registerSystem(new CastBenchSystems.ToggleTick());
        registry.registerSystem(new CastBenchDriver());
        registry.registerSystem(new CastBenchDriver.StartSystem());

        commands.registerCommand(new CastBenchCommand());
    }

    public static ComponentType<EntityStore, Tag> tagType() {
        return tagType;
    }

    public static ComponentType<EntityStore, CastState> castStateType() {
        return castStateType;
    }

    public static ComponentType<EntityStore, ActiveCast> activeCastType() {
        return activeCastType;
    }

    public static ResourceType<EntityStore, CastBenchState> stateType() {
        return stateType;
    }

    public static int maxBallast() {
        return ballastTypes.size();
    }

    /** Adds the first {@code count} ballast components to a bench entity. */
    public static void addBallast(Holder<EntityStore> holder, int count)
    {
        for (int i = 0; i < Math.min(count, ballastTypes.size()); i++)
            ballastTypes.get(i).addTo(holder);
    }

    private static <T extends Component<EntityStore>> void ballast(ComponentRegistryProxy<EntityStore> registry,
                                                                   Class<T> cls, Supplier<T> factory)
    {
        ballastTypes.add(new BallastType<>(registry.registerComponent(cls, factory), factory));
    }

    private record BallastType<T extends Component<EntityStore>>(ComponentType<EntityStore, T> type, Supplier<T> factory)
    {
        void addTo(Holder<EntityStore> holder) {
            holder.addComponent(type, factory.get());
        }
    }
}
