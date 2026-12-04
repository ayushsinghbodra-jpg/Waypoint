package com.ayush.waypoint.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/** The annotated string must be a URL that {@link TargetUrlPolicy} allows. */
@Documented
@Constraint(validatedBy = AllowedTargetUrlValidator.class)
@Target(FIELD)
@Retention(RUNTIME)
public @interface AllowedTargetUrl {
    String message() default TargetUrlPolicy.INVALID;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
