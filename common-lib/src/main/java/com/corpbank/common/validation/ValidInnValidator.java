package com.corpbank.common.validation;

import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class ValidInnValidator implements ConstraintValidator<ValidInn, String> {

    private InnLength expectedLength = InnLength.ANY;

    @Override
    public void initialize(ValidInn constraintAnnotation) {
        this.expectedLength = constraintAnnotation.length();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        return TaxIdChecksums.isValidInn(value, expectedLength);
    }
}
