package me.antir.abilityframework.builtin.ability3.combat.clash;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.component.DisplayNameComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.PlayerUtil;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardSystem;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.data.combat.DamageTrace;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.systems.ItemDamageMetadataSystem;
import me.antir.abilityframework.builtin.ability3.util.Facing;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

/**
 * Resolves two simultaneous melee strikes into a CLASH — the fist-meets-fist moment. When a hit
 * lands on a victim who is themselves mid-swing ({@link StrikeWindow} open) and the two are
 * mutually facing, the windows contest by score:
 *
 * <ul>
 * <li><b>Cancel</b> — scores inside the threshold band: both strikes are negated, both fighters
 * take a small mutual shove, one burst of feedback fires at the midpoint. Same-class strikes
 * (equal weight and kind tiers) use the higher {@code sameClassDominateRatio} bar, so equal
 * fighters trading lights (or heavies) reliably cancel; cross-class uses the tighter
 * {@code cancelBand}, so a heavy normally beats a light and a tool normally beats a fist —
 * unless the weaker class's fighter out-scores the band.</li>
 * <li><b>Win</b> — the stronger side's hit lands untouched; the loser's strike is negated, their
 * swing runner is interrupted, their dispatching ability's moves are locked out for
 * {@code staggerSeconds}, and they are knocked away from the winner.</li>
 * </ul>
 *
 * <p>The two hits land on different ticks (each swing sweeps on its own windup), so the FIRST
 * contact decides the pair: verdicts are stamped on both live windows and the reciprocal damage
 * event — whenever it arrives, if at all — only consults the stamp. A strike that whiffs entirely
 * simply expires; a clash needs at least one landed hit by construction.
 *
 * <p>Runs BEFORE {@link GuardSystem}: a mid-swing defender is striking, not guarding, and a
 * guarding defender carries no window — so guard math and clash math never both apply. Negation
 * goes through the {@link DamageModifiers} accumulator (never {@code setAmount}), the
 * {@link GuardSystem} contract.
 */
public final class MeleeClashSystem extends DamageEventSystem
{
    /** Marks damage this system has adjudicated (pass or negate) so it is never re-processed. */
    public static final MetaKey<Resolved> RESOLVED = Damage.META_REGISTRY.registerMetaObject(d -> new Resolved());

    /** Marker payload for {@link #RESOLVED}; presence is the whole signal. */
    public static final class Resolved {}

    public static final String SIGNAL_WIN = "MeleeClashWin";
    public static final String SIGNAL_LOSE = "MeleeClashLose";
    public static final String SIGNAL_CANCEL = "MeleeClashCancel";

    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    private static final int KEY_SCORE = DataKeys.intern("MeleeClashScore");
    private static final int KEY_OPPONENT_SCORE = DataKeys.intern("MeleeClashOpponentScore");
    private static final int KEY_RATIO = DataKeys.intern("MeleeClashRatio");

    private static final double EPSILON = 1.0e-3;

    private Query<EntityStore> query;
    private Set<Dependency<EntityStore>> dependencies;

    /** Touch during module registration so {@link #RESOLVED} registers before any Damage is built. */
    public static void init() {}

    /** Lazy: the StrikeWindow component type does not exist yet at class-load time. */
    @Override
    public Query<EntityStore> getQuery()
    {
        if (query == null) query = Archetype.of(StrikeWindow.getComponentType());
        return query;
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()),
                new SystemDependency<>(Order.AFTER, ItemDamageMetadataSystem.class),
                new SystemDependency<>(Order.BEFORE, GuardSystem.class),
                new SystemDependency<>(Order.BEFORE, FoldDamageModifiersSystem.class));
        }
        return dependencies;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;
        if (damage.getIfPresentMetaObject(RESOLVED) != null) return;
        // A parry's retaliation is a consequence, not a swing — it never clashes.
        if (damage.getIfPresentMetaObject(GuardSystem.REFLECTED) != null) return;

        StrikeWindow victimWindow = chunk.getComponent(index, StrikeWindow.getComponentType());
        if (victimWindow == null || victimWindow.removalQueued) return;

        Ref<EntityStore> victim = chunk.getReferenceTo(index);
        long tick = store.getExternalData().getWorld().getTick();

        // Stale window (swing long over, nothing overwrote it): drop and let the hit through.
        if (tick > victimWindow.expireTick)
        {
            reject(commandBuffer, null, victim, String.format(
                "defender's window expired %d ticks ago - dropped, hit passes", tick - victimWindow.expireTick));
            StrikeWindowOps.drop(commandBuffer, victim, victimWindow);
            return;
        }

        Damage.Source source = damage.getSource();
        Ref<EntityStore> attacker = source instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;
        if (attacker == null || !attacker.isValid() || AbilityContext.sameEntity(attacker, victim)) return;

        StrikeWindow attackerWindow = commandBuffer.getComponent(attacker, StrikeWindow.getComponentType());
        if (attackerWindow == null || attackerWindow.removalQueued)
        {
            // The single most useful line when a fight never clashes: the defender was swinging,
            // the hit landed, and the attacker's strike simply never opened a window.
            reject(commandBuffer, attacker, victim, "attacker has no strike window (its strike never opened one)");
            return;
        }

        // The attacker's own swing is long over — its verdict stamp must not keep zeroing hits
        // forever. Drop it and let this hit through untouched.
        if (tick > attackerWindow.expireTick)
        {
            reject(commandBuffer, attacker, victim, String.format(
                "attacker's window expired %d ticks ago - dropped, hit passes untouched",
                tick - attackerWindow.expireTick));
            StrikeWindowOps.drop(commandBuffer, attacker, attackerWindow);
            return;
        }

        // The reciprocal hit of an already-decided pair: the stamp is the whole answer.
        if (attackerWindow.isResolvedAgainst(victim))
        {
            damage.getMetaObject(RESOLVED);
            boolean negated = attackerWindow.verdict != StrikeWindow.VERDICT_WON;
            if (negated) DamageTrace.multiply(damage, "Melee clash", 0.0f);
            reject(commandBuffer, attacker, victim, String.format(
                "reciprocal hit of a pair already resolved on tick %d - verdict %s, damage %s",
                attackerWindow.resolvedTick, verdictName(attackerWindow.verdict), negated ? "NEGATED" : "kept"));
            return;
        }

        // Fresh contact: both swings live, both fighters committed toward each other.
        if (!victimWindow.isOpen(tick))
        {
            reject(commandBuffer, attacker, victim, String.format(
                "defender's window not open (%s)", windowState(victimWindow, tick)));
            return;
        }
        if (!attackerWindow.isOpen(tick))
        {
            reject(commandBuffer, attacker, victim, String.format(
                "attacker's window not open (%s)", windowState(attackerWindow, tick)));
            return;
        }
        // Alignments are read once and carried into resolve: they are both the cone gate (are these
        // two even meeting) and the off-axis weighting (WHO is meeting it more squarely).
        float attackerAlignment = Facing.alignment(commandBuffer, attacker, victim);
        float victimAlignment = Facing.alignment(commandBuffer, victim, attacker);
        if (attackerAlignment < (float) Math.cos(Math.toRadians(attackerWindow.coneHalfAngleDeg)))
        {
            reject(commandBuffer, attacker, victim, String.format(
                "attacker not facing defender (cone %.0f deg)", attackerWindow.coneHalfAngleDeg));
            return;
        }
        if (victimAlignment < (float) Math.cos(Math.toRadians(victimWindow.coneHalfAngleDeg)))
        {
            reject(commandBuffer, attacker, victim, String.format(
                "defender not facing attacker (cone %.0f deg)", victimWindow.coneHalfAngleDeg));
            return;
        }

        TransformComponent attackerTransform = commandBuffer.getComponent(attacker, TransformComponent.getComponentType());
        TransformComponent victimTransform = commandBuffer.getComponent(victim, TransformComponent.getComponentType());
        if (attackerTransform == null || victimTransform == null) return;
        Vector3d attackerPos = new Vector3d(attackerTransform.getPosition());
        Vector3d victimPos = new Vector3d(victimTransform.getPosition());
        float range = Math.max(attackerWindow.maxClashRange, victimWindow.maxClashRange);
        double distanceSq = attackerPos.distanceSquared(victimPos);
        if (distanceSq > (double) range * range)
        {
            reject(commandBuffer, attacker, victim, String.format(
                "too far apart (%.2f > max %.2f)", Math.sqrt(distanceSq), range));
            return;
        }

        resolve(store, commandBuffer, damage, tick,
            attacker, attackerWindow, attackerPos, attackerAlignment,
            victim, victimWindow, victimPos, victimAlignment);
    }

    private static void resolve(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Damage damage,
                                long tick, Ref<EntityStore> attacker, StrikeWindow attackerWindow, Vector3d attackerPos,
                                float attackerAlignment,
                                Ref<EntityStore> victim, StrikeWindow victimWindow, Vector3d victimPos,
                                float victimAlignment)
    {
        damage.getMetaObject(RESOLVED);

        // Each side's score is weighted by how squarely THEY met the exchange. Applied here rather
        // than baked at open, because where the other fighter would be standing is not knowable when
        // the swing starts — which is exactly what makes footwork a skill and not a stat.
        double attackerScore = Math.max(attackerWindow.score
            * Facing.offAxisFactor(attackerAlignment, attackerWindow.offAxisPenalty, attackerWindow.offAxisFloor), EPSILON);
        double victimScore = Math.max(victimWindow.score
            * Facing.offAxisFactor(victimAlignment, victimWindow.offAxisPenalty, victimWindow.offAxisFloor), EPSILON);
        boolean attackerStronger = attackerScore >= victimScore;
        StrikeWindow strong = attackerStronger ? attackerWindow : victimWindow;
        double ratio = Math.max(attackerScore, victimScore) / Math.min(attackerScore, victimScore);
        boolean sameClass = attackerWindow.weightTier == victimWindow.weightTier
            && attackerWindow.kindTier == victimWindow.kindTier;
        double threshold = sameClass ? strong.sameClassDominateRatio : strong.cancelBand;

        // Verdicts land on the LIVE components (not via commands) so a second damage event this
        // same tick already sees the stamp.
        attackerWindow.resolvedOpponent = victim;
        victimWindow.resolvedOpponent = attacker;
        attackerWindow.resolvedTick = tick;
        victimWindow.resolvedTick = tick;
        attackerWindow.opponentScore = victimScore;
        victimWindow.opponentScore = attackerScore;
        attackerWindow.resolvedRatio = ratio;
        victimWindow.resolvedRatio = ratio;

        Vector3d mid = new Vector3d(attackerPos).add(victimPos).mul(0.5).add(0.0, 1.4, 0.0);

        if (ratio < threshold)
        {
            attackerWindow.verdict = StrikeWindow.VERDICT_CANCELLED;
            victimWindow.verdict = StrikeWindow.VERDICT_CANCELLED;
            DamageTrace.multiply(damage, "Melee clash cancel", 0.0f);

            shove(store, commandBuffer, attacker, attackerPos, victimPos, strong.cancelKnockback, strong.knockUp);
            shove(store, commandBuffer, victim, victimPos, attackerPos, strong.cancelKnockback, strong.knockUp);
            feedback(commandBuffer, mid, strong.clashSound, strong.clashParticle);

            publish(store, commandBuffer, attacker, tick, attackerScore, victimScore, ratio);
            publish(store, commandBuffer, victim, tick, victimScore, attackerScore, ratio);
            signal(commandBuffer, attacker, victim, signalId(attackerWindow.cancelSignal, SIGNAL_CANCEL), attackerScore, victimScore, ratio);
            signal(commandBuffer, victim, attacker, signalId(victimWindow.cancelSignal, SIGNAL_CANCEL), victimScore, attackerScore, ratio);

            trace(store, commandBuffer, attacker, victim, String.format(
                "melee clash CANCEL %.1f vs %.1f (x%.2f %s, needs x%.2f)",
                attackerScore, victimScore, ratio, sameClass ? "same-class" : "cross-class", threshold));
            return;
        }

        Ref<EntityStore> winner = attackerStronger ? attacker : victim;
        Ref<EntityStore> loser = attackerStronger ? victim : attacker;
        StrikeWindow winnerWindow = attackerStronger ? attackerWindow : victimWindow;
        StrikeWindow loserWindow = attackerStronger ? victimWindow : attackerWindow;
        winnerWindow.verdict = StrikeWindow.VERDICT_WON;
        loserWindow.verdict = StrikeWindow.VERDICT_LOST;

        // This very event is either the winning hit (pass untouched) or the losing one (negate).
        if (!attackerStronger) DamageTrace.multiply(damage, "Melee clash lost", 0.0f);

        stagger(store, commandBuffer, loser, loserWindow, tick);
        shove(store, commandBuffer, loser,
            attackerStronger ? victimPos : attackerPos,
            attackerStronger ? attackerPos : victimPos,
            winnerWindow.loserKnockback, winnerWindow.knockUp);
        feedback(commandBuffer, mid, winnerWindow.clashSound, winnerWindow.clashParticle);

        double winnerScore = Math.max(attackerScore, victimScore);
        double loserScore = Math.min(attackerScore, victimScore);
        publish(store, commandBuffer, winner, tick, winnerScore, loserScore, ratio);
        publish(store, commandBuffer, loser, tick, loserScore, winnerScore, ratio);
        signal(commandBuffer, winner, loser, signalId(winnerWindow.winSignal, SIGNAL_WIN), winnerScore, loserScore, ratio);
        signal(commandBuffer, loser, winner, signalId(loserWindow.loseSignal, SIGNAL_LOSE), loserScore, winnerScore, ratio);

        trace(store, commandBuffer, winner, loser, String.format(
            "melee clash WIN %.1f vs %.1f (x%.2f %s) - loser staggered %.2fs",
            winnerScore, loserScore, ratio, sameClass ? "same-class" : "cross-class", loserWindow.staggerSeconds));
    }

    /** Interrupts the loser's swing and locks their dispatching ability's moves out. */
    private static void stagger(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> loser, StrikeWindow window, long tick)
    {
        if (window.castEntryId >= 0)
            CastOps.endById(store, commandBuffer, loser, window.castEntryId, RunnerOps.END_INTERRUPT);

        if (window.staggerSeconds <= 0.0f || window.abilitySlot < 0) return;
        String abilityId = AbilityBooks.abilityId(commandBuffer, loser, window.abilitySlot);
        if (abilityId == null || abilityId.isEmpty()) return;
        int tps = store.getExternalData().getWorld().getTps();
        long staggerTicks = Math.round((double) window.staggerSeconds * tps);
        if (staggerTicks <= 0) return;

        // The dispatching ability is resolved HERE rather than trusted from the window: the window
        // may have been opened from inside a bundle, where ctx.program is the strike's own program
        // (a card, with no moves) while ctx.slot still addresses the combo that owns them.
        int moves = moveCount(commandBuffer, loser, abilityId, window);
        if (moves > 0)
        {
            // A combo: lock every stage of both strings, so neither light nor heavy can continue.
            for (int move = 0; move < moves; move++)
                AbilityBooks.triggerMoveCooldown(commandBuffer, loser, abilityId, move, moves, tick, staggerTicks, 1, 0);
        }
        else
        {
            // A moveless strike ability — an NPC casting a card directly. Cool the ability itself.
            AbilityBooks.triggerCooldown(commandBuffer, loser, abilityId, tick, staggerTicks, 1, tps, 0);
        }
    }

    /** Move count of the ability in the window's slot, falling back to what the window captured. */
    private static int moveCount(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> loser,
                                 String abilityId, StrikeWindow window)
    {
        AbilityProgram program = AbilityDefinitions.programFor(commandBuffer, loser, abilityId);
        if (program != null && program.moves != null) return program.moves.length;
        return window.moveCount;
    }

    /** Horizontal shove away from {@code from}, with the window's vertical lift. */
    private static void shove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> target, Vector3d targetPos, Vector3d from,
                              float strength, float up)
    {
        if (strength <= 0.0f && up <= 0.0f) return;
        double dx = targetPos.x - from.x;
        double dz = targetPos.z - from.z;
        double length = Math.sqrt(dx * dx + dz * dz);
        Vector3d velocity;
        if (length < 1.0e-6) velocity = new Vector3d(0.0, up, 0.0);
        else velocity = new Vector3d(dx / length * strength, up, dz / length * strength);
        Kinematics.knockback(store, commandBuffer, target, velocity, ChangeVelocityType.Add);
    }

    /** One burst of feedback at the clash midpoint (the fists-meeting flash). */
    private static void feedback(CommandBuffer<EntityStore> commandBuffer, Vector3d mid, String sound, String particle)
    {
        if (!sound.isEmpty())
        {
            int index = SoundEvent.getAssetMap().getIndexOrDefault(sound, Integer.MIN_VALUE);
            if (index != Integer.MIN_VALUE)
            {
                SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, mid.x, mid.y, mid.z,
                    1.0f, 1.0f, commandBuffer);
            }
        }

        if (!particle.isEmpty())
            Vfx.spawnWorld(commandBuffer, null, new Vector3d(mid), particle, 0f, 0f, 0f, 1.0f, null, 0f,
                ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
    }

    /** Mirrors the ProjectileClashSystem publish: contest numbers land in AbilityData for @Param reads. */
    private static void publish(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> entity, long tick, double score, double opponentScore, double ratio)
    {
        if (entity == null || !entity.isValid()) return;
        AbilityData data = PendingComponents.ensure(store, commandBuffer, entity, AbilityData.getComponentType());
        data.setNumber(KEY_SCORE, score);
        data.setNumber(KEY_OPPONENT_SCORE, opponentScore);
        data.setNumber(KEY_RATIO, Double.isFinite(ratio) ? ratio : 0.0);
    }

    /**
     * Fires {@code id} at {@code target} with the OPPONENT seeded as the reacting cast's target
     * (the {@link GuardSystem} convention) — counters, roars and reward moves are authored as
     * {@code OnSignal} moves, never hardcoded here.
     */
    private static void signal(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> target,
                               Ref<EntityStore> opponent, String id, double score, double opponentScore, double ratio)
    {
        if (id.isEmpty() || target == null || !target.isValid()) return;
        Map<String, Double> data = Map.of(
            "MeleeClashScore", score,
            "MeleeClashOpponentScore", opponentScore,
            "MeleeClashRatio", Double.isFinite(ratio) ? ratio : 0.0);
        commandBuffer.invoke(target, new AbilitySignalEvent(id, data, opponent, null));
    }

    private static String signalId(String authored, String fallback) {
        return authored == null || authored.isEmpty() ? fallback : authored;
    }

    private static void trace(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> a, Ref<EntityStore> b, String text)
    {
        String line = name(commandBuffer, a) + " vs " + name(commandBuffer, b) + ": " + text;
        logger.at(java.util.logging.Level.INFO).log("[clash] " + line);
        if (AbilityDebug.enabled()) announce(commandBuffer, a, b, line);
    }

    /**
     * Why a hit did NOT clash. Debug-only on both the log and the chat side — these fire on
     * ordinary hits (every unclashed swing walks at least one of these gates), so they would
     * drown the server log if they were unconditional. {@code /aaf debug} turns them on.
     */
    private static void reject(CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> attacker, Ref<EntityStore> victim, String reason)
    {
        if (!AbilityDebug.enabled()) return;
        String line = "no clash - " + name(commandBuffer, attacker) + " -> "
            + name(commandBuffer, victim) + ": " + reason;
        logger.at(java.util.logging.Level.INFO).log("[clash] " + line);
        announce(commandBuffer, attacker, victim, line);
    }

    /** Compact window summary for a rejection line: why this window failed {@link StrikeWindow#isOpen}. */
    private static String windowState(StrikeWindow window, long tick)
    {
        if (window.removalQueued) return "removal already queued";
        if (tick > window.expireTick)
            return String.format("expired %d ticks ago", tick - window.expireTick);
        if (window.resolvedOpponent != null)
            return String.format("already resolved on tick %d as %s",
                window.resolvedTick, verdictName(window.verdict));
        return String.format("open, %d ticks left", window.expireTick - tick);
    }

    private static String verdictName(byte verdict)
    {
        switch (verdict)
        {
            case StrikeWindow.VERDICT_WON: return "WON";
            case StrikeWindow.VERDICT_LOST: return "LOST";
            case StrikeWindow.VERDICT_CANCELLED: return "CANCELLED";
            default: return "NONE";
        }
    }

    /** Best available label for a fighter — player name, else NPC display name, else the raw id. */
    static String name(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return "?";
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) return player.getUsername();
        DisplayNameComponent display = commandBuffer.getComponent(entity, DisplayNameComponent.getComponentType());
        if (display != null && display.getDisplayName() != null)
        {
            String text = display.getDisplayName().getAnsiMessage();
            if (text != null && !text.isEmpty()) return text + "#" + entity.getIndex();
        }
        return "entity#" + entity.getIndex();
    }

    /**
     * One debug line to both fighters. A player fighter gets it directly; an NPC has no chat, so
     * the line goes to every player who can SEE the NPC instead — otherwise NPC brawls (which is
     * most of the fighting) would only ever surface in the server log. Spectators are told once:
     * the fighters themselves are skipped in the viewer sweep because they were messaged directly.
     */
    static void announce(CommandBuffer<EntityStore> commandBuffer,
                         Ref<EntityStore> a, Ref<EntityStore> b, String text)
    {
        Message message = Message.raw("[aaf] " + text);
        PlayerRef playerA = playerOf(commandBuffer, a);
        PlayerRef playerB = playerOf(commandBuffer, b);
        if (playerA != null) playerA.sendMessage(message);
        if (playerB != null) playerB.sendMessage(message);

        // The two are within clash range of each other, so one NPC's viewers cover the exchange.
        Ref<EntityStore> npc = playerA == null && a != null && a.isValid() ? a
            : (playerB == null && b != null && b.isValid() ? b : null);
        if (npc == null) return;

        PlayerUtil.forEachPlayerThatCanSeeEntity(npc, (playerEntity, playerRef, accessor) ->
        {
            if (AbilityContext.sameEntity(playerEntity, a) || AbilityContext.sameEntity(playerEntity, b)) return;
            playerRef.sendMessage(message);
        }, commandBuffer);
    }

    @Nullable
    private static PlayerRef playerOf(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return null;
        return commandBuffer.getComponent(entity, PlayerRef.getComponentType());
    }
}
