package me.antir.abilityframework.builtin.ability.components.markers.combat;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Somebody is guarding: hits from the front are mitigated by the stance. A Java marker because it is
 * read on the damage path for every hit, with no reaction dispatch.
 *
 * <p>No clock of its own: raised by the {@code Guard} verb and removed by {@code EndGuard} in the
 * move's {@code Finally}, which every ending (including interrupt) reaches.
 *
 * <pre>
 * { "Guard": { "Amount": 0.5, "Angle": 100, "StaminaPerHit": 6 } }
 * { "EndGuard": true }
 *
 * { "AddComponent": { "Type": "Guard", "Body": { "Mode": "Subtract", "Amount": 8 } } }
 * </pre>
 *
 * <ul>
 * <li>{@link #apply} is the only place the arithmetic lives, and clamps into {@code [0, incoming]}.</li>
 * <li>Host calculations go through {@code GuardModifiers}, not a parallel damage stage, or two
 *     halvings compound.</li>
 * <li>{@link Parry} takes precedence over this.</li>
 * </ul>
 */
public final class Guard implements IMarker
{
    // ======================== THE MODES ========================
    /** How {@link #amount} answers an incoming hit. Formulas belong in a {@code GuardModifier}. */
    public enum Mode
    {
        /** {@code incoming x amount}. 0.5 halves, 0 negates, 1 is no guard at all. */
        Multiply,
        /** {@code incoming - amount}: flat points removed. */
        Subtract,
        /** {@code amount}, whatever arrived; 0 negates. */
        Set,
        /** {@code min(incoming, amount)}: a ceiling per blow. */
        Cap;

        /** Case-insensitive; {@code fallback} for anything unrecognised. */
        public static Mode of(@Nullable String authored, Mode fallback)
        {
            if (authored == null || authored.isEmpty()) return fallback;
            for (Mode mode : values())
            {
                if (mode.name().toLowerCase(Locale.ROOT).equals(authored.toLowerCase(Locale.ROOT))) return mode;
            }
            return fallback;
        }
    }

    // ======================== THE STANCE ========================
    private Mode mode = Mode.Multiply;

    /** Interpreted by {@link #mode}; see {@link #apply}. */
    private float amount = 0.5f;

    /** Degrees off dead-ahead a hit may arrive and still be guarded; wider than {@link Parry}'s. */
    private float angle = 100.0f;

    /**
     * Drained from {@link #stat} per guarded hit, before mitigation; 0 is free. A hit that cannot be
     * paid lands unreduced and breaks the guard.
     */
    private float staminaPerHit;

    /** Stat asset id {@link #staminaPerHit} comes out of (the host project's economy). */
    private String stat = "Stamina";

    public static final BuilderCodec<Guard> CODEC = BuilderCodec.builder(Guard.class, Guard::new)
        .append(new KeyedCodec<>("Mode", Codec.STRING),
            (guard, value) -> guard.mode = Mode.of(value, Mode.Multiply),
            guard -> guard.mode.name())
        .documentation("How Amount answers a hit: Multiply (default), Subtract, Set or Cap.").add()
        .append(new KeyedCodec<>("Amount", Codec.FLOAT),
            (guard, value) -> guard.amount = value != null ? value : 0.5f,
            guard -> guard.amount)
        .documentation("What the guard is worth, read according to Mode; 0.5 under the default halves the hit.").add()
        .append(new KeyedCodec<>("Angle", Codec.FLOAT),
            (guard, value) -> guard.angle = value != null ? value : 100.0f,
            guard -> guard.angle)
        .documentation("Degrees off dead-ahead a hit may arrive and still be guarded.").add()
        .append(new KeyedCodec<>("StaminaPerHit", Codec.FLOAT),
            (guard, value) -> guard.staminaPerHit = value != null ? Math.max(0.0f, value) : 0.0f,
            guard -> guard.staminaPerHit)
        .documentation("Stat drained per guarded hit; a hit that cannot be paid for lands whole and breaks the guard.").add()
        .append(new KeyedCodec<>("Stat", Codec.STRING),
            (guard, value) -> guard.stat = value != null && !value.isEmpty() ? value : "Stamina",
            guard -> guard.stat)
        .documentation("Which stat StaminaPerHit comes out of, by asset id. Default Stamina.").add()
        .build();

    public static ComponentType<EntityStore, Guard> getComponentType() {
        return AbilityModule.get().getGuardComponentType();
    }

    /**
     * Built by the {@code Guard} verb from per-cast values (an authored {@code Body} is decoded once
     * and cannot scale).
     */
    public static Guard raised(Mode mode, float amount, float angle, float staminaPerHit, String stat)
    {
        Guard guard = new Guard();
        guard.mode = mode != null ? mode : Mode.Multiply;
        guard.amount = amount;
        guard.angle = angle;
        guard.staminaPerHit = Math.max(0.0f, staminaPerHit);
        guard.stat = stat != null && !stat.isEmpty() ? stat : "Stamina";
        return guard;
    }

    // ======================== WHAT IT IS WORTH ========================
    /** Clamped into {@code [0, incoming]}, so a guard can never amplify a hit. */
    public float apply(float incoming)
    {
        if (incoming <= 0.0f) return incoming;

        float guarded = switch (this.mode)
        {
            case Multiply -> incoming * this.amount;
            case Subtract -> incoming - this.amount;
            case Set -> this.amount;
            case Cap -> Math.min(incoming, this.amount);
        };
        return Math.clamp(guarded, 0.0f, incoming);
    }

    public Mode mode() {
        return this.mode;
    }

    public float amount() {
        return this.amount;
    }

    public float angle() {
        return this.angle;
    }

    public float staminaPerHit() {
        return this.staminaPerHit;
    }

    public String stat() {
        return this.stat;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Guard copy = new Guard();
        copy.mode = this.mode;
        copy.amount = this.amount;
        copy.angle = this.angle;
        copy.staminaPerHit = this.staminaPerHit;
        copy.stat = this.stat;
        return copy;
    }

    @Override
    public String toString() {
        return "Guard{" + this.mode + " " + this.amount + ", " + this.angle + "deg}";
    }
}
