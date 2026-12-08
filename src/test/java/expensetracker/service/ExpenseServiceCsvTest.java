package expensetracker.service;

import expensetracker.model.Category;
import expensetracker.model.Expense;
import expensetracker.storage.CsvExpenseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка сервиса вместе с настоящим CSV-файлом: удаление после повторного чтения файла
 * (в том числе для старого формата без UUID) и одновременная работа нескольких экземпляров.
 */
class ExpenseServiceCsvTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 25);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    private ExpenseService open(Path file) {
        return new ExpenseService(new CsvExpenseRepository(file, CLOCK), CLOCK);
    }

    /** Выбранная в таблице трата удаляется из файла, хотя файл перечитывается заново. */
    @Test
    void removeWorksAfterFileIsReloaded() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        ExpenseService service = open(file);
        service.addExpense(DAY, Category.FOOD, new BigDecimal("350"));
        service.addExpense(DAY, Category.TRANSPORT, new BigDecimal("1285.50"));
        Expense selected = service.getAll().get(0);

        assertTrue(service.removeExpense(selected));

        assertEquals(1, service.getAll().size());
        assertEquals(new BigDecimal("1285.50"), service.total());
        assertEquals(2, Files.readAllLines(file).size());
        assertEquals(1, open(file).getAll().size());
    }

    /** Свежезапущенный экземпляр тоже удаляет траты из файла, записанного раньше. */
    @Test
    void restartedInstanceCanRemoveOldExpense() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        ExpenseService first = open(file);
        first.addExpense(DAY, Category.FOOD, new BigDecimal("350"));

        ExpenseService second = open(file);
        assertTrue(second.removeExpense(second.getAll().get(0)));
        assertEquals(1, Files.readAllLines(file).size());
        assertTrue(open(file).getAll().isEmpty());
    }

    /** Если запись уже удалила другая копия, удаление сообщает «не найдено» и ничего не портит. */
    @Test
    void removingAlreadyRemovedExpenseReturnsFalse() {
        Path file = tempDir.resolve("expenses.csv");
        ExpenseService mine = open(file);
        mine.addExpense(DAY, Category.FOOD, new BigDecimal("100"));
        mine.addExpense(DAY, Category.CAFE, new BigDecimal("200"));
        Expense selected = mine.getAll().get(0);

        ExpenseService other = open(file);
        assertTrue(other.removeExpense(other.getAll().get(0)));

        assertFalse(mine.removeExpense(selected));
        assertEquals(1, mine.getAll().size());
        assertEquals(1, open(file).getAll().size());
    }

    /** После миграции старого CSV повторный запрос не может удалить соседнюю одинаковую строку. */
    @Test
    void staleDeletePreservesIdenticalLegacyExpense() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        String row = "2026-11-25;FOOD;10.00\n";
        String original = "date;category;amount\n" + row + row;
        Files.writeString(file, original);
        ExpenseService first = open(file);
        ExpenseService second = open(file);
        List<Expense> before = first.getAll();
        List<Expense> selectedBeforeDeletion = second.getAll();
        assertEquals(before, selectedBeforeDeletion);
        assertNotEquals(before.get(0).id(), before.get(1).id());
        assertEquals(original, Files.readString(file));

        assertTrue(first.removeExpense(before.get(0)));
        String migrated = Files.readString(file);
        assertFalse(second.removeExpense(selectedBeforeDeletion.get(0)));
        assertEquals(migrated, Files.readString(file));
        assertEquals(List.of(before.get(1)), open(file).getAll());
        assertEquals(new BigDecimal("10.00"), second.total());
    }

    /** Старая команда удаления не затрагивает заново добавленную трату с теми же значениями. */
    @Test
    void staleDeletePreservesNewIdenticalExpense() {
        Path file = tempDir.resolve("expenses.csv");
        ExpenseService first = open(file);
        Expense original = first.addExpense(DAY, Category.FOOD, BigDecimal.TEN);
        ExpenseService second = open(file);
        Expense selected = second.getAll().get(0);
        assertTrue(first.removeExpense(original));
        Expense replacement = first.addExpense(DAY, Category.FOOD, BigDecimal.TEN);
        assertFalse(second.removeExpense(selected));
        assertEquals(List.of(replacement), open(file).getAll());
    }

    /** Две копии добавляют траты по очереди: в файле остаются обе. */
    @Test
    void twoInstancesKeepBothExpenses() {
        Path file = tempDir.resolve("expenses.csv");
        ExpenseService first = open(file);
        ExpenseService second = open(file);

        first.addExpense(DAY, Category.FOOD, new BigDecimal("115"));
        second.addExpense(DAY, Category.TRANSPORT, new BigDecimal("220"));

        assertEquals(2, open(file).getAll().size());
        assertEquals(new BigDecimal("335.00"), open(file).total());
    }

    /** Много одновременных добавлений из разных потоков и экземпляров не теряют ни одной траты. */
    @Test
    void concurrentAddsFromManyInstancesLoseNothing() throws InterruptedException {
        Path file = tempDir.resolve("expenses.csv");
        int threads = 4;
        int perThread = 25;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Thread worker = new Thread(() -> {
                try {
                    ExpenseService service = open(file);
                    for (int i = 0; i < perThread; i++) {
                        service.addExpense(DAY, Category.FOOD, new BigDecimal("10"));
                    }
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            workers.add(worker);
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join();
        }

        assertNull(failure.get());
        assertEquals(threads * perThread, open(file).getAll().size());
    }
    /** Открытый экземпляр сразу видит чужую запись, а взятый ранее снимок не меняется. */
    @Test
    void readsOtherInstanceWithoutLocalWrite() {
        Path file = tempDir.resolve("shared.csv");
        ExpenseService first = open(file);
        first.addExpense(DAY, Category.FOOD, new BigDecimal("500"));
        ExpenseService.Snapshot before = first.snapshot();
        open(file).addExpense(DAY, Category.TRANSPORT, new BigDecimal("1200"));
        ExpenseService.Snapshot current = first.snapshot();
        assertEquals(new BigDecimal("500.00"), before.total());
        assertEquals(new BigDecimal("1700.00"), current.total());
        assertEquals(new BigDecimal("70.59"), current.statistics(DAY, Category.TRANSPORT).get(0).percent());
        assertEquals(2, current.filter(null, DAY).size());
    }

    /** Большая трёхколоночная база остаётся редактируемой при сохранении лимита 5 МБ. */
    @Test
    void editsLargeLegacyFileWithoutChangingOtherIds() throws IOException {
        Path file = tempDir.resolve("history.csv");
        String row = "2020-01-01;FOOD;1.00\n";
        Files.writeString(file, "date;category;amount\n" + row.repeat(90_000));
        ExpenseService first = open(file);
        List<Expense> before = first.getAll();
        assertTrue(first.removeExpense(before.get(0)));
        assertFalse(first.removeExpense(before.get(0)));
        first.addExpense(DAY, Category.TRANSPORT, BigDecimal.TEN);
        List<Expense> after = open(file).getAll();
        assertEquals(90_000, after.size());
        assertEquals(before.get(1), after.get(0));
        assertEquals(new BigDecimal("90009.00"), first.total());
        assertTrue(Files.size(file) <= CsvExpenseRepository.MAX_FILE_SIZE);
    }
}
