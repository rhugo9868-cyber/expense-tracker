package expensetracker;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка разбора параметров запуска и кодов возврата.
 */
class MainTest {

    @TempDir
    Path tempDir;

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    /** Сбрасывает путь к файлу данных, который запоминает {@link Main}. */
    @AfterEach
    void clearProperty() {
        System.clearProperty(AppConfig.DATA_PROPERTY);
    }

    private int run(String input, Main.GuiLauncher gui, String... args) {
        return Main.run(args, gui, new BufferedReader(new StringReader(input)), out, err);
    }

    private int run(String... args) {
        return run("0\n", launchArgs -> Main.EXIT_OK, args);
    }

    private String err() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    /** Справка выводится и завершается кодом 0. */
    @Test
    void helpExitsWithZero() {
        assertEquals(Main.EXIT_OK, run("--help"));
        assertTrue(outBytes.toString(StandardCharsets.UTF_8).contains("--data <файл.csv>"));
    }

    /** Консольный режим с обычным файлом данных заканчивается кодом 0. */
    @Test
    void consoleModeWithNewDataFileExitsWithZero() {
        Path file = tempDir.resolve("expenses.csv");
        assertEquals(Main.EXIT_OK, run("--cli", "--data", file.toString()));
        assertTrue(outBytes.toString(StandardCharsets.UTF_8).contains("Работа завершена"));
    }

    /** Файл данных слишком большой: сообщение об отказе и код 1, а не 0. */
    @Test
    void oversizedDataFileGivesExitCodeOne() throws IOException {
        Path file = tempDir.resolve("expenses.csv");
        Files.write(file, new byte[5_000_001]);
        assertEquals(Main.EXIT_DATA_ERROR, run("--cli", "--data", file.toString()));
        assertTrue(err().contains("Не удалось запустить приложение"));
    }

    /** Файл данных, который не читается как текст (это папка), тоже даёт код 1. */
    @Test
    void dataPathThatIsFolderGivesExitCodeOne() throws IOException {
        Path folder = tempDir.resolve("expenses.csv");
        Files.createDirectory(folder);
        assertEquals(Main.EXIT_DATA_ERROR, run("--cli", "--data", folder.toString()));
    }

    /** Файл данных с расширением .xlsx не принимается, чтобы экспорт не смешивался с базой. */
    @Test
    void dataFileMustBeCsv() {
        assertEquals(Main.EXIT_USAGE, run("--cli", "--data", tempDir.resolve("account.xlsx").toString()));
        assertTrue(err().contains(".csv"));
        assertFalse(Files.exists(tempDir.resolve("account.xlsx")));
    }

    /** После --data должен идти путь. */
    @Test
    void dataOptionNeedsPath() {
        assertEquals(Main.EXIT_USAGE, run("--cli", "--data"));
        assertTrue(err().contains("Не указан путь"));
    }

    /** Неизвестный параметр отклоняется, а не молча игнорируется. */
    @Test
    void unknownOptionIsRejected() {
        assertEquals(Main.EXIT_USAGE, run("--gui"));
        assertTrue(err().contains("Неизвестный параметр: --gui"));
    }

    /** Если графической среды нет, выводится понятное сообщение и код 3 вместо трассировки. */
    @Test
    void missingDisplayGivesClearMessageAndExitCodeThree() {
        Main.GuiLauncher noDisplay = launchArgs -> {
            throw new UnsupportedOperationException("Unable to open DISPLAY");
        };
        int code = run("", noDisplay);
        assertEquals(Main.EXIT_NO_GUI, code);
        assertTrue(err().contains("графическая среда недоступна"));
        assertTrue(err().contains("--cli"));
    }

    /** Нехватка библиотек JavaFX (ошибка загрузки класса) обрабатывается так же. */
    @Test
    void missingNativeLibraryIsHandledToo() {
        Main.GuiLauncher broken = launchArgs -> {
            throw new UnsatisfiedLinkError("no glass in java.library.path");
        };
        assertEquals(Main.EXIT_NO_GUI, run("", broken));
    }

    /** Код возврата графического режима передаётся наружу, параметры доходят до запуска. */
    @Test
    void guiExitCodeIsPassedThrough() {
        List<String> received = new ArrayList<>();
        Main.GuiLauncher gui = launchArgs -> {
            received.addAll(List.of(launchArgs));
            return Main.EXIT_DATA_ERROR;
        };
        Path file = tempDir.resolve("expenses.csv");
        assertEquals(Main.EXIT_DATA_ERROR, run("", gui, "--data", file.toString()));
        assertEquals(List.of("--data", file.toString()), received);
    }

    /** Параметр --data, указанный дважды, отклоняется: непонятно, какой файл имелся в виду. */
    @Test
    void duplicateDataOptionIsRejected() {
        assertEquals(Main.EXIT_USAGE, run("--cli", "--data", tempDir.resolve("a.csv").toString(),
                "--data", tempDir.resolve("b.csv").toString()));
        assertTrue(err().contains("несколько раз"));
    }

    /** Недопустимый путь (символ NUL) даёт код 2 и сообщение, а не трассировку исключения. */
    @Test
    void invalidPathGivesUsageError() {
        assertEquals(Main.EXIT_USAGE, run("--cli", "--data", "bad\u0000name.csv"));
        assertFalse(err().contains("Exception"));
    }

    /** Путь с пробелом по краям отклоняется, а не создаёт файл «expenses.csv ». */
    @Test
    void dataPathWithEdgeSpacesIsRejected() {
        assertEquals(Main.EXIT_USAGE, run("--cli", "--data", tempDir.resolve("expenses.csv").toString() + " "));
        assertTrue(err().contains("пробел"));
    }

    /** Короткий параметр -h тоже показывает справку. */
    @Test
    void shortHelpOption() {
        assertEquals(Main.EXIT_OK, run("-h"));
        assertTrue(outBytes.toString(StandardCharsets.UTF_8).contains("--help, -h"));
    }
}
