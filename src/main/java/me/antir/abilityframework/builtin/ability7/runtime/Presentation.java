package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;

import javax.annotation.Nullable;

/**
 * What a cast shows on its own: the charge, hold, stage, activation and fizzle animations, and the
 * stage announcements. Played by the server (not baked into the generated chain), so they work with
 * the single-bar shell and can name an item animation set.
 */
public final class Presentation
{
    private Presentation() {}

    /** Plays a clip on the Action slot, emptying the slot first so a repeat of the showing clip restarts. */
    public static void play(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nullable CompiledMove.Anim anim)
    {
        if (anim == null || ref == null || !ref.isValid()) return;
        AnimationUtils.stopAnimation(ref, AnimationSlot.Action, true, access);
        if (anim.set() != null) AnimationUtils.playAnimation(ref, AnimationSlot.Action, anim.set(), anim.id(), true, access);
        else AnimationUtils.playAnimation(ref, AnimationSlot.Action, anim.id(), true, access);
    }

    public static void stop(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref != null && ref.isValid()) AnimationUtils.stopAnimation(ref, AnimationSlot.Action, true, access);
    }

    /** A text that starts with {@code server.} is a translation key; anything else is shown as written. */
    public static Message text(String text) {
        return text.startsWith("server.") ? Message.translation(text) : Message.raw(text);
    }

    /** A line in a player's chat; nothing for anyone else. */
    public static void chat(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String text)
    {
        if (ref == null || !ref.isValid()) return;
        PlayerRef player = access.getComponent(ref, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(text(text));
    }

    /** A chat line headed by an ability's name: {@code "Reverse Technique: Healing (On)"}; {@code detail} may be null. */
    public static void chat(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nullable String abilityId, String text, @Nullable String detail)
    {
        if (ref == null || !ref.isValid()) return;
        PlayerRef player = access.getComponent(ref, PlayerRef.getComponentType());
        if (player == null) return;
        A7AbilityAsset asset = abilityId != null ? A7AbilityAsset.getAssetMap().getAsset(abilityId) : null;
        Message line = asset != null ? Message.translation(asset.nameKey()).insert(Message.raw(": ")).insert(text(text)) : text(text);
        if (detail != null) line = line.insert(Message.raw(" (")).insert(text(detail)).insert(Message.raw(")"));
        player.sendMessage(line);
    }

    /** A notification on a player's screen; nothing for anyone else. */
    public static void notify(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String headline, @Nullable String detail) {
        notify(access, ref, headline, detail, NotificationStyle.Default);
    }

    /** @param style how the toast is coloured (Success, Warning, Danger, ...) */
    public static void notify(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String headline, @Nullable String detail, NotificationStyle style)
    {
        if (ref == null || !ref.isValid()) return;
        PlayerRef player = access.getComponent(ref, PlayerRef.getComponentType());
        if (player == null) return;
        NotificationUtil.sendNotification(player.getPacketHandler(), text(headline), detail != null ? text(detail) : null, null, null, style);
    }
}
