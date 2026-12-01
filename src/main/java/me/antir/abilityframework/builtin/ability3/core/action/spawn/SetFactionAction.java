package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.component.construct.FactionMembership;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Sets the caster's faction and/or flock (see {@link FactionMembership}). Their summons inherit it
 * automatically — the attitude provider resolves an unfactioned summon's side from its owner — so
 * tagging the player is enough to put their whole menagerie on one team. The <em>what</em> assigns a
 * player a faction (an archetype, a quest, a join command) is left to the caller; this is the verb.
 *
 * <pre>
 * { "Type": "SetFaction", "Faction": "blue" }
 * { "Type": "SetFaction", "Faction": "blue", "Flock": "wolfpack" }
 * { "Type": "SetFaction", "Clear": true }
 * </pre>
 */
public class SetFactionAction implements Action
{
    public static final BuilderCodec<SetFactionAction> CODEC = BuilderCodec.builder(SetFactionAction.class, SetFactionAction::new)
        .append(new KeyedCodec<>("Faction", Codec.STRING), (a, v) -> a.faction = v, a -> a.faction)
        .documentation("Faction id to join; omit to leave faction unchanged.").add()
        .append(new KeyedCodec<>("Flock", Codec.STRING), (a, v) -> a.flock = v, a -> a.flock)
        .documentation("Flock id (a tighter group within the faction); omit to leave unchanged.").add()
        .append(new KeyedCodec<>("Clear", Codec.BOOLEAN), (a, v) -> a.clear = v != null && v, a -> a.clear)
        .documentation("Clear faction and flock before applying any new values.").add()
        .build();

    private String faction = "";
    private String flock = "";
    private boolean clear;

    @Override
    public void execute(AbilityContext ctx)
    {
        FactionMembership membership = ctx.ensureComponent(ctx.caster, FactionMembership.getComponentType());

        if (clear)
        {
            membership.factionId = "";
            membership.flockId = "";
        }
        if (faction != null && !faction.isEmpty()) membership.factionId = faction;
        if (flock != null && !flock.isEmpty()) membership.flockId = flock;

        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null)
            player.sendMessage(Message.raw(membership.hasFaction()
                ? "Faction: " + membership.factionId + (membership.hasFlock() ? " (flock " + membership.flockId + ")" : "")
                : "Faction cleared."));
    }
}
