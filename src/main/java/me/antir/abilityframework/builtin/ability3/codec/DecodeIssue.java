package me.antir.abilityframework.builtin.ability3.codec;

import javax.annotation.Nullable;

/**
 * One thing that was wrong with a document the framework loaded anyway. The engine's codecs are
 * pass/fail — a decode either produces a value or throws — which leaves no way to say "this
 * loaded, but you should know the charge array was the wrong length". That gap is how a strict
 * array codec silently became a save-bricking bug.
 *
 * @param severity  how bad it is (see {@link Severity})
 * @param component the saved component the issue came from, e.g. {@code "AbilitySlots"}
 * @param version   the document's schema version, or {@link SchemaVersions#LEGACY_UNVERSIONED}
 * @param detail    human-readable specifics — safe to log, never parsed
 */
public record DecodeIssue(Severity severity, String component, int version, String detail, @Nullable Throwable cause)
{
    public enum Severity
    {
        /** Expected and handled: a legacy document was upgraded. Worth counting, not worth alarming. */
        MIGRATED,
        /** The document was malformed but repairable; the loaded value is sound. */
        REPAIRED,
        /** Data was unreadable and defaulted — the player lost something. Always investigate. */
        DROPPED
    }

    public static DecodeIssue migrated(String component, int fromVersion, String detail) {
        return new DecodeIssue(Severity.MIGRATED, component, fromVersion, detail, null);
    }

    public static DecodeIssue repaired(String component, int version, String detail) {
        return new DecodeIssue(Severity.REPAIRED, component, version, detail, null);
    }

    public static DecodeIssue dropped(String component, int version, String detail, @Nullable Throwable cause) {
        return new DecodeIssue(Severity.DROPPED, component, version, detail, cause);
    }

    @Override
    public String toString() {
        return severity + " " + component + " (v" + version + "): " + detail;
    }
}
