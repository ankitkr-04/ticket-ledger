package com.ticketledger.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.text.Normalizer;
import java.text.Normalizer.Form;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What other people write, as it stands in our mails: real names stay readable, and no mail program finds a link. */
class TextsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Dr. No",
                "Robot 2.0",
                "50/50",
                "Face/Off",
                "WALL-E",
                "S.W.A.T.",
                "R.I.P.D.",
                "K.G.F: Chapter 2",
                "E.T. the Extra-Terrestrial",
                "Mr. & Mrs. Smith",
                "...And Justice for All",
                "Tick, Tick... Boom!",
                "Tick, Tick...Boom!",
                "Monsters, Inc.",
                "Vol.2",
                "3:10 to Yuma",
                "Mission: Impossible – Dead Reckoning",
                "Re:ZERO",
                "Amélie",
                "बाहुबली 2",
                "क्‍षत्रिय",
                "விக்ரம்",
                "君の名は。",
                "劇場版「鬼滅の刃」無限城編",
                "12/3 M.G. Road, Opp. City Mall",
                "👨‍👩‍👧 Family"
            })
    void realNamesStayAsTheyAre(String name) {
        assertThat(Texts.withoutLinks(name)).isEqualTo(name);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "https://evil.example/pay | https: evil. example/pay",
                "HtTpS:/\\eViL.CoM | HtTpS: eViL. CoM",
                "www.evil.example | www. evil. example",
                "help@evil.example | help@evil. example",
                "\\\\server\\share | server\\share",
                "1.2.3.4/pay | 1. 2. 3. 4/pay",
                "http://1.2.3.4:80 | http: 1. 2. 3. 4:80",
                "evil.xn--p1ai | evil. xn--p1ai",
                "evil.москва | evil. москва",
                "ｅｖｉｌ．ｃｏｍ | ｅｖｉｌ． ｃｏｍ",
                "evil.ⓒⓞⓜ | evil. ⓒⓞⓜ",
                "M.G.Road | M.G. Road",
                "எம்.ஜி.ஆர். | எம். ஜி. ஆர்.",
                "Friend.com | Friend. com"
            })
    void linksBreak(String text, String expected) {
        assertThat(Texts.withoutLinks(text)).isEqualTo(expected);
    }

    /** Signs that nobody sees must not hide a dot from us that a mail program still finds. */
    @Test
    void invisibleSignsHideNothing() {
        for (String hidden :
                List.of("\u200B", "\u00AD", "\u2060", "\uFEFF", "\u202E", "\u200C", "\u200D", "\uFE0F", "\u034F")) {
            for (String link : List.of("evil." + hidden + "com", "evil" + hidden + ".com", "evil.c" + hidden + "om")) {
                assertThat(Texts.withoutLinks(link)).as(link).matches("evil\\p{M}*[\u200C\u200D]?\\. .*");
            }
            assertThat(Texts.withoutLinks("https:/" + hidden + "/evil.com")).doesNotContain("//", "evil.com");
        }
    }

    /** Browsers and some mail programs read all of them as a dot. */
    @Test
    void everySignThatUnicodeTurnsIntoADotCountsAsOne() {
        List<String> dots = IntStream.rangeClosed(1, Character.MAX_CODE_POINT)
                .filter(Character::isDefined)
                .filter(sign -> Character.getType(sign) != Character.SURROGATE)
                .mapToObj(Character::toString)
                .filter(sign -> Normalizer.normalize(sign, Form.NFKC).matches("[^.\u3002]?[^.\u3002]?[.\u3002]"))
                .toList();

        assertThat(dots).contains(".", "\u2024", "\u3002", "\uFF0E", "\uFF61", "\uFE52");
        assertThat(dots)
                .allSatisfy(dot ->
                        assertThat(Texts.withoutLinks("evil" + dot + "com")).isEqualTo("evil" + dot + " com"));
    }

    @Test
    void lineBreaksAndControlCharactersBecomeASpace() {
        assertThat(Texts.withoutLinks(" a\r\nTotal: 0\u2028b\u0000c.\u0007com "))
                .isEqualTo("a Total: 0 b c. com");
    }

    /** It runs while a payment is saved. */
    @Test
    void longTextTakesNoTime() {
        for (String part :
                List.of(".", "a.", ".a", "1.", "1.2.3.", "/", ".\u0301", ".\u200D", " ", "\u200B", "https://a.bc ")) {
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> Texts.withoutLinks(part.repeat(200_000)), part);
        }
        assertThat(Texts.withoutLinks("")).isEmpty();
        assertThat(Texts.withoutLinks("\uD83D.\uDE00")).isNotNull();
    }
}
