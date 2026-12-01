package me.antir.abilityframework.builtin.radial;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.command.RadialCommand;
import me.antir.abilityframework.builtin.radial.component.RadialHold;
import me.antir.abilityframework.builtin.radial.component.RadialLayout;
import me.antir.abilityframework.builtin.radial.interaction.OpenRadialInteraction;
import me.antir.abilityframework.builtin.radial.ui.RadialPage;

import javax.annotation.Nonnull;

/**
 * The radial wheel, as a sub-plugin of its own.
 *
 * <p>Standalone on purpose. The wheel it grew out of lived inside the ability runtime and reached
 * into it constantly — its context cached a loadout, its node helpers walked ability books, and its
 * saved-ordering component asked the ability module for a component type. None of that is anything
 * a wheel needs to be a wheel, and all of it meant a mod wanting a radial had to take an ability
 * system with it. This package imports nothing ability-shaped; the things a slice knows about are a
 * caption, an icon, a cooldown and what happens when you click it.
 *
 * <p>Cooldown IS native here, and deliberately. "This entry is recovering" is something any wheel
 * wants to draw — a forge slot, a summon, a mount — so the sweep and the countdown caption are
 * fields on {@link RadialSlice}. What is ability-specific is where those numbers come from, and
 * that belongs to whoever knows about pools and charges: by the time a slice exists it is a
 * fraction and a string.
 *
 * @see RadialRegistry for registering a wheel that data can open by name
 * @see me.antir.abilityframework.builtin.radial.ui.RadialPage for the wheel itself
 */
public final class RadialModule extends JavaPlugin
{
    private static RadialModule instance;

    private ComponentType<EntityStore, RadialLayout> layoutType;
    private ComponentType<EntityStore, RadialHold> holdType;

    public RadialModule(JavaPluginInit init)
    {
        super(init);

        instance = this;
    }

    public static RadialModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerEntityRegistry(getEntityStoreRegistry());
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        getCommandRegistry().registerCommand(new RadialCommand());
    }

    /**
     * The one generic opener: hold a key, get a named wheel. Anything ability-shaped needs a book to
     * build a slice from and lives in the AbilityRadial module instead.
     */
    private void registerInteractions(CodecMapRegistry.Assets<Interaction, ?> interactionRegistry) {
        interactionRegistry.register("OpenRadial", OpenRadialInteraction.class, OpenRadialInteraction.CODEC);
    }

    private void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        this.layoutType = entityRegistry.registerComponent(RadialLayout.class, "RadialLayout", RadialLayout.CODEC);
        // No codec, and that is the whole point of it: the freeze it records belongs to a page that
        // is open RIGHT NOW, and a relog closes every page there is. One restored from disk would
        // prop up a hold for a wheel nobody is looking at.
        this.holdType = entityRegistry.registerComponent(RadialHold.class, RadialHold::new);
        entityRegistry.registerSystem(new RefreshSystem());
        entityRegistry.registerSystem(new RadialHoldSystem());
    }

    /**
     * Saved per-menu slice ordering. Registered here rather than by the ability module so a wheel
     * built out of anything at all still remembers how its owner arranged it.
     */
    public static ComponentType<EntityStore, RadialLayout> layoutType() {
        return instance != null ? instance.layoutType : null;
    }

    /**
     * The prop that keeps somebody's hold alive while a wheel has their mouse. Null when this module
     * is not loaded, which is what makes {@link RadialHolds} a no-op rather than a crash for a build
     * that ships no wheel at all.
     */
    public static ComponentType<EntityStore, RadialHold> holdType() {
        return instance != null ? instance.holdType : null;
    }

    /**
     * Re-resolves every open wheel on a cadence, so a countdown on a tile actually counts down.
     *
     * <p>This only exists because the wheel diffs. Re-resolving used to mean re-sending all
     * twenty-seven slots, which is why the old wheel simply did not do it and a menu held open
     * through a five-second hold showed a frozen timer the whole way. A pass now writes the slices
     * whose badge moved and nothing else, and a wheel with nothing recovering sends no packet at
     * all — so the cost of being live is proportional to how much is actually changing.
     */
    private static final class RefreshSystem extends TickingSystem<EntityStore>
    {
        @Override
        public void tick(float deltaTime, int systemIndex, @Nonnull Store<EntityStore> store) {
            RadialPage.tickOpen(store, store.getExternalData().getWorld().getTick());
        }
    }
}
