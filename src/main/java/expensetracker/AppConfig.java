package expensetracker;

import expensetracker.service.ExpenseService;
import expensetracker.storage.CsvExpenseRepository;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;

/**
 * Настройки приложения и создание основных объектов.
 * Файл данных по умолчанию — {@code data/expenses.csv} рядом с местом запуска;
 * путь можно изменить параметром командной строки {@code --data}.
 */
public final class AppConfig {

    /** Имя системного свойства с путём к файлу данных. */
    public static final String DATA_PROPERTY = "expenses.data";

    /** Путь к файлу данных по умолчанию. */
    public static final String DEFAULT_DATA_FILE = "data/expenses.csv";

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private AppConfig() {
    }

    /**
     * Возвращает путь к файлу данных.
     *
     * @return абсолютный нормализованный путь
     */
    public static Path dataFile() {
        return Paths.get(System.getProperty(DATA_PROPERTY, DEFAULT_DATA_FILE)).toAbsolutePath().normalize();
    }

    /**
     * Создаёт сервис учёта трат, работающий с файлом данных.
     *
     * @return готовый к работе сервис
     */
    public static ExpenseService createService() {
        return new ExpenseService(new CsvExpenseRepository(dataFile()), Clock.systemDefaultZone());
    }
}
