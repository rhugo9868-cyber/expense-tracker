package expensetracker.service;

import expensetracker.exception.StorageException;
import expensetracker.exception.ValidationException;
import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка основной логики: добавление, удаление, фильтры и статистика.
 */
class ExpenseServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

    private InMemoryExpenseRepository repository;
    private ExpenseService service;

    /** Перед каждым тестом создаёт пустой сервис с фиксированной датой. */
    @BeforeEach
    void setUp() {
        repository = new InMemoryExpenseRepository();
        service = new ExpenseService(repository, CLOCK);
    }

    /** Должно быть не менее 10 категорий (требование задания). */
    @Test
    void hasAtLeastTenCategories() {
        assertTrue(Category.values().length >= 10);
    }

    /** Корректная трата сохраняется, сумма приводится к двум знакам после запятой. */
    @Test
    void addsValidExpenseWithTwoDecimals() {
        Expense expense = service.addExpense(TODAY, Category.FOOD, new BigDecimal("100.5"));
        assertEquals("100.50", expense.amount().toPlainString());
        assertEquals(1, service.getAll().size());
        assertEquals(1, repository.storedSize());
    }

    /** Сумма с долями копейки не округляется молча, а отклоняется. */
    @Test
    void amountWithFractionOfKopeckIsRejected() {
        ValidationException e = assertThrows(ValidationException.class,
                () -> service.addExpense(TODAY, Category.FOOD, new BigDecimal("100.005")));
        assertTrue(e.getMessage().contains("двух знаков"));
        assertEquals(0, repository.storedSize());
    }

    /** Сумма чуть больше максимума отклоняется, а не округляется до допустимой. */
    @Test
    void amountJustAboveMaximumIsRejected() {
        assertThrows(ValidationException.class,
                () -> service.addExpense(TODAY, Category.FOOD, new BigDecimal("10000000.004")));
        assertEquals(0, repository.storedSize());
    }

    /** Если дата не указана, берётся сегодняшняя. */
    @Test
    void nullDateMeansToday() {
        Expense expense = service.addExpense(null, Category.CAFE, new BigDecimal("10"));
        assertEquals(TODAY, expense.date());
    }

    /** Нулевая и отрицательная суммы отклоняются. */
    @Test
    void rejectsZeroAndNegativeAmount() {
        assertThrows(ValidationException.class, () -> service.addExpense(TODAY, Category.FOOD, BigDecimal.ZERO));
        assertThrows(ValidationException.class, () -> service.addExpense(TODAY, Category.FOOD, new BigDecimal("-1")));
        assertThrows(ValidationException.class,
                () -> service.addExpense(TODAY, Category.FOOD, new BigDecimal("0.004")));
        assertTrue(service.getAll().isEmpty());
    }

    /** Слишком большая сумма и отсутствие суммы отклоняются. */
    @Test
    void rejectsHugeAndMissingAmount() {
        assertThrows(ValidationException.class,
                () -> service.addExpense(TODAY, Category.FOOD, new BigDecimal("10000000.01")));
        assertThrows(ValidationException.class, () -> service.addExpense(TODAY, Category.FOOD, null));
    }

    /** Будущая и слишком давняя даты отклоняются. */
    @Test
    void rejectsFutureAndAncientDates() {
        assertThrows(ValidationException.class,
                () -> service.addExpense(TODAY.plusDays(1), Category.FOOD, BigDecimal.TEN));
        assertThrows(ValidationException.class,
                () -> service.addExpense(LocalDate.of(1999, 12, 31), Category.FOOD, BigDecimal.TEN));
    }

    /** Без категории трата не добавляется. */
    @Test
    void rejectsMissingCategory() {
        assertThrows(ValidationException.class, () -> service.addExpense(TODAY, null, BigDecimal.TEN));
    }

    /** Фильтр по категории и дню возвращает только подходящие траты. */
    @Test
    void filtersByCategoryAndDay() {
        service.addExpense(TODAY, Category.FOOD, new BigDecimal("100"));
        service.addExpense(TODAY.minusDays(1), Category.FOOD, new BigDecimal("200"));
        service.addExpense(TODAY, Category.TRAVEL, new BigDecimal("300"));

        assertEquals(2, service.filter(Category.FOOD, null).size());
        assertEquals(2, service.filter(null, TODAY).size());
        assertEquals(1, service.filter(Category.FOOD, TODAY).size());
        assertEquals(3, service.filter(null, null).size());
    }

    /** Список возвращается в хронологическом порядке. */
    @Test
    void returnsExpensesInChronologicalOrder() {
        service.addExpense(TODAY, Category.FOOD, BigDecimal.ONE);
        service.addExpense(TODAY.minusDays(5), Category.FOOD, BigDecimal.ONE);
        List<Expense> all = service.getAll();
        assertEquals(TODAY.minusDays(5), all.get(0).date());
    }

    /** Общая сумма и статистика по категориям считаются верно. */
    @Test
    void calculatesTotalAndStatistics() {
        service.addExpense(TODAY, Category.FOOD, new BigDecimal("300"));
        service.addExpense(TODAY, Category.TRANSPORT, new BigDecimal("100"));

        assertEquals("400.00", service.total().toPlainString());
        List<CategoryStat> stats = service.statistics(null, null);
        assertEquals(2, stats.size());
        assertEquals("75.00", stats.get(0).percent().toPlainString());
    }

    /** Доля выбранной категории считается от всех трат, а не от одной категории. */
    @Test
    void categoryStatisticsKeepsShareOfAllExpenses() {
        service.addExpense(TODAY, Category.FOOD, new BigDecimal("300"));
        service.addExpense(TODAY, Category.TRANSPORT, new BigDecimal("100"));

        List<CategoryStat> stats = service.statistics(null, Category.TRANSPORT);
        assertEquals(1, stats.size());
        assertEquals("25.00", stats.get(0).percent().toPlainString());
        assertTrue(service.statistics(null, Category.GIFTS).isEmpty());
    }

    /** Статистика за день учитывает только траты этого дня. */
    @Test
    void statisticsForDayUsesOnlyThatDay() {
        service.addExpense(TODAY, Category.FOOD, new BigDecimal("100"));
        service.addExpense(TODAY.minusDays(1), Category.FOOD, new BigDecimal("900"));
        assertEquals("100.00", service.statistics(TODAY, null).get(0).total().toPlainString());
    }

    /** Сервис удаляет только выбранный UUID, даже при полном совпадении видимых значений. */
    @Test
    void removesExpenseById() {
        Expense expense = service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN);
        Expense other = Expense.of(TODAY, Category.FOOD, new BigDecimal("11"));
        assertFalse(service.removeExpense(other));
        assertEquals(1, service.getAll().size());
        assertFalse(service.removeExpense(Expense.of(TODAY, Category.FOOD, new BigDecimal("10.00"))));
        assertTrue(service.removeExpense(expense));
        assertTrue(service.getAll().isEmpty());
        assertEquals(0, repository.storedSize());
        assertFalse(service.removeExpense(expense));
    }

    /** Из двух одинаковых трат удаляется только одна. */
    @Test
    void removesOnlyOneOfIdenticalExpenses() {
        Expense first = service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN);
        service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN);
        assertTrue(service.removeExpense(first));
        assertEquals(1, service.getAll().size());
        assertEquals(1, repository.storedSize());
    }

    /** При сбое записи трата не остаётся в памяти. */
    @Test
    void failedSaveDoesNotChangeMemory() {
        repository.setFailOnSave(true);
        assertThrows(StorageException.class, () -> service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN));
        assertTrue(service.getAll().isEmpty());
    }

    /** При сбое записи удаление отменяется. */
    @Test
    void failedSaveKeepsExpenseOnRemove() {
        Expense expense = service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN);
        repository.setFailOnSave(true);
        assertThrows(StorageException.class, () -> service.removeExpense(expense));
        assertEquals(1, service.getAll().size());
    }

    /** Ранее сохранённые траты загружаются при создании сервиса. */
    @Test
    void loadsStoredExpensesOnCreation() {
        service.addExpense(TODAY, Category.FOOD, BigDecimal.TEN);
        ExpenseService restarted = new ExpenseService(repository, CLOCK);
        assertEquals(1, restarted.getAll().size());
    }

    /** Две копии программы с одним файлом данных не затирают записи друг друга. */
    @Test
    void twoInstancesKeepEachOthersExpenses() {
        ExpenseService other = new ExpenseService(repository, CLOCK);

        service.addExpense(TODAY, Category.FOOD, new BigDecimal("115"));
        other.addExpense(TODAY, Category.TRANSPORT, new BigDecimal("220"));

        assertEquals(2, repository.storedSize());
        assertEquals(2, other.getAll().size());
        service.addExpense(TODAY, Category.FOOD, new BigDecimal("10"));
        assertEquals(3, service.getAll().size());
        assertEquals(new BigDecimal("345.00"), service.total());
    }

    /** Удаление не возвращает в файл записи, которые уже удалила другая копия. */
    @Test
    void removeUsesFreshStorage() {
        Expense first = service.addExpense(TODAY, Category.FOOD, new BigDecimal("100"));
        ExpenseService other = new ExpenseService(repository, CLOCK);

        assertTrue(other.removeExpense(first));
        assertFalse(service.removeExpense(first));
        assertEquals(0, repository.storedSize());
        assertTrue(service.getAll().isEmpty());
    }
}
