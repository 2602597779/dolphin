package com.dolphin.identity;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式授权注解:标注在 Controller 方法或类上,由 {@link AuthorizationInterceptor} 裁决。
 *
 * <p>语义为 <b>OR</b>:列出的权限满足任意一个即放行。例如审批接口同时允许
 * 运营的 {@code TICKET_APPROVE} 与客户的 {@code TICKET_APPROVE_OWN}。
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
public @interface RequirePermission {
    Permission[] value();
}
