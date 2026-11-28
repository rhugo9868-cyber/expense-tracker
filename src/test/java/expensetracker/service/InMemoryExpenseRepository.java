package expensetracker.service;

import expensetracker.exception.StorageException;
import expensetracker.model.Expense;
import expensetracker.storage.ExpenseRepository;

import java.util.ArrayList;
import java.util.List;

/**
 * Хранилище в памяти для тестов; может имитировать сбой записи.
 */
public class InMemoryExpenseRepository implements ExpenseRepository {

    /** Сохранённые траты. */
    private List<Expense> stored = new ArrayList<>();
    /** Режим имитации сбоя записи. */
    private boolean failOnSave;

    /**
     * Возвращает копию сохранённых трат.
     *
     * @return список трат
     */
    @Override
    public List<Expense> load() {
        return new ArrayList<>(stored);
    }

    /**
     * Запоминает список или выбрасывает исключение, если включён режим сбоя.
     *
     * @param expenses список трат
     */
    @Override
    public void save(List<Expense> expenses) {
        if (failOnSave) {
            throw new StorageException("Диск недоступен");
        }
        stored = new ArrayList<>(expenses);
    }

    /**
     * Включает или выключает имитацию сбоя записи.
     *
     * @param failOnSave {@code true} — каждая запись будет завершаться ошибкой
     */
    public void setFailOnSave(boolean failOnSave) {
        this.failOnSave = failOnSave;
    }

    /**
     * Возвращает количество сохранённых трат.
     *
     * @return размер сохранённого списка
     */
    public int storedSize() {
        return stored.size();
    }
}
