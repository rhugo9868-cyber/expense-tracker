package expensetracker.export;

import expensetracker.exception.ValidationException;
import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import expensetracker.service.StatisticsCalculator;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка экспорта в Excel: файл создаётся и содержит ожидаемые данные.
 */
class ExcelExporterTest {

    @TempDir
    Path tempDir;

    private final ExcelExporter exporter = new ExcelExporter();

    /**
     * Создаёт список из двух трат для тестов.
     *
     * @return список трат
     */
    private List<Expense> sampleExpenses() {
        return List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, new BigDecimal("300.00")),
                Expense.of(LocalDate.of(2026, 11, 21), Category.TRANSPORT, new BigDecimal("100.00")));
    }

    /**
     * Открывает созданный Excel-файл.
     *
     * @param file путь к файлу
     * @return книга Excel
     * @throws IOException если файл не удалось прочитать
     */
    private Workbook open(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return new XSSFWorkbook(in);
        }
    }

    /** Лист «Траты» содержит строки с датой, категорией, суммой и итог. */
    @Test
    void writesExpensesSheet() throws IOException {
        List<Expense> expenses = sampleExpenses();
        Path saved = exporter.export(expenses, StatisticsCalculator.byCategory(expenses), tempDir.resolve("out.xlsx"));

        try (Workbook workbook = open(saved)) {
            Sheet sheet = workbook.getSheet(ExcelExporter.EXPENSES_SHEET);
            assertNotNull(sheet);
            assertEquals("Дата", sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals(LocalDate.of(2026, 11, 20), sheet.getRow(1).getCell(0).getDateCellValue()
                    .toInstant().atZone(ZoneId.systemDefault()).toLocalDate());
            assertEquals("Продукты", sheet.getRow(1).getCell(1).getStringCellValue());
            assertEquals(300.0, sheet.getRow(1).getCell(2).getNumericCellValue(), 0.001);
            assertEquals("Итого", sheet.getRow(3).getCell(0).getStringCellValue());
            assertEquals(400.0, sheet.getRow(3).getCell(2).getNumericCellValue(), 0.001);
        }
    }

    /** Лист «Статистика» содержит суммы, доли и количество по категориям. */
    @Test
    void writesStatisticsSheet() throws IOException {
        List<Expense> expenses = sampleExpenses();
        List<CategoryStat> stats = StatisticsCalculator.byCategory(expenses);
        Path saved = exporter.export(expenses, stats, tempDir.resolve("stats.xlsx"));

        try (Workbook workbook = open(saved)) {
            Sheet sheet = workbook.getSheet(ExcelExporter.STATS_SHEET);
            assertNotNull(sheet);
            assertEquals("Продукты", sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals(300.0, sheet.getRow(1).getCell(1).getNumericCellValue(), 0.001);
            assertEquals(75.0, sheet.getRow(1).getCell(2).getNumericCellValue(), 0.001);
            assertEquals(1.0, sheet.getRow(1).getCell(3).getNumericCellValue(), 0.001);
            assertEquals("Итого", sheet.getRow(3).getCell(0).getStringCellValue());
        }
    }

    /** Расширение .xlsx добавляется автоматически, недостающие папки создаются. */
    @Test
    void addsExtensionAndCreatesDirectories() {
        List<Expense> expenses = sampleExpenses();
        Path saved = exporter.export(expenses, null, tempDir.resolve("reports/month"));
        assertTrue(saved.getFileName().toString().endsWith(".xlsx"));
        assertTrue(Files.exists(saved));
    }

    /** Пустой список и пустой путь отклоняются. */
    @Test
    void rejectsEmptyListAndNullPath() {
        assertThrows(ValidationException.class, () -> exporter.export(List.of(), List.of(), tempDir.resolve("a.xlsx")));
        assertThrows(ValidationException.class, () -> exporter.export(null, List.of(), tempDir.resolve("a.xlsx")));
        assertThrows(ValidationException.class, () -> exporter.export(sampleExpenses(), List.of(), null));
    }

    /** Существующий файл заменяется целиком, временные файлы рядом не остаются. */
    @Test
    void replacesExistingFileWithoutLeftovers() throws IOException {
        Path target = tempDir.resolve("report.xlsx");
        Files.writeString(target, "старое содержимое");
        List<Expense> expenses = sampleExpenses();
        Path saved = exporter.export(expenses, StatisticsCalculator.byCategory(expenses), target);
        assertEquals(target.toAbsolutePath(), saved);
        assertFalse("старое содержимое".equals(Files.readString(target, java.nio.charset.StandardCharsets.ISO_8859_1)));
        try (java.util.stream.Stream<Path> files = Files.list(tempDir)) {
            assertEquals(List.of("report.xlsx"), files.map(path -> path.getFileName().toString()).toList());
        }
    }

    /** В строке «Итого» листа «Статистика» доли в сумме дают ровно 100. */
    @Test
    void statisticsTotalRowShowsHundredPercent() throws IOException {
        List<Expense> expenses = List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, new BigDecimal("10.00")),
                Expense.of(LocalDate.of(2026, 11, 20), Category.CAFE, new BigDecimal("10.00")),
                Expense.of(LocalDate.of(2026, 11, 20), Category.GIFTS, new BigDecimal("10.00")));
        Path saved = exporter.export(expenses, StatisticsCalculator.byCategory(expenses), tempDir.resolve("p.xlsx"));
        try (Workbook workbook = open(saved)) {
            Sheet sheet = workbook.getSheet(ExcelExporter.STATS_SHEET);
            assertEquals("Итого", sheet.getRow(4).getCell(0).getStringCellValue());
            assertEquals(100.0, sheet.getRow(4).getCell(2).getNumericCellValue(), 0.0001);
        }
    }
}
