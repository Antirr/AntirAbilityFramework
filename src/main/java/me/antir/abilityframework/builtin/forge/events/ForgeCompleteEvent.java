package me.antir.abilityframework.builtin.forge.events;

import com.hypixel.hytale.component.system.EcsEvent;
import org.joml.Vector3i;

/**
 * Fired once on the player whose strike finishes a forge piece, after that strike's
 * {@link ForgeStrikeEvent}. Collect-time yield overrides belong on the richer
 * {@code ForgeCollectResolver} seam, not here — this event is for progression/feedback
 * (XP on completion, sounds, quests).
 *
 * <p>Values are copied at strike time — with auto-deliver the station slot is already
 * removed when deferred listeners run.
 */
public class ForgeCompleteEvent extends EcsEvent
{
    public final String recipe;
    public final Vector3i anvilPos;
    /** The item id that was seated (shown while unfinished). */
    public final String rawItemId;
    /** The item this piece forges into (empty ⇒ recipe default). */
    public final String finalItemId;
    /** Total strikes the finished piece took. */
    public final int totalHits;
    /** Quality-tier rank carried by the piece (host-defined; 0 = none). */
    public final int quality;

    public ForgeCompleteEvent(String recipe, Vector3i anvilPos, String rawItemId, String finalItemId,
                              int totalHits, int quality)
    {
        this.recipe = recipe;
        this.anvilPos = anvilPos;
        this.rawItemId = rawItemId;
        this.finalItemId = finalItemId;
        this.totalHits = totalHits;
        this.quality = quality;
    }
}
