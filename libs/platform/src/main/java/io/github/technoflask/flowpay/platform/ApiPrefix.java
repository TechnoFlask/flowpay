package io.github.technoflask.flowpay.platform;

/**
 * What an application puts in front of the {@code /v1/…} paths. The gateway declares one ({@code
 * /api}), so that the staff rules match its paths too: {@code /api/v1/ops/**}, not {@code
 * /v1/ops/**}. A service declares none.
 */
public record ApiPrefix(String value) {

    static final ApiPrefix NONE = new ApiPrefix("");

    public ApiPrefix {
        if (!value.isEmpty() && (!value.startsWith("/") || value.endsWith("/"))) {
            throw new IllegalArgumentException(
                    "An API prefix starts with a slash and doesn't end with one: " + value);
        }
    }
}
