package expensetracker.exception;

/**
 * Ошибка проверки данных: пользователь ввёл некорректную сумму, дату, категорию и т. п.
 * Сообщение исключения написано по-русски и предназначено для показа пользователю.
 */
public class ValidationException extends RuntimeException {

    /** Версия сериализации. */
    private static final long serialVersionUID = 1L;

    /**
     * Создаёт исключение с описанием ошибки.
     *
     * @param message понятное пользователю описание ошибки
     */
    public ValidationException(String message) {
        super(message);
    }
}
