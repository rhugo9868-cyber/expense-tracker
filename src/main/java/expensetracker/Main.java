package expensetracker;

import expensetracker.cli.ConsoleApp;
import expensetracker.exception.StorageException;
import expensetracker.export.ExcelExporter;
import expensetracker.gui.ExpenseApp;
import javafx.application.Application;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.io.Console;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

/**
 * Точка входа в приложение «Учёт личных трат».
 * <p>
 * Класс намеренно не наследует {@code javafx.application.Application}: так приложение
 * запускается командой {@code java -jar} без отдельной настройки модулей JavaFX.
 * <p>
 * Параметры: {@code --cli} — консольный режим, {@code --data <файл.csv>} — путь к файлу данных,
 * {@code --help} — справка. Без параметров открывается графический интерфейс.
 * <p>
 * Код возврата: 0 — успех, 1 — не удалось загрузить данные (или запустить окно), 2 — неверные параметры запуска,
 * 3 — графический интерфейс недоступен (например, нет экрана).
 */
public final class Main {

    /** Код возврата: работа завершена успешно. */
    public static final int EXIT_OK = 0;
    /** Код возврата: не удалось загрузить данные или запустить окно. */
    public static final int EXIT_DATA_ERROR = 1;
    /** Код возврата: неверные параметры запуска. */
    public static final int EXIT_USAGE = 2;
    /** Код возврата: графический интерфейс недоступен. */
    public static final int EXIT_NO_GUI = 3;

    /** Требуемое расширение файла данных. */
    private static final String DATA_EXTENSION = ".csv";
    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(Main.class);

    /**
     * Способ запуска графического интерфейса; в тестах заменяется заглушкой.
     */
    @FunctionalInterface
    public interface GuiLauncher {

        /**
         * Открывает окно программы и ждёт его закрытия.
         *
         * @param args параметры командной строки
         * @return код возврата
         */
        int launch(String[] args);
    }

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private Main() {
    }

    /**
     * Запускает приложение и завершает процесс с кодом возврата, если он не нулевой.
     *
     * @param args параметры командной строки
     */
    public static void main(String[] args) {
        Charset charset = consoleCharset();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, charset));
        int code = run(args, Main::launchGui, in, new PrintStream(System.out, true, charset),
                new PrintStream(System.err, true, charset));
        if (code != EXIT_OK) {
            System.exit(code);
        }
    }

    /**
     * Разбирает параметры и запускает нужный режим.
     *
     * @param args параметры командной строки
     * @param gui  способ запуска графического интерфейса
     * @param in   источник ввода для консольного режима
     * @param out  поток обычного вывода
     * @param err  поток сообщений об ошибках
     * @return код возврата
     */
    public static int run(String[] args, GuiLauncher gui, BufferedReader in, PrintStream out, PrintStream err) {
        List<String> arguments = List.of(args);
        if (arguments.contains("--help") || arguments.contains("-h")) {
            printHelp(out);
            return EXIT_OK;
        }
        String problem = applyDataOption(arguments);
        if (problem != null) {
            err.println(problem);
            err.println("Справка: java -jar expense-tracker.jar --help");
            return EXIT_USAGE;
        }
        if (arguments.contains("--cli")) {
            return runConsole(in, out, err);
        }
        return runGui(gui, args, err);
    }

    /**
     * Проверяет параметры и запоминает путь к файлу данных ({@code --data}).
     *
     * @param arguments параметры командной строки
     * @return описание проблемы или {@code null}, если параметры верны
     */
    private static String applyDataOption(List<String> arguments) {
        String path = null;
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            if (argument.equals("--cli")) {
                continue;
            }
            if (!argument.equals("--data")) {
                return "Неизвестный параметр: " + argument;
            }
            if (path != null) {
                return "Параметр --data указан несколько раз";
            }
            if (i + 1 >= arguments.size() || arguments.get(i + 1).isBlank() || arguments.get(i + 1).startsWith("--")) {
                return "Не указан путь к файлу после параметра --data";
            }
            path = arguments.get(++i);
        }
        if (path == null) {
            return null;
        }
        if (!path.equals(path.strip())) {
            return "Путь к файлу данных не должен начинаться или заканчиваться пробелом: «" + path + "»";
        }
        if (!path.toLowerCase(Locale.ROOT).endsWith(DATA_EXTENSION)) {
            return "Файл данных должен иметь расширение " + DATA_EXTENSION + ": «" + path + "»";
        }
        try {
            Paths.get(path);
        } catch (InvalidPathException e) {
            return "Недопустимый путь к файлу данных: «" + path + "» (" + e.getReason() + ")";
        }
        System.setProperty(AppConfig.DATA_PROPERTY, path);
        return null;
    }

    /**
     * Запускает консольный режим.
     *
     * @param in  источник ввода
     * @param out поток обычного вывода
     * @param err поток сообщений об ошибках
     * @return код возврата
     */
    private static int runConsole(BufferedReader in, PrintStream out, PrintStream err) {
        try {
            new ConsoleApp(AppConfig.createService(), new ExcelExporter(AppConfig.dataFile()), in, out).run();
            return EXIT_OK;
        } catch (StorageException e) {
            LOG.error("Cannot start console mode", e);
            err.println("Не удалось запустить приложение: " + e.getMessage());
            return EXIT_DATA_ERROR;
        }
    }

    /**
     * Запускает графический интерфейс; если экрана нет, выводит понятное сообщение вместо трассировки.
     *
     * @param gui  способ запуска графического интерфейса
     * @param args параметры командной строки
     * @param err  поток сообщений об ошибках
     * @return код возврата
     */
    private static int runGui(GuiLauncher gui, String[] args, PrintStream err) {
        try {
            LOG.info("Starting GUI, data file: {}", AppConfig.dataFile());
            return gui.launch(args);
        } catch (RuntimeException | LinkageError e) {
            LOG.error("Cannot start GUI", e);
            err.println("Не удалось открыть окно программы: графическая среда недоступна ("
                    + e.getMessage() + ").");
            err.println("Запустите консольный режим: java -jar expense-tracker.jar --cli");
            return EXIT_NO_GUI;
        }
    }

    /**
     * Открывает окно JavaFX и ждёт его закрытия.
     *
     * @param args параметры командной строки
     * @return код возврата: {@link #EXIT_DATA_ERROR}, если не удалось загрузить данные или запустить окно
     */
    private static int launchGui(String[] args) {
        Application.launch(ExpenseApp.class, args);
        return ExpenseApp.isStartupFailed() ? EXIT_DATA_ERROR : EXIT_OK;
    }

    /**
     * Определяет кодировку консоли, чтобы русский текст отображался правильно без команды {@code chcp}:
     * берётся кодировка консоли, затем кодировка стандартного вывода (свойства {@code stdout.encoding}
     * и {@code sun.stdout.encoding}); кодировка, которая не умеет записывать кириллицу, пропускается;
     * если подходящей нет — UTF-8.
     *
     * @return кодировка для ввода и вывода консольного режима
     */
    private static Charset consoleCharset() {
        Console console = System.console();
        if (console != null && supportsCyrillic(console.charset())) {
            return console.charset();
        }
        for (String property : List.of("stdout.encoding", "sun.stdout.encoding")) {
            String name = System.getProperty(property);
            if (name == null) {
                continue;
            }
            try {
                Charset charset = Charset.forName(name);
                if (supportsCyrillic(charset)) {
                    return charset;
                }
            } catch (IllegalArgumentException e) {
                LOG.debug("Unknown console encoding {}", name);
            }
        }
        return StandardCharsets.UTF_8;
    }

    /**
     * Проверяет, что кодировка умеет записывать русские буквы (например, ASCII в Linux без локали не умеет).
     *
     * @param charset кодировка
     * @return {@code true}, если кириллица кодируется без потерь
     */
    private static boolean supportsCyrillic(Charset charset) {
        return charset.canEncode() && charset.newEncoder().canEncode("Учёт трат");
    }

    /**
     * Печатает справку по запуску.
     *
     * @param out поток вывода
     */
    private static void printHelp(PrintStream out) {
        out.println("Учёт личных трат");
        out.println("Использование: java -jar expense-tracker.jar [параметры]");
        out.println("  (без параметров)   графический интерфейс");
        out.println("  --cli              консольный режим");
        out.println("  --data <файл.csv>  путь к файлу данных (по умолчанию data/expenses.csv)");
        out.println("  --help, -h         эта справка");
        out.println("Коды возврата: 0 — успех, 1 — не удалось загрузить данные, 2 — неверные параметры,");
        out.println("3 — графический интерфейс недоступен.");
    }
}
