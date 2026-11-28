package expensetracker.exception;

/**
 * Ошибка работы с файлами: чтение или запись CSV-файла, сохранение Excel-файла.
 */
public class StorageException extends RuntimeException {

    /** Версия сериализации. */
    private static final long serialVersionUID = 1L;

    /**
     * Создаёт исключение с описанием ошибки.
     *
     * @param message описание ошибки
     */
    public StorageException(String message) {
        super(message);
    }

    /**
     * Создаёт исключение с описанием ошибки и первопричиной.
     *
     * @param message описание ошибки
     * @param cause   исходное исключение
     */
    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
