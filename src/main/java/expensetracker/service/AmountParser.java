package expensetracker.service;

import expensetracker.exception.ValidationException;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * Безопасный разбор суммы, введённой пользователем.
 * <p>
 * Допускаются целые и дробные числа (разделитель — точка или запятая). Пробелы допускаются
 * только как разделители групп по три цифры: «1 250,50» — верно, «1 2 3» — ошибка. В качестве
 * такого пробела принимаются обычный, неразрывный (U+00A0), узкий неразрывный (U+202F, его
 * ставит русская раскладка) и тонкий (U+2009) пробелы. Экспоненциальная запись ({@code 1e9}),
 * знаки и буквы отклоняются: так программа не может получить число неожиданного порядка или формата.
 */
public final class AmountParser {

    /** Максимальная длина вводимой суммы. */
    private static final int MAX_INPUT_LENGTH = 20;
    /** Символы, допустимые как разделители групп разрядов. */
    private static final String GROUP_SEPARATORS = " \\u00A0\\u202F\\u2009";
    /** Пробелы по краям строки, включая неразрывные (метод {@code strip()} их не убирает). */
    static final Pattern EDGE_SPACES =
            Pattern.compile("^[\\s" + GROUP_SEPARATORS + "]+|[\\s" + GROUP_SEPARATORS + "]+$");
    /** Шаблон допустимой записи суммы: целая часть (с группами по три цифры или без них) и дробная часть. */
    private static final Pattern NUMBER = Pattern.compile(
            "(\\d{1,3}(?:[" + GROUP_SEPARATORS + "]\\d{3})+|\\d+)(?:\\.\\d+)?");

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private AmountParser() {
    }

    /**
     * Преобразует строку в сумму. Диапазон и число знаков после запятой проверяет
     * {@link ExpenseRules#normalizeAmount(BigDecimal)}.
     *
     * @param text текст, введённый пользователем
     * @return сумма в виде {@link BigDecimal}
     * @throws ValidationException если строка пуста, содержит минус, буквы, лишние пробелы или слишком длинная
     */
    public static BigDecimal parse(String text) {
        if (text == null || text.isBlank()) {
            throw new ValidationException("Сумма не указана");
        }
        String normalized = EDGE_SPACES.matcher(text).replaceAll("").replace(',', '.');
        if (normalized.length() > MAX_INPUT_LENGTH) {
            throw new ValidationException("Сумма должна быть числом вида 1250, 1 250 или 1250.50");
        }
        if (normalized.startsWith("-") || normalized.startsWith("−")) {
            throw new ValidationException("Сумма должна быть больше нуля");
        }
        if (!NUMBER.matcher(normalized).matches()) {
            throw new ValidationException("Сумма должна быть числом вида 1250, 1 250 или 1250.50");
        }
        return new BigDecimal(normalized.replaceAll("[" + GROUP_SEPARATORS + "]", ""));
    }
}
