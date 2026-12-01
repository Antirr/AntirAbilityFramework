package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Java hook fired once on the tick a construct's structure finishes writing into the world (the Java
 * twin of authored {@code OnBuilt}).
 *
 * <ul>
 * <li>A listener list, not an ECS event: it fires inside the construct tick before movement and the
 *     pulse, so the pulse sees what the hook set. An ECS event would land a tick late.</li>
 * <li>The once-flag is {@code Structure.built}, which persists, so a saved dome does not re-fire on load.
 *     A construct with no structure never fires.</li>
 * </ul>
 */
@FunctionalInterface
public interface ConstructBuilt
{
    void onBuilt(@Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> self,
                 @Nonnull ConstructEntity construct, long tick);

    /** Registered listeners. Copy-on-write: written at setup, read on the construct tick. */
    final class Listeners
    {
        private static volatile ConstructBuilt[] installed = new ConstructBuilt[0];

        private Listeners() {}

        /** Setup-time; listeners are called in registration order. */
        public static synchronized void add(@Nullable ConstructBuilt listener)
        {
            if (listener == null) return;

            for (ConstructBuilt existing : installed)
            {
                if (existing == listener) return;
            }

            ConstructBuilt[] grown = Arrays.copyOf(installed, installed.length + 1);
            grown[installed.length] = listener;
            installed = grown;
        }

        public static boolean any() {
            return installed.length > 0;
        }

        /** A throwing listener is logged and skipped so it cannot break the construct tick. */
        public static void fire(@Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> self,
                                @Nonnull ConstructEntity construct, long tick)
        {
            for (ConstructBuilt listener : installed)
            {
                try
                {
                    listener.onBuilt(commands, self, construct, tick);
                }
                catch (Throwable failure)
                {
                    com.hypixel.hytale.logger.HytaleLogger.forEnclosingClass()
                        .atWarning().withCause(failure)
                        .log("a ConstructBuilt listener failed; the construct is unaffected");
                }
            }
        }
    }
}
