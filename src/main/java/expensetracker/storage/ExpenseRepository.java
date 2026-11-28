package expensetracker.storage;

import expensetracker.model.Expense;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Хранилище трат. Позволяет заменить способ хранения (CSV-файл, база данных)
 * без изменения бизнес-логики.
 */
public interface ExpenseRepository {

    /**
     * Загружает все сохранённые траты.
     *
     * @return список трат (пустой, если данных ещё нет)
     */
    List<Expense> load();

    /**
     * Сообщает, сколько записей хранилища не удалось разобрать при последнем чтении.
     *
     * @return количество нераспознанных записей (по умолчанию 0)
     */
    default int skippedLineCount() {
        return 0;
    }

    /**
     * Сохраняет полный список трат вместо прежнего. Записи, которые хранилище не смогло разобрать,
     * реализация может сохранить без изменений (так делает {@link CsvExpenseRepository}).
     *
     * @param expenses список трат для сохранения
     */
    void save(List<Expense> expenses);

    /**
     * Меняет сохранённый список как одну неделимую операцию «прочитать — изменить — записать».
     * Реализация, которой пользуются несколько экземпляров программы, должна не давать другим
     * экземплярам вмешаться между чтением и записью.
     *
     * @param change функция, которая получает актуальный список и возвращает новый; если она
     *               возвращает тот же самый список, запись не выполняется
     * @return список, который хранится после операции
     */
    default List<Expense> update(UnaryOperator<List<Expense>> change) {
        List<Expense> current = new ArrayList<>(load());
        List<Expense> changed = change.apply(current);
        if (changed != current) {
            save(changed);
        }
        return changed;
    }
}
