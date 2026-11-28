package expensetracker.service;

import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Расчёт статистики по списку трат: общая сумма, суммы и доли по категориям.
 * Все вычисления выполняются с помощью Stream API.
 */
public final class StatisticsCalculator {

    /** Число 100 для расчёта процентов. */
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Одна сотая процента — шаг, на который корректируются доли. */
    private static final BigDecimal ONE_HUNDREDTH = new BigDecimal("0.01");
    /** Сколько знаков после запятой хранить при точном расчёте доли до округления. */
    private static final int EXACT_SCALE = 10;

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private StatisticsCalculator() {
    }

    /**
     * Считает общую сумму трат.
     *
     * @param expenses список трат
     * @return сумма с двумя знаками после запятой (для пустого списка — {@code 0.00})
     */
    public static BigDecimal total(List<Expense> expenses) {
        return expenses.stream()
                .map(Expense::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Группирует траты по категориям и считает сумму, долю и количество для каждой.
     * В результат попадают только категории, в которых есть траты; они отсортированы
     * по убыванию суммы. Доли округляются до сотых методом наибольшего остатка, поэтому
     * их сумма всегда равна ровно 100,00 % (например, три равные категории дают
     * 33,34 + 33,33 + 33,33, а не 99,99 %).
     *
     * @param expenses список трат
     * @return статистика по категориям
     */
    public static List<CategoryStat> byCategory(List<Expense> expenses) {
        BigDecimal grandTotal = total(expenses);
        Map<Category, List<Expense>> groups = expenses.stream()
                .collect(Collectors.groupingBy(Expense::category, () -> new EnumMap<>(Category.class),
                        Collectors.toList()));
        Map<Category, BigDecimal> sums = new EnumMap<>(Category.class);
        groups.forEach((category, items) -> sums.put(category, total(items)));
        Map<Category, BigDecimal> shares = shares(sums, grandTotal);
        return groups.entrySet().stream()
                .map(entry -> new CategoryStat(entry.getKey(), sums.get(entry.getKey()),
                        shares.get(entry.getKey()), entry.getValue().size()))
                .sorted(Comparator.comparing(CategoryStat::total).reversed()
                        .thenComparing(CategoryStat::category))
                .toList();
    }

    /**
     * Распределяет 100 % между категориями методом наибольшего остатка: каждая доля сначала
     * округляется вниз до сотых, затем недостающие сотые добавляются категориям с наибольшими
     * отброшенными остатками.
     *
     * @param sums  суммы по категориям
     * @param whole общая сумма
     * @return доли категорий в процентах с двумя знаками после запятой
     */
    static Map<Category, BigDecimal> shares(Map<Category, BigDecimal> sums, BigDecimal whole) {
        Map<Category, BigDecimal> result = new EnumMap<>(Category.class);
        if (whole.signum() == 0) {
            sums.keySet().forEach(category -> result.put(category, BigDecimal.ZERO.setScale(2)));
            return result;
        }
        Map<Category, BigDecimal> remainders = new EnumMap<>(Category.class);
        BigDecimal distributed = BigDecimal.ZERO;
        for (Map.Entry<Category, BigDecimal> entry : sums.entrySet()) {
            BigDecimal exact = entry.getValue().multiply(HUNDRED).divide(whole, EXACT_SCALE, RoundingMode.DOWN);
            BigDecimal floor = exact.setScale(2, RoundingMode.DOWN);
            result.put(entry.getKey(), floor);
            remainders.put(entry.getKey(), exact.subtract(floor));
            distributed = distributed.add(floor);
        }
        int missing = HUNDRED.subtract(distributed).divide(ONE_HUNDREDTH, 0, RoundingMode.HALF_UP).intValue();
        remainders.entrySet().stream()
                .sorted(Map.Entry.<Category, BigDecimal>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(Math.max(missing, 0))
                .forEach(entry -> result.merge(entry.getKey(), ONE_HUNDREDTH, BigDecimal::add));
        return result;
    }

    /**
     * Считает долю части от целого в процентах.
     *
     * @param part  часть
     * @param whole целое
     * @return процент с двумя знаками после запятой; если целое равно нулю — {@code 0.00}
     */
    public static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (whole.signum() == 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
