package com.listingservice.search;

import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Review finding B6: the translate() tables were misaligned (67 vs 68 chars; 65 vs 68 in
 * ListingRepository), so "Đà Nẵng" folded to "aanang" in SQL but "danang" in Java and never matched.
 */
class VietnameseTextFoldingTest {

    /** Same algorithm as ListingService/ListingSearchRepositoryImpl.compactText. */
    private static String javaFold(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("\\s+", "");
    }

    /** PostgreSQL translate(lower(x), from, to) semantics, with C-locale lower() (ASCII only). */
    private static String sqlFold(String value, String from, String to) {
        int[] fromCps = from.codePoints().toArray();
        int[] toCps = to.codePoints().toArray();
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(cp -> {
            int lowered = cp < 128 ? Character.toLowerCase(cp) : cp;
            int index = -1;
            for (int i = 0; i < fromCps.length; i++) {
                if (fromCps[i] == lowered) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                out.appendCodePoint(lowered);
            } else if (index < toCps.length) {
                out.appendCodePoint(toCps[index]);
            }
        });
        return out.toString().replace(" ", "");
    }

    @Test
    void tablesHaveSameLength() {
        assertThat(VietnameseTextFolding.PLAIN.codePointCount(0, VietnameseTextFolding.PLAIN.length()))
                .isEqualTo(VietnameseTextFolding.ACCENTED.codePointCount(0, VietnameseTextFolding.ACCENTED.length()));
    }

    @Test
    void everyAccentedCharacterMapsToItsBaseLetter() {
        int[] from = VietnameseTextFolding.ACCENTED.codePoints().toArray();
        int[] to = VietnameseTextFolding.PLAIN.codePoints().toArray();
        for (int i = 0; i < from.length; i++) {
            String source = new String(Character.toChars(from[i]));
            assertThat(new String(Character.toChars(to[i])))
                    .as("index %d: %s", i, source)
                    .isEqualTo(javaFold(source));
        }
    }

    @Test
    void accentedTableHasNoDuplicates() {
        int[] from = VietnameseTextFolding.ACCENTED.codePoints().toArray();
        assertThat(Arrays.stream(from).distinct().count()).isEqualTo(from.length);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Đà Nẵng", "đà nẵng", "ĐÀ NẴNG", "Hồ Chí Minh", "Thừa Thiên Huế", "Bà Rịa – Vũng Tàu",
            "Hà Nội", "Quảng Ngãi", "Đắk Lắk", "Hội An", "Phú Quốc", "Cần Thơ"})
    void sqlFoldingMatchesJavaFolding(String place) {
        assertThat(sqlFold(place, VietnameseTextFolding.ACCENTED, VietnameseTextFolding.PLAIN))
                .isEqualTo(javaFold(place));
    }

    @Test
    void listingRepositoryStateQueryUsesTheSharedTables() throws Exception {
        Method method = Arrays.stream(ListingRepository.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("searchActiveListings"))
                .findFirst()
                .orElseThrow();
        String jpql = method.getAnnotation(Query.class).value();
        Matcher matcher = Pattern.compile("translate\\([^,]+,\\s*'([^']*)',\\s*'([^']*)'\\)").matcher(jpql);
        assertThat(matcher.find()).as("translate(...) in searchActiveListings").isTrue();
        assertThat(matcher.group(1)).isEqualTo(VietnameseTextFolding.ACCENTED);
        assertThat(matcher.group(2)).isEqualTo(VietnameseTextFolding.PLAIN);
    }
}
