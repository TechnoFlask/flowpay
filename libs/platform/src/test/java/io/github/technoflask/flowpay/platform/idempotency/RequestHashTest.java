package io.github.technoflask.flowpay.platform.idempotency;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RequestHashTest {

    private static byte[] hash(String method, String path, String body) {
        return RequestHash.of(method, path, body.getBytes(UTF_8));
    }

    private static byte[] hash(String body) {
        return hash("POST", "/v1/transfers", body);
    }

    @Test
    void isSha256() {
        assertThat(hash("{}")).hasSize(32);
    }

    @Test
    void keyOrderAndWhitespaceDoNotCount() {
        assertThat(hash("{\"a\":1,\"b\":{\"x\":[1,2],\"y\":null}}"))
                .isEqualTo(hash(" {\n \"b\" : { \"y\":null, \"x\":[ 1, 2 ] },\t\"a\": 1 } "));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"100|100.0", "100|1e2", "100.50|100.5", "0|-0", "0|0.000", "0.1|1E-1"})
    void numbersAreComparedByValue(String a, String b) {
        assertThat(hash("{\"amount\":" + a + "}")).isEqualTo(hash("{\"amount\":" + b + "}"));
    }

    /** As doubles these two are equal; as money they are not. */
    @Test
    void decimalsAreExactNotDoubles() {
        assertThat(hash("{\"amount\":0.1}")).isNotEqualTo(hash("{\"amount\":0.10000000000000001}"));
    }

    @Test
    void escapesAreComparedByTheirCharacters() {
        assertThat(hash("{\"note\":\"caf\\u00e9\"}")).isEqualTo(hash("{\"note\":\"café\"}"));
    }

    @Test
    void anyDifferenceInMeaningCounts() {
        byte[] base = hash("{\"amount\":100,\"note\":\"rent\"}");
        assertThat(hash("{\"amount\":100.01,\"note\":\"rent\"}")).isNotEqualTo(base);
        assertThat(hash("{\"amount\":\"100\",\"note\":\"rent\"}")).isNotEqualTo(base);
        assertThat(hash("{\"amount\":100,\"note\":\"Rent\"}")).isNotEqualTo(base);
        assertThat(hash("{\"amount\":100}")).isNotEqualTo(base);
        assertThat(hash("{\"amount\":100,\"note\":\"rent\",\"extra\":null}")).isNotEqualTo(base);
        assertThat(hash("[100,\"rent\"]")).isNotEqualTo(hash("[\"rent\",100]"));
    }

    @Test
    void methodAndPathCount() {
        String body = "{\"amount\":1}";
        assertThat(hash("POST", "/v1/transfers", body))
                .isNotEqualTo(hash("POST", "/v1/fundings", body))
                .isNotEqualTo(hash("PUT", "/v1/transfers", body));
    }

    /** Each part is length-prefixed, so moving a boundary changes the hash. */
    @Test
    void partsCannotBleedIntoEachOther() {
        assertThat(hash("POST", "/a", "")).isNotEqualTo(hash("POS", "T/a", ""));
    }

    @Test
    void anEmptyBodyDiffersFromAnEmptyObject() {
        assertThat(hash("")).isNotEqualTo(hash("{}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount=100", "{not json", "<xml/>"})
    void aBodyThatIsNotJsonIsHashedRaw(String body) {
        assertThat(RequestHash.canonicalBody(body.getBytes(UTF_8)))
                .startsWith((byte) 'R')
                .endsWith(body.getBytes(UTF_8));
        assertThat(hash(body)).isNotEqualTo(hash(body + " "));
    }

    @Test
    void hugeExponentsStayShort() {
        byte[] canonical = RequestHash.canonicalBody("1e999".getBytes(UTF_8));

        assertThat(new String(canonical, UTF_8)).isEqualTo("J1E+999");
    }
}
