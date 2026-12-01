package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.BasicMarker;
import me.antir.abilityframework.builtin.ability3.component.Marker.Marker;

import java.util.Arrays;

/**
 * Marker variant source (design 6.1 extension): {@code "Marked"} sets its bit while the
 * caster carries ANY marker; {@code "Marked:<Type>"} restricts it to one marker component
 * (e.g. {@code "Marked:SureHit"}, {@code "Marked:Generic"}). Presence is the truth value —
 * expiry is swept by the marker systems, so this reads what the caster carries right now.
 * With markers now their own component types (the retired {@code MarkerTarget} container),
 * the type name resolves to a {@link ComponentType} and presence is a direct component check.
 */
public final class MarkerVariantProvider implements VariantProvider
{
    private static final String PREFIX = "Marked";

    /** All marker component types the "any" bit scans; new marker kinds slot in here. */
    private static final ComponentType<EntityStore, ? extends Marker>[] ALL_MARKERS = types();

    @SuppressWarnings("unchecked")
    private static ComponentType<EntityStore, ? extends Marker>[] types() {
        return new ComponentType[] { BasicMarker.genericType() };
    }

    /** Resolves a {@code "Marked:<Type>"} suffix to its component type, or null if unknown. */
    private static ComponentType<EntityStore, ? extends Marker> typeFor(String name) {
        return switch (name)
        {
            case "Generic" -> BasicMarker.genericType();
            default -> null;
        };
    }

    private int anyBit;        // "Marked" (any type); 0 = not authored
    private int ownedBits;
    private int[] typeBits = new int[0];
    private ComponentType<EntityStore, ? extends Marker>[] boundTypes = types0();

    @SuppressWarnings("unchecked")
    private static ComponentType<EntityStore, ? extends Marker>[] types0() {
        return new ComponentType[0];
    }

    @Override
    public boolean owns(String name) {
        return name.equals(PREFIX) || name.startsWith(PREFIX + ":");
    }

    @Override
    public void bind(String name, int bit)
    {
        ownedBits |= bit;
        if (name.equals(PREFIX)) { anyBit = bit; return; }
        ComponentType<EntityStore, ? extends Marker> type = typeFor(name.substring(PREFIX.length() + 1));
        if (type == null) return; // unknown type — leave it a dead bit
        int n = typeBits.length;
        typeBits = Arrays.copyOf(typeBits, n + 1);
        boundTypes = Arrays.copyOf(boundTypes, n + 1);
        typeBits[n] = bit;
        boundTypes[n] = type;
    }

    @Override
    public int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask)
    {
        if ((neededMask & ownedBits) == 0) return 0;
        int mask = 0;
        if (anyBit != 0)
        {
            for (ComponentType<EntityStore, ? extends Marker> type : ALL_MARKERS)
                if (accessor.getComponent(entity, type) != null) { mask |= anyBit; break; }
        }
        for (int i = 0; i < typeBits.length; i++)
            if (accessor.getComponent(entity, boundTypes[i]) != null) mask |= typeBits[i];
        return mask;
    }
}
