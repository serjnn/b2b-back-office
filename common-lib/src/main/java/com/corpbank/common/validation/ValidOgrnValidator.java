package com.corpbank.common.validation;

import com.corpbank.common.validation.TaxIdChecksums.OgrnType;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class ValidOgrnValidator implements ConstraintValidator<ValidOgrn, String> {

    private OgrnType expectedType = OgrnType.ANY;

    @Override
    public void initialize(ValidOgrn constraintAnnotation) {
        this.expectedType = constraintAnnotation.type();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        return TaxIdChecksums.isValidOgrn(value, expectedType);
    }
}
