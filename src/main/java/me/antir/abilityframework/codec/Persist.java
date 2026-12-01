package me.antir.abilityframework.codec;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field as part of a record's persisted schema, so {@link RecordCodecs} can derive the
 * {@code BuilderCodec} and the deep copy for it instead of both being written by hand.
 *
 * <p>A field WITHOUT this annotation is not in the schema at all: it is never written, never read
 * back, and a copy leaves it at whatever a fresh instance has. That is the right answer for a cache
 * or a debug one-shot, and it is why the annotation is opt-in rather than opt-out — forgetting to
 * mark a field loses a value, while forgetting to exclude one would persist a stale ref.
 *
 * <h2>Omitted at its default</h2>
 * A field equal to what a freshly constructed instance holds is left out of the document entirely,
 * and a missing key decodes back to that same default. Saves stay small and readable, and a record
 * that gained a field reads old documents with no migration. {@link #always()} turns that off for
 * the one case it gets wrong: a field whose default is non-null and whose null means something.
 *
 * @see RecordCodecs#of(Class)
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Persist
{
    /**
     * The document key. Empty means the field name with its first letter upper-cased, which is the
     * spelling every hand-written codec in the frameworks already uses ({@code tamed} to
     * {@code "Tamed"}).
     *
     * <p>Name it explicitly the moment a field is renamed in Java: the KEY is what is already on
     * disk, and letting it follow a refactor silently drops the saved value.
     */
    String name() default "";

    /** Schema documentation, passed straight through to {@code FieldBuilder.documentation}. */
    String doc() default "";

    /**
     * Writes the field even when it equals the fresh-instance default.
     *
     * <p>For a field that defaults to something non-null and where null is a distinct state: the
     * omit-at-default rule cannot tell "never set" from "deliberately cleared", and restores the
     * default for both.
     */
    boolean always() default false;
}
