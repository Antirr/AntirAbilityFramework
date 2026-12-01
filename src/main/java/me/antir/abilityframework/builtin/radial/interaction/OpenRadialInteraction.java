package me.antir.abilityframework.builtin.radial.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialRegistry;

import javax.annotation.Nonnull;
import java.util.logging.Level;

/**
 * Hold a key to open a NAMED wheel — one registered in {@link RadialRegistry} by whatever mod owns
 * the data it is built from — and, when the source supports it, TAP the same key to step through what
 * that wheel picks without opening it at all.
 *
 * <pre>
 * { "Type": "OpenRadial", "Radial": "AntiDomain" }
 * { "Type": "OpenRadial", "Radial": "BarrierVows", "Arg": "Blade_Shrine", "Title": "Shrine Vows" }
 * { "Type": "OpenRadial", "Radial": "RctModes", "TapSeconds": 0.2, "TapCycles": true, "HoldCast": true, "KeepOpen": true }
 * </pre>
 *
 * <p>The generic door: put it on any item interaction and the wheel opens, with no Java written on
 * either side beyond the one lambda that registered the radial. Nothing here knows about abilities,
 * which is what makes it usable from a mod that has none.
 *
 * <h2>One key, three gestures, and none of them costs a class</h2>
 * A TAP steps to the next entry, a CROUCHED tap steps back, and a HOLD shows you all of them. The
 * step itself is {@link RadialRegistry.RadialSource#cycle}, because only the source knows what "the
 * next entry" is — the same roster it builds a wheel out of, read one at a time. What is left here is
 * the part that is the same for every picker: which direction a crouch means, and saying out loud
 * what was landed on, since a tap puts nothing on screen.
 *
 * <p>Deliberately NOT a gesture double-tap. A double tap needs a repeat window to expire before the
 * FIRST tap can mean anything, so every single step would be delayed by a quarter second, on a
 * control the player is using to hunt for something while it matters.
 *
 * <h2>{@code HoldCast} is what lets this be reached mid-hold</h2>
 * A wheel opened while the player is already holding something dies on arrival, because the cursor
 * grab makes the client let go of everything. {@code HoldCast} props that hold up for as long as the
 * page is theirs — see {@link me.antir.abilityframework.builtin.radial.RadialHolds}. It is what makes
 * a mode wheel reachable from inside a channel, and it works for any hold, not one feature's.
 */
public class OpenRadialInteraction extends HoldRadialInteraction
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<OpenRadialInteraction> CODEC = BuilderCodec.builder(
            OpenRadialInteraction.class, OpenRadialInteraction::new, ChargingInteraction.CODEC)
        .append(new KeyedCodec<>("Radial", Codec.STRING), (i, v) -> i.radial = v, i -> i.radial)
        .documentation("Name the radial was registered under in RadialRegistry.").add()
        .append(new KeyedCodec<>("Title", Codec.STRING), (i, v) -> i.title = v, i -> i.title)
        .documentation("Wheel title; defaults to whatever the source names it.").add()
        .append(new KeyedCodec<>("Arg", Codec.STRING), (i, v) -> i.arg = v, i -> i.arg)
        .documentation("The source's one parameter, for a wheel that serves more than one subject.").add()
        .append(new KeyedCodec<>("MaxHoldSeconds", Codec.FLOAT), (i, v) -> i.maxHoldSeconds = v, i -> i.maxHoldSeconds)
        .documentation("Hold ceiling that puts the client into hold mode; you can keep holding past it.").add()
        .append(new KeyedCodec<>("KeepOpen", Codec.BOOLEAN), (i, v) -> i.keepOpen = v != null && v, i -> i.keepOpen)
        .documentation("Leave the wheel up after the key is released, for a configurator you click through "
            + "rather than a cast wheel that fires once. Default false.").add()
        .append(new KeyedCodec<>("TapSeconds", Codec.FLOAT),
            (i, v) -> i.tapSeconds = v != null ? v : i.tapSeconds, i -> i.tapSeconds)
        .documentation("How long the key must be held before the wheel appears. Under it the press is a TAP and "
            + "is handed to the source's cycle() instead, if TapCycles is on. 0 (the default) opens the wheel on "
            + "the press and there is no tap. A fifth of a second is the usual answer.").add()
        .append(new KeyedCodec<>("TapCycles", Codec.BOOLEAN),
            (i, v) -> i.tapCycles = v != null && v, i -> i.tapCycles)
        .documentation("Whether a tap steps the source one entry forward. Needs TapSeconds above zero and a "
            + "source that implements cycle(); a source that does not simply does nothing. Default false.").add()
        .append(new KeyedCodec<>("CrouchReverses", Codec.BOOLEAN),
            (i, v) -> i.crouchReverses = v == null || v, i -> i.crouchReverses)
        .documentation("Whether a crouched tap steps BACKWARDS. Default true — it is a free third gesture on a "
            + "key that already has two. Turn it off where crouch already means something on this key.").add()
        .append(new KeyedCodec<>("AnnounceCycle", Codec.BOOLEAN),
            (i, v) -> i.announceCycle = v == null || v, i -> i.announceCycle)
        .documentation("Whether a tap puts what it landed on on screen. Default true, because a tap shows nothing "
            + "otherwise — no wheel, no pose change, and the only evidence is what happens a moment later.").add()
        .append(new KeyedCodec<>("HoldCast", Codec.BOOLEAN),
            (i, v) -> i.holdCast = v != null && v, i -> i.holdCast)
        .documentation("Prop up whatever the player was already holding while this wheel has the mouse, and give "
            + "them half a second to take it back when it closes. For a wheel reached from INSIDE a channel or a "
            + "draw; without it the cursor grab ends the hold the menu was opened to configure. Default false.").add()
        .afterDecode(OpenRadialInteraction::installHoldCeiling)
        .build();

    private String radial = "";
    private String title = "";
    private String arg = "";

    private boolean tapCycles;
    private boolean crouchReverses = true;
    private boolean announceCycle = true;

    @Override
    protected boolean openWheel(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster)
    {
        // Resolved at open rather than at load: radials register at module bootstrap, which for a
        // consuming mod can land after this interaction's assets are read, so a missing source is
        // reported here — where it can also list what IS registered — instead of failing the load.
        if (!RadialRegistry.exists(radial))
        {
            LOGGER.at(Level.WARNING).log("no radial registered as '%s' (have: %s)", radial, RadialRegistry.ids());
            return false;
        }
        return RadialRegistry.open(new RadialContext(caster, store), radial, arg, title);
    }

    /**
     * A press too short to have opened the wheel steps the source instead.
     *
     * <p>The BUFFER is handed to the context as its writer, never the store. This runs inside
     * {@code InteractionManager.tick}, which is inside the store's own processing, and a
     * {@code Store.ensureAndGetComponent} there throws "Store is currently processing!" and takes the
     * whole interaction chain down with it. Reads still go through the store, which is current.
     */
    @Override
    protected void onTap(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        if (!this.tapCycles) return;

        int step = this.crouchReverses && sneaking(store, caster) ? -1 : 1;
        RadialContext ctx = new RadialContext(caster, store, commandBuffer);

        RadialRegistry.Cycled landed = RadialRegistry.cycle(ctx, this.radial, this.arg, step);
        if (landed == null || !this.announceCycle) return;

        PlayerRef player = store.getComponent(caster, PlayerRef.getComponentType());
        if (player == null) return;

        NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(landed.label()),
            landed.description().isEmpty() ? null : Message.raw(landed.description()), null, null,
            NotificationStyle.Default);
    }

    /** The source's own sentence — only it knows why it had nothing to show. */
    @Override
    @Nonnull
    protected String emptyMessage()
    {
        RadialRegistry.RadialSource source = RadialRegistry.get(radial);
        return source != null ? source.emptyMessage() : "";
    }
}
