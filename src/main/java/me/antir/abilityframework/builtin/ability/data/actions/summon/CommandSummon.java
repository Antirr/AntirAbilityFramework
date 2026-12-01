package me.antir.abilityframework.builtin.ability.data.actions.summon;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.summon.SummonOrders;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Gives an order to what the caster already has out.
 *
 * <pre>
 * { "CommandSummon": "Attack" }
 * { "CommandSummon": { "Order": "Attack", "Group": "DivineDogs", "Target": "Target" } }
 * { "CommandSummon": { "Order": "StandDown" } }
 * { "CommandSummon": { "Order": "Assist", "Set": "Toggle" } }
 * { "CommandSummon": { "Order": "Defend", "Set": "On" } }
 * </pre>
 *
 * <ul>
 * <li>{@code Attack} and {@code StandDown} go to the live bodies only.</li>
 * <li>{@code Assist} and {@code Defend} are standing orders on the caster's {@link TameRecord} (they
 *     survive relog and apply to future calls), also pushed to live bodies. {@code "Set"}:
 *     {@code Toggle} (default), {@code On}, {@code Off}.</li>
 * <li>No {@code "Group"} means everything the caster has out.</li>
 * </ul>
 */
public final class CommandSummon implements IAction
{
    private static final byte ORDER_ATTACK = 0;
    private static final byte ORDER_STAND_DOWN = 1;
    private static final byte ORDER_ASSIST = 2;
    private static final byte ORDER_DEFEND = 3;

    private static final byte SET_TOGGLE = 0;
    private static final byte SET_ON = 1;
    private static final byte SET_OFF = 2;

    private final byte order;
    private final byte set;
    private final String group;
    private final Subject target;

    public CommandSummon(byte order, byte set, String group, Subject target)
    {
        this.order = order;
        this.set = set;
        this.group = group;
        this.target = target;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        String name = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Order", null);

        byte order;
        if (name == null || name.isEmpty()) { out.error("Order", "names no order — write Attack, StandDown, Assist or Defend"); return; }
        else if (name.equalsIgnoreCase("Attack")) order = ORDER_ATTACK;
        else if (name.equalsIgnoreCase("StandDown")) order = ORDER_STAND_DOWN;
        else if (name.equalsIgnoreCase("Assist")) order = ORDER_ASSIST;
        else if (name.equalsIgnoreCase("Defend")) order = ORDER_DEFEND;
        else { out.error("Order", "'" + name + "' is not an order — write Attack, StandDown, Assist or Defend"); return; }

        byte set = SET_TOGGLE;
        String setName = Bson.str(config, "Set", null);
        if (setName != null && !setName.isEmpty())
        {
            if (setName.equalsIgnoreCase("Toggle")) set = SET_TOGGLE;
            else if (setName.equalsIgnoreCase("On") || setName.equalsIgnoreCase("True")) set = SET_ON;
            else if (setName.equalsIgnoreCase("Off") || setName.equalsIgnoreCase("False")) set = SET_OFF;
            else out.error("Set", "'" + setName + "' is not a setting — write Toggle, On or Off");
        }

        out.emit(new CommandSummon(order, set, Bson.str(config, "Group", ""),
            Subject.of(config, "Target", out, Subject.Target)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        // Cheap "anything out?" test before opening the book.
        if (!Summoner.isSummoner(commandBuffer, caster)) return;

        switch (this.order)
        {
            case ORDER_ATTACK -> {
                Ref<EntityStore> victim = this.target.resolve(ctx);
                if (victim == null || !victim.isValid()) return;
                SummonTames.forEachLive(commandBuffer, caster, this.group, summon ->
                {
                    if (SummonOrders.attack(commandBuffer, summon, victim)) ctx.worked = true;
                });
            }
            case ORDER_STAND_DOWN -> SummonTames.forEachLive(commandBuffer, caster, this.group, summon ->
            {
                if (SummonOrders.standDown(commandBuffer, summon)) ctx.worked = true;
            });
            default -> standingOrder(ctx, commandBuffer, caster);
        }
    }

    /**
     * Writes the standing order onto every kind the caster has out in this group (not the whole
     * book), and mirrors it onto the live bodies.
     */
    private void standingOrder(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster)
    {
        SummonTames.forEachLive(commandBuffer, caster, this.group, summon ->
        {
            Summoned tag = ctx.getComponent(summon, Summoned.getComponentType());
            if (tag == null || tag.abilityId.isEmpty()) return;

            TameRecord record = SummonTames.ensureRow(commandBuffer, caster, tag.abilityId, ctx.tick());
            boolean current = this.order == ORDER_ASSIST ? record.assist : record.defendOwner;
            boolean next = switch (this.set)
            {
                case SET_ON -> true;
                case SET_OFF -> false;
                default -> !current;
            };
            if (this.order == ORDER_ASSIST) record.assist = next;
            else record.defendOwner = next;

            // Defend is read off the record, so only assist has a live mirror.
            if (this.order == ORDER_ASSIST) tag.assist = next;
            ctx.worked = true;
        });
    }
}
