package expensetracker.storage;

import expensetracker.exception.IoErrors;
import expensetracker.exception.StorageException;
import expensetracker.exception.ValidationException;
import expensetracker.model.Category;
import expensetracker.model.Expense;
import expensetracker.service.AmountParser;
import expensetracker.service.ExpenseRules;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Хранение трат в текстовом CSV-файле (разделитель «;», кодировка UTF-8).
 * <p>
 * Меры защиты данных:
 * <ul>
 *     <li>читается только обычный файл и не больше {@link #MAX_FILE_SIZE} байт (размер проверяется
 *     по фактически прочитанным байтам, а не только по сведениям файловой системы);</li>
 *     <li>к строкам файла применяются те же правила, что и к вводу пользователя;</li>
 *     <li>строки, которые не удалось разобрать, не теряются: они не учитываются в списке и статистике,
 *     но при каждом сохранении записываются обратно без изменений;</li>
 *     <li>запись идёт во временный файл, который затем заменяет основной; размер нового файла
 *     проверяется до замены, права доступа прежнего файла сохраняются;</li>
 *     <li>если файл данных — символьная ссылка, изменяется файл, на который она указывает;</li>
 *     <li>на время изменения берётся блокировка файла (две копии программы не затирают записи друг друга);</li>
 *     <li>строки перед выводом в журнал очищаются от управляющих символов.</li>
 * </ul>
 */
public class CsvExpenseRepository implements ExpenseRepository {

    /** Максимальный размер файла данных, который программа согласна прочитать и записать (байт). */
    public static final long MAX_FILE_SIZE = 5_000_000L;

    /** Сколько миллисекунд ждать освобождения файла, занятого другой копией программы. */
    private static final long LOCK_TIMEOUT_MILLIS = 10_000L;
    /** Пауза между попытками захватить блокировку (миллисекунд). */
    private static final long LOCK_RETRY_MILLIS = 25L;
    /** Окончание имени файла блокировки. */
    private static final String LOCK_SUFFIX = ".lock";
    /** Монитор для потоков одной программы (блокировка файла защищает только разные процессы). */
    private static final Object PROCESS_MONITOR = new Object();

    /** Строка заголовка CSV-файла. */
    private static final String LEGACY_HEADER = "date;category;amount";
    /** Заголовок с постоянным идентификатором траты в четвёртом поле. */
    private static final String HEADER = LEGACY_HEADER + ";id";
    /** Разделитель полей CSV. */
    private static final String SEPARATOR = ";";
    /** Метка порядка байтов (BOM), которую добавляют Excel и Блокнот при сохранении в UTF-8. */
    private static final char BOM = '﻿';
    /** Максимальная длина строки при записи в журнал. */
    private static final int LOG_LINE_LIMIT = 60;
    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(CsvExpenseRepository.class);

    /**
     * Содержимое файла: разобранные траты и строки, которые разобрать не удалось.
     *
     * @param expenses траты
     * @param rejected нераспознанные строки в исходном виде
     */
    private record Content(List<Expense> expenses, List<String> rejected) {
    }

    /** Путь к CSV-файлу. */
    private final Path file;
    /** Источник текущей даты для проверки дат в файле. */
    private final Clock clock;
    /** Сколько строк не удалось разобрать при последнем чтении. */
    private volatile int skippedLines;

    /**
     * Создаёт хранилище, работающее с указанным файлом.
     *
     * @param file путь к CSV-файлу (может ещё не существовать)
     */
    public CsvExpenseRepository(Path file) {
        this(file, Clock.systemDefaultZone());
    }

    /**
     * Создаёт хранилище с заданным источником текущей даты (используется в тестах).
     *
     * @param file  путь к CSV-файлу (может ещё не существовать)
     * @param clock источник текущей даты
     */
    public CsvExpenseRepository(Path file, Clock clock) {
        this.file = file.toAbsolutePath().normalize();
        this.clock = clock;
    }

    /**
     * Читает траты из файла. Нераспознанные строки пропускаются с записью в журнал
     * (и сохраняются при следующей записи файла).
     *
     * @return список трат; пустой, если файла нет
     * @throws StorageException если файл слишком большой, не является обычным файлом или не читается
     */
    @Override
    public List<Expense> load() {
        return read(target(), true).expenses();
    }

    /**
     * Сообщает, сколько строк не удалось разобрать при последнем чтении.
     *
     * @return количество нераспознанных строк
     */
    @Override
    public int skippedLineCount() {
        return skippedLines;
    }

    /**
     * Записывает траты в файл: сначала во временный файл, затем заменяет им основной.
     * Нераспознанные строки, которые сейчас есть в файле, записываются обратно без изменений.
     *
     * @param expenses список трат
     * @throws StorageException если файл не удалось прочитать или записать, он доступен только
     *                          для чтения или превысит {@link #MAX_FILE_SIZE}
     */
    @Override
    public void save(List<Expense> expenses) {
        Path target = target();
        write(target, expenses, read(target, false).rejected());
    }

    /**
     * Меняет список под блокировкой: другая копия программы не может записать файл между
     * чтением и записью, поэтому одновременно добавленные траты не теряются.
     * Блокировка берётся на вспомогательном файле {@code <имя файла данных>.lock}.
     *
     * @param change функция изменения списка; тот же самый список в ответ означает «без изменений»
     * @return список, который хранится в файле после операции
     * @throws StorageException если файл занят дольше {@value #LOCK_TIMEOUT_MILLIS} мс, не читается или не записывается
     */
    @Override
    @SuppressWarnings("try") // блокировка нужна только на время блока, сама переменная не используется
    public List<Expense> update(UnaryOperator<List<Expense>> change) {
        synchronized (PROCESS_MONITOR) {
            Path target = target();
            Path lockFile = target.resolveSibling(target.getFileName() + LOCK_SUFFIX);
            try {
                Files.createDirectories(lockFile.getParent());
            } catch (IOException e) {
                throw new StorageException("Не удалось создать папку для файла данных: " + IoErrors.describe(e), e);
            }
            try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock ignored = acquire(channel)) {
                Content current = read(target, false);
                List<Expense> changed = change.apply(current.expenses());
                if (changed != current.expenses()) {
                    write(target, changed, current.rejected());
                }
                return changed;
            } catch (IOException e) {
                throw new StorageException("Не удалось заблокировать файл данных на время записи: "
                        + IoErrors.describe(e), e);
            }
        }
    }

    /**
     * Возвращает путь к файлу, с которым нужно работать: если файл данных — символьная ссылка,
     * это файл, на который она указывает.
     *
     * @return путь к настоящему файлу данных
     * @throws StorageException если ссылка указывает на несуществующий файл или путь не разрешается
     */
    private Path target() {
        if (Files.isSymbolicLink(file) && !Files.exists(file)) {
            throw new StorageException("Файл данных — ссылка на несуществующий файл: " + file);
        }
        if (!Files.exists(file)) {
            return file;
        }
        try {
            return file.toRealPath();
        } catch (IOException e) {
            throw new StorageException("Не удалось определить путь к файлу данных: " + IoErrors.describe(e), e);
        }
    }

    /**
     * Читает и разбирает файл.
     *
     * @param target путь к файлу
     * @param report записывать ли в журнал сведения о нераспознанных строках (только при загрузке,
     *               чтобы при каждом изменении журнал не повторял одно и то же)
     * @return траты и нераспознанные строки; пустое содержимое, если файла нет
     * @throws StorageException если файл слишком большой, не является обычным файлом или не читается
     */
    private Content read(Path target, boolean report) {
        if (!Files.exists(target)) {
            skippedLines = 0;
            return new Content(List.of(), List.of());
        }
        if (!Files.isRegularFile(target)) {
            throw new StorageException("Файл данных " + target + " — это не обычный файл (папка или устройство)");
        }
        Content content = parseContent(readText(target));
        skippedLines = content.rejected().size();
        if (report && skippedLines > 0) {
            content.rejected().forEach(this::logBadLine);
            LOG.warn("Data file has {} unrecognized line(s); they are ignored and preserved", skippedLines);
        }
        return content;
    }

    /** Разбирает строки CSV и проверяет уникальность идентификаторов.
     * @param text содержимое UTF-8 файла
     * @return распознанные записи и неизменённые отбракованные строки
     */
    private Content parseContent(String text) {
        List<Expense> expenses = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        Set<UUID> ids = new HashSet<>();
        var lines = text.lines().iterator();
        int lineNumber = 0;
        while (lines.hasNext()) {
            String line = lines.next();
            lineNumber++;
            if (lineNumber == 1 && !line.isEmpty() && line.charAt(0) == BOM) {
                line = line.substring(1);
            }
            if (line.isBlank() || isHeader(line)) {
                continue;
            }
            Optional<Expense> parsed = parseLine(line, lineNumber);
            if (parsed.isPresent()) {
                Expense expense = parsed.get();
                checkUniqueId(ids, expense);
                expenses.add(expense);
            } else {
                rejected.add(line);
            }
        }
        return new Content(Collections.unmodifiableList(expenses), List.copyOf(rejected));
    }

    /**
     * Проверяет, является ли строка заголовком (без учёта регистра и пробелов).
     *
     * @param line строка файла
     * @return {@code true}, если это заголовок
     */
    private static boolean isHeader(String line) {
        String normalized = line.replaceAll("\\s", "");
        return normalized.equalsIgnoreCase(HEADER) || normalized.equalsIgnoreCase(LEGACY_HEADER);
    }

    /**
     * Читает файл как текст UTF-8, не больше {@link #MAX_FILE_SIZE} байт.
     *
     * @param target путь к файлу
     * @return содержимое файла
     * @throws StorageException если файл больше допустимого размера, не в UTF-8 или не читается
     */
    private String readText(Path target) {
        try (InputStream in = Files.newInputStream(target)) {
            byte[] bytes = in.readNBytes((int) MAX_FILE_SIZE + 1);
            if (bytes.length > MAX_FILE_SIZE) {
                throw new StorageException("Файл данных слишком большой (больше " + MAX_FILE_SIZE + " байт)");
            }
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new StorageException("Не удалось прочитать файл данных " + target
                    + ": файл записан не в кодировке UTF-8", e);
        } catch (IOException e) {
            throw new StorageException("Не удалось прочитать файл данных: " + IoErrors.describe(e), e);
        }
    }

    /**
     * Записывает файл через временный файл в той же папке.
     *
     * @param target   путь к файлу данных
     * @param expenses траты
     * @param rejected нераспознанные строки, которые нужно сохранить без изменений
     * @throws StorageException если запись не удалась, файл доступен только для чтения или превысит допустимый размер
     */
    private void write(Path target, List<Expense> expenses, List<String> rejected) {
        if (Files.exists(target) && !Files.isWritable(target)) {
            throw new StorageException("Файл данных доступен только для чтения: " + target);
        }
        Set<UUID> ids = new HashSet<>();
        expenses.forEach(expense -> checkUniqueId(ids, expense));
        List<String> lines = Stream.of(Stream.of(HEADER), expenses.stream().map(this::toLine), rejected.stream())
                .flatMap(stream -> stream)
                .toList();
        Path directory = target.getParent();
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "expenses", ".tmp");
            try {
                Files.write(temp, lines, StandardCharsets.UTF_8);
                if (Files.size(temp) > MAX_FILE_SIZE && Files.exists(target)) {
                    preserveLegacyLayout(target, temp, expenses);
                }
                if (Files.size(temp) > MAX_FILE_SIZE) {
                    String hint = rejected.isEmpty() ? "" : "; нераспознанных строк в файле: " + rejected.size()
                            + ", удалите лишнее вручную: " + target;
                    throw new StorageException("Файл данных превысит допустимый размер ("
                            + MAX_FILE_SIZE + " байт), изменение не сохранено" + hint);
                }
                copyPermissions(target, temp);
                moveReplacing(temp, target);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new StorageException("Не удалось сохранить файл данных: " + IoErrors.describe(e), e);
        }
        LOG.debug("Saved {} expense(s) and {} unrecognized line(s) to {}", expenses.size(), rejected.size(), target);
    }

    /**
     * Сохраняет компактную раскладку старой базы, если массовая запись UUID не помещается.
     * Идентификатор старой записи зависит от номера и текста строки: удалённая строка
     * остаётся пустой, а новые траты записываются с UUID. Только изменённые или новые
     * записи требуют полного представления. Нераспознанные строки остаются на своих местах.
     * @param original существующий файл
     * @param temp временный файл перед окончательной проверкой размера
     * @param expenses требуемый набор записей
     * @throws IOException если запись во временный файл не удалась
     */
    private void preserveLegacyLayout(Path original, Path temp, List<Expense> expenses) throws IOException {
        String text = readText(original);
        Map<UUID, Expense> remaining = new LinkedHashMap<>();
        expenses.forEach(expense -> remaining.put(expense.id(), expense));
        List<String> rows = new ArrayList<>();
        boolean keptLegacy = false;
        for (String raw : (Iterable<String>) text.lines()::iterator) {
            int number = rows.size() + 1;
            String line = number == 1 && raw.startsWith(String.valueOf(BOM)) ? raw.substring(1) : raw;
            Optional<Expense> parsed = parseLine(line, number);
            if (parsed.isEmpty()) {
                rows.add(raw);
                continue;
            }
            Expense old = parsed.get();
            Expense desired = remaining.remove(old.id());
            boolean unchanged = old.equals(desired);
            keptLegacy |= unchanged && line.chars().filter(c -> c == ';').count() == 2;
            rows.add(unchanged ? raw : desired == null ? "" : toLine(desired));
        }
        if (keptLegacy) {
            remaining.values().stream().map(this::toLine).forEach(rows::add);
            Files.writeString(temp, String.join("\n", rows) + "\n", StandardCharsets.UTF_8);
        }
    }

    /**
     * Переносит права доступа прежнего файла на новый (там, где файловая система поддерживает права POSIX).
     * Новый файл данных получает права только для владельца — это личные финансовые данные.
     *
     * @param original прежний файл данных
     * @param temp     временный файл с новым содержимым
     * @throws IOException если права не удалось прочитать или установить
     */
    private void copyPermissions(Path original, Path temp) throws IOException {
        if (Files.exists(original) && Files.getFileAttributeView(temp, PosixFileAttributeView.class) != null) {
            Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(original));
        }
    }

    /**
     * Ждёт и захватывает эксклюзивную блокировку файла.
     *
     * @param channel канал файла блокировки
     * @return захваченная блокировка
     * @throws IOException      если система не смогла выдать блокировку
     * @throws StorageException если файл остаётся занятым дольше допустимого времени
     */
    private FileLock acquire(FileChannel channel) throws IOException {
        long deadline = System.nanoTime() + LOCK_TIMEOUT_MILLIS * 1_000_000L;
        while (true) {
            FileLock lock = null;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException e) {
                LOG.debug("Lock is held inside this process, waiting");
            }
            if (lock != null) {
                return lock;
            }
            if (System.nanoTime() > deadline) {
                throw new StorageException("Файл данных занят другой копией программы, повторите попытку позже");
            }
            try {
                Thread.sleep(LOCK_RETRY_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StorageException("Ожидание файла данных прервано", e);
            }
        }
    }

    /**
     * Разбирает одну строку CSV.
     *
     * Для строки старого формата идентификатор вычисляется из номера и текста строки.
     * Все копии программы получат одинаковый UUID до первой записи файла с явными UUID.
     *
     * @param line строка с тремя полями или с UUID в четвёртом поле
     * @param lineNumber исходный номер строки в файле (с единицы)
     * @return трата или пустой результат, если строка повреждена или нарушает правила проверки
     */
    private Optional<Expense> parseLine(String line, int lineNumber) {
        String[] parts = line.strip().split(SEPARATOR, -1);
        if (parts.length != 3 && parts.length != 4) {
            return Optional.empty();
        }
        try {
            LocalDate date = LocalDate.parse(parts[0].strip());
            ExpenseRules.validateDate(date, LocalDate.now(clock));
            Category category = Category.valueOf(parts[1].strip().toUpperCase(Locale.ROOT));
            BigDecimal amount = ExpenseRules.normalizeAmount(AmountParser.parse(parts[2]));
            UUID id;
            if (parts.length == 3) {
                String key = "expense-tracker:legacy:" + lineNumber + ":" + line;
                id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
            } else {
                String value = parts[3].strip();
                id = UUID.fromString(value);
                if (!id.toString().equalsIgnoreCase(value)) {
                    return Optional.empty();
                }
            }
            return Optional.of(new Expense(id, date, category, amount));
        } catch (ValidationException | DateTimeException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Останавливает операцию при неоднозначном идентификаторе.
     *
     * @param ids множество идентификаторов предыдущих записей
     * @param expense очередная запись
     * @throws StorageException если идентификатор уже встречался
     */
    private static void checkUniqueId(Set<UUID> ids, Expense expense) {
        if (!ids.add(expense.id())) {
            throw new StorageException("Повтор идентификатора траты в CSV: " + expense.id());
        }
    }

    /**
     * Преобразует трату в строку CSV.
     *
     * @param expense трата
     * @return дата, категория, сумма и UUID, разделённые точкой с запятой
     */
    private String toLine(Expense expense) {
        return expense.date() + SEPARATOR + expense.category().name() + SEPARATOR
                + expense.amount().toPlainString() + SEPARATOR + expense.id();
    }

    /**
     * Записывает в журнал сведения о нераспознанной строке.
     * Управляющие и невидимые символы заменяются пробелами, длина ограничивается (защита от подделки журнала).
     *
     * @param line нераспознанная строка
     */
    private void logBadLine(String line) {
        String safe = line.replaceAll("[\\p{Cntrl}\\p{Cf}\\u2028\\u2029]", " ");
        if (safe.length() > LOG_LINE_LIMIT) {
            safe = safe.substring(0, LOG_LINE_LIMIT) + "...";
        }
        LOG.info("Skipped unrecognized line in data file: {}", safe);
    }

    /**
     * Заменяет целевой файл временным, по возможности атомарно.
     *
     * @param source временный файл
     * @param target целевой файл
     * @throws IOException если перемещение не удалось
     */
    private void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
