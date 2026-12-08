package expensetracker.cli;

import expensetracker.exception.StorageException;
import expensetracker.exception.ValidationException;
import expensetracker.export.ExcelExporter;
import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import expensetracker.service.AmountParser;
import expensetracker.service.DateParser;
import expensetracker.service.ExpenseRules;
import expensetracker.service.ExpenseService;
import expensetracker.service.StatisticsCalculator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Консольный (текстовый) интерфейс приложения.
 * <p>
 * Ввод и вывод передаются в конструктор, поэтому класс можно проверять модульными тестами
 * без реальной консоли. Любая ошибка ввода обрабатывается внутри меню и не приводит
 * к аварийному завершению программы. Удаление траты и перезапись существующего файла Excel
 * выполняются только после подтверждения.
 */
public class ConsoleApp {

    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(ConsoleApp.class);
    /** Имя файла экспорта по умолчанию. */
    private static final String DEFAULT_EXPORT_FILE = "expenses.xlsx";
    /** Ответы, которые считаются согласием. */
    private static final Set<String> YES_ANSWERS = Set.of("д", "да", "y", "yes", "1");
    /** Подсказка к вопросам «да/нет». */
    private static final String YES_NO_HINT = " (д/y — да, Enter — нет): ";

    /** Сервис учёта трат. */
    private final ExpenseService service;
    /** Экспорт в Excel. */
    private final ExcelExporter exporter;
    /** Источник ввода пользователя. */
    private final BufferedReader in;
    /** Приёмник вывода. */
    private final PrintStream out;

    /**
     * Создаёт консольный интерфейс.
     *
     * @param service  сервис учёта трат
     * @param exporter экспорт в Excel
     * @param in       источник ввода
     * @param out      приёмник вывода
     */
    public ConsoleApp(ExpenseService service, ExcelExporter exporter, BufferedReader in, PrintStream out) {
        this.service = service;
        this.exporter = exporter;
        this.in = in;
        this.out = out;
    }

    /**
     * Запускает главный цикл меню; завершается при выборе пункта «0» или конце ввода.
     */
    public void run() {
        reportSkippedLines();
        boolean running = true;
        while (running) {
            printMenu();
            String line = readLine("Выберите пункт меню: ");
            if (line == null) {
                break;
            }
            running = handle(line.strip());
        }
        out.println("Работа завершена. До свидания!");
    }

    /**
     * Сообщает, если в файле данных есть строки, которые не удалось разобрать.
     */
    private void reportSkippedLines() {
        int skipped = service.skippedLineCount();
        if (skipped > 0) {
            out.println("Внимание: нераспознанных строк в файле данных: " + skipped + ". Они не учитываются "
                    + "в списке и статистике и не удаляются: при следующей записи файла они сохранятся "
                    + "без изменений.");
        }
    }

    /**
     * Выполняет выбранный пункт меню, перехватывая все ошибки.
     *
     * @param choice номер пункта меню
     * @return {@code false}, если нужно выйти из программы
     */
    private boolean handle(String choice) {
        try {
            return dispatch(choice);
        } catch (ValidationException | StorageException e) {
            out.println("Ошибка: " + e.getMessage());
            LOG.info("Operation rejected: {}", e.getMessage());
        } catch (RuntimeException e) {
            out.println("Непредвиденная ошибка: " + e.getMessage());
            LOG.error("Unexpected error in console mode", e);
        }
        return true;
    }

    /**
     * Вызывает действие, соответствующее пункту меню.
     *
     * @param choice номер пункта меню
     * @return {@code false}, если выбран выход
     */
    private boolean dispatch(String choice) {
        switch (choice) {
            case "1" -> addExpense();
            case "2" -> printExpenses(service.getAll());
            case "3" -> showTotalStatistics();
            case "4" -> showCategoryStatistics();
            case "5" -> showDayExpenses();
            case "6" -> exportExpenses(null);
            case "7" -> exportExpenses(chooseCategory());
            case "8" -> printCategories();
            case "9" -> deleteExpense();
            case "0" -> {
                return false;
            }
            default -> out.println("Неизвестный пункт меню: «" + choice + "»");
        }
        return true;
    }

    /**
     * Печатает главное меню.
     */
    private void printMenu() {
        out.println();
        out.println("===== Учёт личных трат =====");
        out.println("1. Добавить трату");
        out.println("2. Показать все траты");
        out.println("3. Общая статистика (итого и по категориям)");
        out.println("4. Статистика по выбранной категории");
        out.println("5. Траты за выбранный день");
        out.println("6. Экспорт всех трат в Excel");
        out.println("7. Экспорт выбранной категории в Excel");
        out.println("8. Список категорий");
        out.println("9. Удалить трату");
        out.println("0. Выход");
    }

    /**
     * Запрашивает сумму, категорию и дату и добавляет трату.
     * Сумма проверяется полностью (формат и диапазон) сразу после ввода.
     */
    private void addExpense() {
        BigDecimal amount = ExpenseRules.normalizeAmount(AmountParser.parse(ask("Введите сумму (руб.): ")));
        Category category = chooseCategory();
        LocalDate date = DateParser.parse(ask("Дата (ДД.ММ.ГГГГ), Enter — сегодня: "));
        Expense expense = service.addExpense(date, category, amount);
        out.println("Трата добавлена: " + describe(expense));
    }

    /**
     * Показывает общую сумму и статистику по всем категориям.
     */
    private void showTotalStatistics() {
        ExpenseService.Snapshot snapshot = service.snapshot();
        out.println("Всего потрачено: " + snapshot.total().toPlainString() + " руб.");
        printStatistics(snapshot.statistics(null, null));
    }

    /**
     * Показывает статистику выбранной категории (доля считается от всех трат).
     */
    private void showCategoryStatistics() {
        Category category = chooseCategory();
        List<CategoryStat> stats = service.statistics(null, category);
        if (stats.isEmpty()) {
            out.println("По категории «" + category.getTitle() + "» трат пока нет.");
            return;
        }
        printStatistics(stats);
    }

    /**
     * Показывает траты за выбранный день.
     */
    private void showDayExpenses() {
        LocalDate parsed = DateParser.parse(ask("Дата (ДД.ММ.ГГГГ), Enter — сегодня: "));
        LocalDate day = parsed == null ? service.today() : parsed;
        out.println("Траты за " + DateParser.FORMAT.format(day) + ":");
        printExpenses(service.filter(null, day));
    }

    /**
     * Экспортирует траты в Excel. Если файл уже существует, спрашивает разрешение на перезапись;
     * при конце ввода экспорт отменяется.
     *
     * @param category категория для экспорта; {@code null} — все траты
     */
    private void exportExpenses(Category category) {
        ExpenseService.Snapshot snapshot = service.snapshot();
        List<Expense> expenses = snapshot.filter(category, null);
        if (expenses.isEmpty()) {
            throw new ValidationException("Нет трат для экспорта");
        }
        String answer = readLine("Путь к файлу .xlsx (Enter — " + DEFAULT_EXPORT_FILE + "): ");
        if (answer == null) {
            out.println("Экспорт отменён.");
            return;
        }
        Path target = exporter.prepareTarget(parsePath(answer.strip()));
        if (Files.exists(target) && !confirm("Файл " + target + " уже существует. Перезаписать?" + YES_NO_HINT)) {
            out.println("Экспорт отменён, файл не изменён.");
            return;
        }
        Path saved = exporter.export(expenses, snapshot.statistics(null, category), target);
        out.println("Файл сохранён: " + saved);
    }

    /**
     * Печатает список категорий с номерами.
     */
    private void printCategories() {
        Category[] categories = Category.values();
        IntStream.range(0, categories.length)
                .forEach(i -> out.println((i + 1) + ". " + categories[i].getTitle()));
    }

    /**
     * Показывает все траты с номерами и после подтверждения удаляет выбранную.
     */
    private void deleteExpense() {
        List<Expense> all = service.getAll();
        if (all.isEmpty()) {
            out.println("Удалять нечего: трат пока нет.");
            return;
        }
        printExpenses(all);
        Expense selected = all.get(parseNumber(ask("Номер траты для удаления: "), all.size()) - 1);
        if (!confirm("Удалить трату «" + describe(selected) + "»?" + YES_NO_HINT)) {
            out.println("Удаление отменено.");
            return;
        }
        if (service.removeExpense(selected)) {
            out.println("Трата удалена.");
        } else {
            out.println("Эта трата уже удалена другой копией программы, список обновлён.");
        }
    }

    /**
     * Показывает список категорий и просит выбрать одну по номеру.
     *
     * @return выбранная категория
     * @throws ValidationException если введён неверный номер
     */
    private Category chooseCategory() {
        printCategories();
        int number = parseNumber(ask("Номер категории: "), Category.values().length);
        return Category.values()[number - 1];
    }

    /**
     * Преобразует текст в номер из диапазона от 1 до {@code max}.
     *
     * @param text текст, введённый пользователем
     * @param max  наибольший допустимый номер
     * @return номер
     * @throws ValidationException если текст не число или число вне диапазона
     */
    private int parseNumber(String text, int max) {
        try {
            int number = Integer.parseInt(text.strip());
            if (number < 1 || number > max) {
                throw new ValidationException("Номер должен быть от 1 до " + max);
            }
            return number;
        } catch (NumberFormatException e) {
            throw new ValidationException("Нужно ввести номер (целое число от 1 до " + max + ")");
        }
    }

    /**
     * Преобразует текст в путь к файлу; пустая строка означает файл по умолчанию.
     *
     * @param text введённый путь
     * @return путь
     * @throws ValidationException если путь содержит недопустимые символы
     */
    private Path parsePath(String text) {
        try {
            return Paths.get(text.isBlank() ? DEFAULT_EXPORT_FILE : text);
        } catch (InvalidPathException e) {
            throw new ValidationException("Недопустимый путь к файлу: «" + text + "»");
        }
    }

    /**
     * Задаёт вопрос «да/нет».
     *
     * @param prompt вопрос
     * @return {@code true}, если пользователь ответил «д», «да», «y», «yes» или «1»;
     *         пустой ответ и конец ввода означают отказ
     */
    private boolean confirm(String prompt) {
        String answer = readLine(prompt);
        return answer != null && YES_ANSWERS.contains(answer.strip().toLowerCase(Locale.ROOT));
    }

    /**
     * Печатает список трат с номерами и итогом.
     *
     * @param expenses траты
     */
    private void printExpenses(List<Expense> expenses) {
        if (expenses.isEmpty()) {
            out.println("Трат не найдено.");
            return;
        }
        IntStream.range(0, expenses.size())
                .forEach(i -> out.println(formatRow(i + 1, expenses.get(i))));
        out.println("Итого: " + StatisticsCalculator.total(expenses).toPlainString() + " руб.");
    }

    /**
     * Печатает статистику по категориям.
     *
     * @param stats статистика
     */
    private void printStatistics(List<CategoryStat> stats) {
        if (stats.isEmpty()) {
            out.println("Трат пока нет.");
            return;
        }
        stats.forEach(stat -> out.println(String.format(Locale.ROOT, "%-30s %12s руб. %7s%%  (трат: %d)",
                stat.category().getTitle(), stat.total().toPlainString(),
                stat.percent().toPlainString(), stat.count())));
    }

    /**
     * Форматирует строку списка трат.
     *
     * @param number  порядковый номер
     * @param expense трата
     * @return строка для вывода
     */
    private String formatRow(int number, Expense expense) {
        return String.format(Locale.ROOT, "%3d. %s  %-30s %12s руб.", number,
                DateParser.FORMAT.format(expense.date()), expense.category().getTitle(),
                expense.amount().toPlainString());
    }

    /**
     * Кратко описывает трату: дата, категория, сумма.
     *
     * @param expense трата
     * @return строка вида «25.11.2026, Продукты, 350.00 руб.»
     */
    private String describe(Expense expense) {
        return DateParser.FORMAT.format(expense.date()) + ", " + expense.category().getTitle() + ", "
                + expense.amount().toPlainString() + " руб.";
    }

    /**
     * Выводит приглашение и читает ответ. Если ввод закончился посреди диалога, операция
     * отменяется: недописанная трата не должна сохраниться с данными «по умолчанию».
     *
     * @param prompt приглашение к вводу
     * @return введённый текст без пробелов по краям
     * @throws ValidationException если ввод закончился
     */
    private String ask(String prompt) {
        String line = readLine(prompt);
        if (line == null) {
            throw new ValidationException("ввод прерван, операция отменена");
        }
        return line.strip();
    }

    /**
     * Выводит приглашение и читает строку.
     *
     * @param prompt приглашение к вводу
     * @return введённая строка или {@code null}, если ввод закончился или недоступен
     */
    private String readLine(String prompt) {
        out.print(prompt);
        out.flush();
        try {
            return in.readLine();
        } catch (IOException e) {
            LOG.error("Input error", e);
            return null;
        }
    }
}
