package me.antir.abilityframework.builtin.ability.components.markers.combat;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.ITimedMarker;

import javax.annotation.Nonnull;

/**
 * A parry window: the next hit from the front is deflected instead of taken. Takes precedence over
 * {@link Guard}; separate components so precedence is a component lookup.
 *
 * <pre>
 * { "Parry": 0.2 }
 * { "Parry": { "Seconds": "0.2 + 0.02 * Level", "Angle": 70,
 *              "Exposes": "Exposed", "Riposte": "Riposte", "Grace": 0.2 } }
 * { "AddComponent": { "Type": "Parry", "Body": { "Seconds": 0.2, "Angle": 70 } } }
 * </pre>
 *
 * <ul>
 * <li>A landed deflect raises {@code Parried} on the parrier, attacker seeded, with the {@code Timing}
 *     channel; effects and rewards are authored reactions.</li>
 * <li>{@code Seconds} becomes an absolute expiry in {@link #onAttached}, the only place with a tick
 *     (an authored body is decoded once and shared).</li>
 * <li>Session-local.</li>
 * </ul>
 */
public final class Parry implements IMarker, ITimedMarker
{
    /** Turned into {@link #expiryTick} on attach. */
    private float seconds = 0.2f;

    /** Degrees off dead-ahead a hit may arrive and still be parried. */
    private float angle = 70.0f;

    /** Authored marker placed on whoever was parried; empty for none. */
    private String exposes = "";

    private float exposeSeconds = 2.0f;

    /** Authored marker removed from the parrier when a parry lands (e.g. a spam-fatigue counter). */
    private String clears = "";

    /** Authored marker placed on the parrier when a parry lands: the riposte window. Its reward is the mark's own. */
    private String riposte = "";

    private float riposteSeconds = 0.45f;

    /**
     * Seconds the window stays open after a deflect lands, so simultaneous or multi-part hits are all
     * answered; 0 closes it. A chained deflect reads 0 on {@code Timing}.
     */
    private float grace;

    /**
     * Whether a parry ends the parrier's own cast. Off by default: the window usually sits inside a
     * guard hold, which must not drop on a successful deflect.
     */
    private boolean interruptSelf;

    /** Whether a parry ends the attacker's cast (the stagger). */
    private boolean interruptAttacker = true;

    /** Absolute world tick this lapses on; 0 until attached. */
    private long expiryTick;

    /** The original window length, the divisor of {@code Timing}; survives a grace re-stamp. */
    private long windowTicks;

    /** True once a deflect landed and {@link #grace} re-opened this. */
    private boolean chained;

    public static final BuilderCodec<Parry> CODEC = BuilderCodec.builder(Parry.class, Parry::new)
        .append(new KeyedCodec<>("Seconds", Codec.FLOAT),
            (parry, value) -> parry.seconds = value != null ? Math.max(0.0f, value) : 0.2f,
            parry -> parry.seconds)
        .documentation("How long the window stays open.").add()
        .append(new KeyedCodec<>("Angle", Codec.FLOAT),
            (parry, value) -> parry.angle = value != null ? value : 70.0f,
            parry -> parry.angle)
        .documentation("Degrees off dead-ahead a hit may arrive and still be parried.").add()
        .append(new KeyedCodec<>("Exposes", Codec.STRING),
            (parry, value) -> parry.exposes = value != null ? value : "",
            parry -> parry.exposes)
        .documentation("Authored marker to place on whoever was parried; omit for none.").add()
        .append(new KeyedCodec<>("ExposeSeconds", Codec.FLOAT),
            (parry, value) -> parry.exposeSeconds = value != null ? value : 2.0f,
            parry -> parry.exposeSeconds)
        .documentation("How long that marker lasts on them.").add()
        .append(new KeyedCodec<>("Clears", Codec.STRING),
            (parry, value) -> parry.clears = value != null ? value : "",
            parry -> parry.clears)
        .documentation("Authored marker to take off the parrier when a parry lands — a spam counter to forgive.").add()
        .append(new KeyedCodec<>("Riposte", Codec.STRING),
            (parry, value) -> parry.riposte = value != null ? value : "",
            parry -> parry.riposte)
        .documentation("Authored marker to place on the PARRIER when a parry lands — the counter window.").add()
        .append(new KeyedCodec<>("RiposteSeconds", Codec.FLOAT),
            (parry, value) -> parry.riposteSeconds = value != null ? value : 0.45f,
            parry -> parry.riposteSeconds)
        .documentation("How long the parrier has to take the opening.").add()
        .append(new KeyedCodec<>("Grace", Codec.FLOAT),
            (parry, value) -> parry.grace = value != null ? Math.max(0.0f, value) : 0.0f,
            parry -> parry.grace)
        .documentation("Seconds the window stays open free after a deflect lands, so one read answers the moment.").add()
        .append(new KeyedCodec<>("InterruptSelf", Codec.BOOLEAN),
            (parry, value) -> parry.interruptSelf = value != null && value,
            parry -> parry.interruptSelf)
        .documentation("End what the parrier was doing. Default FALSE — see the field note; a deflect inside a hold must not drop the hold.").add()
        .append(new KeyedCodec<>("InterruptAttacker", Codec.BOOLEAN),
            (parry, value) -> parry.interruptAttacker = value == null || value,
            parry -> parry.interruptAttacker)
        .documentation("End what the attacker was doing.").add()
        .build();

    public static ComponentType<EntityStore, Parry> getComponentType() {
        return AbilityModule.get().getParryComponentType();
    }

    /** For the native block bridge, which has no authored marker names; the rest stays default. */
    public static Parry opened(float seconds, float angle) {
        return opened(seconds, angle, "", 2.0f, "", "", 0.45f, 0.0f, false, true);
    }

    /** Built by the {@code Parry} verb from per-cast values. */
    public static Parry opened(float seconds, float angle, String exposes, float exposeSeconds,
                               String clears, String riposte, float riposteSeconds, float grace,
                               boolean interruptSelf, boolean interruptAttacker)
    {
        Parry parry = new Parry();
        parry.seconds = Math.max(0.0f, seconds);
        parry.angle = angle;
        parry.exposes = exposes != null ? exposes : "";
        parry.exposeSeconds = exposeSeconds;
        parry.clears = clears != null ? clears : "";
        parry.riposte = riposte != null ? riposte : "";
        parry.riposteSeconds = riposteSeconds;
        parry.grace = Math.max(0.0f, grace);
        parry.interruptSelf = interruptSelf;
        parry.interruptAttacker = interruptAttacker;
        return parry;
    }

    /** Set by the placing {@code AddComponent} when it names a duration, so the window can scale per cast. */
    @Override
    public void setSeconds(float seconds)
    {
        if (seconds > 0.0f) this.seconds = seconds;
    }

    public float angle() {
        return this.angle;
    }

    public String exposes() {
        return this.exposes;
    }

    public String clears() {
        return this.clears;
    }

    public float exposeSeconds() {
        return this.exposeSeconds;
    }

    public boolean interruptSelf() {
        return this.interruptSelf;
    }

    public boolean interruptAttacker() {
        return this.interruptAttacker;
    }

    public String riposte() {
        return this.riposte;
    }

    public float riposteSeconds() {
        return this.riposteSeconds;
    }

    public float grace() {
        return this.grace;
    }

    /** Read quality in {@code [0, 1]}: 1 on the opening frame. 0 for a chained deflect or a zero-length window. */
    public float timing(long tick)
    {
        if (this.chained || this.windowTicks <= 0L) return 0.0f;
        return Math.clamp((float) (this.expiryTick - tick) / (float) this.windowTicks, 0.0f, 1.0f);
    }

    /**
     * Re-opens the window for {@link #grace} measured from now (not added to what was left); false
     * when there is no grace and the caller should remove the mark.
     */
    public boolean chain(long tick, int tps)
    {
        if (this.grace <= 0.0f) return false;

        this.expiryTick = tick + Math.max(1L, (long) Math.ceil(this.grace * Math.max(1, tps)));
        this.chained = true;
        return true;
    }

    /** Stamps the deadline on landing. */
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (this.seconds <= 0.0f)
        {
            this.expiryTick = 0L;
            this.windowTicks = 0L;
            return;
        }

        long tick = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        this.windowTicks = Math.max(1L, (long) Math.ceil(this.seconds * tps));
        this.expiryTick = tick + this.windowTicks;
        // A re-raise is a new read. Cleared here because the native route reuses the instance and
        // only this hook runs on both routes.
        this.chained = false;
    }

    @Override
    public long expiryTick() {
        return this.expiryTick;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Parry copy = new Parry();
        copy.seconds = this.seconds;
        copy.angle = this.angle;
        copy.exposes = this.exposes;
        copy.exposeSeconds = this.exposeSeconds;
        copy.clears = this.clears;
        copy.riposte = this.riposte;
        copy.riposteSeconds = this.riposteSeconds;
        copy.grace = this.grace;
        copy.interruptSelf = this.interruptSelf;
        copy.interruptAttacker = this.interruptAttacker;
        copy.expiryTick = this.expiryTick;
        copy.windowTicks = this.windowTicks;
        copy.chained = this.chained;
        return copy;
    }

    @Override
    public String toString() {
        return "Parry{" + this.seconds + "s, " + this.angle + "deg}";
    }
}
