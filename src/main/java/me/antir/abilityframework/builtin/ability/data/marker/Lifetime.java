package me.antir.abilityframework.builtin.ability.data.marker;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Which lifecycle systems a mark wants, declared on the mark class:
 * {@code @Lifetime({REACT, EXPIRE, CLEAR_ON_DEATH})}.
 *
 * <ul>
 * <li>No annotation means the registration default ({@link MarkerLifetime#SESSION}, or
 *     {@link MarkerLifetime#PERSISTENT} with a codec). {@code @Lifetime({})} means no systems.</li>
 * <li>Inherited through superclasses only (not interfaces); a subclass annotation wins.</li>
 * </ul>
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Lifetime
{
    /** Order and duplicates are irrelevant. */
    MarkerLifetime[] value() default {};
}
