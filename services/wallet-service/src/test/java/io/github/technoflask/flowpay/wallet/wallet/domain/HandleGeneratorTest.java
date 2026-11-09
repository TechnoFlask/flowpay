package io.github.technoflask.flowpay.wallet.wallet.domain;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HandleGeneratorTest {

    private static final RandomGenerator SEEDED = new Random(42);

    /** The shipped lists: around 300 words each, 1 to 10 letters a-z, no duplicates (#11). */
    @ParameterizedTest
    @ValueSource(strings = {"handles/adjectives.txt", "handles/nouns.txt"})
    void theShippedWordListsKeepTheRules(String resource) throws IOException {
        List<String> words = words(resource);

        assertThat(words).hasSizeGreaterThanOrEqualTo(300).doesNotHaveDuplicates();
        assertThat(words).allMatch(word -> word.matches("^[a-z]{1,10}$"), "1 to 10 letters a-z");
    }

    @Test
    void theShippedListsShareNoWord() throws IOException {
        Set<String> adjectives = new HashSet<>(words("handles/adjectives.txt"));
        assertThat(words("handles/nouns.txt")).noneMatch(adjectives::contains);
    }

    @Test
    void generatesHandlesFromTheLists() {
        HandleGenerator generator =
                new HandleGenerator(List.of("lucky", "brave"), List.of("comet", "wicket"), SEEDED);

        List<Handle> handles = IntStream.range(0, 50).mapToObj(i -> generator.get()).toList();

        assertThat(handles)
                .allSatisfy(
                        handle ->
                                assertThat(handle.value())
                                        .matches(
                                                "^(lucky|brave)\\.(comet|wicket)\\.\\d{5}@flowpay$"));
        assertThat(new HashSet<>(handles)).hasSizeGreaterThan(40);
    }

    @Test
    void theLongestWordsStillMakeAValidHandle() {
        HandleGenerator generator =
                new HandleGenerator(List.of("abcdefghij"), List.of("klmnopqrst"), SEEDED);

        assertThat(generator.get().value()).hasSize(35);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Lucky", "lucky1", "abcdefghijk", "lu-cky"})
    void refusesABadWord(String word) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new HandleGenerator(List.of(word), List.of("comet"), SEEDED));
    }

    @Test
    void refusesAnEmptyListOrDuplicates() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new HandleGenerator(List.of(), List.of("comet"), SEEDED));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new HandleGenerator(
                                        List.of("lucky"), List.of("comet", "comet"), SEEDED));
    }

    private static List<String> words(String resource) throws IOException {
        try (InputStream in =
                HandleGeneratorTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            return new String(in.readAllBytes(), UTF_8).lines().filter(l -> !l.isBlank()).toList();
        }
    }
}
