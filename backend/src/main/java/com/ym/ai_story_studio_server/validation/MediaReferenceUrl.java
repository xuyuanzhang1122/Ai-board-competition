package com.ym.ai_story_studio_server.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 校验媒体参考图/缩略图 URL：
 * 允许合法的 http(s) 绝对地址，或以配置的本地存储前缀（默认 {@code /uploads/}）开头且不含路径穿越的站内相对地址。
 */
@Documented
@Constraint(validatedBy = MediaReferenceUrlValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface MediaReferenceUrl {

    String message() default "参考图URL格式不正确";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
