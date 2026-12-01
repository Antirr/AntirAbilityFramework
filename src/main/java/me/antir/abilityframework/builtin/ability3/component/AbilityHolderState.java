package me.antir.abilityframework.builtin.ability3.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Transient scratch for {@code AbilityHolderSystem}: which AbilityHolder item is currently
 * honoured (by item id), the session bar it added, and exactly which abilities IT granted —
 * so switch-away unlearns only what the item brought (never an ability the player already
 * knew). Never persisted; a relog re-derives everything from the held item.
 */
public class AbilityHolderState implements Component<EntityStore>
{
    /** Item id of the honoured AbilityHolder ("" = none). */
    public String itemId = "";
    /** The session bar added for it ("" = none). */
    public String bar = "";
    /** Abilities this item's grant actually LEARNED (already-known ones are not listed, not unlearned). */
    public final List<String> granted = new ArrayList<>();
    /** Last synced readout values, so the tick can tell which side of the stack/AbilityData sync moved. */
    public String readouts = "";
    /** Readout keys the held item mirrors into AbilityData, cleared from it on switch-away. */
    public final List<String> dataKeys = new ArrayList<>();
    /**
     * Which of the held item's abilities an {@code AbilityHolderGate} was locking when the grant
     * last ran ("" = no gates). The item id alone cannot notice a gate that opens under a weapon
     * you never let go of — this is what makes ranking up mid-fight re-grant.
     */
    public String gate = "";

    public static ComponentType<EntityStore, AbilityHolderState> getComponentType() {
        return AbilitiesModule.abilityHolderStateType();
    }

    public AbilityHolderState() {}

    @Nullable
    @Override
    public Component<EntityStore> clone()
    {
        AbilityHolderState copy = new AbilityHolderState();
        copy.itemId = itemId;
        copy.bar = bar;
        copy.readouts = readouts;
        copy.gate = gate;
        copy.granted.addAll(granted);
        copy.dataKeys.addAll(dataKeys);
        return copy;
    }
}
