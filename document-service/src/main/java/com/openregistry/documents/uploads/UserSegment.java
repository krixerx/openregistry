package com.openregistry.documents.uploads;

import com.openregistry.documents.storage.StorageKeys;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A username that can be one segment of a storage key. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = UserSegment.Validator.class)
@interface UserSegment {

  String message() default "is not a usable username";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /** Also refuses a missing one. */
  class Validator implements ConstraintValidator<UserSegment, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return StorageKeys.isSegment(value) && value.length() <= 255;
    }
  }
}
