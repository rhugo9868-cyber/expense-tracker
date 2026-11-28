package expensetracker.model;

import java.math.BigDecimal;

/**
 * Статистика по одной категории трат.
 *
 * @param category категория
 * @param total    сумма всех трат категории
 * @param percent  доля категории в общих тратах, в процентах (два знака после запятой)
 * @param count    количество трат в категории
 */
public record CategoryStat(Category category, BigDecimal total, BigDecimal percent, long count) {
}
