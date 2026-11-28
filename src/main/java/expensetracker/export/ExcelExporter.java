package expensetracker.export;

import expensetracker.exception.IoErrors;
import expensetracker.exception.StorageException;
import expensetracker.exception.ValidationException;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Экспорт трат и статистики в файл Excel (формат .xlsx) с помощью библиотеки Apache POI.
 * <p>
 * В книге два листа: «Траты» (дата, категория, сумма и итог) и «Статистика»
 * (сумма, доля и количество по каждой категории).
 * <p>
 * К имени файла всегда добавляется расширение .xlsx, а файл данных программы обязан иметь
 * расширение .csv; кроме того, запись поверх файла данных (в том числе через символьную ссылку)
 * запрещена явной проверкой. Книга сначала записывается
 * во временный файл в той же папке и только потом заменяет целевой файл: при сбое прежний файл
 * остаётся целым.
 */
public class ExcelExporter {

    /** Название листа со списком трат. */
    public static final String EXPENSES_SHEET = "Траты";

    /** Название листа со статистикой. */
    public static final String STATS_SHEET = "Статистика";

    /** Расширение файлов Excel. */
    private static final String EXTENSION = ".xlsx";
    /** Подпись итоговой строки. */
    private static final String TOTAL_LABEL = "Итого";
    /** Заголовки листа «Траты». */
    private static final String[] EXPENSE_HEADERS = {"Дата", "Категория", "Сумма, руб."};
    /** Заголовки листа «Статистика». */
    private static final String[] STATS_HEADERS = {"Категория", "Сумма, руб.", "Доля, %", "Количество"};
    /** Ширина столбцов листа «Траты» (в символах). */
    private static final int[] EXPENSE_WIDTHS = {14, 34, 16};
    /** Ширина столбцов листа «Статистика» (в символах). */
    private static final int[] STATS_WIDTHS = {34, 16, 12, 14};
    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(ExcelExporter.class);

    /**
     * Набор стилей оформления ячеек одной книги.
     *
     * @param header     заголовок таблицы
     * @param text       обычный текст
     * @param date       дата
     * @param money      денежное значение
     * @param percent    доля в процентах
     * @param count      целое число
     * @param totalLabel подпись итоговой строки
     * @param totalMoney денежное значение в итоговой строке
     */
    private record Styles(CellStyle header, CellStyle text, CellStyle date, CellStyle money, CellStyle percent,
                          CellStyle count, CellStyle totalLabel, CellStyle totalMoney) {
    }

    /** Файл, который экспорт не должен перезаписывать (файл данных программы), или {@code null}. */
    private final Path protectedFile;

    /**
     * Создаёт экспортёр без защищаемого файла (используется в тестах).
     */
    public ExcelExporter() {
        this(null);
    }

    /**
     * Создаёт экспортёр, который отказывается записывать книгу поверх указанного файла,
     * даже если к нему ведёт символьная ссылка с другим именем или расширением.
     *
     * @param protectedFile файл данных программы или {@code null}
     */
    public ExcelExporter(Path protectedFile) {
        this.protectedFile = protectedFile;
    }

    /**
     * Проверяет путь для экспорта и возвращает итоговый путь к файлу (с расширением .xlsx).
     * Позволяет интерфейсу заранее узнать, существует ли такой файл, и спросить о перезаписи.
     *
     * @param target путь, указанный пользователем
     * @return путь к файлу, который будет создан
     * @throws ValidationException если путь не указан, не содержит имени файла или указывает на папку
     */
    public Path prepareTarget(Path target) {
        if (target == null) {
            throw new ValidationException("Не указан файл для экспорта");
        }
        Path fileName = target.getFileName();
        String name = fileName == null ? "" : fileName.toString().strip();
        if (name.isEmpty() || name.matches("\\.*") || name.equalsIgnoreCase(EXTENSION)) {
            throw new ValidationException("Не указано имя файла для экспорта: «" + target + "» — это не файл");
        }
        if (Files.isDirectory(target)) {
            throw new ValidationException("Указана папка, а не файл: " + target.toAbsolutePath());
        }
        Path file = name.toLowerCase(Locale.ROOT).endsWith(EXTENSION)
                ? target
                : target.resolveSibling(name + EXTENSION);
        if (Files.isDirectory(file)) {
            throw new ValidationException("Указана папка, а не файл: " + file.toAbsolutePath());
        }
        if (isProtected(file)) {
            throw new ValidationException("Нельзя сохранить экспорт поверх файла данных программы: "
                    + file.toAbsolutePath());
        }
        return file.toAbsolutePath().normalize();
    }

    /**
     * Проверяет, указывает ли путь на файл данных программы (с учётом символьных ссылок).
     *
     * @param file проверяемый путь
     * @return {@code true}, если это тот же файл, что и файл данных
     */
    private boolean isProtected(Path file) {
        if (protectedFile == null || !Files.exists(file) || !Files.exists(protectedFile)) {
            return false;
        }
        try {
            return Files.isSameFile(file, protectedFile);
        } catch (IOException e) {
            LOG.debug("Cannot compare export target with data file", e);
            return false;
        }
    }

    /**
     * Сохраняет траты и статистику в Excel-файл. Если у файла нет расширения .xlsx,
     * оно добавляется автоматически; недостающие папки создаются. Существующий файл заменяется.
     *
     * @param expenses список трат для листа «Траты»
     * @param stats    статистика для листа «Статистика» (может быть {@code null})
     * @param target   путь к создаваемому файлу
     * @return путь к фактически созданному файлу
     * @throws ValidationException если нет трат для экспорта, путь не указан или указывает на папку
     * @throws StorageException    если файл не удалось сохранить
     */
    public Path export(List<Expense> expenses, List<CategoryStat> stats, Path target) {
        if (expenses == null || expenses.isEmpty()) {
            throw new ValidationException("Нет трат для экспорта");
        }
        Path file = prepareTarget(target);
        try (Workbook workbook = new XSSFWorkbook()) {
            Styles styles = createStyles(workbook);
            writeExpenses(workbook.createSheet(EXPENSES_SHEET), expenses, styles);
            writeStatistics(workbook.createSheet(STATS_SHEET), stats == null ? List.of() : stats, styles);
            saveWorkbook(workbook, file);
        } catch (IOException e) {
            throw new StorageException("Не удалось сохранить Excel-файл: " + IoErrors.describe(e), e);
        } catch (StorageException | ValidationException e) {
            throw e;
        } catch (RuntimeException e) {
            // Apache POI сообщает о части ошибок записи непроверяемыми исключениями
            throw new StorageException("Не удалось сформировать Excel-файл: " + e.getMessage(), e);
        }
        LOG.info("Excel file saved: {} ({} expense(s))", file, expenses.size());
        return file;
    }

    /**
     * Записывает книгу во временный файл в папке назначения и заменяет им целевой файл.
     *
     * @param workbook книга
     * @param file     файл назначения
     * @throws IOException если запись не удалась
     */
    private void saveWorkbook(Workbook workbook, Path file) throws IOException {
        Path directory = file.getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "export", ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(temp)) {
                workbook.write(out);
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Создаёт стили оформления ячеек.
     *
     * @param workbook книга, для которой создаются стили
     * @return набор стилей
     */
    private Styles createStyles(Workbook workbook) {
        short moneyFormat = workbook.createDataFormat().getFormat("#,##0.00");
        short dateFormat = workbook.createDataFormat().getFormat("dd.mm.yyyy");
        short percentFormat = workbook.createDataFormat().getFormat("0.00");
        Font bold = workbook.createFont();
        bold.setBold(true);

        CellStyle header = bordered(workbook);
        header.setFont(bold);
        header.setAlignment(HorizontalAlignment.CENTER);
        header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND);

        CellStyle date = bordered(workbook);
        date.setDataFormat(dateFormat);
        date.setAlignment(HorizontalAlignment.CENTER);

        CellStyle money = bordered(workbook);
        money.setDataFormat(moneyFormat);

        CellStyle percent = bordered(workbook);
        percent.setDataFormat(percentFormat);

        CellStyle count = bordered(workbook);
        count.setAlignment(HorizontalAlignment.CENTER);

        CellStyle totalLabel = bordered(workbook);
        totalLabel.setFont(bold);

        CellStyle totalMoney = bordered(workbook);
        totalMoney.setFont(bold);
        totalMoney.setDataFormat(moneyFormat);

        return new Styles(header, bordered(workbook), date, money, percent, count, totalLabel, totalMoney);
    }

    /**
     * Создаёт стиль с тонкой рамкой со всех сторон.
     *
     * @param workbook книга
     * @return новый стиль с рамкой
     */
    private CellStyle bordered(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        return style;
    }

    /**
     * Заполняет лист «Траты».
     *
     * @param sheet    лист
     * @param expenses траты
     * @param styles   стили
     */
    private void writeExpenses(Sheet sheet, List<Expense> expenses, Styles styles) {
        writeHeader(sheet, EXPENSE_HEADERS, EXPENSE_WIDTHS, styles);
        int rowIndex = 1;
        for (Expense expense : expenses) {
            Row row = sheet.createRow(rowIndex++);
            put(row, 0, toDate(expense.date()), styles.date());
            put(row, 1, expense.category().getTitle(), styles.text());
            put(row, 2, expense.amount(), styles.money());
        }
        BigDecimal total = expenses.stream().map(Expense::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        Row totalRow = sheet.createRow(rowIndex);
        put(totalRow, 0, TOTAL_LABEL, styles.totalLabel());
        put(totalRow, 1, "", styles.totalLabel());
        put(totalRow, 2, total, styles.totalMoney());
    }

    /**
     * Заполняет лист «Статистика».
     *
     * @param sheet  лист
     * @param stats  статистика по категориям
     * @param styles стили
     */
    private void writeStatistics(Sheet sheet, List<CategoryStat> stats, Styles styles) {
        writeHeader(sheet, STATS_HEADERS, STATS_WIDTHS, styles);
        int rowIndex = 1;
        for (CategoryStat stat : stats) {
            Row row = sheet.createRow(rowIndex++);
            put(row, 0, stat.category().getTitle(), styles.text());
            put(row, 1, stat.total(), styles.money());
            put(row, 2, stat.percent(), styles.percent());
            put(row, 3, stat.count(), styles.count());
        }
        BigDecimal total = stats.stream().map(CategoryStat::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal percentTotal = stats.stream().map(CategoryStat::percent).reduce(BigDecimal.ZERO, BigDecimal::add);
        long count = stats.stream().mapToLong(CategoryStat::count).sum();
        Row totalRow = sheet.createRow(rowIndex);
        put(totalRow, 0, TOTAL_LABEL, styles.totalLabel());
        put(totalRow, 1, total, styles.totalMoney());
        put(totalRow, 2, percentTotal, styles.totalMoney());
        put(totalRow, 3, count, styles.count());
    }

    /**
     * Записывает строку заголовков и задаёт ширину столбцов.
     *
     * @param sheet   лист
     * @param headers названия столбцов
     * @param widths  ширина столбцов в символах
     * @param styles  стили
     */
    private void writeHeader(Sheet sheet, String[] headers, int[] widths, Styles styles) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            put(row, i, headers[i], styles.header());
            sheet.setColumnWidth(i, widths[i] * 256);
        }
    }

    /**
     * Записывает текст в ячейку.
     *
     * @param row    строка
     * @param column номер столбца
     * @param value  текст
     * @param style  стиль
     */
    private void put(Row row, int column, String value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    /**
     * Записывает дату в ячейку.
     *
     * @param row    строка
     * @param column номер столбца
     * @param value  дата
     * @param style  стиль
     */
    private void put(Row row, int column, Date value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    /**
     * Записывает денежное значение в ячейку.
     *
     * @param row    строка
     * @param column номер столбца
     * @param value  значение
     * @param style  стиль
     */
    private void put(Row row, int column, BigDecimal value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value.doubleValue());
        cell.setCellStyle(style);
    }

    /**
     * Записывает целое число в ячейку.
     *
     * @param row    строка
     * @param column номер столбца
     * @param value  значение
     * @param style  стиль
     */
    private void put(Row row, int column, long value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue((double) value);
        cell.setCellStyle(style);
    }

    /**
     * Преобразует дату в {@link Date} для записи в Excel.
     *
     * @param date локальная дата
     * @return дата на начало суток в часовом поясе системы
     */
    private Date toDate(LocalDate date) {
        return Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }
}
