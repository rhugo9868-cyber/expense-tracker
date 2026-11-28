package expensetracker.cli;

import expensetracker.export.ExcelExporter;
import expensetracker.model.Category;
import expensetracker.service.ExpenseService;
import expensetracker.service.InMemoryExpenseRepository;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка консольного интерфейса: положительные и негативные сценарии.
 */
class ConsoleAppTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    private ExpenseService service;

    /** Перед каждым тестом создаёт пустой сервис. */
    @BeforeEach
    void setUp() {
        service = new ExpenseService(new InMemoryExpenseRepository(), CLOCK);
    }

    /**
     * Запускает консольное приложение с заранее заданным вводом.
     *
     * @param input строки, которые «вводит» пользователь
     * @return весь вывод программы
     * @throws Exception при ошибке работы с потоками
     */
    private String run(String input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        new ConsoleApp(service, new ExcelExporter(), new BufferedReader(new StringReader(input)), out).run();
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /** Трата добавляется и появляется в общем списке. */
    @Test
    void addsExpenseAndShowsIt() throws Exception {
        String output = run("1\n250,50\n1\n\n2\n0\n");
        assertTrue(output.contains("Трата добавлена"));
        assertTrue(output.contains("250.50"));
        assertEquals(1, service.getAll().size());
    }

    /** Трата на конкретную дату попадает в просмотр дня. */
    @Test
    void addsExpenseForSpecificDay() throws Exception {
        String output = run("1\n1000\n2\n20.11.2026\n5\n20.11.2026\n0\n");
        assertTrue(output.contains("Траты за 20.11.2026"));
        assertTrue(output.contains("Транспорт"));
        assertTrue(output.contains("Итого: 1000.00"));
    }

    /** Статистика показывает итог и проценты. */
    @Test
    void showsStatistics() throws Exception {
        String output = run("1\n300\n1\n\n1\n100\n2\n\n3\n0\n");
        assertTrue(output.contains("Всего потрачено: 400.00"));
        assertTrue(output.contains("75.00%"));
        assertTrue(output.contains("25.00%"));
    }

    /** Статистика по категории без трат сообщает об их отсутствии. */
    @Test
    void emptyCategoryStatisticsIsReported() throws Exception {
        String output = run("4\n5\n0\n");
        assertTrue(output.contains("трат пока нет"));
    }

    /** Неверная сумма не приводит к аварии. */
    @Test
    void invalidAmountIsReported() throws Exception {
        String output = run("1\nabc\n2\n0\n");
        assertTrue(output.contains("Ошибка"));
        assertTrue(service.getAll().isEmpty());
        assertTrue(output.contains("Работа завершена"));
    }

    /** Отрицательная сумма отклоняется. */
    @Test
    void negativeAmountIsRejected() throws Exception {
        String output = run("1\n-100\n0\n");
        assertTrue(output.contains("Сумма должна быть больше нуля"));
    }

    /** Неверный номер категории и неверная дата отклоняются. */
    @Test
    void invalidCategoryAndDateAreRejected() throws Exception {
        String badCategory = run("1\n100\n99\n0\n");
        assertTrue(badCategory.contains("Номер должен быть от 1 до 12"));

        String badDate = run("1\n100\n1\n31.02.2026\n0\n");
        assertTrue(badDate.contains("Неверная дата «31.02.2026»"));
        assertTrue(service.getAll().isEmpty());
    }

    /** Будущая дата отклоняется. */
    @Test
    void futureDateIsRejected() throws Exception {
        String output = run("1\n100\n1\n26.11.2026\n0\n");
        assertTrue(output.contains("будущую дату"));
    }

    /** Неизвестный пункт меню обрабатывается. */
    @Test
    void unknownMenuItemIsReported() throws Exception {
        assertTrue(run("42\n0\n").contains("Неизвестный пункт меню"));
    }

    /** Экспорт без трат сообщает об ошибке. */
    @Test
    void exportWithoutExpensesIsReported() throws Exception {
        assertTrue(run("6\n\n0\n").contains("Нет трат для экспорта"));
    }

    /** Трата удаляется по номеру. */
    @Test
    void deletesExpenseByNumber() throws Exception {
        String output = run("1\n100\n1\n\n9\n1\nд\n0\n");
        assertTrue(output.contains("Удалить трату «25.11.2026, Продукты, 100.00 руб.»?"));
        assertTrue(output.contains("Трата удалена"));
        assertTrue(service.getAll().isEmpty());
    }

    /** Удаление при отсутствии трат сообщает об этом. */
    @Test
    void deleteWithNoExpensesIsReported() throws Exception {
        assertTrue(run("9\n0\n").contains("Удалять нечего"));
    }

    /** Конец ввода без выбора «Выход» завершает программу корректно. */
    @Test
    void endOfInputExitsGracefully() throws Exception {
        assertTrue(run("2\n").contains("Работа завершена"));
    }

    /** Если трату уже удалила другая копия программы, об этом сообщается и ничего не ломается. */
    @Test
    void deleteOfAlreadyRemovedExpenseIsReported() throws Exception {
        InMemoryExpenseRepository repository = new InMemoryExpenseRepository();
        ExpenseService mine = new ExpenseService(repository, CLOCK);
        mine.addExpense(null, Category.FOOD, new BigDecimal("100"));
        ExpenseService other = new ExpenseService(repository, CLOCK);
        BufferedReader reader = new BufferedReader(new StringReader("9\n1\nд\n0\n")) {
            private int lines;

            @Override
            public String readLine() throws IOException {
                String line = super.readLine();
                if (++lines == 2) {
                    // между показом списка и вводом номера другая копия удаляет эту трату
                    other.removeExpense(other.getAll().get(0));
                }
                return line;
            }
        };
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new ConsoleApp(mine, new ExcelExporter(), reader, new PrintStream(bytes, true, StandardCharsets.UTF_8)).run();
        String output = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("уже удалена другой копией"));
        assertFalse(output.contains("Трата удалена."));
        assertTrue(mine.getAll().isEmpty());
    }

    /**
     * Если указать имя файла данных (.csv), экспорт пишет рядом файл с расширением .xlsx,
     * а сам файл данных остаётся нетронутым.
     */
    @Test
    void exportNeverOverwritesCsvDataFile() throws Exception {
        Path dataFile = tempDir.resolve("expenses.csv");
        Files.writeString(dataFile, "date;category;amount\n", StandardCharsets.UTF_8);
        service.addExpense(null, Category.FOOD, new BigDecimal("100"));
        String output = run("6\n" + dataFile + "\n0\n");
        assertTrue(output.contains("Файл сохранён: " + tempDir.resolve("expenses.csv.xlsx").toAbsolutePath()));
        assertEquals("date;category;amount\n", Files.readString(dataFile));
        assertTrue(output.contains("Работа завершена"));
    }

    /** Существующий файл перезаписывается только после подтверждения; по Enter он не меняется. */
    @Test
    void existingExportFileNeedsConfirmation() throws Exception {
        Path target = tempDir.resolve("important.xlsx");
        Files.writeString(target, "важный файл");
        service.addExpense(null, Category.FOOD, new BigDecimal("100"));

        String refused = run("6\n" + target + "\n\n0\n");
        assertTrue(refused.contains("уже существует. Перезаписать?"));
        assertTrue(refused.contains("Экспорт отменён, файл не изменён"));
        assertEquals("важный файл", Files.readString(target));

        String accepted = run("6\n" + target + "\nд\n0\n");
        assertTrue(accepted.contains("Файл сохранён"));
        try (var input = Files.newInputStream(target); var workbook = new XSSFWorkbook(input)) {
            var expense = workbook.getSheet("Траты").getRow(1);
            assertEquals("Продукты", expense.getCell(1).getStringCellValue());
            assertEquals(100.0, expense.getCell(2).getNumericCellValue());
        }
    }

    /** Корень диска вместо файла даёт понятную ошибку, а не исключение. */
    @Test
    void exportToRootFolderGivesClearError() throws Exception {
        service.addExpense(null, Category.FOOD, new BigDecimal("100"));
        String root = tempDir.toAbsolutePath().getRoot().toString();
        String output = run("6\n" + root + "\n0\n");
        assertTrue(output.contains("Ошибка:"));
        assertFalse(output.contains("Непредвиденная ошибка"));
    }

    /** Удаление без подтверждения (Enter или «н») отменяется, трата остаётся. */
    @Test
    void deleteWithoutConfirmationIsCancelled() throws Exception {
        String output = run("1\n100\n1\n\n9\n1\n\n9\n1\nн\n0\n");
        assertEquals(2, output.split("Удаление отменено", -1).length - 1);
        assertEquals(1, service.getAll().size());
    }

    /** Конец ввода посреди диалога отменяет операцию, ничего не записывается. */
    @Test
    void endOfInputInsideDialogCancelsOperation() throws Exception {
        String output = run("1\n100\n");
        assertTrue(output.contains("ввод прерван, операция отменена"));
        assertTrue(service.getAll().isEmpty());
        assertTrue(output.contains("Работа завершена"));
    }

    /** Ввод «1 2 3» не превращается в 123, а отклоняется. */
    @Test
    void spacesInsideDigitsAreRejected() throws Exception {
        String output = run("1\n1 2 3\n0\n");
        assertTrue(output.contains("Сумма должна быть числом"));
        assertTrue(service.getAll().isEmpty());
    }

    /** Нераспознанные строки файла данных приводят к предупреждению при запуске. */
    @Test
    void skippedLinesAreReportedAtStart() throws Exception {
        Path file = tempDir.resolve("expenses.csv");
        Files.writeString(file, "date;category;amount\nмусор\n2026-11-20;FOOD;10.00\n", StandardCharsets.UTF_8);
        service = new ExpenseService(new expensetracker.storage.CsvExpenseRepository(file, CLOCK), CLOCK);
        String output = run("0\n");
        assertTrue(output.contains("нераспознанных строк в файле данных: 1"));
    }
}
