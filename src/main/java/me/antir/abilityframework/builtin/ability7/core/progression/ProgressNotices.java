package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.packets.interface_.EventTitleStyle;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.runtime.Presentation;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * What a player is told when an ability gains experience, levels up or is learned. Three channels,
 * picked per event by the config's {@code Progression.Notify} and overridden per ability:
 *
 * <ul>
 *     <li><b>Toast</b>: a notification. Experience toasts are TAGGED per ability ({@code a7.xp.<id>}),
 *     so the client replaces the one already showing instead of stacking a new one, the way the
 *     builder tools' edit progress does; gains within {@code XpToastSeconds} add up on it.</li>
 *     <li><b>Title</b>: the big centred event title. Level-ups default to it.</li>
 *     <li><b>Chat</b>: a chat line. Learning defaults to it (and a title).</li>
 * </ul>
 */
public final class ProgressNotices
{
    public static final int CHAT = 1, TOAST = 2, TITLE = 4;
    /** "Use the config's channels." */
    public static final int DEFAULT = -1;

    private ProgressNotices() {}

    // ======================== CHANNELS ========================
    public static int channels(@Nullable String[] names)
    {
        if (names == null) return 0;
        int mask = 0;
        for (String n : names) mask |= channel(n);
        return mask;
    }

    private static int channel(@Nullable String name)
    {
        if (name == null) return 0;
        return switch (name)
        {
            case "Chat" -> CHAT;
            case "Toast" -> TOAST;
            case "Title" -> TITLE;
            default -> 0;
        };
    }

    /**
     * An ability's own choice: {@code true} (the config's), {@code false} / {@code "None"} (nothing),
     * {@code "Toast"}, {@code ["Chat", "Title"]} or {@code { "Chat": true, "Title": false }}.
     */
    public static int channels(@Nullable BsonValue v, Linker l)
    {
        if (v == null || v.isNull()) return DEFAULT;
        if (v.isBoolean()) return v.asBoolean().getValue() ? DEFAULT : 0;
        if (v.isString()) return named(v.asString().getValue(), l);
        if (v.isArray())
        {
            int mask = 0;
            for (BsonValue x : v.asArray()) mask |= x.isString() ? named(x.asString().getValue(), l) : 0;
            return mask;
        }
        if (v.isDocument())
        {
            int mask = 0;
            for (var e : v.asDocument().entrySet())
            {
                int c = named(e.getKey(), l);
                if (!e.getValue().isBoolean()) l.error(e.getKey() + " must be true or false");
                else if (e.getValue().asBoolean().getValue()) mask |= c;
            }
            return mask;
        }
        l.error("a notice is true, false, a channel, a list of channels or { Chat, Toast, Title }");
        return DEFAULT;
    }

    private static int named(String name, Linker l)
    {
        if (name.equals("None")) return 0;
        int c = channel(name);
        if (c == 0) l.error("unknown notice channel '" + name + "' (Chat, Toast, Title, None)");
        return c;
    }

    // ======================== EVENTS ========================
    /** Adds a gain to the ability's toast; {@link #flushXp} sends it (throttled) from the progress tick. */
    public static void queueXp(AbilitySet.Instance inst, float gained, long now, int tps)
    {
        long window = Math.round(Ability7.config().progression().xpToastSeconds() * tps);
        if (now - inst.xpToastTick > window) inst.xpToast = 0f;
        inst.xpToast += gained;
        inst.xpToastTick = now;
        inst.xpToastDue = true;
    }

    /** Sends an instance's pending experience notice, at most once per {@code XpToastInterval}. */
    public static void flushXp(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilitySet.Instance inst, long now, int tps)
    {
        if (!inst.xpToastDue) return;
        long interval = Math.round(Ability7.config().progression().xpToastInterval() * tps);
        if (now - inst.xpToastSentTick < interval) return;
        inst.xpToastDue = false;
        inst.xpToastSentTick = now;
        CompiledAbility ab = inst.resolved;
        int mask = resolve(ab != null ? ab.progression.notifyXp : DEFAULT, Ability7.config().progression().notices().experience());
        PlayerRef player = player(access, ref);
        if (mask == 0 || player == null) return;

        Message name = name(inst.id);
        Message detail;
        if (ab != null && inst.level >= ab.maxLevel)
            detail = Message.translation("server.ability7.progress.xp.detailMax").param("amount", number(inst.xpToast));
        else
        {
            float need = ab != null ? Progression.xpToNext(ab, inst, inst.level) : 0f;
            detail = Message.translation("server.ability7.progress.xp.detail").param("amount", number(inst.xpToast))
                .param("xp", number(inst.xp)).param("need", number(need)).param("level", inst.level + 1);
        }
        if ((mask & TOAST) != 0)
            NotificationUtil.sendNotification(player.getPacketHandler(), name, detail, null, null, NotificationStyle.Success, "a7.xp." + inst.id);
        if ((mask & CHAT) != 0) player.sendMessage(Message.translation("server.ability7.progress.xp.chat").param("name", name).param("detail", detail));
        if ((mask & TITLE) != 0) title(player, name, detail, EventTitleStyle.Default);
    }

    public static void levelUp(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilitySet.Instance inst, int level)
    {
        CompiledAbility ab = inst.resolved;
        int mask = resolve(ab != null ? ab.progression.notifyLevelUp : DEFAULT, Ability7.config().progression().notices().levelUp());
        PlayerRef player = player(access, ref);
        if (mask == 0 || player == null) return;
        Message name = name(inst.id);
        if ((mask & TITLE) != 0) title(player, name, Message.translation("server.ability7.progress.levelUp.title").param("level", level), EventTitleStyle.Default);
        if ((mask & TOAST) != 0)
            NotificationUtil.sendNotification(player.getPacketHandler(), name, Message.translation("server.ability7.progress.levelUp.toast").param("level", level),
                null, null, NotificationStyle.Success, "a7.xp." + inst.id);
        if ((mask & CHAT) != 0) player.sendMessage(Message.translation("server.ability7.progress.levelUp.chat").param("name", name).param("level", level));
    }

    /** @param reason a line naming why (an unlock's {@code Message}), or null */
    public static void learned(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilitySet.Instance inst, @Nullable String reason)
    {
        CompiledAbility ab = inst.resolved;
        int mask = resolve(ab != null ? ab.progression.notifyLearned : DEFAULT, Ability7.config().progression().notices().learned());
        PlayerRef player = player(access, ref);
        if (mask == 0 || player == null) return;
        Message name = name(inst.id);
        Message why = reason != null ? Presentation.text(reason) : null;
        if ((mask & CHAT) != 0)
        {
            player.sendMessage(Message.translation("server.ability7.progress.learned.chat").param("name", name));
            if (why != null) player.sendMessage(why);
        }
        if ((mask & TITLE) != 0) title(player, Message.translation("server.ability7.progress.learned.title"), name, EventTitleStyle.Major);
        if ((mask & TOAST) != 0)
            NotificationUtil.sendNotification(player.getPacketHandler(), name, why != null ? why : Message.translation("server.ability7.progress.learned.toast"),
                null, null, NotificationStyle.Success);
    }

    // ======================== SHARED ========================
    private static int resolve(int own, int fallback) {
        return own == DEFAULT ? fallback : own;
    }

    @Nullable
    private static PlayerRef player(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref) {
        return ref != null && ref.isValid() ? access.getComponent(ref, PlayerRef.getComponentType()) : null;
    }

    public static Message name(String abilityId)
    {
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(abilityId);
        return asset != null ? Message.translation(asset.nameKey()) : Message.raw(abilityId);
    }

    private static void title(PlayerRef player, Message primary, Message secondary, EventTitleStyle style)
    {
        float seconds = Ability7.config().progression().titleSeconds();
        EventTitleUtil.showEventTitleToPlayer(player, primary, secondary, style, null, seconds, EventTitleUtil.getDefaultFadeInDuration(style), 1f);
    }

    /** Whole numbers without a decimal, the rest with one. */
    static String number(float v)
    {
        float r = Math.round(v * 10f) / 10f;
        return r == Math.rint(r) ? Integer.toString((int) r) : Float.toString(r);
    }
}
