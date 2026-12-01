package me.antir.abilityframework.builtin.ability7.ext;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability7.expr.Builtins;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.core.progression.Requirement;
import me.antir.abilityframework.builtin.ability7.op.OpSpec;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one extension registry (D13). A host mod adds ops, select sources, formula terms and entity
 * parts here, before assets load.
 *
 * <pre>
 * AbilityExtensions ext = Ability7.extensions();
 * ext.op("DismantleDomain", DismantleDomainOp.CODEC, null);
 * ext.selectSource("SureHit", SureHitSource::new);
 * ext.term("Vow", (rest, subject) -> VowTerms.index(rest), (ctx, subject, index) -> VowTerms.read(ctx, subject, index));
 * ext.part("Clash", ClashPart::compile);
 * ext.requirement("Grade", GradeRequirement::compile);
 * </pre>
 */
public final class AbilityExtensions
{
    /** An op: decoded POJO type, and the field a bare value fills ({@code { "Knockback": 2 }}), or null. */
    public record OpType(String name, BuilderCodec<? extends OpSpec> codec, @Nullable String bareField, boolean wrapDocuments) {}

    @FunctionalInterface
    public interface TermIndex
    {
        /** @return the term's slot for the rest of the name ({@code Vow.<rest>}), or -1 when unknown */
        int index(String rest, int subject);
    }

    /** Sees every ability7 hit before the engine does: a host attaching its own metadata (a damage channel, provenance). */
    @FunctionalInterface
    public interface DamageDecorator
    {
        /** @param ability the ability asset index the hit came from, or -1 */
        void decorate(com.hypixel.hytale.server.core.modules.entity.damage.Damage damage,
                      com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> target,
                      @Nullable com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> caster, int ability);
    }

    @FunctionalInterface
    public interface TermRead
    {
        float read(EffectContext ctx, int subject, int index);
    }

    /** A custom {@code Select} source: fills the context's target buffer. */
    @FunctionalInterface
    public interface SelectSource
    {
        void select(EffectContext ctx, float radius);
    }

    /**
     * A custom entity part: compiled from its JSON once, attached at every spawn. The linker is the entity's own,
     * so a part's formulas read its params, vars and the built-ins, and its errors are the entity's.
     */
    @FunctionalInterface
    public interface PartCompiler
    {
        PartAttach compile(org.bson.BsonValue spec, me.antir.abilityframework.builtin.ability7.compile.Linker linker);
    }

    /**
     * Puts the part's components on a spawning entity. {@code spawn} is a frame over the entity-to-be (its
     * params, vars, level and owner; no self yet), for formulas the part resolves at spawn.
     */
    @FunctionalInterface
    public interface PartAttach
    {
        void attach(com.hypixel.hytale.component.Holder<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> holder,
                    EffectContext spawn);
    }

    /**
     * For an entity authored {@code OwnerAway: Host}: whether it waits for an owner who left without dying (a host mod
     * that keeps a solo player's domain through a logout but not a multiplayer one's). Default: it does not.
     */
    @FunctionalInterface
    public interface OwnerAwayPolicy
    {
        boolean waits(me.antir.abilityframework.builtin.ability7.component.Owned owned);
    }

    private volatile OwnerAwayPolicy ownerAwayPolicy = owned -> false;

    public void ownerAway(OwnerAwayPolicy policy) {
        ownerAwayPolicy = policy != null ? policy : owned -> false;
    }

    public boolean waitsForOwner(me.antir.abilityframework.builtin.ability7.component.Owned owned) {
        return ownerAwayPolicy.waits(owned);
    }

    private final Map<String, OpType> ops = new LinkedHashMap<>();
    private final Map<String, SelectSource> sources = new LinkedHashMap<>();
    private final Map<String, Integer> termPrefixes = new LinkedHashMap<>();
    private final List<TermIndex> termIndexers = new ArrayList<>();
    private final List<TermRead> termReaders = new ArrayList<>();
    /** Per term: the host promises to rebind ({@code Ability7Api.rebind}) whenever its value changes, so a {@code When} reading it is decided by the binder. */
    private final List<Boolean> termSynced = new ArrayList<>();
    private final Map<String, PartCompiler> parts = new LinkedHashMap<>();
    private final List<DamageDecorator> damageDecorators = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<ChargeScale> chargeScales = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, Requirement.Compiler> requirements = new LinkedHashMap<>();

    public synchronized void op(String name, BuilderCodec<? extends OpSpec> codec, @Nullable String bareField)
    {
        if (ops.containsKey(name)) throw new IllegalArgumentException("op '" + name + "' is already registered");
        ops.put(name, new OpType(name, codec, bareField, false));
    }

    /**
     * An op whose body is itself a map ({@code { "Cost": { "CursedEnergy": 15 } }}): a document body
     * without {@code bareField} as a key is wrapped into it.
     */
    public synchronized void mapOp(String name, BuilderCodec<? extends OpSpec> codec, String bareField)
    {
        if (ops.containsKey(name)) throw new IllegalArgumentException("op '" + name + "' is already registered");
        ops.put(name, new OpType(name, codec, bareField, true));
    }

    @Nullable
    public OpType op(String name) {
        return ops.get(name);
    }

    public Iterable<String> opNames() {
        return ops.keySet();
    }

    public synchronized void selectSource(String name, SelectSource source) {
        sources.put(name, source);
    }

    @Nullable
    public SelectSource selectSource(String name) {
        return sources.get(name);
    }

    public synchronized void term(String prefix, TermIndex index, TermRead read) {
        term(prefix, index, read, false);
    }

    /**
     * A term the binder may decide: with {@code synced}, a {@code When} atom reading only it (and other synced
     * names) is checked when keys are bound, so it costs no round trip at the press. The host must call
     * {@code Ability7Api.rebind} whenever the value can have changed (a mode toggled, an item swapped).
     */
    public synchronized void term(String prefix, TermIndex index, TermRead read, boolean synced)
    {
        if (Builtins.isReserved(prefix)) throw new IllegalArgumentException("'" + prefix + "' is a built-in name");
        termPrefixes.put(prefix, termIndexers.size());
        termIndexers.add(index);
        termReaders.add(read);
        termSynced.add(synced);
    }

    /** For {@link Builtins.Lookups#term}: resolves {@code Prefix.rest} to a symbol of the term's kind. */
    @Nullable
    public Builtins.TermResolver termResolver(String prefix)
    {
        Integer n = termPrefixes.get(prefix);
        if (n == null) return null;
        TermIndex indexer = termIndexers.get(n);
        int kind = Symbol.K_TERM_BASE + n;
        return (rest, subject) ->
        {
            int index = indexer.index(rest, subject);
            return index < 0 ? null : new Symbol(kind, subject, index, 0, subject == Symbol.S_TARGET ? DepClass.TARGET : DepClass.LIVE, prefix + "." + rest);
        };
    }

    /** Whether a host term (by symbol kind) is one the binder decides. */
    public boolean isSyncedTerm(int kind)
    {
        int n = kind - Symbol.K_TERM_BASE;
        return n >= 0 && n < termSynced.size() && termSynced.get(n);
    }

    public float readTerm(EffectContext ctx, Symbol s)
    {
        int n = s.kind() - Symbol.K_TERM_BASE;
        if (n < 0 || n >= termReaders.size()) return 0f;
        return termReaders.get(n).read(ctx, s.subject(), s.index());
    }

    /** Adds a decorator every ability7 hit passes through before the engine sees it (after the op's own). */
    public void damageDecorator(DamageDecorator decorator) {
        damageDecorators.add(decorator);
    }

    public void decorateDamage(com.hypixel.hytale.server.core.modules.entity.damage.Damage damage,
                               com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> target,
                               @Nullable com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> caster, int ability)
    {
        for (DamageDecorator d : damageDecorators) d.decorate(damage, target, caster, ability);
    }

    /**
     * A host's say in how long a charge stage takes for one caster, as a multiple of the authored time (1 = as
     * authored): a one-shot that skips a charge, a curse that drags it out. Asked when each stage's clock is set,
     * so a scale that changes mid-charge reaches the next stage only.
     */
    public interface ChargeScale
    {
        float scale(com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                    com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> caster,
                    String abilityId, String move);
    }

    public void chargeScale(ChargeScale scale) {
        chargeScales.add(scale);
    }

    /** The product of every host's charge scale, never below zero. */
    public float chargeScale(com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                             com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> caster,
                             String abilityId, String move)
    {
        float out = 1f;
        for (ChargeScale s : chargeScales) out *= s.scale(access, caster, abilityId, move);
        return Math.max(0f, out);
    }

    /**
     * A host's own spendable number (an ammunition, a heat), usable wherever a stat is: a {@code Cost} entry by its
     * name, the {@code AddResource} op and the {@code Resource.<Name>} term. The host keeps it however it likes.
     */
    public interface Resource
    {
        float amount(com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                     com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> ref);

        /** Adds (or with a negative delta spends); clamps to its own bounds. */
        void add(com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                 com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> ref, float delta);
    }

    private final List<String> resourceNames = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<Resource> resources = new java.util.concurrent.CopyOnWriteArrayList<>();

    public synchronized void resource(String name, Resource resource)
    {
        if (resourceNames.contains(name)) throw new IllegalArgumentException("resource '" + name + "' is already registered");
        resourceNames.add(name);
        resources.add(resource);
    }

    /** The resource's index, or -1. */
    public int resourceIndex(String name) {
        return resourceNames.indexOf(name);
    }

    public Resource resource(int index) {
        return resources.get(index);
    }

    /** Where experience an ability shares out goes when {@code To} names no ability: a host's own track. */
    @FunctionalInterface
    public interface XpTrack
    {
        /** @return whether {@code to} was this host's track (and so paid) */
        boolean grant(com.hypixel.hytale.component.Store<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> store,
                      com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                      com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> ref, String to, float amount);
    }

    private final List<XpTrack> xpTracks = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void xpTrack(XpTrack track) {
        xpTracks.add(track);
    }

    public boolean routeXp(com.hypixel.hytale.component.Store<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> store,
                           com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> access,
                           com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> ref, String to, float amount)
    {
        for (XpTrack t : xpTracks)
        {
            if (t.grant(store, access, ref, to, amount)) return true;
        }
        return false;
    }

    public synchronized void part(String name, PartCompiler compiler) {
        parts.put(name, compiler);
    }

    @Nullable
    public PartCompiler part(String name) {
        return parts.get(name);
    }

    /** An {@code Unlock.Requires} kind: {@code { "<name>": body }} reaches {@code compiler}. */
    public synchronized void requirement(String name, Requirement.Compiler compiler)
    {
        if (requirements.containsKey(name)) throw new IllegalArgumentException("requirement '" + name + "' is already registered");
        requirements.put(name, compiler);
    }

    @Nullable
    public Requirement.Compiler requirement(String name) {
        return requirements.get(name);
    }

    public Iterable<String> requirementNames() {
        return requirements.keySet();
    }
}
