package expensetracker.service;

import expensetracker.exception.ValidationException;
import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import expensetracker.storage.ExpenseRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Основная логика приложения: добавление и удаление трат, фильтрация и статистика.
 * <p>
 * Все изменения сначала записываются в хранилище и только потом попадают в память,
 * поэтому при ошибке записи данные в памяти и в файле не расходятся. Каждое изменение
 * выполняется как одна операция «прочитать — изменить — записать» ({@link ExpenseRepository#update}):
 * если файл данных одновременно использует другой экземпляр программы, его записи не теряются.
 * <p>
 * При удалении сервис перечитывает записи под блокировкой и сверяет постоянный идентификатор.
 * Две траты с одной датой, категорией и суммой имеют разные идентификаторы.
 * <p>
 * Класс не потокобезопасен: методы нельзя вызывать одновременно из разных потоков. Графический
 * интерфейс выполняет запись в фоновом потоке и на это время блокирует окно, поэтому вызовы не пересекаются.
 */
public class ExpenseService {

    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(ExpenseService.class);

    /** Хранилище трат. */
    private final ExpenseRepository repository;
    /** Источник текущей даты. */
    private final Clock clock;
    /** Все траты в памяти. */
    private final List<Expense> expenses;

    /**
     * Создаёт сервис и загружает ранее сохранённые траты.
     *
     * @param repository хранилище трат
     * @param clock      источник текущей даты (в тестах подменяется фиксированным)
     */
    public ExpenseService(ExpenseRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.expenses = new ArrayList<>(repository.load());
        LOG.info("Loaded {} expense(s) from storage", expenses.size());
    }

    /**
     * Сообщает, сколько строк файла данных не удалось разобрать при последнем чтении.
     * Такие строки не теряются: хранилище записывает их обратно без изменений.
     *
     * @return количество нераспознанных строк
     */
    public int skippedLineCount() {
        return repository.skippedLineCount();
    }

    /**
     * Возвращает сегодняшнюю дату по часам сервиса.
     *
     * @return текущая дата
     */
    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * Добавляет трату после проверки всех полей.
     *
     * @param date     дата траты; {@code null} означает «сегодня»
     * @param category категория траты
     * @param amount   сумма траты (не более двух знаков после запятой)
     * @return добавленная запись
     * @throws ValidationException если дата, категория или сумма недопустимы
     * @throws expensetracker.exception.StorageException если изменение не удалось сохранить
     */
    public Expense addExpense(LocalDate date, Category category, BigDecimal amount) {
        LocalDate day = (date == null) ? today() : date;
        validateDate(day);
        validateCategory(category);
        Expense expense = Expense.of(day, category, normalizeAmount(amount));

        List<Expense> updated = repository.update(current -> {
            List<Expense> changed = new ArrayList<>(current);
            changed.add(expense);
            return changed;
        });
        replaceMemory(updated);
        LOG.info("Expense added: {} {} {}", expense.date(), expense.category(), expense.amount());
        return expense;
    }

    /**
     * Удаляет трату. Запись ищется в актуальном содержимом хранилища по постоянному идентификатору.
     *
     * @param target трата, выбранная пользователем
     * @return {@code true}, если запись найдена и удалена; {@code false}, если её уже нет
     *         (например, её удалила другая копия программы) — список в памяти при этом обновляется
     * @throws expensetracker.exception.StorageException если изменение не удалось сохранить
     */
    public boolean removeExpense(Expense target) {
        Objects.requireNonNull(target, "target");
        AtomicBoolean removed = new AtomicBoolean(false);
        List<Expense> updated = repository.update(current -> {
            int index = indexOfSame(current, target);
            if (index < 0) {
                return current;
            }
            List<Expense> changed = new ArrayList<>(current);
            changed.remove(index);
            removed.set(true);
            return changed;
        });
        replaceMemory(updated);
        if (removed.get()) {
            LOG.info("Expense removed: {} {} {}", target.date(), target.category(), target.amount());
        } else {
            LOG.warn("Expense to remove was not found in storage: {} {} {}",
                    target.date(), target.category(), target.amount());
        }
        return removed.get();
    }

    /**
     * Ищет в списке запись с идентификатором выбранной траты.
     *
     * @param list   список для поиска
     * @param sample образец
     * @return номер найденной записи или -1
     */
    private static int indexOfSame(List<Expense> list, Expense sample) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(sample.id())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Заменяет список трат в памяти актуальным списком из хранилища.
     *
     * @param actual актуальный список трат
     */
    private void replaceMemory(List<Expense> actual) {
        expenses.clear();
        expenses.addAll(actual);
    }

    /**
     * Возвращает все траты в хронологическом порядке.
     *
     * @return неизменяемый список трат
     */
    public List<Expense> getAll() {
        return filter(null, null);
    }

    /**
     * Фильтрует траты по категории и/или дню.
     *
     * @param category категория; {@code null} — любая
     * @param day      день; {@code null} — любой
     * @return неизменяемый список трат в хронологическом порядке
     */
    public List<Expense> filter(Category category, LocalDate day) {
        return expenses.stream()
                .filter(e -> category == null || e.category() == category)
                .filter(e -> day == null || e.date().equals(day))
                .sorted(Comparator.comparing(Expense::date))
                .toList();
    }

    /**
     * Считает общую сумму всех трат.
     *
     * @return сумма всех трат
     */
    public BigDecimal total() {
        return StatisticsCalculator.total(expenses);
    }

    /**
     * Строит статистику по категориям. Доля каждой категории считается от всех трат
     * выбранного дня (или от всех трат, если день не задан), даже если показана только
     * одна категория.
     *
     * @param day      день; {@code null} — за всё время
     * @param category категория, которую нужно показать; {@code null} — все категории
     * @return статистика по категориям
     */
    public List<CategoryStat> statistics(LocalDate day, Category category) {
        return StatisticsCalculator.byCategory(filter(null, day)).stream()
                .filter(stat -> category == null || stat.category() == category)
                .toList();
    }

    /**
     * Проверяет дату траты по общим правилам {@link ExpenseRules}.
     *
     * @param day дата
     * @throws ValidationException если дата в будущем или слишком давняя
     */
    private void validateDate(LocalDate day) {
        ExpenseRules.validateDate(day, today());
    }

    /**
     * Проверяет, что категория выбрана.
     *
     * @param category категория
     * @throws ValidationException если категория не выбрана
     */
    private void validateCategory(Category category) {
        if (category == null) {
            throw new ValidationException("Категория не выбрана");
        }
    }

    /**
     * Проверяет сумму по общим правилам {@link ExpenseRules} и приводит её к двум знакам после запятой
     * (без округления: сумма с долями копейки отклоняется).
     *
     * @param amount сумма
     * @return сумма с двумя знаками после запятой
     * @throws ValidationException если сумма не указана, не положительна, слишком велика
     *                             или содержит больше двух знаков после запятой
     */
    private BigDecimal normalizeAmount(BigDecimal amount) {
        return ExpenseRules.normalizeAmount(amount);
    }
}
