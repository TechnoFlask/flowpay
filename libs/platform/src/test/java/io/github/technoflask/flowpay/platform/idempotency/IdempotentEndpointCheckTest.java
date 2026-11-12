package io.github.technoflask.flowpay.platform.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

/** The startup check that keeps an {@link Idempotent} method from silently not being one. */
class IdempotentEndpointCheckTest {

    private static final Duration TTL = Duration.ofHours(24);

    static class Controller {

        @Idempotent
        public ResponseEntity<Map<String, String>> good() {
            return ResponseEntity.ok(Map.of("ok", "ok"));
        }

        @Idempotent
        public ResponseEntity<String> textBody() {
            return ResponseEntity.ok("ok");
        }

        @Idempotent
        public String notAnEntity() {
            return "ok";
        }

        @Idempotent
        public final ResponseEntity<Map<String, String>> finalMethod() {
            return ResponseEntity.ok(Map.of("ok", "ok"));
        }
    }

    private static List<String> check(
            String methodName, Object bean, Duration ttl, RequestMethod... methods)
            throws NoSuchMethodException {
        Method method = Controller.class.getMethod(methodName);
        RequestMappingInfo mapping = RequestMappingInfo.paths("/x").methods(methods).build();
        return IdempotentEndpointCheck.problemsWith(
                new StaticApplicationContext(), mapping, new HandlerMethod(bean, method), ttl);
    }

    private static Object proxied() {
        ProxyFactory factory = new ProxyFactory(new Controller());
        factory.setProxyTargetClass(true);
        return factory.getProxy();
    }

    @Test
    void aProxiedPostReturningResponseEntityPasses() throws Exception {
        assertThat(check("good", proxied(), TTL, RequestMethod.POST)).isEmpty();
    }

    @Test
    void theKeyTtlMustBeSet() throws Exception {
        assertThat(check("good", proxied(), null, RequestMethod.POST))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("flowpay.idempotency.key-ttl");
    }

    @Test
    void theMethodMustReturnAResponseEntity() throws Exception {
        assertThat(check("notAnEntity", proxied(), TTL, RequestMethod.POST))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("ResponseEntity");
    }

    @Test
    void theBodyMustBeJson() throws Exception {
        assertThat(check("textBody", proxied(), TTL, RequestMethod.POST))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("JSON body");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "PUT"})
    void theMappingMustBePostOnly(String other) throws Exception {
        assertThat(check("good", proxied(), TTL, RequestMethod.valueOf(other)))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("POST only");
        assertThat(check("good", proxied(), TTL, RequestMethod.POST, RequestMethod.valueOf(other)))
                .hasSize(1);
        // No method condition matches every method.
        assertThat(check("good", proxied(), TTL)).hasSize(1);
    }

    @Test
    void theControllerMustBeProxiedAndTheMethodOverridable() throws Exception {
        assertThat(check("good", new Controller(), TTL, RequestMethod.POST))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("not proxied");
        assertThat(check("finalMethod", proxied(), TTL, RequestMethod.POST))
                .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                .contains("not proxied");
    }

    @Test
    void keysMustBePrintableAsciiUpTo255() {
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("0b9f8c1e-5d3a-4c2b-9e1f-7a6b5c4d3e2f"))
                .matches();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("k".repeat(255))).matches();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("k".repeat(256)).matches()).isFalse();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("a b").matches()).isFalse();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("café").matches()).isFalse();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("a\tb").matches()).isFalse();
        assertThat(IdempotencyProblems.KEY_FORMAT.matcher("").matches()).isFalse();
    }
}
