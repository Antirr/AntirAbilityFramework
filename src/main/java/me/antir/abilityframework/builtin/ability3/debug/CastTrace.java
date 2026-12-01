package me.antir.abilityframework.builtin.ability3.debug;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Opt-in per-player dispatch tracing (/aaf trace): the FRAMEWORK narrates what the
 * moves/runners/dispatch machinery decides — which move a press resolved to, runner
 * starts/transitions/ends, bind swaps, combo hints, queued presses, variant flips — so
 * test content never has to author Notify actions to make the logic visible.
 *
 * <p>Zero-cost when nobody traces: every call site guards with {@link #active()} (one
 * set-emptiness read) before building its message; identity is the player's UUID so a
 * relog keeps tracing. Messages go to the OWNING entity's player only — a victim sees
 * their own Held install if (and only if) they trace too.
 */
public final class CastTrace
{
    private static final Set<UUID> TRACERS = ConcurrentHashMap.newKeySet();

    private CastTrace() {}

    /** The global fast gate — call sites skip message building entirely when false. */
    public static boolean active() {
        return !TRACERS.isEmpty();
    }

    /** Flips tracing for an entity's player. @return the new state. */
    public static boolean toggle(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        UUIDComponent uuid = accessor.getComponent(entity, UUIDComponent.getComponentType());
        if (uuid == null) return false;
        if (TRACERS.remove(uuid.getUuid())) return false;
        TRACERS.add(uuid.getUuid());
        return true;
    }

    /** Sends a trace line to the entity's player when that player traces. */
    public static void log(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String message)
    {
        if (TRACERS.isEmpty() || entity == null || !entity.isValid()) return;
        PlayerRef player = accessor.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        UUIDComponent uuid = accessor.getComponent(entity, UUIDComponent.getComponentType());
        if (uuid == null || !TRACERS.contains(uuid.getUuid())) return;
        player.sendMessage(Message.raw("[aaf] " + message));
    }

    /** Compact runner label for trace lines: {@code #5 rt_grab/Grab Channel lane=Grip band=800}. */
    public static String label(Runner runner)
    {
        String shape = switch (runner.kind)
        {
            case Runner.KIND_CHANNEL -> "Channel(action)";
            case Runner.KIND_WINDUP -> "Windup(action)";
            case Runner.KIND_HOLDER -> "Holder";
            default -> "?";
        };
        return "#" + runner.id + " " + source(runner.program, runner.moveIndex) + " " + shape
            + " lane=" + Lanes.name(runner.lane) + " band=" + runner.band;
    }

    /** The same, for a live cast: the SEGMENT names the shape now. */
    public static String label(Cast cast)
    {
        Segment segment = cast.segment();
        return "#" + cast.id + " " + source(cast.program, cast.moveIndex) + " "
            + (segment != null ? segment.label() : "?")
            + " lane=" + Lanes.name(cast.lane) + " band=" + cast.band;
    }

    private static String source(AbilityProgram program, int moveIndex)
    {
        if (program == null) return "?";
        var move = program.moveRef(moveIndex);
        return program.id + (move != null && !move.synthetic ? "/" + move.name : "");
    }
}
