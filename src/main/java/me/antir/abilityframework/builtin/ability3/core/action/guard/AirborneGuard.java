package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;

/**
 * Guards on the caster being airborne — no solid block in the two block-layers directly
 * under their feet (the engine surfaces no on-ground flag server-side, so this samples the
 * world instead; standing on a slab/short block still reads grounded via the second layer).
 * Branch aerial variants: {@code {"Type": "If", "If": {"Type": "Airborne"}, "Then": [...],
 * "Else": [...]}}. For dispatch steering use {@code "Variants": ["Airborne"]} instead.
 *
 * <p>An unloaded chunk under the caster reads as grounded (the safe default). Invert with
 * {@code {"Type": "Airborne", "Grounded": true}} to require standing on the ground.
 */
public class AirborneGuard implements Action
{
    public static final BuilderCodec<AirborneGuard> CODEC = BuilderCodec.builder(AirborneGuard.class, AirborneGuard::new)
        .append(new KeyedCodec<>("Grounded", Codec.BOOLEAN), (c, v) -> c.grounded = v != null && v, c -> c.grounded)
        .documentation("Flip the test: true = passes while ON the ground instead.").add()
        .build();

    private boolean grounded;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (transform == null)
        {
            if (!grounded) ctx.fail(FailReason.GUARD, "Airborne");
            return;
        }

        Vector3d position = transform.getPosition();
        int x = (int) Math.floor(position.x);
        int z = (int) Math.floor(position.z);
        // Feet sit ON the block boundary; sample just below, two layers deep so slabs and
        // fractional stand-heights still count as ground.
        int feetY = (int) Math.floor(position.y - 0.001);

        BlockOps blocks = new BlockOps(ctx.store.getExternalData().getWorld());
        int air = BlockOps.airBlockId();
        boolean airborne = true;
        for (int y = feetY; y >= feetY - 1; y--)
        {
            int id = blocks.blockId(x, y, z);
            if (id == Integer.MIN_VALUE || (id != air && id != 0))
            {
                airborne = false; // solid underfoot (or unloaded — the safe default)
                break;
            }
        }
        if (grounded == airborne) ctx.fail(FailReason.GUARD, "Airborne");
    }
}
