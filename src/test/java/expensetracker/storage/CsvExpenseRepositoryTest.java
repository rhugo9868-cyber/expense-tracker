package expensetracker.storage;

import expensetracker.exception.StorageException;
import expensetracker.model.Category;
import expensetracker.model.Expense;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка сохранения и загрузки трат в CSV-файл.
 */
class CsvExpenseRepositoryTest {

    @TempDir
    Path tempDir;

    /** Если файла нет, возвращается пустой список. */
    @Test
    void missingFileGivesEmptyList() {
        assertTrue(new CsvExpenseRepository(tempDir.resolve("none.csv")).load().isEmpty());
    }

    /** Сохранённые траты читаются без потерь. */
    @Test
    void savesAndLoadsRoundTrip() {
        CsvExpenseRepository repository = new CsvExpenseRepository(tempDir.resolve("expenses.csv"));
        repository.save(List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, new BigDecimal("350.50")),
                Expense.of(LocalDate.of(2026, 11, 21), Category.TRAVEL, new BigDecimal("12000.00"))));

        List<Expense> loaded = repository.load();
        assertEquals(2, loaded.size());
        assertEquals(Category.FOOD, loaded.get(0).category());
        assertEquals("350.50", loaded.get(0).amount().toPlainString());
        assertEquals(LocalDate.of(2026, 11, 21), loaded.get(1).date());
    }

    /** Повреждённые строки пропускаются, корректные загружаются. */
    @Test
    void skipsMalformedLines() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        Files.write(file, List.of(
                "date;category;amount",
                "2026-11-20;FOOD;100.00",
                "не строка",
                "2026-13-45;FOOD;100.00",
                "2026-11-20;UNKNOWN;100.00",
                "2026-11-20;FOOD;-5",
                "2026-11-20;FOOD;abc",
                "",
                "2026-11-21;CAFE;200.00"), StandardCharsets.UTF_8);

        List<Expense> loaded = new CsvExpenseRepository(file).load();
        assertEquals(2, loaded.size());
    }

    /** Слишком большой файл не читается. */
    @Test
    void rejectsOversizedFile() throws IOException {
        Path file = tempDir.resolve("big.csv");
        Files.write(file, new byte[(int) CsvExpenseRepository.MAX_FILE_SIZE + 1]);
        assertThrows(StorageException.class, () -> new CsvExpenseRepository(file).load());
    }

    /** Файл с недопустимой кодировкой даёт понятную ошибку, а не аварийное завершение. */
    @Test
    void invalidEncodingGivesStorageException() throws IOException {
        Path file = tempDir.resolve("bad.csv");
        Files.write(file, new byte[]{(byte) 0xC3, (byte) 0x28, (byte) 0xFF, (byte) 0xFE});
        assertThrows(StorageException.class, () -> new CsvExpenseRepository(file).load());
    }

    /** Недостающие папки создаются, временные файлы не остаются. */
    @Test
    void createsDirectoriesAndLeavesNoTempFiles() throws IOException {
        Path file = tempDir.resolve("nested/dir/expenses.csv");
        new CsvExpenseRepository(file).save(List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.OTHER, BigDecimal.TEN)));

        assertTrue(Files.exists(file));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
    }

    /** Повторное сохранение заменяет прежнее содержимое. */
    @Test
    void secondSaveReplacesContent() {
        CsvExpenseRepository repository = new CsvExpenseRepository(tempDir.resolve("expenses.csv"));
        repository.save(List.of(Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, BigDecimal.TEN)));
        repository.save(List.of());
        assertTrue(repository.load().isEmpty());
    }

    /**
     * Строки файла проверяются теми же правилами, что и ввод: будущая дата, дата до 2000 года, нулевая,
     * слишком большая сумма и доли копейки пропускаются.
     */
    @Test
    void skipsRowsThatBreakValidationRules() throws IOException {
        Path file = tempDir.resolve("rules.csv");
        Files.write(file, List.of(
                "date;category;amount",
                "2026-11-24;FOOD;350.00",
                "2030-01-01;FOOD;100.00",
                "1999-12-31;FOOD;100.00",
                "2026-11-24;FOOD;0",
                "2026-11-24;FOOD;10000000.01",
                "2026-11-24;FOOD;12.345"), StandardCharsets.UTF_8);
        Clock clock = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

        List<Expense> loaded = new CsvExpenseRepository(file, clock).load();

        assertEquals(1, loaded.size());
        assertEquals(new BigDecimal("350.00"), loaded.get(0).amount());
    }

    /** Если файл превысил бы допустимый размер, запись отклоняется, а прежний файл остаётся целым. */
    @Test
    void refusesToSaveFileLargerThanLimit() throws IOException {
        Path file = tempDir.resolve("big.csv");
        CsvExpenseRepository repository = new CsvExpenseRepository(file);
        repository.save(List.of(Expense.of(LocalDate.of(2026, 11, 24), Category.FOOD, new BigDecimal("1.00"))));
        String before = Files.readString(file);

        List<Expense> many = Stream
                .generate(() -> Expense.of(LocalDate.of(2026, 11, 24), Category.FOOD, new BigDecimal("1.00")))
                .limit(300_000).toList();

        assertThrows(StorageException.class, () -> repository.save(many));
        assertEquals(before, Files.readString(file));
        assertEquals(1, repository.load().size());
    }

    /** Изменение под блокировкой записывает результат и возвращает актуальный список. */
    @Test
    void updateAppliesChange() {
        CsvExpenseRepository repository = new CsvExpenseRepository(tempDir.resolve("expenses.csv"));
        List<Expense> result = repository.update(current -> {
            List<Expense> changed = new ArrayList<>(current);
            changed.add(Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, BigDecimal.TEN));
            return changed;
        });
        assertEquals(1, result.size());
        assertEquals(1, repository.load().size());
    }

    /** Если функция вернула тот же список, файл не создаётся и не переписывается. */
    @Test
    void updateWithoutChangeDoesNotWrite() {
        Path file = tempDir.resolve("expenses.csv");
        new CsvExpenseRepository(file).update(current -> current);
        assertFalse(Files.exists(file));
    }

    /** Блокировка берётся на отдельном файле рядом с данными, временные файлы не остаются. */
    @Test
    void updateKeepsOnlyDataAndLockFile() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        new CsvExpenseRepository(file).update(current -> List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.OTHER, BigDecimal.TEN)));
        try (Stream<Path> files = Files.list(tempDir)) {
            List<String> names = files.map(path -> path.getFileName().toString()).sorted().toList();
            assertEquals(List.of("expenses.csv", "expenses.csv.lock"), names);
        }
    }

    /** Нераспознанные строки не теряются при сохранении: они записываются в файл без изменений. */
    @Test
    void rejectedLinesAreKeptOnSaveAndUpdate() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        Files.write(file, List.of("date;category;amount", "2026-11-20;FOOD;100.00",
                "мусор", "2026-11-20;FOOD;12.345"), StandardCharsets.UTF_8);
        CsvExpenseRepository repository = new CsvExpenseRepository(file);
        List<Expense> loaded = repository.load();
        assertEquals(1, loaded.size());
        assertEquals(2, repository.skippedLineCount());

        repository.update(current -> {
            List<Expense> changed = new ArrayList<>(current);
            changed.add(Expense.of(LocalDate.of(2026, 11, 21), Category.CAFE, BigDecimal.TEN));
            return changed;
        });
        repository.save(repository.load());

        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals("date;category;amount;id", lines.get(0));
        assertEquals("2026-11-20;FOOD;100.00;" + loaded.get(0).id(), lines.get(1));
        assertEquals("2026-11-21;CAFE;10.00;" + repository.load().get(1).id(), lines.get(2));
        assertEquals(List.of("мусор", "2026-11-20;FOOD;12.345"), lines.subList(3, lines.size()));
    }

    /** Повтор UUID в файле исключает безопасное удаление: изменение отклоняется. */
    @Test
    void duplicateStoredIdLeavesFileUntouched() throws IOException {
        Path file = tempDir.resolve("duplicate-id.csv");
        String row = "2026-11-20;FOOD;10.00;" + UUID.randomUUID();
        String content = "date;category;amount;id\n" + row + "\n" + row + "\n";
        Files.writeString(file, content);
        CsvExpenseRepository repository = new CsvExpenseRepository(file);
        assertThrows(StorageException.class, () -> repository.update(current -> List.of()));
        assertEquals(content, Files.readString(file));
    }

    /** Отметка порядка байтов (BOM), заголовок с пробелами и категория строчными буквами распознаются. */
    @Test
    void readsBomHeaderWithSpacesAndLowercaseCategory() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        Files.writeString(file, "\uFEFFDate ; Category ; Amount\r\n2026-11-20; food ;100\r\n", StandardCharsets.UTF_8);
        CsvExpenseRepository repository = new CsvExpenseRepository(file);
        List<Expense> loaded = repository.load();
        assertEquals(1, loaded.size());
        assertEquals(Category.FOOD, loaded.get(0).category());
        assertEquals(0, repository.skippedLineCount());
    }

    /** Если файл данных — символьная ссылка, записывается файл, на который она указывает, а ссылка остаётся. */
    @Test
    void symbolicLinkIsFollowed() throws IOException {
        Path real = tempDir.resolve("real.csv");
        Path link = tempDir.resolve("link.csv");
        try {
            Files.createSymbolicLink(link, real.getFileName());
        } catch (UnsupportedOperationException | IOException e) {
            return; // в системе нельзя создавать ссылки (например, Windows без прав) — проверять нечего
        }
        Files.writeString(real, "date;category;amount\n", StandardCharsets.UTF_8);
        new CsvExpenseRepository(link).save(List.of(
                Expense.of(LocalDate.of(2026, 11, 20), Category.FOOD, new BigDecimal("10.00"))));
        assertTrue(Files.isSymbolicLink(link));
        assertTrue(Files.readString(real).contains("2026-11-20;FOOD;10.00"));
    }

    /** Ссылка на несуществующий файл даёт понятную ошибку. */
    @Test
    void danglingLinkGivesStorageException() throws IOException {
        Path link = tempDir.resolve("link.csv");
        try {
            Files.createSymbolicLink(link, tempDir.resolve("missing.csv"));
        } catch (UnsupportedOperationException | IOException e) {
            return;
        }
        StorageException e = assertThrows(StorageException.class, () -> new CsvExpenseRepository(link).load());
        assertTrue(e.getMessage().contains("несуществующий"));
    }

    /** Папка вместо файла данных даёт понятную ошибку при загрузке. */
    @Test
    void folderInsteadOfFileGivesStorageException() throws IOException {
        Path folder = tempDir.resolve("expenses.csv");
        Files.createDirectory(folder);
        StorageException e = assertThrows(StorageException.class, () -> new CsvExpenseRepository(folder).load());
        assertTrue(e.getMessage().contains("не обычный файл"));
    }

    /** Файл только для чтения не перезаписывается: ошибка с понятным текстом, содержимое прежнее. */
    @Test
    void readOnlyFileIsNotReplaced() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        Files.writeString(file, "date;category;amount\n2026-11-20;FOOD;10.00\n", StandardCharsets.UTF_8);
        if (!file.toFile().setWritable(false) || Files.isWritable(file)) {
            return; // администратор может писать в любой файл — проверка не имеет смысла
        }
        try {
            String before = Files.readString(file);
            StorageException e = assertThrows(StorageException.class,
                    () -> new CsvExpenseRepository(file).save(List.of()));
            assertTrue(e.getMessage().contains("только для чтения"));
            assertEquals(before, Files.readString(file));
        } finally {
            file.toFile().setWritable(true);
        }
    }
    /** U+FEFF в начале внутренней нераспознанной строки является частью её текста. */
    @Test
    void preservesEmbeddedBomOnRejectedLine() throws IOException {
        Path file = tempDir.resolve("bom.csv");
        String rejected = "\uFEFFнеизвестная строка";
        Files.writeString(file, "\uFEFFdate;category;amount\n" + rejected + "\n");
        CsvExpenseRepository repository = new CsvExpenseRepository(file);
        repository.save(repository.load());
        assertTrue(Files.readAllLines(file).contains(rejected));
    }
}
