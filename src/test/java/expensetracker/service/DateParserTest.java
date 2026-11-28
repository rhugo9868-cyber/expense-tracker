package expensetracker.service;

import expensetracker.exception.ValidationException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Проверка разбора даты, введённой пользователем.
 */
class DateParserTest {

    /** Существующая дата разбирается, пробелы по краям игнорируются. */
    @Test
    void parsesValidDate() {
        assertEquals(LocalDate.of(2026, 11, 25), DateParser.parse(" 25.11.2026 "));
    }

    /** Пустой ввод означает «сегодня» (возвращается null). */
    @Test
    void blankMeansToday() {
        assertNull(DateParser.parse(""));
        assertNull(DateParser.parse("   "));
        assertNull(DateParser.parse(null));
    }

    /** Несуществующая дата не заменяется сегодняшней, а вызывает ошибку. */
    @Test
    void rejectsNonexistentDate() {
        ValidationException e = assertThrows(ValidationException.class, () -> DateParser.parse("31.02.2026"));
        assertEquals("Неверная дата «31.02.2026»: используйте существующую дату в формате ДД.ММ.ГГГГ", e.getMessage());
    }

    /** Другой формат записи тоже отвергается. */
    @Test
    void rejectsWrongFormat() {
        assertThrows(ValidationException.class, () -> DateParser.parse("2026-11-25"));
        assertThrows(ValidationException.class, () -> DateParser.parse("вчера"));
        assertThrows(ValidationException.class, () -> DateParser.parse("01.01.-2026"));
        assertThrows(ValidationException.class, () -> DateParser.parse("1.1.2026"));
    }
}
