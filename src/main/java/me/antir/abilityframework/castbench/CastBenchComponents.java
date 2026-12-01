package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Components for {@code /castbench}. Two cast holders with identical fields, so the only thing
 * that differs between the modes is whether the component is permanent or toggled.
 */
public final class CastBenchComponents
{
    private CastBenchComponents() {}

    /** Marks a bench entity. Real entities never carry it, so the bench systems never see them. */
    public static final class Tag implements Component<EntityStore>
    {
        @Override
        public Component<EntityStore> clone() {
            return new Tag();
        }
    }

    /** The fields a one-lane cast needs. Shared by both holders. */
    public abstract static class CastFields
    {
        public boolean active;
        public int slot;
        public int move;
        public int phase;
        public int startTick;
        public int endTick;
        public int rung;
        public int rungStartTick;
        public int chainId;
        public float charge;
        public int reason;
        public int lastChainTick;
        public int lingerUntil;

        protected void copyTo(CastFields to)
        {
            to.active = active;
            to.slot = slot;
            to.move = move;
            to.phase = phase;
            to.startTick = startTick;
            to.endTick = endTick;
            to.rung = rung;
            to.rungStartTick = rungStartTick;
            to.chainId = chainId;
            to.charge = charge;
            to.reason = reason;
            to.lastChainTick = lastChainTick;
            to.lingerUntil = lingerUntil;
        }

        /** Starts a cast in place. */
        public void begin(int now, int duration, int chainId)
        {
            this.active = true;
            this.phase = 1;
            this.startTick = now;
            this.endTick = now + duration;
            this.rung = 0;
            this.rungStartTick = now;
            this.chainId = chainId;
            this.charge = 0f;
            this.lastChainTick = now;
        }
    }

    /** Always present on every caster; a cast is a field flip. */
    public static final class CastState extends CastFields implements Component<EntityStore>
    {
        @Override
        public Component<EntityStore> clone()
        {
            CastState copy = new CastState();
            copyTo(copy);
            return copy;
        }
    }

    /** Added for a cast, kept for {@code linger} ticks after it ends, then removed. */
    public static final class ActiveCast extends CastFields implements Component<EntityStore>
    {
        @Override
        public Component<EntityStore> clone()
        {
            ActiveCast copy = new ActiveCast();
            copyTo(copy);
            return copy;
        }
    }

    // Ballast: a player carries dozens of components, and an archetype move copies every column.
    // These give bench entities a realistic width without dragging in engine systems.

    public abstract static class Ballast
    {
        public double a, b, c, d;
    }

    public static final class Ballast0 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast0(); } }
    public static final class Ballast1 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast1(); } }
    public static final class Ballast2 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast2(); } }
    public static final class Ballast3 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast3(); } }
    public static final class Ballast4 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast4(); } }
    public static final class Ballast5 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast5(); } }
    public static final class Ballast6 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast6(); } }
    public static final class Ballast7 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast7(); } }
    public static final class Ballast8 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast8(); } }
    public static final class Ballast9 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast9(); } }
    public static final class Ballast10 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast10(); } }
    public static final class Ballast11 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast11(); } }
    public static final class Ballast12 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast12(); } }
    public static final class Ballast13 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast13(); } }
    public static final class Ballast14 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast14(); } }
    public static final class Ballast15 extends Ballast implements Component<EntityStore> { @Override public Component<EntityStore> clone() { return new Ballast15(); } }
}
