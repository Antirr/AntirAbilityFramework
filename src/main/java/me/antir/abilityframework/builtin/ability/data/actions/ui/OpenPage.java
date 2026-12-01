package me.antir.abilityframework.builtin.ability.data.actions.ui;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.util.PageUtil;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts a custom UI page in front of a player, or takes one away.
 *
 * <pre>
 * { "OpenPage": "Techniques" }
 * { "OpenPage": { "Page": "SkillTree", "Target": "Caster" } }
 * { "OpenPage": { "Page": "Wardrobe", "Replace": true } }
 * { "ClosePage": true }
 * { "ClosePage": { "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>The name resolves at compile against {@link AbilityVocabulary#page} (registered through
 *     {@code AbilityModule.registerPage}, which also fills the engine's table); unknown names are
 *     load errors.</li>
 * <li>Not routed through the engine's page suppliers: they expect an {@code InteractionContext}
 *     whose command buffer only the engine's {@code InteractionManager} can set. A page that needs
 *     interaction facts (target block, swung item) should use {@code RunInteraction} at an
 *     {@code OpenCustomUIInteraction} asset.</li>
 * <li>A page already up is left alone unless {@code "Replace": true} (the engine's own rule).</li>
 * <li>Non-players are silently skipped.</li>
 * </ul>
 */
public final class OpenPage implements IAction
{
    /** Null for {@code ClosePage}. */
    @Nullable
    private final AbilityVocabulary.PageOpener opener;

    private final boolean replace;

    private final Subject subject;

    public OpenPage(@Nullable AbilityVocabulary.PageOpener opener, boolean replace, Subject subject)
    {
        this.opener = opener;
        this.replace = replace;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Page", "");
        if (name == null || name.isEmpty())
        {
            out.error("Page", "names the page to open");
            return;
        }

        AbilityVocabulary.PageOpener opener = AbilityVocabulary.page(name);
        if (opener == null)
        {
            out.error("Page", "'" + name + "' is not an openable page; openable are "
                + String.join(", ", AbilityVocabulary.pageNames()));
            return;
        }

        out.emit(new OpenPage(opener, Bson.bool(config, "Replace", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    public static void compileClose(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        out.emit(new OpenPage(null, false, Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        Player player = ctx.getComponent(target, Player.getComponentType());
        PlayerRef playerRef = ctx.getComponent(target, PlayerRef.getComponentType());
        if (player == null || playerRef == null) return;

        // Pages want the committed Store, not the buffer.
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        Store<EntityStore> store = commandBuffer != null ? commandBuffer.getStore() : target.getStore();
        if (store == null) return;

        PageManager pages = player.getPageManager();
        if (this.opener == null)
        {
            // Through PageUtil, never setPage alone: that waits on an ack the client never sends, and
            // the player's clicks stop being delivered for the rest of the session.
            if (!PageUtil.closeCustomPage(pages, target, store)) return;
            ctx.worked = true;
            return;
        }

        if (!this.replace && pages.getCustomPage() != null) return;

        CustomUIPage page = this.opener.create(target, ctx.getStore(), playerRef);
        if (page == null) return;

        pages.openCustomPage(target, store, page);
        ctx.worked = true;
    }
}
