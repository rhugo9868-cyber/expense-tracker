package expensetracker.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Одна запись о трате. Объект неизменяемый.
 *
 * @param id       постоянный идентификатор записи, сохраняемый в CSV и используемый при удалении
 * @param date     дата траты
 * @param category категория траты
 * @param amount   сумма траты в рублях (положительная, два знака после запятой)
 */
public record Expense(UUID id, LocalDate date, Category category, BigDecimal amount) {

    /**
     * Проверяет, что ни одно поле записи не равно {@code null}.
     *
     * @param id       идентификатор записи
     * @param date     дата траты
     * @param category категория траты
     * @param amount   сумма траты
     */
    public Expense {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(amount, "amount");
    }

    /**
     * Создаёт новую запись со случайным идентификатором.
     *
     * @param date     дата траты
     * @param category категория траты
     * @param amount   сумма траты
     * @return новая запись
     */
    public static Expense of(LocalDate date, Category category, BigDecimal amount) {
        return new Expense(UUID.randomUUID(), date, category, amount);
    }
}
