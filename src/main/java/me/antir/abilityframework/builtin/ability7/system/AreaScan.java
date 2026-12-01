package me.antir.abilityframework.builtin.ability7.system;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** The Area part: who is inside now vs last check; OnEnter / OnLeave run with those as targets. */
final class AreaScan
{
    private static final ThreadLocal<Vector3d> CENTER = ThreadLocal.withInitial(Vector3d::new);
    private static final ThreadLocal<Vector3d> AT = ThreadLocal.withInitial(Vector3d::new);
    private static final ThreadLocal<List<Ref<EntityStore>>> INSIDE = ThreadLocal.withInitial(ArrayList::new);

    private AreaScan() {}

    static void scan(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, Owned o, OwnedParts.Area area)
    {
        CompiledEntity def = o.def;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().entityFrame(store, commandBuffer, self, o);
        try
        {
            Vector3d c = CENTER.get();
            if (!ctx.position(self, c)) return;
            float r = def.areaRadius.eval(ctx);
            List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
            store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType()).getSpatialStructure().collect(c, r, found);

            List<Ref<EntityStore>> inside = INSIDE.get();
            inside.clear();
            Vector3d at = AT.get();
            double r2 = (double) r * r;
            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> ref = found.get(i);
                if (ref == null || !ref.isValid() || OwnedRoster.same(ref, self) || !ctx.position(ref, at)) continue;
                if (at.distanceSquared(c) > r2) continue;
                if (def.areaFilter != null)
                {
                    ctx.target = ref;
                    boolean keep = def.areaFilter.test(ctx);
                    ctx.target = null;
                    if (!keep) continue;
                }
                inside.add(ref);
            }

            // Leave: was inside, is not now.
            ctx.clearTargets();
            for (int i = area.count - 1; i >= 0; i--)
            {
                Ref<EntityStore> was = area.inside[i];
                boolean still = false;
                for (Ref<EntityStore> now : inside) still |= OwnedRoster.same(now, was);
                if (still) continue;
                ctx.addTarget(was);
                area.removeAt(i);
            }
            if (ctx.targetCount() > 0 && !def.areaLeave.isEmpty()) runWithTargets(def.areaLeave, ctx);

            // Enter: is inside now, was not.
            ctx.clearTargets();
            for (Ref<EntityStore> now : inside)
            {
                if (area.contains(now)) continue;
                area.add(now);
                ctx.addTarget(now);
            }
            if (ctx.targetCount() > 0 && !def.areaEnter.isEmpty()) runWithTargets(def.areaEnter, ctx);
            inside.clear();
        }
        finally
        {
            world.release(ctx);
        }
    }

    /**
     * Enter/leave hooks start with the entered (or left) entities already selected; a block that
     * selects again replaces them like anywhere else.
     */
    private static void runWithTargets(me.antir.abilityframework.builtin.ability7.runtime.Hook hook, EffectContext ctx) {
        hook.runPreselected(ctx);
    }
}
