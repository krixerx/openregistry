package com.openregistry.documents.records;

import com.openregistry.documents.storage.StorageKeys;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.regex.Pattern;

/**
 * The owner's id can be part of a storage key, and a person's is a UUID, so a username or a
 * personal code is refused.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidOwner.Validator.class)
@interface ValidOwner {

  String message() default "is not an owner's id";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /** Checks the id against the owner's type. */
  class Validator implements ConstraintValidator<ValidOwner, Owner> {

    private static final Pattern UUID =
        Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @Override
    public boolean isValid(Owner owner, ConstraintValidatorContext context) {
      if (owner == null || owner.type() == null || owner.id() == null) {
        return true;
      }
      boolean valid =
          owner.type() == OwnerType.PERSON
              ? UUID.matcher(owner.id()).matches()
              : StorageKeys.isSegment(owner.id());
      if (!valid) {
        context.disableDefaultConstraintViolation();
        context
            .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
            .addPropertyNode("id")
            .addConstraintViolation();
      }
      return valid;
    }
  }
}
