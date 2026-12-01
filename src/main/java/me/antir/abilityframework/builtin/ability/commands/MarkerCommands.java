package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractTargetEntityCommand;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.ITimedMarker;
import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDef;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.components.PendingAttach;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The marker half of {@code /ability}: mark, unmark, and list marks, through the same paths an
 * ability uses. Targets come from {@link AbstractTargetEntityCommand} (default: what the caller is
 * looking at).
 *
 * <ul>
 * <li>Java components (registered markers and other authorable components), by class simple name.
 *     Accept {@code --body} and, for an {@link ITimedMarker}, {@code --seconds}.</li>
 * <li>Dynamic marks (JSON under {@code Ability/Markers}), by file id, via {@link Marks#apply}.
 *     Accept {@code --seconds} and {@code --uses}.</li>
 * <li>A name is looked up in that order, and the reply says which kind matched.</li>
 * </ul>
 */
public final class MarkerCommands
{
    private MarkerCommands() {}

    /** Evaluated at suggest time, so a reload shows up. */
    static SuggestArgType markerNames()
    {
        return new SuggestArgType("marker", "<marker>", () ->
        {
            List<String> names = new ArrayList<>(AbilityVocabulary.componentNames());
            names.addAll(MarkerDefs.names());
            return names;
        });
    }

    public static final class MarkCommand extends AbstractTargetEntityCommand
    {
        private final RequiredArg<String> markerArg = this.withRequiredArg("marker", "Marker to apply — a Java component name or a dynamic marker id", ArgTypes.STRING).withSuggestionOverride(markerNames());
        private final OptionalArg<Float> secondsArg = this.withOptionalArg("seconds", "How long it lasts; omit to use whatever the marker itself says", ArgTypes.FLOAT);
        private final OptionalArg<String> bodyArg = this.withOptionalArg("body", "Authored shape as JSON, e.g. {Root:false} — Java markers with a codec only", ArgTypes.STRING);
        private final OptionalArg<Integer> usesArg = this.withOptionalArg("uses", "Reaction budget — dynamic marks only", ArgTypes.INTEGER);

        public MarkCommand()
        {
            super("mark", "Apply a marker to an entity or player");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities, @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            String name = this.markerArg.get(context);
            Float seconds = this.secondsArg.get(context);

            AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(name);
            if (spec != null)
            {
                markComponent(context, entities, store, spec, name, seconds, this.bodyArg.get(context));
                return;
            }

            int dynamicId = MarkerDefs.idOf(name);
            if (dynamicId >= 0)
            {
                markDynamic(context, entities, store, world, dynamicId, name, seconds, this.usesArg.get(context));
                return;
            }

            unknown(context, name);
        }

        private static <T extends Component<EntityStore>> void markComponent(CommandContext context, List<Ref<EntityStore>> entities, Store<EntityStore> store,
                                                 AbilityVocabulary.ComponentSpec<T> spec, String name, @Nullable Float seconds, @Nullable String body)
        {
            BsonValue authored = null;
            if (body != null && !body.isBlank())
            {
                if (spec.codec() == null)
                {
                    context.sendMessage(Message.raw("'" + name + "' has no authored shape, so there is"
                        + " nothing for --body to say. Apply it by name alone."));
                    return;
                }
                try
                {
                    authored = BsonDocument.parse(body);
                }
                catch (RuntimeException e)
                {
                    context.sendMessage(Message.raw("--body is not readable as JSON: " + e.getMessage()));
                    return;
                }
            }

            boolean timed = ITimedMarker.class.isAssignableFrom(spec.type().getTypeClass());
            if (seconds != null && !timed)
            {
                // Refused, as Attach does at link time, rather than silently ignored.
                context.sendMessage(Message.raw("'" + name + "' has no lifetime to set — it lasts until"
                        + " something removes it. Put a duration in --body if it has one."));
                return;
            }

            int marked = 0;
            for (Ref<EntityStore> target : entities)
            {
                if (target == null || !target.isValid()) continue;

                T mark;
                try
                {
                    mark = spec.create(authored);
                }
                catch (RuntimeException e)
                {
                    context.sendMessage(Message.raw("--body does not fit '" + name + "': " + e.getMessage()));
                    return;
                }
                if (mark == null) continue;

                // Before the put: onAttached stamps the deadline from the lifetime already set.
                if (seconds != null && mark instanceof ITimedMarker clocked) clocked.setSeconds(seconds);

                // Put (add-or-replace), as an ability does. Straight to the store: a command runs
                // outside a system tick, so onAttached fires immediately.
                store.putComponent(target, componentTypeOf(spec), mark);
                marked++;
            }

            context.sendMessage(Message.raw("Applied component '" + name + "' to " + marked + " entit"
                + (marked == 1 ? "y" : "ies")
                + (seconds != null ? " for " + seconds + "s" : "")
                + (timed && seconds == null ? " (its own duration)" : "") + "."));
        }

        private static void markDynamic(CommandContext context, List<Ref<EntityStore>> entities, Store<EntityStore> store, World world,
                                        int markerId, String name, @Nullable Float seconds, @Nullable Integer uses)
        {
            MarkerDef def = MarkerDefs.byId(markerId);
            long tick = world.getTick();
            int tps = Math.max(1, world.getTps());

            int marked = 0;
            for (Ref<EntityStore> target : entities)
            {
                if (target == null || !target.isValid()) continue;
                // Negative means the definition's own value.
                int row = Marks.apply(store, target, tick, tps, markerId, def, seconds != null ? seconds : -1.0f, uses != null ? uses : -1, 1, 0, null, null);
                if (row >= 0) marked++;
            }

            context.sendMessage(Message.raw("Applied mark '" + name + "' to " + marked + " entit"
                + (marked == 1 ? "y" : "ies")
                + (def == null ? " (no definition compiled — the row is inert)" : "") + "."));
        }
    }

    public static final class UnmarkCommand extends AbstractTargetEntityCommand
    {
        private final RequiredArg<String> markerArg = this.withRequiredArg("marker", "Marker to remove", ArgTypes.STRING).withSuggestionOverride(markerNames());

        public UnmarkCommand()
        {
            super("unmark", "Remove a marker from an entity or player");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities, @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            String name = this.markerArg.get(context);

            AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(name);
            if (spec != null)
            {
                ComponentType<EntityStore, Component<EntityStore>> type = componentTypeOf(spec);
                int removed = 0;
                for (Ref<EntityStore> target : entities)
                {
                    if (target == null || !target.isValid()) continue;
                    // removeComponent asserts presence; Store has no tryRemove.
                    if (store.getComponent(target, type) == null) continue;

                    store.removeComponent(target, type);
                    removed++;
                }
                context.sendMessage(Message.raw("Removed component '" + name + "' from " + removed + " entit" + (removed == 1 ? "y" : "ies") + "."));
                return;
            }

            int dynamicId = MarkerDefs.idOf(name);
            if (dynamicId >= 0)
            {
                long tick = world.getTick();
                int removed = 0;
                for (Ref<EntityStore> target : entities)
                {
                    if (target != null && target.isValid() && Marks.remove(store, target, tick, dynamicId)) removed++;
                }
                context.sendMessage(Message.raw("Removed mark '" + name + "' from " + removed + " entit" + (removed == 1 ? "y" : "ies") + "."));
                return;
            }

            unknown(context, name);
        }
    }

    public static final class MarksCommand extends AbstractTargetEntityCommand
    {
        public MarksCommand()
        {
            super("marks", "List the markers on an entity or player");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities, @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            long tick = world.getTick();
            int tps = Math.max(1, world.getTps());

            for (Ref<EntityStore> target : entities)
            {
                if (target == null || !target.isValid()) continue;

                List<String> lines = new ArrayList<>();

                // By registry name: only the registry knows which components are marks.
                for (String name : AbilityVocabulary.componentNames())
                {
                    AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(name);
                    if (spec == null) continue;

                    Component<EntityStore> held = store.getComponent(target, componentTypeOf(spec));
                    if (held == null) continue;

                    StringBuilder line = new StringBuilder("  ").append(name);
                    if (held instanceof IMarker marker && marker.expiryTick() > 0L)
                        line.append(" — ").append(secondsLeft(marker.expiryTick(), tick, tps)).append("s left");
                    line.append("  ").append(held);
                    lines.add(line.toString());
                }

                DynamicMarkers marks = PendingAttach.find(store, target, DynamicMarkers.getComponentType(), tick);
                if (marks != null)
                {
                    for (int i = 0; i < marks.count(); i++)
                    {
                        String name = MarkerDefs.nameOf(marks.defIdAt(i));
                        long remaining = marks.remainingAt(i, tick);
                        lines.add("  " + (name != null ? name : "<unknown>")
                            + (remaining > 0L ? " — " + String.format("%.1f", remaining / (float) tps) + "s left" : "")
                            + " uses=" + marks.usesAt(i));
                    }
                }

                context.sendMessage(Message.raw("Entity " + target.getIndex() + (lines.isEmpty() ? ": no markers." : ":")));
                for (String line : lines)
                    context.sendMessage(Message.raw(line));
            }
        }

        private static String secondsLeft(long expiryTick, long tick, int tps) {
            return String.format("%.1f", Math.max(0L, expiryTick - tick) / (float) tps);
        }
    }

    // ======================== SHARED ========================
    /** The spec's type, widened. Safe: every write pairs it with an instance the same spec made. */
    @SuppressWarnings("unchecked")
    private static ComponentType<EntityStore, Component<EntityStore>> componentTypeOf(AbilityVocabulary.ComponentSpec<?> spec) {
        return (ComponentType<EntityStore, Component<EntityStore>>) spec.type();
    }

    private static void unknown(CommandContext context, String name)
    {
        context.sendMessage(Message.raw("Nothing is registered as '" + name + "'."));
        context.sendMessage(Message.raw("Components: " + String.join(", ", AbilityVocabulary.componentNames())));

        List<String> dynamic = MarkerDefs.names();
        context.sendMessage(Message.raw("Marks: " + (dynamic.isEmpty() ? "(none compiled)" : String.join(", ", dynamic))));
    }
}
