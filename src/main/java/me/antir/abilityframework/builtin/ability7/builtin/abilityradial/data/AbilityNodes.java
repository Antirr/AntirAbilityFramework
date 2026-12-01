package me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data;

import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.api.Ability7Api;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialNodes;
import me.antir.abilityframework.builtin.radial.RadialSlice;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Builds radial slices for ability7 abilities: caption, icon and description from the asset, the
 * cooldown sweep from the instance's ready ticks and pools, and the blocked wash from
 * {@link Casts#canCast}. Also the cast frame a wheel reads formulas in, and the press a pick makes.
 *
 * <p>A slice stands for one MOVE: the one {@link #pick} chooses for the wheel's key, re-chosen per
 * frame so a {@code When} that flips while the wheel is up moves the slice with it.
 */
public final class AbilityNodes
{
    private AbilityNodes() {}

    // ======================== SLICES ========================
    /** A slice whose pick presses the ability's move for {@code key} ({@link #pick}), server-driven. */
    @Nonnull
    public static RadialNode cast(@Nonnull RadialContext ctx, @Nonnull String abilityId, @Nullable InteractionType key) {
        return ability(ctx, abilityId, key, c -> press(c, abilityId, key)).build();
    }

    /**
     * A slice for an ability, unbuilt so a wheel can give it its own pick. Name, icon and description
     * are read once in the opener's language; level, cooldown and affordability per frame.
     *
     * @param key the key whose move the cooldown and wash are read for; null = {@link #pick}'s default
     */
    @Nonnull
    public static RadialNodes.Builder ability(@Nonnull RadialContext ctx, @Nonnull String abilityId, @Nullable InteractionType key,
                                              @Nonnull Consumer<RadialContext> onSelect)
    {
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(abilityId);
        String name = asset != null ? text(ctx, asset.nameKey(), abilityId) : abilityId;
        String icon = asset != null ? asset.icon() : null;
        return RadialNodes.leaf(abilityId)
            .label(name)
            .icon(icon != null ? icon : "")
            .description(asset != null ? text(ctx, asset.descriptionKey(), "") : "")
            .live((c, out) -> resolve(c, out, abilityId, name, key))
            .onSelect(onSelect);
    }

    /** Per frame: level on the caption, the picked move's cooldown, and whether a press would be refused. */
    private static void resolve(RadialContext ctx, RadialSlice.Builder out, String abilityId, String name, @Nullable InteractionType key)
    {
        if (!ctx.isValid()) return;
        AbilitySet set = ctx.store().getComponent(ctx.ref(), Ability7.abilitySetType());
        CastState cast = ctx.store().getComponent(ctx.ref(), Ability7.castStateType());
        int slot = set != null ? set.slotOf(abilityId) : -1;
        if (slot < 0)
        {
            out.affordable(false);
            return;
        }
        AbilitySet.Instance inst = set.get(slot);
        if (inst.level > 1) out.label(name + " (" + inst.level + ")");
        // Mid-rebake: leave the slice as it was rather than flash it blocked for a frame.
        if (!inst.isReady()) return;

        inFrame(ctx, set, slot, frame ->
        {
            int m = pick(frame, inst, key);
            if (m < 0)
            {
                out.affordable(false);
                return;
            }
            cooldown(frame, out, inst, inst.resolved.moves[m]);
            Casts.Refusal r = Casts.canCast(ctx.store(), ctx.store(), ctx.ref(), set, cast, slot, m);
            // A cooldown does not darken the slice; its sweep and countdown already say so.
            out.affordable(r == Casts.Refusal.NONE || r == Casts.Refusal.COOLDOWN);
        });
    }

    /**
     * The sweep and countdown for a move: its ready tick, or for a pool the next charge's return. A
     * pool with charges left sweeps without a badge. The fraction is of the authored cooldown, so a
     * lock longer than it (a {@code Cooldown} op on Others) shows full.
     */
    private static void cooldown(EffectContext frame, RadialSlice.Builder out, AbilitySet.Instance inst, CompiledMove move)
    {
        int m = move.index;
        if (m >= inst.readyTick.length) return;
        boolean pool = move.charges > 0;
        long until = pool ? inst.poolNextTick[m] : inst.readyTick[m];
        if (until <= frame.now) return;

        frame.move = move;
        float total = move.cooldown.eval(frame) * frame.tps;
        float left = until - frame.now;
        boolean blocking = !pool || inst.poolCharges[m] <= 0;
        out.cooldown(total > 0f ? Math.min(1f, left / total) : 1f, blocking ? String.format("%.1f", left / frame.tps) : "");
    }

    // ======================== MOVES ========================
    /**
     * The move a pick on this slice presses: of the moves on {@code key} (every move when null), the
     * most specific enabled one whose {@code When} holds, file order breaking ties, as a key press
     * chooses. A combo follow-up counts only inside its window; a {@code Taps: 2} move never does.
     *
     * @return the move index, or -1 when none applies
     */
    public static int pick(EffectContext frame, AbilitySet.Instance inst, @Nullable InteractionType key)
    {
        CompiledAbility ab = inst.resolved;
        if (ab == null) return -1;
        int best = -1;
        for (CompiledMove m : ab.moves)
        {
            if (key != null && m.input != key) continue;
            if (m.taps > 1 || !inst.moveEnabled(m.index)) continue;
            if (best >= 0 && m.specificity() <= ab.moves[best].specificity()) continue;
            frame.move = m;
            if (m.when != null && !m.when.test(frame)) continue;
            if (m.comboAfter >= 0 && Casts.comboClosesAt(frame.store, frame.access, frame.caster, frame.set, frame.slot, m, frame.now) <= frame.now) continue;
            best = m.index;
        }
        frame.move = null;
        return best;
    }

    /**
     * Presses an ability's move for {@code key} with the server driver, as {@code /a7 cast} does. A
     * charged move is held to its top stage and released there, since no key is down to let go of.
     */
    @Nonnull
    public static Casts.Refusal press(@Nonnull RadialContext ctx, @Nonnull String abilityId, @Nullable InteractionType key)
    {
        if (!ctx.isValid()) return Casts.Refusal.NOT_READY;
        ComponentAccessor<EntityStore> access = ctx.writer();
        AbilitySet set = access.getComponent(ctx.ref(), Ability7.abilitySetType());
        CastState cast = access.getComponent(ctx.ref(), Ability7.castStateType());
        if (set == null || cast == null) return Casts.Refusal.NOT_READY;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        if (slot < 0 || !set.get(slot).isReady()) return Casts.Refusal.NOT_READY;

        int[] picked = { -1 };
        inFrame(ctx, set, slot, frame -> picked[0] = pick(frame, set.get(slot), key));
        if (picked[0] < 0) return Casts.Refusal.UNKNOWN_MOVE;
        CompiledMove move = set.get(slot).resolved.moves[picked[0]];

        Casts.Refusal r = Casts.press(ctx.store(), access, ctx.ref(), slot, move.index, CastState.DRIVER_SERVER, -1);
        CastState.Lane lane = cast.lane(move.lane);
        if (r == Casts.Refusal.NONE && move.hasCharge() && lane.phase == CastState.CHARGE)
            releaseAtTop(ctx.store().getExternalData().getWorld(), ctx.ref(), lane, move.lane, lane.castId);
        return r;
    }

    /**
     * Releases a server-driven charge once its last stage is reached, re-checking then (pushback can
     * delay a stage). Off the tick: the release runs as a world task, not inside a system.
     */
    private static void releaseAtTop(World world, Ref<EntityStore> ref, CastState.Lane lane, int laneIndex, int castId)
    {
        if (!ref.isValid() || lane.castId != castId || lane.phase != CastState.CHARGE) return;
        long now = world.getTick();
        long left = lane.nextStageTick == Long.MAX_VALUE ? 0L : Math.max(0L, lane.nextStageTick - now);
        for (int i = lane.stage + 1; i < lane.stageLen.length; i++) left += lane.stageLen[i];
        if (left <= 0L)
        {
            Ability7Api.release(ref.getStore(), ref, laneIndex);
            return;
        }
        long ms = left * 1000L / Math.max(1, world.getTps()) + 1L;
        AbilityFrameworkPlugin.get().getTaskRegistry().schedule(() -> world.execute(() -> releaseAtTop(world, ref, lane, laneIndex, castId)), ms, TimeUnit.MILLISECONDS);
    }

    // ======================== FRAMES ========================
    @FunctionalInterface
    public interface FrameWork
    {
        void run(EffectContext frame);
    }

    /**
     * Runs {@code work} in a cast frame on the ability instance in {@code slot}, with no move and no
     * lane: what a formula (a {@code When}, a mode's {@code Requires}) reads outside a cast. Writes go
     * through the context's writer.
     */
    public static void inFrame(@Nonnull RadialContext ctx, @Nonnull AbilitySet set, int slot, @Nonnull FrameWork work)
    {
        A7World world = ctx.store().getResource(Ability7.worldType());
        if (world == null) return;
        EffectContext frame = world.acquire().castFrame(ctx.store(), ctx.writer(), ctx.ref(), set, slot, null, null, -1);
        try
        {
            work.run(frame);
        }
        finally
        {
            world.release(frame);
        }
    }

    // ======================== TEXT ========================
    /**
     * A {@code server.} key in the viewer's language, any other text as written. Resolved here because
     * a slice caption is a plain string, not a {@code Message}. A key with no translation gives
     * {@code fallback}.
     */
    @Nonnull
    public static String text(@Nonnull RadialContext ctx, @Nullable String text, @Nonnull String fallback)
    {
        if (text == null || text.isEmpty()) return fallback;
        if (!text.startsWith("server.")) return text;
        I18nModule i18n = I18nModule.get();
        PlayerRef player = ctx.store().getComponent(ctx.ref(), PlayerRef.getComponentType());
        String found = i18n != null ? i18n.getMessage(player != null ? player.getLanguage() : null, text) : null;
        return found != null ? found : fallback;
    }

    /** An authored key spelling ({@code "Ability1"}) as an engine key, or null when empty or unknown. */
    @Nullable
    public static InteractionType key(@Nullable String spelling)
    {
        if (spelling == null || spelling.isEmpty()) return null;
        for (InteractionType type : InteractionType.VALUES)
        {
            if (type.name().equalsIgnoreCase(spelling)) return type;
        }
        return null;
    }
}
