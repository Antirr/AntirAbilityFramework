package me.antir.abilityframework.builtin.forge.events;

import com.hypixel.hytale.component.system.EcsEvent;
import org.joml.Vector3i;

/**
 * Fired on the striking player for every hammer strike that lands on a seated forge piece
 * (including the finishing strike, which additionally fires {@link ForgeCompleteEvent}).
 * This is the forge's progression seam — hosts grant XP / play feedback by listening here;
 * the forge itself never touches the ability layer.
 *
 * <p>Values are copied at strike time: by the time deferred listeners run, the station slot
 * may already be gone (auto-deliver removes it on the finishing strike).
 */
public class ForgeStrikeEvent extends EcsEvent
{
    public final String recipe;
    public final Vector3i anvilPos;
    /** The item id that was seated (shown while unfinished). */
    public final String rawItemId;
    /** The item this piece forges into (empty ⇒ recipe default). */
    public final String finalItemId;
    /** The strike index just applied (1-based). */
    public final int hit;
    /** Total strikes this piece takes (hammer tier, or pinned by the seated piece). */
    public final int total;
    /** Quality-tier rank carried by the piece (host-defined; 0 = none). */
    public final int quality;

    public ForgeStrikeEvent(String recipe, Vector3i anvilPos, String rawItemId, String finalItemId,
                            int hit, int total, int quality)
    {
        this.recipe = recipe;
        this.anvilPos = anvilPos;
        this.rawItemId = rawItemId;
        this.finalItemId = finalItemId;
        this.hit = hit;
        this.total = total;
        this.quality = quality;
    }
}
