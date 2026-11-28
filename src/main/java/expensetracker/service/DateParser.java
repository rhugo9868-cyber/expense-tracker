package expensetracker.service;

import expensetracker.exception.ValidationException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.regex.Pattern;

/**
 * Разбор даты, введённой пользователем, в формате ДД.ММ.ГГГГ со строгой проверкой
 * (несуществующие даты, например 31.02.2026, отвергаются). Используется и консольным,
 * и графическим интерфейсом, поэтому правила и сообщения об ошибке в двух режимах одинаковы.
 */
public final class DateParser {

    /** Формат даты ДД.ММ.ГГГГ со строгой проверкой. */
    public static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    /** Внешний вид даты: ровно две цифры дня, две цифры месяца и четыре цифры года, без знака. */
    private static final Pattern STRICT_SHAPE = Pattern.compile("\\d{2}\\.\\d{2}\\.\\d{4}");

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private DateParser() {
    }

    /**
     * Разбирает дату.
     *
     * @param text текст вида ДД.ММ.ГГГГ; пустой текст означает «сегодня»
     * @return дата или {@code null}, если текст пуст
     * @throws ValidationException если дата не существует или записана в другом формате
     */
    public static LocalDate parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (!STRICT_SHAPE.matcher(clean(text)).matches()) {
            throw new ValidationException("Неверная дата «" + clean(text)
                    + "»: используйте существующую дату в формате ДД.ММ.ГГГГ");
        }
        try {
            return LocalDate.parse(clean(text), FORMAT);
        } catch (DateTimeParseException e) {
            throw new ValidationException("Неверная дата «" + clean(text)
                    + "»: используйте существующую дату в формате ДД.ММ.ГГГГ");
        }
    }

    /**
     * Убирает пробелы по краям, включая неразрывные.
     *
     * @param text исходный текст
     * @return текст без пробелов по краям
     */
    private static String clean(String text) {
        return AmountParser.EDGE_SPACES.matcher(text).replaceAll("");
    }
}
