package com.corpbank.common.validation;

import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Documented
@Constraint(validatedBy = ValidInnValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidInn {

    InnLength length() default InnLength.ANY;

    String message() default "Invalid Russian INN format or checksum";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
