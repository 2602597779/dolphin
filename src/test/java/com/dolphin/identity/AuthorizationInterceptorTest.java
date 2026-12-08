package com.dolphin.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** 授权拦截器回归:401/403/放行三条路径 + SYSTEM 内部通道。 */
class AuthorizationInterceptorTest {

    private final AuthorizationInterceptor interceptor =
            new AuthorizationInterceptor(new ObjectMapper());

    static class SecuredController {
        @RequirePermission(Permission.HUMAN_CLAIM)
        public void claim() {
        }
    }

    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    static class ClassSecuredController {
        public void summary() {
        }
    }

    private static HandlerMethod handler(Class<?> type, String method) throws Exception {
        Object bean = type.getDeclaredConstructor().newInstance();
        return new HandlerMethod(bean, type.getMethod(method));
    }

    @Test
    void missingPrincipalReturns401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(new MockHttpServletRequest(), response,
                handler(SecuredController.class, "claim"));

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("未认证");
    }

    @Test
    void wrongRoleReturns403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(Principal.ATTR,
                Principal.operator("u-viewer", "只读运营", Role.VIEWER));
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response,
                handler(SecuredController.class, "claim"));

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("无权限");
    }

    @Test
    void matchingRolePasses() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(Principal.ATTR,
                Principal.operator("u-agent", "客服坐席", Role.AGENT));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response,
                handler(SecuredController.class, "claim"))).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void classLevelAnnotationIsEnforced() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(Principal.ATTR,
                Principal.operator("u-agent", "客服坐席", Role.AGENT));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response,
                handler(ClassSecuredController.class, "summary"))).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void systemPrincipalBypassesMatrix() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(Principal.ATTR, Principal.system());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response,
                handler(SecuredController.class, "claim"))).isTrue();
    }
}
