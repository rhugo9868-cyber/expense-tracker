package expensetracker.service;

import expensetracker.exception.ValidationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Проверка разбора суммы, введённой пользователем.
 */
class AmountParserTest {

    /** Целое число разбирается без изменений. */
    @Test
    void parsesInteger() {
        assertEquals(0, new BigDecimal("1250").compareTo(AmountParser.parse("1250")));
    }

    /** Точка и запятая допускаются как разделитель. */
    @Test
    void acceptsDotAndComma() {
        assertEquals(0, new BigDecimal("1250.50").compareTo(AmountParser.parse("1250.50")));
        assertEquals(0, new BigDecimal("1250.50").compareTo(AmountParser.parse("1250,50")));
    }

    /** Пробел как разделитель тысяч и пробелы по краям допускаются. */
    @Test
    void acceptsThousandsSeparatorAndEdgeSpaces() {
        assertEquals(0, new BigDecimal("12500").compareTo(AmountParser.parse(" 12 500 ")));
    }

    /** Неразрывный и узкий неразрывный пробелы тоже допускаются как разделители тысяч. */
    @Test
    void acceptsNoBreakSpaces() {
        assertEquals(0, new BigDecimal("1250.50").compareTo(AmountParser.parse("1\u00A0250,50")));
        assertEquals(0, new BigDecimal("1000000").compareTo(AmountParser.parse("1\u202F000\u202F000")));
    }

    /** Пробелы не на месте разделителя тысяч не склеиваются в одно число. */
    @Test
    void rejectsMisplacedSpaces() {
        assertThrows(ValidationException.class, () -> AmountParser.parse("1 2 3"));
        assertThrows(ValidationException.class, () -> AmountParser.parse("1234 567"));
        assertThrows(ValidationException.class, () -> AmountParser.parse("12  500"));
    }

    /** Пустая строка и null отклоняются. */
    @Test
    void rejectsEmptyAndNull() {
        assertThrows(ValidationException.class, () -> AmountParser.parse(""));
        assertThrows(ValidationException.class, () -> AmountParser.parse("   "));
        assertThrows(ValidationException.class, () -> AmountParser.parse(null));
    }

    /** Отрицательное число отклоняется. */
    @Test
    void rejectsNegative() {
        ValidationException e = assertThrows(ValidationException.class, () -> AmountParser.parse("-5"));
        assertEquals("Сумма должна быть больше нуля", e.getMessage());
    }

    /** Буквы и экспоненциальная запись отклоняются. */
    @Test
    void rejectsLettersAndExponent() {
        assertThrows(ValidationException.class, () -> AmountParser.parse("abc"));
        assertThrows(ValidationException.class, () -> AmountParser.parse("1e9"));
        assertThrows(ValidationException.class, () -> AmountParser.parse("12.3.4"));
    }

    /** Слишком длинная строка отклоняется. */
    @Test
    void rejectsTooLongInput() {
        assertThrows(ValidationException.class, () -> AmountParser.parse("1".repeat(50)));
    }
}
