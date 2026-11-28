package expensetracker.exception;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;

/**
 * Перевод ошибок ввода-вывода в понятные пользователю сообщения на русском языке.
 * Пользователь видит причину («нет доступа», «файл не в кодировке UTF-8»), а не текст
 * внутреннего исключения Java; подробности при этом остаются в журнале.
 */
public final class IoErrors {

    /** Запрещает создание экземпляров: класс содержит только статические методы. */
    private IoErrors() {
    }

    /**
     * Описывает причину ошибки ввода-вывода.
     *
     * @param error исключение ввода-вывода
     * @return краткое описание причины на русском языке
     */
    public static String describe(IOException error) {
        if (error instanceof CharacterCodingException) {
            return "файл записан не в кодировке UTF-8";
        }
        if (error instanceof AccessDeniedException e) {
            return "нет доступа к «" + e.getFile() + "» (нет прав или файл занят другой программой)";
        }
        if (error instanceof NoSuchFileException e) {
            return "не найден путь «" + e.getFile() + "»";
        }
        if (error instanceof FileAlreadyExistsException e) {
            return "по пути «" + e.getFile() + "» уже находится файл, а нужна папка";
        }
        if (error instanceof NotDirectoryException e) {
            return "«" + e.getFile() + "» — это файл, а не папка";
        }
        if (error instanceof DirectoryNotEmptyException e) {
            return "«" + e.getFile() + "» — это непустая папка";
        }
        if (error instanceof FileSystemException e) {
            String reason = e.getReason() == null ? "ошибка файловой системы" : e.getReason();
            return e.getFile() == null ? reason : "«" + e.getFile() + "»: " + reason;
        }
        return error.getMessage() == null ? "ошибка ввода-вывода" : error.getMessage();
    }
}
