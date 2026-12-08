package expensetracker.gui;

import expensetracker.AppConfig;
import expensetracker.exception.StorageException;
import expensetracker.exception.ValidationException;
import expensetracker.export.ExcelExporter;
import expensetracker.model.Category;
import expensetracker.model.CategoryStat;
import expensetracker.model.Expense;
import expensetracker.service.AmountParser;
import expensetracker.service.DateParser;
import expensetracker.service.ExpenseService;
import expensetracker.service.StatisticsCalculator;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import java.util.Comparator;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Графический интерфейс приложения на JavaFX.
 * <p>
 * В верхней части окна — форма добавления траты, ниже — фильтры по категории и дню,
 * таблица трат и таблица статистики по категориям. Кнопка «Экспорт в Excel» сохраняет
 * текущую выборку (то, что показано на экране). Работа с файлами выполняется в фоновом
 * потоке, поэтому окно не «зависает», пока файл данных занят другой копией программы.
 */
public class ExpenseApp extends Application {

    /** Журнал работы (log4j). */
    private static final Logger LOG = LogManager.getLogger(ExpenseApp.class);

    /** Экспорт в Excel. */
    private final ExcelExporter exporter = new ExcelExporter(AppConfig.dataFile());
    /** Данные таблицы трат. */
    private final ObservableList<Expense> expenseItems = FXCollections.observableArrayList();
    /** Данные таблицы статистики. */
    private final ObservableList<CategoryStat> statItems = FXCollections.observableArrayList();

    /** Поле выбора даты новой траты. */
    private final DatePicker datePicker = new DatePicker();
    /** Текст даты, который календарь не смог разобрать и стёр из поля при потере фокуса. */
    private String rejectedDateText;
    /** Признак того, что предупреждение о неверной дате в фильтре уже запланировано. */
    private boolean filterWarningPending;
    /** Список выбора категории новой траты. */
    private final ComboBox<Category> categoryBox = new ComboBox<>();
    /** Поле ввода суммы. */
    private final TextField amountField = new TextField();
    /** Фильтр по категории. */
    private final ComboBox<Category> filterCategoryBox = new ComboBox<>();
    /** Фильтр по дню. */
    private final DatePicker filterDatePicker = new DatePicker();
    /** Таблица трат. */
    private final TableView<Expense> expenseTable = new TableView<>(expenseItems);
    /** Таблица статистики по категориям. */
    private final TableView<CategoryStat> statTable = new TableView<>(statItems);
    /** Строка с итоговыми суммами. */
    private final Label totalLabel = new Label();
    /** Строка состояния. */
    private final Label statusLabel = new Label("Готово к работе");

    /** Сервис учёта трат. */
    private ExpenseService service;
    /** Главное окно. */
    private Stage stage;
    /** Корневая панель окна (блокируется на время фоновой операции). */
    private BorderPane root;
    /** Траты, показанные сейчас на экране (с учётом фильтров). */
    private List<Expense> shownExpenses = List.of();
    /** Статистика, показанная сейчас на экране. */
    private List<CategoryStat> shownStats = List.of();
    /** Признак того, что идёт фоновая операция с файлом (окно нельзя закрыть). */
    private boolean busy;

    /** Признак того, что окно не удалось запустить (например, не прочитан файл данных). */
    private static volatile boolean startupFailed;

    /**
     * Сообщает, завершился ли запуск окна ошибкой (нужно для кода возврата программы).
     *
     * @return {@code true}, если файл данных не удалось прочитать или окно не удалось построить
     */
    public static boolean isStartupFailed() {
        return startupFailed;
    }

    /**
     * Создаёт объект приложения; окно строится позже, в методе {@link #start(Stage)}.
     */
    public ExpenseApp() {
        // намеренно пусто: JavaFX создаёт объект сам, а интерфейс собирается в start()
    }

    /**
     * Создаёт главное окно. Если файл данных не удалось прочитать или при построении окна
     * произошла ошибка, показывает сообщение и завершает работу, чтобы не перезаписать данные.
     *
     * @param primaryStage главное окно JavaFX
     */
    @Override
    public void start(Stage primaryStage) {
        this.stage = primaryStage;
        try {
            service = AppConfig.createService();
            configureControls();
            root = new BorderPane();
            root.setTop(buildForm());
            root.setCenter(buildCenter());
            root.setBottom(buildStatusBar());
            primaryStage.setTitle("Учёт личных трат");
            primaryStage.setScene(new Scene(root, 1080, 680));
            primaryStage.setOnCloseRequest(event -> {
                if (busy) {
                    // фоновая запись ещё идёт: закрытие окна оборвало бы её и трата была бы потеряна
                    event.consume();
                    showMessage(Alert.AlertType.WARNING,
                            "Идёт сохранение. Дождитесь его окончания, затем закройте окно.");
                }
            });
            primaryStage.show();
            refresh();
            reportSkippedLines();
        } catch (RuntimeException e) {
            LOG.error("Cannot start GUI", e);
            startupFailed = true;
            String reason = e instanceof StorageException
                    ? "Не удалось загрузить данные: "
                    : "Не удалось открыть окно: ";
            showMessage(Alert.AlertType.ERROR, reason + e.getMessage());
            Platform.exit();
        }
    }

    /**
     * Записывает в журнал сообщение о закрытии приложения.
     */
    @Override
    public void stop() {
        LOG.info("GUI closed");
    }

    /**
     * Сообщает в строке состояния, если в файле данных есть нераспознанные строки.
     */
    private void reportSkippedLines() {
        int skipped = service.skippedLineCount();
        if (skipped > 0) {
            String text = "Внимание: нераспознанных строк в файле данных: " + skipped + ". Они не учитываются "
                    + "в таблицах и не удаляются: при следующей записи файла они сохранятся без изменений.";
            setStatus(text);
            showMessage(Alert.AlertType.WARNING, text);
        }
    }

    /**
     * Настраивает поля ввода, фильтры и таблицы.
     */
    private void configureControls() {
        datePicker.setValue(LocalDate.now());
        configureCategoryBox(categoryBox, "Выберите категорию");
        configureCategoryBox(filterCategoryBox, "Все категории");
        datePicker.setConverter(dateConverter(true));
        filterDatePicker.setConverter(dateConverter(false));
        filterDatePicker.setPromptText("Все даты");
        amountField.setPromptText("Например, 350.50");
        amountField.setOnAction(event -> onAdd());
        filterCategoryBox.valueProperty().addListener((observable, oldValue, newValue) -> refresh());
        filterDatePicker.valueProperty().addListener((observable, oldValue, newValue) -> refresh());
        configureExpenseTable();
        configureStatTable();
    }

    /**
     * Заполняет список категорий и задаёт подсказку для пустого выбора.
     *
     * @param box    выпадающий список
     * @param prompt подсказка, показываемая, пока категория не выбрана
     */
    private void configureCategoryBox(ComboBox<Category> box, String prompt) {
        box.setItems(FXCollections.observableArrayList(Category.values()));
        box.setPromptText(prompt);
        box.setPrefWidth(230);
        box.setButtonCell(new ListCell<Category>() {
            /**
             * Показывает название категории или подсказку, если категория не выбрана.
             *
             * @param item  выбранная категория
             * @param empty {@code true}, если ячейка пуста
             */
            @Override
            protected void updateItem(Category item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? prompt : item.getTitle());
            }
        });
    }

    /**
     * Создаёт преобразователь даты в формат ДД.ММ.ГГГГ для календаря.
     *
     * @param formField {@code true} — поле даты новой траты (неразобранный текст запоминается и при
     *                  добавлении вызывает ошибку); {@code false} — фильтр (неразобранный текст
     *                  вызывает предупреждение и очищается)
     * @return преобразователь
     */
    private StringConverter<LocalDate> dateConverter(boolean formField) {
        return new StringConverter<LocalDate>() {
            /**
             * Преобразует дату в строку.
             *
             * @param date дата
             * @return строка ДД.ММ.ГГГГ или пустая строка
             */
            @Override
            public String toString(LocalDate date) {
                return date == null ? "" : DateParser.FORMAT.format(date);
            }

            /**
             * Преобразует строку в дату.
             *
             * @param text строка ДД.ММ.ГГГГ
             * @return дата или {@code null}, если строка пуста или неверна
             */
            @Override
            public LocalDate fromString(String text) {
                if (text == null || text.isBlank()) {
                    return null;
                }
                try {
                    LocalDate parsed = LocalDate.parse(text.strip(), DateParser.FORMAT);
                    if (formField) {
                        rejectedDateText = null;
                    }
                    return parsed;
                } catch (DateTimeParseException e) {
                    if (formField) {
                        rejectedDateText = text.strip();
                    } else {
                        warnAboutFilterDate(text.strip());
                    }
                    return null;
                }
            }
        };
    }

    /**
     * Предупреждает о неверной дате в фильтре и очищает поле, чтобы пользователь не думал,
     * что видит траты одного дня, когда показаны все.
     *
     * @param text неразобранный текст
     */
    private void warnAboutFilterDate(String text) {
        if (filterWarningPending) {
            return;
        }
        filterWarningPending = true;
        Platform.runLater(() -> {
            filterDatePicker.getEditor().clear();
            filterDatePicker.setValue(null);
            showMessage(Alert.AlertType.WARNING, "Неверная дата в фильтре «" + text
                    + "»: используйте существующую дату в формате ДД.ММ.ГГГГ. Показаны траты за все дни.");
            filterWarningPending = false;
        });
    }

    /**
     * Настраивает столбцы таблицы трат.
     */
    private void configureExpenseTable() {
        TableColumn<Expense, String> dateColumn = new TableColumn<>("Дата");
        dateColumn.setCellValueFactory(cell -> new SimpleStringProperty(
                DateParser.FORMAT.format(cell.getValue().date())));
        dateColumn.setComparator(Comparator.comparing(DateParser::parse));
        dateColumn.setPrefWidth(110);

        TableColumn<Expense, String> categoryColumn = new TableColumn<>("Категория");
        categoryColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().category().getTitle()));
        categoryColumn.setPrefWidth(230);

        TableColumn<Expense, BigDecimal> amountColumn = new TableColumn<>("Сумма, руб.");
        amountColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().amount()));
        amountColumn.setStyle("-fx-alignment: CENTER-RIGHT;");
        amountColumn.setPrefWidth(120);

        expenseTable.getColumns().add(dateColumn);
        expenseTable.getColumns().add(categoryColumn);
        expenseTable.getColumns().add(amountColumn);
        expenseTable.setPlaceholder(new Label("Трат нет"));
    }

    /**
     * Настраивает столбцы таблицы статистики.
     */
    private void configureStatTable() {
        TableColumn<CategoryStat, String> categoryColumn = new TableColumn<>("Категория");
        categoryColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().category().getTitle()));
        categoryColumn.setPrefWidth(210);

        TableColumn<CategoryStat, BigDecimal> totalColumn = new TableColumn<>("Сумма, руб.");
        totalColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().total()));
        totalColumn.setStyle("-fx-alignment: CENTER-RIGHT;");
        totalColumn.setPrefWidth(110);

        TableColumn<CategoryStat, BigDecimal> percentColumn = new TableColumn<>("Доля, %");
        percentColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().percent()));
        percentColumn.setStyle("-fx-alignment: CENTER-RIGHT;");
        percentColumn.setPrefWidth(80);

        TableColumn<CategoryStat, Long> countColumn = new TableColumn<>("Трат");
        countColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().count()));
        countColumn.setStyle("-fx-alignment: CENTER;");
        countColumn.setPrefWidth(60);

        statTable.getColumns().add(categoryColumn);
        statTable.getColumns().add(totalColumn);
        statTable.getColumns().add(percentColumn);
        statTable.getColumns().add(countColumn);
        statTable.setPlaceholder(new Label("Статистики пока нет"));
    }

    /**
     * Собирает верхнюю панель с формой добавления траты.
     *
     * @return панель формы
     */
    private HBox buildForm() {
        Button addButton = new Button("Добавить трату");
        addButton.setOnAction(event -> onAdd());
        Button deleteButton = new Button("Удалить выбранную");
        deleteButton.setOnAction(event -> onDelete());
        HBox box = new HBox(10, new Label("Дата:"), datePicker, new Label("Категория:"), categoryBox,
                new Label("Сумма, руб.:"), amountField, addButton, deleteButton);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(12));
        return box;
    }

    /**
     * Собирает центральную часть окна: фильтры, таблица трат и статистика.
     *
     * @return центральная панель
     */
    private VBox buildCenter() {
        Button resetButton = new Button("Сбросить фильтры");
        resetButton.setOnAction(event -> onResetFilters());
        Button exportButton = new Button("Экспорт в Excel");
        exportButton.setOnAction(event -> onExport());
        Button reload = new Button("Обновить");
        reload.setOnAction(event -> refresh());
        HBox filters = new HBox(10, new Label("Показать:"), filterCategoryBox, filterDatePicker,
                resetButton, reload, exportButton);
        filters.setAlignment(Pos.CENTER_LEFT);

        VBox statsBox = new VBox(8, new Label("Статистика по категориям"), statTable, totalLabel);
        VBox.setVgrow(statTable, Priority.ALWAYS);
        SplitPane split = new SplitPane(expenseTable, statsBox);
        split.setDividerPositions(0.5);

        VBox center = new VBox(10, filters, split);
        VBox.setVgrow(split, Priority.ALWAYS);
        center.setPadding(new Insets(0, 12, 0, 12));
        return center;
    }

    /**
     * Собирает нижнюю строку состояния.
     *
     * @return панель со строкой состояния
     */
    private HBox buildStatusBar() {
        HBox bar = new HBox(statusLabel);
        bar.setPadding(new Insets(8, 12, 8, 12));
        return bar;
    }

    /**
     * Обрабатывает нажатие «Добавить трату»: проверяет ввод и добавляет трату в фоновом потоке.
     */
    private void onAdd() {
        BigDecimal amount;
        LocalDate date;
        Category category = categoryBox.getValue();
        try {
            amount = AmountParser.parse(amountField.getText());
            date = readDate();
        } catch (ValidationException e) {
            showMessage(Alert.AlertType.ERROR, e.getMessage());
            return;
        }
        runInBackground("Сохранение траты…", () -> service.addExpense(date, category, amount), expense -> {
            amountField.clear();
            refresh();
            setStatus("Трата добавлена: " + expense.category().getTitle() + ", "
                    + expense.amount().toPlainString() + " руб.");
        });
    }

    /**
     * Читает дату из поля ввода календаря. Пустое поле означает «сегодня», а неверный текст
     * (например, 31.02.2026) не заменяется молча сегодняшней датой, а вызывает ошибку.
     *
     * @return дата из поля или {@code null}, если поле пустое
     * @throws ValidationException если в поле записана неверная дата (в том числе стёртая календарём)
     */
    private LocalDate readDate() {
        String text = datePicker.getEditor().getText();
        if ((text == null || text.isBlank()) && rejectedDateText != null) {
            // Календарь стёр неверный текст при потере фокуса: возвращаем его в поле и сообщаем об ошибке
            text = rejectedDateText;
            datePicker.getEditor().setText(text);
        }
        rejectedDateText = null;
        return DateParser.parse(text);
    }

    /**
     * Обрабатывает нажатие «Удалить выбранную»: после подтверждения удаляет выделенную в таблице трату.
     */
    private void onDelete() {
        Expense selected = expenseTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showMessage(Alert.AlertType.WARNING, "Выберите трату в таблице, которую нужно удалить");
            return;
        }
        if (!confirmDelete(selected)) {
            return;
        }
        runInBackground("Удаление траты…", () -> service.removeExpense(selected), removed -> {
            refresh();
            if (removed) {
                setStatus("Трата удалена");
            } else {
                showMessage(Alert.AlertType.WARNING,
                        "Эта трата уже удалена другой копией программы. Список обновлён.");
            }
        });
    }

    /**
     * Спрашивает подтверждение удаления.
     *
     * @param expense трата, которую собираются удалить
     * @return {@code true}, если пользователь нажал «Удалить»
     */
    private boolean confirmDelete(Expense expense) {
        ButtonType delete = new ButtonType("Удалить", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Отмена", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Удалить трату: "
                + DateParser.FORMAT.format(expense.date()) + ", " + expense.category().getTitle() + ", "
                + expense.amount().toPlainString() + " руб.?", delete, cancel);
        alert.setTitle("Подтверждение");
        alert.setHeaderText(null);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        // OK_DONE делает «Удалить» кнопкой по умолчанию; две такие кнопки — и Enter может удалить запись
        ((Button) alert.getDialogPane().lookupButton(delete)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(cancel)).setDefaultButton(true);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == delete;
    }

    /**
     * Обрабатывает нажатие «Сбросить фильтры».
     */
    private void onResetFilters() {
        filterCategoryBox.setValue(null);
        filterDatePicker.setValue(null);
        filterDatePicker.getEditor().clear();
        refresh();
    }

    /**
     * Обрабатывает нажатие «Экспорт в Excel»: сохраняет текущую выборку в выбранный файл.
     * О перезаписи существующего файла спрашивает системное окно сохранения.
     */
    private void onExport() {
        if (!refresh()) {
            return;
        }
        if (shownExpenses.isEmpty()) {
            showMessage(Alert.AlertType.ERROR, "Нет трат для экспорта");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Сохранить Excel-файл");
        chooser.setInitialFileName("expenses.xlsx");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel (*.xlsx)", "*.xlsx"));
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        Path chosen = file.toPath().toAbsolutePath().normalize();
        Path target;
        try {
            target = exporter.prepareTarget(chosen);
        } catch (ValidationException e) {
            showMessage(Alert.AlertType.ERROR, e.getMessage());
            return;
        }
        // Окно сохранения спрашивало о перезаписи файла chosen; если программа добавила .xlsx,
        // файл получился другим, и о его перезаписи нужно спросить отдельно.
        if (!target.equals(chosen) && Files.exists(target) && !confirmOverwrite(target)) {
            return;
        }
        Category category = filterCategoryBox.getValue();
        LocalDate day = filterDatePicker.getValue();
        runInBackground("Сохранение файла Excel…", () -> {
            ExpenseService.Snapshot snapshot = service.snapshot();
            return exporter.export(snapshot.filter(category, day), snapshot.statistics(day, category), target);
        }, saved -> {
            setStatus("Файл сохранён: " + saved);
            showMessage(Alert.AlertType.INFORMATION, "Файл сохранён:\n" + saved);
        });
    }

    /**
     * Спрашивает, можно ли перезаписать существующий файл экспорта.
     *
     * @param target файл, который будет перезаписан
     * @return {@code true}, если пользователь согласился
     */
    private boolean confirmOverwrite(Path target) {
        ButtonType replace = new ButtonType("Перезаписать", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Отмена", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Файл " + target + " уже существует. Перезаписать?",
                replace, cancel);
        alert.setTitle("Подтверждение");
        alert.setHeaderText(null);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        ((Button) alert.getDialogPane().lookupButton(replace)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(cancel)).setDefaultButton(true);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == replace;
    }

    /**
     * Выполняет операцию с файлами в фоновом потоке. На это время окно блокируется и показывается
     * курсор ожидания; результат и ошибки обрабатываются в потоке JavaFX.
     *
     * @param busyText  текст строки состояния во время операции
     * @param work      операция
     * @param onSuccess действие с результатом при успехе
     * @param <T>       тип результата
     */
    private <T> void runInBackground(String busyText, Supplier<T> work, Consumer<T> onSuccess) {
        Task<T> task = new Task<>() {
            /**
             * Выполняет операцию.
             *
             * @return результат операции
             */
            @Override
            protected T call() {
                return work.get();
            }
        };
        setBusy(true, busyText);
        task.setOnSucceeded(event -> {
            setBusy(false, null);
            onSuccess.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            setBusy(false, null);
            handleFailure(task.getException());
        });
        // Поток не фоновый (daemon = false): если JavaFX всё же завершится, JVM дождётся окончания записи
        Thread thread = new Thread(task, "expense-file-io");
        thread.start();
    }

    /**
     * Блокирует или разблокирует окно на время фоновой операции.
     *
     * @param busy   {@code true} — операция началась
     * @param status текст строки состояния (или {@code null}, чтобы не менять)
     */
    private void setBusy(boolean busy, String status) {
        this.busy = busy;
        root.setDisable(busy);
        root.setCursor(busy ? Cursor.WAIT : Cursor.DEFAULT);
        if (status != null) {
            setStatus(status);
        }
    }

    /**
     * Показывает пользователю ошибку фоновой операции и обновляет таблицы.
     *
     * @param error исключение
     */
    private void handleFailure(Throwable error) {
        if (error instanceof ValidationException || error instanceof StorageException) {
            setStatus("Операция не выполнена");
            showMessage(Alert.AlertType.ERROR, error.getMessage());
        } else {
            LOG.error("Unexpected error in GUI", error);
            setStatus("Непредвиденная ошибка");
            showMessage(Alert.AlertType.ERROR, "Непредвиденная ошибка: " + error);
        }
    }

    /**
     * Перечитывает данные с учётом фильтров и обновляет таблицы и итоговую строку.
     * @return true, если получен свежий снимок
     */
    private boolean refresh() {
        ExpenseService.Snapshot snapshot;
        try {
            snapshot = service.snapshot();
        } catch (StorageException e) {
            setStatus("Не удалось обновить таблицы");
            showMessage(Alert.AlertType.ERROR, e.getMessage());
            return false;
        }
        Category category = filterCategoryBox.getValue();
        LocalDate day = filterDatePicker.getValue();
        shownExpenses = snapshot.filter(category, day);
        shownStats = snapshot.statistics(day, category);
        expenseItems.setAll(shownExpenses);
        statItems.setAll(shownStats);
        totalLabel.setText("Итого по выбранным: " + StatisticsCalculator.total(shownExpenses).toPlainString()
                + " руб.   Всего потрачено: " + snapshot.total().toPlainString() + " руб.");
        return true;
    }

    /**
     * Показывает сообщение в строке состояния.
     *
     * @param message текст сообщения
     */
    private void setStatus(String message) {
        statusLabel.setText(message);
    }

    /**
     * Показывает диалог с сообщением и русским заголовком окна.
     *
     * @param type    тип диалога (ошибка, предупреждение, информация)
     * @param message текст сообщения
     */
    private void showMessage(Alert.AlertType type, String message) {
        Alert alert = new Alert(type, message, ButtonType.OK);
        alert.setTitle(switch (type) {
            case ERROR -> "Ошибка";
            case WARNING -> "Предупреждение";
            case CONFIRMATION -> "Подтверждение";
            default -> "Сообщение";
        });
        alert.setHeaderText(null);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        alert.showAndWait();
    }
}
