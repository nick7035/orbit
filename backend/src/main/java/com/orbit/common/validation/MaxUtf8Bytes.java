package com.orbit.common.validation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * UTF-8 로 value 바이트 이하여야 해요. @Size 는 글자 수라서 한글(한 글자 3바이트)을 막지 못해요.
 * 비어 있는 값(null)은 통과해요.
 */
@Documented
@Constraint(validatedBy = MaxUtf8BytesValidator.class)
@Target({FIELD, PARAMETER, RECORD_COMPONENT})
@Retention(RUNTIME)
public @interface MaxUtf8Bytes {

    int value();

    String message() default "너무 길어요";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
