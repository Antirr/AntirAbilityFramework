package me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Chooser;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialRegistry;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.logging.Level;

/**
 * Opens a wheel registered in {@link RadialRegistry} from inside an ability.
 *
 * <pre>{ "Type": "OpenRadial", "Radial": "BarrierVows" }
 * { "Type": "OpenRadial", "Radial": "BarrierVows", "Arg": "Blade_Shrine", "Title": "Shrine Vows" }</pre>
 */
public class OpenRadialAction implements Chooser
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<OpenRadialAction> CODEC = BuilderCodec
        .builder(OpenRadialAction.class, OpenRadialAction::new)
        .append(new KeyedCodec<>("Radial", Codec.STRING), (a, v) -> a.radial = v, a -> a.radial)
        .documentation("Name the radial was registered under in RadialRegistry.")
        .add()
        .append(new KeyedCodec<>("Title", Codec.STRING), (a, v) -> a.title = v, a -> a.title)
        .documentation("Wheel title; defaults to whatever the source names it.")
        .add()
        .append(new KeyedCodec<>("Arg", Codec.STRING), (a, v) -> a.arg = v, a -> a.arg)
        .documentation("The source's one parameter, for a wheel that serves more than one subject. "
            + "Omit to let the source derive it from the casting ability.")
        .add()
        .append(new KeyedCodec<>("Input", Codec.STRING), (a, v) -> a.input = v, a -> a.input)
        .documentation("The button a pick on this wheel presses, for a wheel whose slices press a "
            + "loadout slot rather than casting an ability outright. Omit for a wheel that only casts.")
        .add()
        .build();

    private String radial = "";
    private String title = "";
    private String arg = "";
    /**
     * Authored rather than read off the cast: the opening cast is over by pick time, and the opening
     * key (e.g. crouch-Secondary) need not be the key the picks should press.
     */
    private String input = "";

    /**
     * Only checks the name is present: radials of a consuming mod may register after this compiles,
     * so an unknown name is reported at open time.
     */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        OpenRadialAction action = CODEC.decode(body, ExtraInfo.THREAD_LOCAL.get());
        if (action == null) return;

        if (action.radial.isEmpty())
        {
            out.error("Radial", "OpenRadial needs a \"Radial\" name");
            return;
        }
        out.emit(action);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!ctx.getCasterRef().isValid()) return;

        if (!RadialRegistry.exists(radial))
        {
            LOGGER.at(Level.WARNING).log("no radial registered as '%s' (have: %s)", radial, RadialRegistry.ids());
            return;
        }

        // The committed Store, not the cast's accessor (a CommandBuffer in a tick): the radial only reads.
        RadialContext radialContext = new RadialContext(ctx.getCasterRef(), ctx.getCasterRef().getStore());
        RadialRegistry.open(radialContext, radial, subject(ctx), title, input);
    }

    /** The authored {@code "Arg"}, else the casting ability's id. */
    private String subject(AbilityContext ctx)
    {
        if (!arg.isEmpty()) return arg;
        return ctx.program() != null ? ctx.program().id() : "";
    }
}
