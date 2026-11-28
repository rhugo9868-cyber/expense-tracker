package expensetracker.service;

import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка расчёта итогов и долей по категориям.
 */
class StatisticsCalculatorTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    /**
     * Создаёт трату для теста.
     *
     * @param category категория
     * @param amount   сумма
     * @return трата
     */
    private Expense expense(Category category, String amount) {
        return Expense.of(DAY, category, new BigDecimal(amount));
    }

    /** Итог пустого списка равен 0.00. */
    @Test
    void totalOfEmptyListIsZero() {
        assertEquals("0.00", StatisticsCalculator.total(List.of()).toPlainString());
    }

    /** Итог равен сумме всех трат. */
    @Test
    void totalSumsAllAmounts() {
        List<Expense> list = List.of(expense(Category.FOOD, "100.10"), expense(Category.CAFE, "50.20"));
        assertEquals("150.30", StatisticsCalculator.total(list).toPlainString());
    }

    /** Суммы, доли и количество считаются по категориям; порядок — по убыванию суммы. */
    @Test
    void groupsByCategoryAndSortsByTotalDescending() {
        List<Expense> list = List.of(expense(Category.TRANSPORT, "50.00"),
                expense(Category.FOOD, "100.00"), expense(Category.FOOD, "50.00"));
        List<CategoryStat> stats = StatisticsCalculator.byCategory(list);

        assertEquals(2, stats.size());
        assertEquals(Category.FOOD, stats.get(0).category());
        assertEquals("150.00", stats.get(0).total().toPlainString());
        assertEquals("75.00", stats.get(0).percent().toPlainString());
        assertEquals(2, stats.get(0).count());
        assertEquals(Category.TRANSPORT, stats.get(1).category());
        assertEquals("25.00", stats.get(1).percent().toPlainString());
    }

    /**
     * Доли округляются до сотых так, что в сумме дают ровно 100 %: лишняя сотая достаётся
     * категории с наибольшим остатком, при равных остатках — первой по порядку категорий.
     */
    @Test
    void percentsAreRoundedAndSumToHundred() {
        List<Expense> list = List.of(expense(Category.FOOD, "10.00"),
                expense(Category.CAFE, "10.00"), expense(Category.GIFTS, "10.00"));
        List<CategoryStat> stats = StatisticsCalculator.byCategory(list);
        assertEquals(List.of("33.34", "33.33", "33.33"),
                stats.stream().map(stat -> stat.percent().toPlainString()).toList());
        assertEquals(Category.FOOD, stats.get(0).category());
        assertEquals(new BigDecimal("100.00"),
                stats.stream().map(CategoryStat::percent).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Сумма долей равна 100 % и для неравных сумм (7 категорий по 1 рублю и одна на 3 рубля). */
    @Test
    void unevenPercentsAlsoSumToHundred() {
        List<Expense> list = new java.util.ArrayList<>();
        Category[] categories = Category.values();
        for (int i = 0; i < 7; i++) {
            list.add(expense(categories[i], "1.00"));
        }
        list.add(expense(Category.OTHER, "3.00"));
        BigDecimal sum = StatisticsCalculator.byCategory(list).stream()
                .map(CategoryStat::percent).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("100.00"), sum);
    }

    /** Деление на нулевой итог даёт 0.00 и не вызывает ошибку. */
    @Test
    void percentOfZeroWholeIsZero() {
        assertEquals("0.00", StatisticsCalculator.percent(BigDecimal.ZERO, BigDecimal.ZERO).toPlainString());
    }

    /** Для пустого списка статистика пуста. */
    @Test
    void statisticsOfEmptyListIsEmpty() {
        assertTrue(StatisticsCalculator.byCategory(List.of()).isEmpty());
    }
}
