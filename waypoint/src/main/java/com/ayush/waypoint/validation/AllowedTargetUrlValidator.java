package com.ayush.waypoint.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class AllowedTargetUrlValidator implements ConstraintValidator<AllowedTargetUrl, String> {

    private final TargetUrlPolicy policy;

    public AllowedTargetUrlValidator(TargetUrlPolicy policy) {
        this.policy = policy;
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true; // @NotEmpty reports that
        }
        String reason = policy.check(value);
        if (reason == null) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(reason).addConstraintViolation();
        return false;
    }
}
