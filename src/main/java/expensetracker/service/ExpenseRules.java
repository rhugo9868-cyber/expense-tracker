package expensetracker.service;

import expensetracker.exception.ValidationException;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Общие правила проверки траты. Одни и те же правила применяются к данным из формы,
 * консоли и CSV-файла, чтобы испорченный файл не обходил проверки.
 */
public final class ExpenseRules {

    /** Максимально допустимая сумма одной траты. */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000.00");

    /** Самая ранняя допустимая дата траты. */
    public static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private ExpenseRules() {
    }

    /**
     * Проверяет дату траты.
     *
     * @param day   проверяемая дата
     * @param today сегодняшняя дата
     * @throws ValidationException если дата в будущем или раньше {@link #MIN_DATE}
     */
    public static void validateDate(LocalDate day, LocalDate today) {
        if (day.isAfter(today)) {
            throw new ValidationException("Нельзя записать трату на будущую дату");
        }
        if (day.isBefore(MIN_DATE)) {
            throw new ValidationException("Дата не может быть раньше " + DateParser.FORMAT.format(MIN_DATE));
        }
    }

    /**
     * Проверяет сумму и приводит её к двум знакам после запятой.
     * Сумма не округляется молча: больше двух знаков после запятой (дробные копейки) — ошибка,
     * а максимум сравнивается с исходным, а не с округлённым числом.
     *
     * @param amount сумма
     * @return сумма с двумя знаками после запятой
     * @throws ValidationException если сумма не указана, не положительна, слишком велика
     *                             или содержит больше двух знаков после запятой
     */
    public static BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new ValidationException("Сумма не указана");
        }
        if (amount.signum() <= 0) {
            throw new ValidationException("Сумма должна быть больше нуля");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new ValidationException("Сумма может содержать не больше двух знаков после запятой (копейки)");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new ValidationException("Сумма слишком велика (максимум " + MAX_AMOUNT.toPlainString() + ")");
        }
        return amount.setScale(2);
    }
}
