package expensetracker.export;

import expensetracker.exception.ValidationException;
import expensetracker.model.Category;
import expensetracker.model.Expense;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка выбора файла для экспорта: расширение, папка, корень диска, «.» и «..», пустой путь.
 * Книга Excel при этих отказах не создаётся, поэтому проверки не зависят от библиотеки POI.
 */
class ExportTargetTest {

    private static final List<Expense> EXPENSES =
            List.of(Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, BigDecimal.TEN));

    @TempDir
    Path tempDir;

    /** Расширение .xlsx добавляется, если его нет; файл данных .csv поэтому никогда не перезаписывается. */
    @Test
    void extensionIsAddedSoCsvDataFileIsNeverTarget() {
        ExcelExporter exporter = new ExcelExporter();
        assertEquals(tempDir.resolve("report.xlsx").toAbsolutePath(),
                exporter.prepareTarget(tempDir.resolve("report")));
        assertEquals(tempDir.resolve("expenses.csv.xlsx").toAbsolutePath(),
                exporter.prepareTarget(tempDir.resolve("expenses.csv")));
        assertEquals(tempDir.resolve("Отчёт.XLSX").toAbsolutePath(),
                exporter.prepareTarget(tempDir.resolve("Отчёт.XLSX")));
    }

    /** Путь через «..» приводится к обычному виду. */
    @Test
    void pathIsNormalized() throws IOException {
        Files.createDirectories(tempDir.resolve("sub"));
        assertEquals(tempDir.resolve("out.xlsx").toAbsolutePath().normalize(),
                new ExcelExporter().prepareTarget(tempDir.resolve("sub/../out.xlsx")));
    }

    /** «.», «..» и голое «.xlsx» — не имена файлов. */
    @Test
    void dotsAreNotFileNames() {
        ExcelExporter exporter = new ExcelExporter();
        for (String name : List.of(".", "..", ".xlsx")) {
            ValidationException e = assertThrows(ValidationException.class,
                    () -> exporter.prepareTarget(tempDir.resolve(name)));
            assertTrue(e.getMessage().contains("Не указано имя файла"), name);
        }
    }

    /** Папка без расширения тоже отклоняется, а не дополняется до «папка.xlsx». */
    @Test
    void directoryWithoutExtensionIsRefused() throws IOException {
        Path folder = tempDir.resolve("reports");
        Files.createDirectory(folder);
        ValidationException e = assertThrows(ValidationException.class,
                () -> new ExcelExporter().prepareTarget(folder));
        assertTrue(e.getMessage().contains("папка"));
    }

    /** Пустой список трат отклоняется до создания файла. */
    @Test
    void emptyListIsRefusedBeforeWriting() {
        Path target = tempDir.resolve("empty.xlsx");
        assertThrows(ValidationException.class, () -> new ExcelExporter().export(List.of(), List.of(), target));
        assertFalse(Files.exists(target));
    }

    /** Корень диска не приводит к NullPointerException. */
    @Test
    void rootPathGivesValidationError() {
        Path root = tempDir.toAbsolutePath().getRoot();
        ValidationException e = assertThrows(ValidationException.class,
                () -> new ExcelExporter().export(EXPENSES, List.of(), root));
        assertTrue(e.getMessage().contains("не указано имя файла") || e.getMessage().contains("Не указано имя файла"));
    }

    /** Пустой путь отклоняется с понятным сообщением. */
    @Test
    void emptyPathGivesValidationError() {
        assertThrows(ValidationException.class,
                () -> new ExcelExporter().export(EXPENSES, List.of(), Path.of("")));
    }

    /** Экспорт не перезаписывает файл данных, даже если к нему ведёт ссылка с именем .xlsx. */
    @Test
    void dataFileBehindSymlinkIsProtected() throws IOException {
        Path data = tempDir.resolve("expenses.csv");
        Files.writeString(data, "date;category;amount\n");
        Path link = tempDir.resolve("book.xlsx");
        try {
            Files.createSymbolicLink(link, data.getFileName());
        } catch (UnsupportedOperationException | IOException e) {
            return; // ссылки недоступны (например, Windows без прав) — проверять нечего
        }
        ValidationException e = assertThrows(ValidationException.class,
                () -> new ExcelExporter(data).prepareTarget(link));
        assertTrue(e.getMessage().contains("файла данных"));
        assertEquals("date;category;amount\n", Files.readString(data));
    }

    /** Если указана существующая папка, файл не создаётся. */
    @Test
    void directoryIsRefused() throws IOException {
        Path folder = tempDir.resolve("reports.xlsx");
        Files.createDirectory(folder);
        ValidationException e = assertThrows(ValidationException.class,
                () -> new ExcelExporter().export(EXPENSES, List.of(), folder));
        assertTrue(e.getMessage().contains("папка"));
        assertTrue(Files.isDirectory(folder));
        assertFalse(Files.isRegularFile(folder));
    }
}
