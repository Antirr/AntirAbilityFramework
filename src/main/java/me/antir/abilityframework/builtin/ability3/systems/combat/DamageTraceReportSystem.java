package me.antir.abilityframework.builtin.ability3.systems.combat;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability3.data.damage.AbilitySource;
import me.antir.abilityframework.data.combat.DamageTrace;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.HashSet;
import java.util.Set;

/**
 * Prints the {@link DamageTrace} ledger for one hit — every stage that touched the amount, in the
 * order it ran — to the server log and to the attacker's/victim's chat, while {@code /aaf debug}
 * is on. Nothing is recorded or printed otherwise.
 *
 * <p>Runs AFTER {@link FoldDamageModifiersSystem} and BEFORE {@link DamageSystems.ApplyDamage}, so
 * the amount it reports as final is the one health is about to lose. A consumer whose own post-fold
 * stages sit inside that window should register a subclass overriding {@link #extraDependencies()}
 * with an {@code AFTER} on its LAST stage, or those stages' lines land after the report.
 *
 * <p>Sample output:
 * <pre>
 * [dmg] Cursed_Energy_Bolt  Antirr -> Warlord  base 24.00
 *   Cursed tool              +6.40 flat
 *   Cursed tool              x1.350
 *   Black Flash              x2.500
 *   CER guard                x0.418
 *   fold                     -> 103.09  (24.00 + 6.40) x 3.390
 *   Grade defence            103.09 -> 72.16 (direct)
 *   Blocking                 72.16 -> 36.08 (direct)
 *   = final 36.08
 * </pre>
 */
public class DamageTraceReportSystem extends DamageEventSystem
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final Query<EntityStore> QUERY = Query.any();

    private Set<Dependency<EntityStore>> dependencies;

    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            Set<Dependency<EntityStore>> all = new HashSet<>();
            all.add(new SystemDependency<>(Order.AFTER, FoldDamageModifiersSystem.class));
            all.add(new SystemDependency<>(Order.BEFORE, DamageSystems.ApplyDamage.class));
            all.addAll(extraDependencies());
            dependencies = Set.copyOf(all);
        }
        return dependencies;
    }

    /**
     * Extra ordering a consumer needs so its own post-fold stages are already done when the report
     * runs. Empty by default.
     */
    @Nonnull
    protected Set<Dependency<EntityStore>> extraDependencies() {
        return Set.of();
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (!DamageTrace.on()) return;
        DamageTrace trace = damage.getIfPresentMetaObject(DamageTrace.KEY);
        if (trace == null || trace.isEmpty()) return;

        Ref<EntityStore> victim = chunk.getReferenceTo(entityIdx);
        Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource source ? source.getRef() : null;
        String ability = damage.getSource() instanceof AbilitySource source ? source.getAbilityId() : cause(damage);

        StringBuilder report = new StringBuilder(256);
        report.append(String.format("[dmg] %s  %s -> %s  base %.2f",
                ability, name(commandBuffer, attacker), name(commandBuffer, victim), baseAmount(trace, damage)));
        for (DamageTrace.Entry entry : trace.getEntries()) report.append('\n').append(DamageTrace.format(entry));
        report.append('\n').append(damage.isCancelled()
                ? "  = CANCELLED (no damage applied)"
                : String.format("  = final %.2f", damage.getAmount()));

        String text = report.toString();
        LOGGER.atInfo().log("%s", text);
        send(commandBuffer, attacker, text);
        if (victim != null && !victim.equals(attacker)) send(commandBuffer, victim, text);
    }

    /**
     * The amount the pipeline STARTED from: the first recorded before-value, falling back to the
     * current amount when nothing rewrote it (pure accumulator hits keep their base until the fold).
     */
    private static float baseAmount(DamageTrace trace, Damage damage)
    {
        for (DamageTrace.Entry entry : trace.getEntries())
        {
            if (entry.op() == DamageTrace.Op.FOLD || entry.op() == DamageTrace.Op.SET) return entry.before();
        }
        return damage.getAmount();
    }

    /** Non-ability damage has no id to name it by; the cause index is what identifies it. */
    @Nonnull
    private static String cause(Damage damage) {
        return "cause#" + damage.getDamageCauseIndex();
    }

    @Nonnull
    private static String name(ComponentAccessor<EntityStore> accessor, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return "-";
        PlayerRef player = accessor.getComponent(ref, PlayerRef.getComponentType());
        return player != null ? player.getUsername() : "entity#" + ref.getIndex();
    }

    private static void send(ComponentAccessor<EntityStore> accessor, @Nullable Ref<EntityStore> ref, String text)
    {
        if (ref == null || !ref.isValid()) return;
        PlayerRef player = accessor.getComponent(ref, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text).color(Color.LIGHT_GRAY));
    }
}
