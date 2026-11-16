package io.github.technoflask.flowpay.platform.idempotency;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The SHA-256 that tells a retry from a different request under the same key: the method, the path
 * (with any query string) and the body (S-11.10).
 *
 * <p>A JSON body is compared by meaning, not by bytes (as Stripe compares parameters): it is parsed
 * into a generic tree and written out canonically, with object keys sorted, no whitespace, strings
 * re-escaped and numbers normalised ({@code 100}, {@code 100.0} and {@code 1e2} are one number). So
 * a client that rebuilds the same body differently still gets its replay, and the hash depends on
 * no request class: a field added to a DTO later changes nothing. A body that is not JSON is hashed
 * as raw bytes.
 */
final class RequestHash {

    /** Decimals are read exactly, never through a double. */
    private static final JsonMapper PARSER =
            JsonMapper.builder()
                    .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .build();

    private RequestHash() {}

    /**
     * @param path the path and, if there is one, the query string
     * @param body the raw request body; empty when there is none
     * @return 32 bytes
     */
    static byte[] of(String method, String path, byte[] body) {
        MessageDigest sha256 = sha256();
        // Each part is length-prefixed, so no two different (method, path, body) give one input.
        update(sha256, method.getBytes(StandardCharsets.UTF_8));
        update(sha256, path.getBytes(StandardCharsets.UTF_8));
        update(sha256, canonicalBody(body));
        return sha256.digest();
    }

    /** {@code J} + canonical JSON, or {@code R} + the raw bytes when the body is not JSON. */
    static byte[] canonicalBody(byte[] body) {
        if (body.length == 0) {
            return new byte[0];
        }
        JsonNode tree;
        try {
            tree = PARSER.readTree(body);
        } catch (JacksonException e) {
            tree = null;
        }
        if (tree == null || tree.isMissingNode()) {
            byte[] raw = new byte[body.length + 1];
            raw[0] = 'R';
            System.arraycopy(body, 0, raw, 1, body.length);
            return raw;
        }
        StringBuilder out = new StringBuilder("J");
        write(tree, out);
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String canonical(JsonNode node) {
        StringBuilder out = new StringBuilder();
        write(node, out);
        return out.toString();
    }

    private static void write(JsonNode node, StringBuilder out) {
        if (node.isObject()) {
            // String order is UTF-16 code unit order, as in RFC 8785 (JCS).
            List<String> names = new ArrayList<>(node.propertyNames());
            names.sort(null);
            out.append('{');
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(PARSER.writeValueAsString(names.get(i))).append(':');
                write(node.get(names.get(i)), out);
            }
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                write(node.get(i), out);
            }
            out.append(']');
        } else if (node.isNumber()) {
            // Scientific notation for large exponents, so 1e1000000 stays short.
            BigDecimal number = node.decimalValue();
            out.append(number.signum() == 0 ? "0" : number.stripTrailingZeros().toString());
        } else {
            // Strings, booleans and null, as Jackson escapes them.
            out.append(PARSER.writeValueAsString(node));
        }
    }

    private static void update(MessageDigest digest, byte[] part) {
        int length = part.length;
        digest.update(
                new byte[] {
                    (byte) (length >>> 24),
                    (byte) (length >>> 16),
                    (byte) (length >>> 8),
                    (byte) length
                });
        digest.update(part);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM has SHA-256", e);
        }
    }
}
