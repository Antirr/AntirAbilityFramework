package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;

import java.util.Arrays;

/**
 * Channel variant source (design 6.1 extension): {@code "Channeling"} sets its bit while
 * ANY runner on the caster is in its channel phase; {@code "Channeling:<Lane>"} restricts
 * that to a named lane (e.g. {@code "Channeling:Cast"}). Steers slot meaning mid-channel —
 * Primary means the follow-up while a channel runs, its default otherwise.
 */
public final class ChannelVariantProvider implements VariantProvider
{
    private static final String PREFIX = "Channeling";

    private int anyBit;        // "Channeling" (any lane); 0 = not authored
    private int ownedBits;
    private int[] laneBits = new int[0];
    private int[] laneIds = new int[0];

    @Override
    public boolean owns(String name) {
        return name.equals(PREFIX) || name.startsWith(PREFIX + ":");
    }

    @Override
    public void bind(String name, int bit)
    {
        ownedBits |= bit;
        if (name.equals(PREFIX)) { anyBit = bit; return; }
        int lane = Lanes.id(name.substring(PREFIX.length() + 1));
        int n = laneBits.length;
        laneBits = Arrays.copyOf(laneBits, n + 1);
        laneIds = Arrays.copyOf(laneIds, n + 1);
        laneBits[n] = bit;
        laneIds[n] = lane;
    }

    @Override
    public int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask)
    {
        if ((neededMask & ownedBits) == 0) return 0;
        int mask = 0;
        // Both containers: a channel is a cast's channel SEGMENT or a spawned Channel action, and
        // a "Channeling" variant means the same thing either way.
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (cast.isEnding() || !cast.isChanneling()) continue;
                mask |= anyBit;
                mask |= laneBitsFor(cast.lane);
            }
        }
        Runners comp = accessor.getComponent(entity, Runners.getComponentType());
        if (comp != null)
        {
            for (int i = 0; i < comp.count(); i++)
            {
                Runner runner = comp.at(i);
                if (runner.isEnding() || runner.kind != Runner.KIND_CHANNEL) continue;
                mask |= anyBit;
                mask |= laneBitsFor(runner.lane);
            }
        }
        return mask;
    }

    private int laneBitsFor(int lane)
    {
        int mask = 0;
        for (int j = 0; j < laneBits.length; j++)
            if (laneIds[j] == lane) mask |= laneBits[j];
        return mask;
    }
}
