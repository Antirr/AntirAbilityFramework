package me.antir.abilityframework.builtin.ability7.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.commands.SuggestArgType;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.Ability7Module;
import me.antir.abilityframework.builtin.ability7.api.Ability7Api;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * {@code /a7} — drive the fused ability framework without a UI.
 * <pre>
 * /a7 learn Pull_Orb        /a7 equip Pull_Orb 2      /a7 unequip Pull_Orb   /a7 loadout
 * /a7 grant Pull_Orb        (learn + equip in the first free slot)                /a7 revoke Pull_Orb
 * /a7 level Pull_Orb 5      /a7 mod Blue_Heavy 3        /a7 cast Pull_Orb Cast /a7 release   /a7 cancel
 * /a7 xp Pull_Orb 120       /a7 witness A7_Domain_Field 1                     /a7 trigger NearDeath
 * /a7 unlocks                 /a7 info                    /a7 errors               /a7 reload
 * </pre>
 * Learning takes no loadout room; only equipped abilities bind their moves' keys (Ability1, Primary,
 * ...). {@code cast} drives the same state machine server-side, as an NPC would, equipped or not.
 */
public final class Ability7Command extends AbstractCommandCollection
{
    public Ability7Command()
    {
        super("a7", "Drive the fused ability framework (ability7)");
        this.addSubCommand(new Learn());
        this.addSubCommand(new Grant());
        this.addSubCommand(new Equip());
        this.addSubCommand(new Unequip());
        this.addSubCommand(new Loadout());
        this.addSubCommand(new Bar());
        this.addSubCommand(new Deck());
        this.addSubCommand(new Card());
        this.addSubCommand(new Special());
        this.addSubCommand(new Revoke());
        this.addSubCommand(new Level());
        this.addSubCommand(new Xp());
        this.addSubCommand(new Witness());
        this.addSubCommand(new Trigger());
        this.addSubCommand(new Unlocks());
        this.addSubCommand(new Mod());
        this.addSubCommand(new Cast());
        this.addSubCommand(new Release());
        this.addSubCommand(new Cancel());
        this.addSubCommand(new Info());
        this.addSubCommand(new Errors());
        this.addSubCommand(new Reload());
        this.addSubCommand(new Debug());
        this.addSubCommand(new Shells());
    }

    private static void say(CommandContext context, String text) {
        context.sendMessage(Message.raw(text));
    }

    private static SuggestArgType abilityIds() {
        return new SuggestArgType("ability", "<ability-id>", () -> sorted(A7AbilityAsset.getAssetMap().getAssetMap().keySet()));
    }

    /** Every move name across the loaded abilities; the ability arg isn't readable at suggest time. */
    private static List<String> moveNames()
    {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String id : A7AbilityAsset.getAssetMap().getAssetMap().keySet())
        {
            CompiledAbility ab = Ability7.definitions().ability(id);
            if (ab == null) continue;
            for (CompiledMove m : ab.moves) names.add(m.name);
        }
        return new ArrayList<>(names);
    }

    private static List<String> sorted(Collection<String> ids)
    {
        List<String> out = new ArrayList<>(ids);
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    public static final class Grant extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Grant()
        {
            super("grant", "Learn an ability and equip it in the first free loadout slot");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            int slot = Ability7Api.grant(store, ref, id, 1);
            if (slot == -2) say(context, "No ability '" + id + "'.");
            else if (slot < 0) say(context, "Learned " + id + "; the loadout is full (/a7 equip " + id + " <slot>).");
            else say(context, "Learned " + id + " and equipped it in slot " + (slot + 1) + ".");
        }
    }

    public static final class Learn extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Learn() {
            super("learn", "Learn an ability without equipping it");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            say(context, Ability7Api.learn(store, ref, id, 1) ? "Learned " + id + " (not equipped)." : "No ability '" + id + "'.");
        }
    }

    public static final class Equip extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> slot = this.withRequiredArg("slot", "Loadout slot, from 1 (0 = first free)", ArgTypes.INTEGER);

        public Equip() {
            super("equip", "Put a learned ability in a loadout slot, so its moves claim their keys");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            int at = Ability7Api.equip(store, ref, id, slot.get(context) - 1);
            say(context, at >= 0 ? id + " is in slot " + (at + 1) + "." : "Cannot equip " + id + " (not learned, bad slot or full).");
        }
    }

    public static final class Unequip extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Unequip() {
            super("unequip", "Take an ability out of the loadout (it stays learned)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            say(context, Ability7Api.unequip(store, ref, id) ? "Unequipped " + id + "." : id + " is not equipped.");
        }
    }

    public static final class Bar extends AbstractPlayerCommand
    {
        private final RequiredArg<String> which = this.withRequiredArg("bar", "next, prev, or a bar number (1 = the first)", ArgTypes.STRING);

        public Bar() {
            super("bar", "Switch the active loadout bar: the slot keys press its slots and only its abilities bind keys");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String arg = which.get(context);
            int now;
            if ("next".equalsIgnoreCase(arg)) now = Ability7Api.cycleBar(store, ref, 1);
            else if ("prev".equalsIgnoreCase(arg)) now = Ability7Api.cycleBar(store, ref, -1);
            else
            {
                try
                {
                    now = Ability7Api.setBar(store, ref, Integer.parseInt(arg) - 1);
                }
                catch (NumberFormatException e)
                {
                    say(context, "Write next, prev or a bar number.");
                    return;
                }
            }
            if (now < 0)
            {
                say(context, "Nothing learned.");
                return;
            }
            String name = Ability7.config().bars()[now].name();
            say(context, "Bar " + (now + 1) + (name.isEmpty() ? "" : " (" + name + ")") + " is active.");
        }
    }

    public static final class Loadout extends AbstractPlayerCommand
    {
        public Loadout() {
            super("loadout", "Show the loadout and every learned ability");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
            if (set == null)
            {
                say(context, "Nothing learned.");
                return;
            }
            String[] loadout = set.loadout(Ability7.config().loadoutTotal());
            var bars = Ability7.config().bars();
            int perBar = Ability7.config().loadoutSize();
            for (int i = 0; i < loadout.length; i++)
            {
                int b = i / perBar;
                if (i % perBar == 0)
                    say(context, "bar " + (b + 1) + (b < bars.length && !bars[b].name().isEmpty() ? " (" + bars[b].name() + ")" : "") + (b == set.bar() ? " [active]" : ""));
                say(context, "  slot " + (i % perBar + 1) + ": " + (loadout[i].isEmpty() ? "-" : loadout[i]));
            }
            StringBuilder learned = new StringBuilder("learned:");
            for (int i = 0; i < set.count(); i++) learned.append(' ').append(set.get(i).id).append(set.get(i).equipped ? "*" : "");
            say(context, learned.toString());
        }
    }

    public static final class Deck extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Deck() {
            super("deck", "Show an ability's decks: the card in each slot and which ones play");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
            int slot = set != null ? set.slotOf(id) : -1;
            if (slot < 0 || set.get(slot).resolved == null)
            {
                say(context, id + " is not learned.");
                return;
            }
            AbilitySet.Instance owner = set.get(slot);
            Map<String, CompiledMove.Chain> decks = Decks.declared(owner.resolved);
            CompiledMove.Specials specials = owner.resolved.specials;
            if (decks.isEmpty() && specials == null)
            {
                say(context, id + " has no decks.");
                return;
            }
            String mode = Decks.playedMode(owner);
            if (mode != null) say(context, "Stance (mode) " + mode + ":");
            for (Map.Entry<String, CompiledMove.Chain> e : decks.entrySet())
            {
                CompiledMove.Chain chain = e.getValue();
                String[] ids = Decks.ids(owner, chain);
                int open = Decks.open(owner, chain.open(), ids.length);
                StringBuilder line = new StringBuilder(e.getKey()).append(':');
                for (int i = 0; i < ids.length; i++)
                {
                    String card = ids[i];
                    boolean plays = Decks.card(set, card, chain.cardMove()) != null;
                    line.append("  ").append(i + 1).append(") ").append(i >= open ? "(locked)" : card.isEmpty() ? "-" : card)
                        .append(i >= open || card.isEmpty() || plays ? "" : " (not playable)");
                }
                say(context, line.toString());
            }
            if (specials != null)
            {
                CompiledMove.Special[] slots = Decks.slots(owner, mode, specials);
                List<Decks.SpecialCard> playable = Decks.specials(set, owner);
                int open = Decks.open(owner, specials.open(), slots.length);
                StringBuilder line = new StringBuilder("Patterns:");
                for (int i = 0; i < slots.length; i++)
                {
                    int at = i;
                    boolean plays = playable.stream().anyMatch(p -> p.slot() == at);
                    line.append("  ").append(i + 1).append(") ");
                    if (i >= open) line.append("(locked)");
                    else if (slots[i] == null) line.append("-");
                    else line.append(Tokens.format(slots[i].keys())).append(" = ").append(slots[i].card().isEmpty() ? "-" : slots[i].card())
                        .append(plays ? "" : " (not playable)");
                }
                say(context, line.toString());
            }
            for (CompiledMove m : owner.resolved.moves)
            {
                if (m.chargeOptional) say(context, m.name + " charges: " + (Decks.charges(set, owner, m) ? "yes" : "no (no card in its charged deck)"));
            }
        }
    }

    public static final class Card extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id (the deck's owner)", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<String> deck = this.withRequiredArg("deck", "Deck name (see /a7 deck)", ArgTypes.STRING);
        private final RequiredArg<Integer> slot = this.withRequiredArg("slot", "Deck slot, from 1", ArgTypes.INTEGER);
        private final RequiredArg<String> card = this.withRequiredArg("card", "Card ability id, or - to empty the slot", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Card() {
            super("card", "Put a learned card in a deck slot (- empties it)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = card.get(context);
            if (id.equals("-")) id = "";
            String why = Ability7Api.setDeckCard(store, ref, ability.get(context), null, deck.get(context), slot.get(context) - 1, id);
            say(context, why != null ? why : deck.get(context) + " slot " + slot.get(context) + ": " + (id.isEmpty() ? "-" : id) + ".");
        }
    }

    public static final class Special extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id (the patterns' owner)", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> slot = this.withRequiredArg("slot", "Pattern slot, from 1", ArgTypes.INTEGER);
        private final RequiredArg<String> keys = this.withRequiredArg("keys", "Presses, oldest first: L, H, L^, H^, LB, HB, P, C0..C5 (e.g. LLH or C0L)", ArgTypes.STRING);
        private final RequiredArg<String> card = this.withRequiredArg("card", "Card ability id, or - to empty the slot", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Special() {
            super("special", "Set a press pattern: when your presses spell its keys, its card plays instead (- empties it)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = card.get(context);
            boolean clear = id.equals("-");
            byte[] parsed = clear ? new byte[0] : Tokens.parse(keys.get(context));
            if (parsed == null)
            {
                say(context, "Keys are up to 6 of L, H, L^, H^, LB, HB, P, C0..C5, like LLH.");
                return;
            }
            String why = Ability7Api.setSpecial(store, ref, ability.get(context), null, slot.get(context) - 1, parsed, clear ? "" : id);
            say(context, why != null ? why : "Pattern " + slot.get(context) + ": " + (clear ? "-" : Tokens.format(parsed) + " plays " + id) + ".");
        }
    }

    public static final class Revoke extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public Revoke() {
            super("revoke", "Take an ability away");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            say(context, Ability7Api.revoke(store, ref, id) ? "Revoked " + id + "." : "You do not have " + id + ".");
        }
    }

    public static final class Level extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> level = this.withRequiredArg("level", "Level", ArgTypes.INTEGER);

        public Level() {
            super("level", "Set an ability's level (raising runs its OnLevelUp per level; rebakes and rebinds)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            say(context, Ability7Api.setLevel(store, ref, id, level.get(context)) ? id + " is now level " + level.get(context) + "." : "You do not have " + id + ".");
        }
    }

    public static final class Xp extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Float> amount = this.withRequiredArg("amount", "Experience", ArgTypes.FLOAT);

        public Xp() {
            super("xp", "Give a learned ability experience (levels it up through its curve)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            int gained = Ability7Api.grantXp(store, ref, id, amount.get(context));
            if (gained < 0) say(context, "You do not have " + id + ".");
            else say(context, id + ": +" + amount.get(context) + " xp" + (gained > 0 ? ", +" + gained + (gained == 1 ? " level." : " levels.") : "."));
        }
    }

    public static final class Witness extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> times = this.withRequiredArg("times", "How many sightings to add", ArgTypes.INTEGER);

        public Witness() {
            super("witness", "Count as having been on the receiving end of an ability (Witnessed requirements)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String id = ability.get(context);
            if (A7AbilityAsset.getAssetMap().getAsset(id) == null)
            {
                say(context, "No ability '" + id + "'.");
                return;
            }
            boolean counted = Ability7Api.witness(store, ref, id, times.get(context));
            AbilityProgress p = store.getComponent(ref, Ability7.progressType());
            say(context, counted && p != null ? "Witnessed " + id + " " + p.witnessed(id) + " time(s)." : "No progress record (rejoin?).");
        }
    }

    public static final class Trigger extends AbstractPlayerCommand
    {
        private final RequiredArg<String> name = this.withRequiredArg("trigger", "Trigger name, e.g. NearDeath", ArgTypes.STRING);

        public Trigger() {
            super("trigger", "Raise an unlock trigger on yourself (rolls each waiting gate's chance)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Ability7Api.trigger(store, ref, name.get(context));
            say(context, "Raised " + name.get(context) + ".");
        }
    }

    public static final class Unlocks extends AbstractPlayerCommand
    {
        public Unlocks() {
            super("unlocks", "Every ability with an Unlock, its trigger and which requirements you meet");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            List<String> lines = me.antir.abilityframework.builtin.ability7.core.progression.Unlocks.describe(store, store, ref);
            if (lines.isEmpty()) say(context, "No ability has an Unlock.");
            for (String line : lines) say(context, line);
            AbilityProgress p = store.getComponent(ref, Ability7.progressType());
            if (p != null && !p.witnessedAll().isEmpty()) say(context, "witnessed: " + p.witnessedAll());
        }
    }

    public static final class Mod extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modifier = this.withRequiredArg("modifier", "Modifier id", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("modifier", "<modifier-id>", () -> sorted(A7ModifierAsset.getAssetMap().getAssetMap().keySet())));
        private final RequiredArg<Integer> stacks = this.withRequiredArg("stacks", "Stacks (0 removes)", ArgTypes.INTEGER);

        public Mod() {
            super("mod", "Set a modifier's stacks on you");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            int held = Ability7Api.setModifier(store, ref, modifier.get(context), stacks.get(context));
            say(context, held < 0 ? "No modifier '" + modifier.get(context) + "'." : modifier.get(context) + " x" + held + ".");
        }
    }

    public static final class Cast extends AbstractPlayerCommand
    {
        private final RequiredArg<String> ability = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<String> move = this.withRequiredArg("move", "Move name", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("move", "<move>", Ability7Command::moveNames));

        public Cast() {
            super("cast", "Press a move server-side (no shell), as an NPC would");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Casts.Refusal r = Ability7Api.press(store, ref, ability.get(context), move.get(context));
            say(context, r == Casts.Refusal.NONE ? "Pressed." : "Refused: " + r);
        }
    }

    public static final class Release extends AbstractPlayerCommand
    {
        public Release() {
            super("release", "Release the main lane's charge");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            say(context, Ability7Api.release(store, ref, CastState.LANE_MAIN) ? "Released." : "Nothing fired.");
        }
    }

    public static final class Cancel extends AbstractPlayerCommand
    {
        public Cancel() {
            super("cancel", "Cancel both lanes");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Ability7Api.cancel(store, ref, CastState.LANE_MAIN);
            Ability7Api.cancel(store, ref, CastState.LANE_PARALLEL);
            say(context, "Cancelled.");
        }
    }

    public static final class Info extends AbstractPlayerCommand
    {
        public Info() {
            super("info", "Your abilities, baked params, vars, cooldowns, casts and owned entities");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
            if (set == null)
            {
                say(context, "No abilities.");
                return;
            }
            long now = world.getTick();
            for (int i = 0; i < set.count(); i++)
            {
                AbilitySet.Instance inst = set.get(i);
                CompiledAbility ab = inst.resolved;
                A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(inst.id);
                String xp = ab == null ? "" : inst.level >= ab.maxLevel ? " (max)" : String.format(" (%.0f/%.0f xp)", inst.xp, Progression.xpToNext(ab, inst, inst.level));
                Message line = Message.raw(inst.id + " L" + inst.level + xp + (ab == null ? " (unresolved)" : "") + (inst.equipped ? "" : " (not equipped)") + " - ");
                context.sendMessage(asset != null ? line.insert(Message.translation(asset.nameKey())) : line);
                if (ab == null) continue;
                StringBuilder p = new StringBuilder("  params:");
                for (int k = 0; k < ab.paramNames.length; k++) p.append(' ').append(ab.paramNames[k]).append('=').append(String.format("%.2f", inst.params[k]));
                say(context, p.toString());
                if (ab.varNames.length > 0)
                {
                    StringBuilder v = new StringBuilder("  vars:");
                    for (int k = 0; k < ab.varNames.length; k++) v.append(' ').append(ab.varNames[k]).append('=').append(String.format("%.2f", inst.vars[k]));
                    say(context, v.toString());
                }
                for (CompiledMove m : ab.moves)
                {
                    long cd = inst.readyTick[m.index] - now;
                    say(context, "  move " + m.name + " [" + (m.input != null ? m.input : "no key") + "]"
                        + (m.when != null ? " when " + m.when.source() : "")
                        + " stages=" + m.stages.length + (m.isSustained() ? " until " + m.until : "") + (m.comboAfter >= 0 ? " combo after " + ab.moves[m.comboAfter].name : "") + (cd > 0 ? " cooldown " + String.format("%.1fs", cd / 30f) : "")
                        + (m.charges > 0 ? " charges " + inst.poolCharges[m.index] + "/" + inst.poolMax[m.index] : ""));
                }
            }
            CastState cast = store.getComponent(ref, Ability7.castStateType());
            if (cast != null)
            {
                for (int l = 0; l < CastState.LANES; l++)
                {
                    CastState.Lane lane = cast.lane(l);
                    if (lane.idle()) continue;
                    say(context, "lane " + l + ": phase " + lane.phase + " slot " + lane.slot + " move " + lane.move + " stage " + lane.stage + " chain " + lane.chainId);
                }
            }
            OwnedRoster roster = store.getComponent(ref, Ability7.rosterType());
            if (roster != null && roster.count() > 0)
            {
                StringBuilder r = new StringBuilder("owned:");
                for (int i = 0; i < roster.count(); i++) r.append(' ').append(Symbols.name(roster.group(i)));
                say(context, r.toString());
            }
        }
    }

    public static final class Errors extends AbstractPlayerCommand
    {
        public Errors() {
            super("errors", "Compile every ability7 asset and list what is wrong");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Ability7.definitions().compileAll();
            Map<String, List<String>> problems = Ability7.definitions().problems();
            if (problems.isEmpty())
            {
                say(context, "No problems.");
                return;
            }
            for (Map.Entry<String, List<String>> e : problems.entrySet())
            {
                say(context, e.getKey() + ":");
                for (String line : e.getValue()) say(context, "  " + line);
            }
        }
    }

    public static final class Debug extends AbstractPlayerCommand
    {
        private final RequiredArg<Boolean> on = this.withRequiredArg("on", "true or false", ArgTypes.BOOLEAN);

        public Debug() {
            super("debug", "Log every press, refusal, Dodge-key verdict, activation and end ([ability7] trace)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Ability7.config().setDebug(on.get(context));
            Ability7Module.get().saveConfig();
            say(context, "ability7 trace logging " + (on.get(context) ? "on" : "off") + ".");
        }
    }

    public static final class Shells extends AbstractPlayerCommand
    {
        public Shells() {
            super("shells", "How many interactions ability7 has generated (made at startup vs at runtime)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            say(context, "ability7 shells: " + me.antir.abilityframework.builtin.ability7.shell.ShellCompiler.stats());
        }
    }

    public static final class Reload extends AbstractPlayerCommand
    {
        public Reload() {
            super("reload", "Reload the config (Config.<Key> values) and rebake everything");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            Ability7Module.get().reloadConfig().thenRun(() -> say(context, "Config reloaded; everything rebakes."));
        }
    }
}
