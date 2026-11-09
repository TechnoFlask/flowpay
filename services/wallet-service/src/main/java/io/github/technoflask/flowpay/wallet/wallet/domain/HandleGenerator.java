package io.github.technoflask.flowpay.wallet.wallet.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * Random Handles in the Docker style decided in #6: {@code <adjective>.<noun>.<5 digits>@flowpay}.
 * With around 300 words in each list there are about 900 crore combinations, so a collision is
 * rare; the caller retries on one.
 *
 * <p>Each word is 1 to 10 letters, {@code a-z} only, so a Handle is at most 27 characters and
 * always matches the Handle format. The constructor refuses any list that breaks this.
 */
public final class HandleGenerator implements Supplier<Handle> {

    private static final Pattern WORD = Pattern.compile("^[a-z]{1,10}$");

    private final List<String> adjectives;
    private final List<String> nouns;
    private final RandomGenerator random;

    public HandleGenerator(List<String> adjectives, List<String> nouns, RandomGenerator random) {
        this.adjectives = checked("adjectives", adjectives);
        this.nouns = checked("nouns", nouns);
        this.random = Objects.requireNonNull(random, "random");
    }

    @Override
    public Handle get() {
        return Handle.of(
                adjectives.get(random.nextInt(adjectives.size())),
                nouns.get(random.nextInt(nouns.size())),
                random.nextInt(100_000));
    }

    private static List<String> checked(String name, List<String> words) {
        List<String> copy = List.copyOf(words);
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("No " + name);
        }
        for (String word : copy) {
            if (!WORD.matcher(word).matches()) {
                throw new IllegalArgumentException(
                        "Not 1 to 10 letters a-z in " + name + ": " + word);
            }
        }
        if (new HashSet<>(copy).size() != copy.size()) {
            throw new IllegalArgumentException("Duplicate words in " + name);
        }
        return copy;
    }
}
