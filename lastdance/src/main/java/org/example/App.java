package org.example;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Stage;
import javafx.stage.FileChooser;
import javafx.scene.Cursor;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

public class App extends Application {

    private TableView<LanguageResult> resultsTable;
    private TextArea logArea;
    private ProgressBar progressBar;
    private Label statusLabel, realTimeResult;
    private TextField lemmaField, msdField;
    private ComboBox<String> languageCombo;
    private BarChart<String, Number> accuracyChart;
    private final Map<String, LanguageModel> languageModels = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newWorkStealingPool();
    private final MorphologyEngine engine = new MorphologyEngine();

    @Override
    public void start(Stage primaryStage) {
        primaryStage.setTitle("Morphological Inflection Engine - Uralic Languages");
        primaryStage.setMaximized(true);

        // Панель управления
        Button processAllBtn = createStyledButton("Обработать все языки", "-fx-background-color: #4CAF50;");
        processAllBtn.setOnAction(e -> processAllLanguages());

        Button testSingleBtn = createStyledButton("Протестировать словоформу", "-fx-background-color: #2196F3;");
        testSingleBtn.setOnAction(e -> generateWordForm());

        Button exportBtn = createStyledButton("Экспорт результатов", "-fx-background-color: #9C27B0;");
        exportBtn.setOnAction(e -> exportResults());

        progressBar = new ProgressBar(0);
        progressBar.setPrefWidth(300);

        statusLabel = new Label("Готов к работе");
        statusLabel.setFont(Font.font(14));
        statusLabel.setStyle("-fx-font-weight: bold; -fx-text-fill: #388E3C;");

        HBox controlPane = new HBox(15, processAllBtn, testSingleBtn, exportBtn,
                new Separator(Orientation.VERTICAL), new Label("Статус:"), statusLabel);
        controlPane.setAlignment(Pos.CENTER);
        controlPane.setPadding(new Insets(12));
        controlPane.setBackground(new Background(new BackgroundFill(javafx.scene.paint.Color.web("#F8F9FA"), null, null)));
        controlPane.setBorder(new Border(new BorderStroke(javafx.scene.paint.Color.web("#E9ECEF"), BorderStrokeStyle.SOLID, CornerRadii.EMPTY, new BorderWidths(0, 0, 1, 0))));

        // Таблица результатов
        resultsTable = new TableView<>();
        resultsTable.setPlaceholder(new Label("Результаты появятся после обработки языков"));

        TableColumn<LanguageResult, String> langCol = new TableColumn<>("Язык");
        langCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().language));
        langCol.setPrefWidth(120);

        TableColumn<LanguageResult, String> familyCol = new TableColumn<>("Семейство");
        familyCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().family));
        familyCol.setPrefWidth(100);

        TableColumn<LanguageResult, Double> accCol = new TableColumn<>("Точность");
        accCol.setCellValueFactory(data ->
                new SimpleDoubleProperty(data.getValue().accuracy).asObject());
        accCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Double item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(String.format("%.4f", item));
                    setStyle(item > 0.9 ? "-fx-text-fill: #2E7D32; -fx-font-weight: bold;" :
                            item > 0.7 ? "-fx-text-fill: #388E3C;" :
                                    item > 0.5 ? "-fx-text-fill: #ED6C02;" : "-fx-text-fill: #D32F2F;");
                }
            }
        });
        accCol.setPrefWidth(100);

        TableColumn<LanguageResult, Integer> trainCol = new TableColumn<>("Обучающих");
        trainCol.setCellValueFactory(data ->
                new SimpleIntegerProperty(data.getValue().trainCount).asObject());
        trainCol.setPrefWidth(100);

        TableColumn<LanguageResult, Integer> testCol = new TableColumn<>("Тестовых");
        testCol.setCellValueFactory(data ->
                new SimpleIntegerProperty(data.getValue().testCount).asObject());
        testCol.setPrefWidth(100);

        TableColumn<LanguageResult, String> typeCol = new TableColumn<>("Тип языка");
        typeCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().languageType));
        typeCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(item);
                if ("префиксальный".equals(item)) setStyle("-fx-text-fill: #1976D2; -fx-font-weight: bold;");
                else if ("суффиксальный".equals(item)) setStyle("-fx-text-fill: #388E3C; -fx-font-weight: bold;");
                else setStyle("-fx-text-fill: #ED6C02;");
            }
        });
        typeCol.setPrefWidth(150);

        resultsTable.getColumns().addAll(langCol, accCol, trainCol, testCol, typeCol);
        resultsTable.setPrefHeight(300);

        // График точности
        CategoryAxis xAxis = new CategoryAxis();
        NumberAxis yAxis = new NumberAxis(0, 1, 0.1);
        yAxis.setLabel("Точность");
        accuracyChart = new BarChart<>(xAxis, yAxis);
        accuracyChart.setTitle("Точность по языкам");
        accuracyChart.setLegendVisible(false);
        accuracyChart.setPrefHeight(300);

        // Интерактивный генератор
        lemmaField = new TextField();
        lemmaField.setPromptText("Введите лемму (например: 'käsi')");
        msdField = new TextField();
        msdField.setPromptText("Введите морфопризнаки (например: 'N;NOM;SG')");
        languageCombo = new ComboBox<>();
        languageCombo.setPromptText("Выберите язык");
        realTimeResult = new Label("Результат появится здесь");
        realTimeResult.setStyle("-fx-font-weight: bold; -fx-font-size: 16px; -fx-text-fill: #1976D2;");

        Button generateBtn = createStyledButton("Сгенерировать", "-fx-background-color: #FF9800;");
        generateBtn.setOnAction(e -> generateWordForm());

        GridPane generatorPane = new GridPane();
        generatorPane.setHgap(10);
        generatorPane.setVgap(10);
        generatorPane.setPadding(new Insets(15));
        generatorPane.add(new Label("Лемма:"), 0, 0);
        generatorPane.add(lemmaField, 1, 0);
        generatorPane.add(new Label("Морфопризнаки:"), 0, 1);
        generatorPane.add(msdField, 1, 1);
        generatorPane.add(new Label("Язык:"), 0, 2);
        generatorPane.add(languageCombo, 1, 2);
        generatorPane.add(generateBtn, 0, 3, 2, 1);
        generatorPane.add(realTimeResult, 0, 4, 2, 1);
        generatorPane.setBackground(new Background(new BackgroundFill(javafx.scene.paint.Color.web("#E3F2FD"), new CornerRadii(5), null)));
        generatorPane.setBorder(new Border(new BorderStroke(javafx.scene.paint.Color.web("#BBDEFB"), BorderStrokeStyle.SOLID, new CornerRadii(5), BorderWidths.DEFAULT)));

        // Лог консоли
        logArea = new TextArea();
        logArea.setEditable(false);
        logArea.setPrefRowCount(8);
        logArea.setFont(Font.font("monospace"));

        // Размещение компонентов
        SplitPane splitPane = new SplitPane();
        VBox resultsBox = new VBox(15,
                new TitledPane("Результаты обработки языков", resultsTable),
                new TitledPane("График точности", accuracyChart)
        );
        resultsBox.setPadding(new Insets(10));

        VBox interactiveBox = new VBox(15,
                new TitledPane("Генератор словоформ", generatorPane),
                new TitledPane("Журнал операций", logArea)
        );
        interactiveBox.setPadding(new Insets(10));

        splitPane.getItems().addAll(resultsBox, interactiveBox);
        splitPane.setDividerPositions(0.6);

        BorderPane root = new BorderPane();
        root.setTop(controlPane);
        root.setCenter(splitPane);
        root.setBottom(progressBar);

        Scene scene = new Scene(root, 1200, 800);
        primaryStage.setScene(scene);
        primaryStage.show();

        // Загрузка списка языков
        loadAvailableLanguages();
        logArea.appendText("Приложение запущено. Выберите действие для начала работы.\n");
    }

    private Button createStyledButton(String text, String style) {
        Button btn = new Button(text);
        btn.setStyle(style + " -fx-text-fill: white; -fx-font-weight: bold; -fx-padding: 8px 15px;");
        btn.setCursor(Cursor.HAND);
        return btn;
    }

    private void loadAvailableLanguages() {
        executor.submit(() -> {
            try {
                // Получаем URL ресурсной директории
                URL resourceUrl = getClass().getResource("/language");
                if (resourceUrl == null) {
                    Platform.runLater(() -> {
                        logError("Не найдена директория resources/language");
                        statusLabel.setText("Ошибка: нет данных");
                        statusLabel.setStyle("-fx-text-fill: #D32F2F;");
                    });
                    return;
                }

                // Получаем список файлов
                Path resourcePath = Paths.get(resourceUrl.toURI());
                List<String> languages = Files.list(resourcePath)
                        .map(path -> path.getFileName().toString())
                        .filter(name -> name.endsWith(".trn") || name.endsWith(".dev"))
                        .map(name -> name.replaceFirst("\\.(trn|dev)$", ""))
                        .distinct()
                        .sorted()
                        .collect(Collectors.toList());

                Platform.runLater(() -> {
                    languageCombo.setItems(FXCollections.observableArrayList(languages));
                    log("Загружено " + languages.size() + " языков для обработки");
                });

            } catch (Exception e) {
                Platform.runLater(() -> {
                    logError("Ошибка загрузки списка языков: " + e.getMessage());
                    statusLabel.setText("Ошибка загрузки данных");
                    statusLabel.setStyle("-fx-text-fill: #D32F2F;");
                });
            }
        });
    }

    private void processAllLanguages() {
        statusLabel.setText("Начало обработки всех языков...");
        statusLabel.setStyle("-fx-text-fill: #1976D2;");
        progressBar.setProgress(0);
        logArea.clear();
        resultsTable.getItems().clear();

        executor.submit(() -> {
            try {
                List<String> languages = new ArrayList<>(languageCombo.getItems());
                List<Future<LanguageResult>> futures = new ArrayList<>();

                for (String lang : languages) {
                    futures.add(executor.submit(() -> processLanguage(lang)));
                }

                List<LanguageResult> results = new ArrayList<>();
                final int[] completed = {0}; // Эффективно финальная переменная для использования в лямбде

                for (Future<LanguageResult> future : futures) {
                    try {
                        LanguageResult result = future.get();
                        results.add(result);

                        // Обновление прогресса
                        completed[0]++;
                        double progress = (double) completed[0] / languages.size();
                        Platform.runLater(() -> {
                            progressBar.setProgress(progress);
                            statusLabel.setText(String.format("Обработано: %d/%d языков", completed[0], languages.size()));
                        });

                        log(String.format("[%s] Завершено: точность=%.4f, обучение=%d, тест=%d",
                                result.language, result.accuracy, result.trainCount, result.testCount));
                    } catch (Exception e) {
                        logError("Ошибка при обработке языка: " + e.getMessage());
                    }
                }

                // Финализация результатов
                results.sort(Comparator.comparingDouble(r -> -r.accuracy));
                Platform.runLater(() -> {
                    resultsTable.setItems(FXCollections.observableArrayList(results));
                    updateAccuracyChart(results);
                    showSummaryStats(results);
                    statusLabel.setText("Обработка завершена успешно!");
                    statusLabel.setStyle("-fx-text-fill: #2E7D32;");
                });

            } catch (Exception e) {
                Platform.runLater(() -> {
                    statusLabel.setText("Ошибка: " + e.getMessage());
                    statusLabel.setStyle("-fx-text-fill: #D32F2F;");
                });
                logError("Критическая ошибка: " + e.getMessage());
            }
        });
    }

    private LanguageResult processLanguage(String languageCode) throws Exception {
        log(String.format("Обработка языка: %s", languageCode));

        // Загрузка данных
        List<TrainingExample> trainData = loadTrainingData(languageCode);
        List<TestExample> testData = loadTestData(languageCode);

        if (trainData.isEmpty()) {
            throw new IllegalStateException("Нет обучающих данных для " + languageCode);
        }

        if (testData.isEmpty()) {
            throw new IllegalStateException("Нет тестовых данных для " + languageCode);
        }

        // Анализ типа языка
        String languageType = engine.analyzeLanguageType(trainData);
        log(String.format("[%s] Определен тип языка: %s", languageCode, languageType));

        // Обучение модели
        LanguageModel model = engine.trainModel(trainData, languageType);
        languageModels.put(languageCode, model);

        // Тестирование
        int correct = 0;
        for (TestExample example : testData) {
            String predicted = model.generate(example.lemma, example.msd);
            if (predicted.equals(example.correctForm)) {
                correct++;
            }
        }

        double accuracy = (double) correct / testData.size();
        return new LanguageResult(languageCode, "uralic", accuracy, trainData.size(), testData.size(), languageType);
    }

    private List<TrainingExample> loadTrainingData(String languageCode) throws IOException {
        return loadExamples(languageCode, ".trn");
    }

    private List<TestExample> loadTestData(String languageCode) throws IOException {
        return loadExamples(languageCode, ".dev");
    }

    private <T> List<T> loadExamples(String languageCode, String extension) throws IOException {
        List<T> examples = new ArrayList<>();
        String fileName = languageCode + extension;

        try (InputStream is = getClass().getResourceAsStream("/language/" + fileName);
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] parts = line.trim().split("\t");
                if (parts.length >= 3) {
                    if (extension.equals(".trn")) {
                        examples.add((T) new TrainingExample(parts[0], parts[1], parts[2]));
                    } else {
                        examples.add((T) new TestExample(parts[0], parts[1], parts[2]));
                    }
                }
            }
        }

        return examples;
    }

    private void generateWordForm() {
        String lemma = lemmaField.getText().trim();
        String msd = msdField.getText().trim();
        String language = languageCombo.getValue();

        if (lemma.isEmpty() || msd.isEmpty() || language == null) {
            realTimeResult.setText("Заполните все поля!");
            realTimeResult.setStyle("-fx-text-fill: #D32F2F;");
            return;
        }

        if (!languageModels.containsKey(language)) {
            realTimeResult.setText("Сначала обучите модель для этого языка!");
            realTimeResult.setStyle("-fx-text-fill: #ED6C02;");
            return;
        }

        executor.submit(() -> {
            LanguageModel model = languageModels.get(language);
            String result = model.generate(lemma, msd);

            Platform.runLater(() -> {
                realTimeResult.setText("→ " + result);
                realTimeResult.setStyle("-fx-text-fill: #2E7D32; -fx-font-weight: bold;");
                log(String.format("[%s] Сгенерировано: %s + %s → %s",
                        language, lemma, msd, result));
            });
        });
    }

    private void updateAccuracyChart(List<LanguageResult> results) {
        XYChart.Series<String, Number> series = new XYChart.Series<>();
        series.setName("Точность");

        // Ограничим до 10 языков для лучшей читаемости
        List<LanguageResult> topLanguages = results.stream()
                .sorted(Comparator.comparingDouble(r -> -r.accuracy))
                .limit(10)
                .collect(Collectors.toList());

        // Добавляем данные в серию
        for (LanguageResult result : topLanguages) {
            String displayLabel = result.language;
            if (displayLabel.length() > 8) {
                displayLabel = result.language.substring(0, 8) + "...";
            }
            XYChart.Data<String, Number> data = new XYChart.Data<>(displayLabel, result.accuracy);
            series.getData().add(data);

            // Цвет в зависимости от точности
            String color = result.accuracy > 0.9 ? "#2E7D32" :
                    result.accuracy > 0.7 ? "#388E3C" :
                            result.accuracy > 0.5 ? "#ED6C02" : "#D32F2F";

            data.nodeProperty().addListener((obs, oldNode, newNode) -> {
                if (newNode != null) {
                    Platform.runLater(() -> newNode.setStyle("-fx-bar-fill: " + color + ";"));
                }
            });
        }

        accuracyChart.getData().clear();
        accuracyChart.getData().add(series);

        // Настройка осей
        CategoryAxis xAxis = (CategoryAxis) accuracyChart.getXAxis();
        xAxis.setTickLabelRotation(45); // Поворот меток на 45 градусов
        xAxis.setLabel("Языки");
        xAxis.setPrefSize(100, 20); // Увеличиваем высоту для меток

        NumberAxis yAxis = (NumberAxis) accuracyChart.getYAxis();
        yAxis.setLabel("Точность");
    }

    private void showSummaryStats(List<LanguageResult> results) {
        double avgAccuracy = results.stream().mapToDouble(r -> r.accuracy).average().orElse(0);
        long totalTrain = results.stream().mapToLong(r -> r.trainCount).sum();
        long totalTest = results.stream().mapToLong(r -> r.testCount).sum();

        log("\n===== ИТОГОВАЯ СТАТИСТИКА =====");
        log(String.format("Всего языков: %d", results.size()));
        log(String.format("Средняя точность: %.4f", avgAccuracy));
        log(String.format("Всего обучающих примеров: %d", totalTrain));
        log(String.format("Всего тестовых примеров: %d", totalTest));

        // Топ-3 лучших языка
        List<LanguageResult> top3 = results.stream()
                .sorted(Comparator.comparingDouble(r -> -r.accuracy))
                .limit(3)
                .collect(Collectors.toList());

        log("\nТОП-3 лучших языка:");
        top3.forEach(r -> log(String.format("- %s: %.4f (%s)", r.language, r.accuracy, r.languageType)));

        // Топ-3 худших языка
        List<LanguageResult> bottom3 = results.stream()
                .sorted(Comparator.comparingDouble(r -> r.accuracy))
                .limit(3)
                .collect(Collectors.toList());

        log("\nТОП-3 худших языка:");
        bottom3.forEach(r -> log(String.format("- %s: %.4f (%s)", r.language, r.accuracy, r.languageType)));
    }

    private void log(String message) {
        Platform.runLater(() -> {
            logArea.appendText("[" + new java.util.Date() + "] " + message + "\n");
            logArea.setScrollTop(Double.MAX_VALUE);
        });
    }

    private void logError(String message) {
        Platform.runLater(() -> {
            logArea.appendText("[ERROR] " + message + "\n");
            logArea.setScrollTop(Double.MAX_VALUE);
            statusLabel.setText("Ошибка в логах");
            statusLabel.setStyle("-fx-text-fill: #D32F2F;");
        });
    }

    private void exportResults() {
        if (resultsTable.getItems().isEmpty()) {
            showAlert(Alert.AlertType.WARNING, "Нет данных", "Сначала выполните обработку языков");
            return;
        }

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Сохранить результаты");
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("CSV Files", "*.csv")
        );

        File file = fileChooser.showSaveDialog(resultsTable.getScene().getWindow());
        if (file != null) {
            try (PrintWriter writer = new PrintWriter(file, "UTF-8")) {
                writer.println("Язык,Семейство,Точность,Обучающих,Тестовых,Тип языка");
                for (LanguageResult result : resultsTable.getItems()) {
                    writer.printf("%s,%s,%.4f,%d,%d,%s%n",
                            result.language,
                            result.family,
                            result.accuracy,
                            result.trainCount,
                            result.testCount,
                            result.languageType
                    );
                }
                showAlert(Alert.AlertType.INFORMATION, "Успех", "Результаты сохранены в " + file.getName());
            } catch (Exception e) {
                showAlert(Alert.AlertType.ERROR, "Ошибка сохранения", e.getMessage());
            }
        }
    }

    private void showAlert(Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    // Внутренние классы для хранения данных
    public static class LanguageResult {
        String language;
        String family;
        double accuracy;
        int trainCount;
        int testCount;
        String languageType;

        LanguageResult(String language, String family, double accuracy, int trainCount, int testCount, String languageType) {
            this.language = language;
            this.family = family;
            this.accuracy = accuracy;
            this.trainCount = trainCount;
            this.testCount = testCount;
            this.languageType = languageType;
        }
    }

    public static class TrainingExample {
        String lemma;
        String inflectedForm;
        String msd;

        TrainingExample(String lemma, String inflectedForm, String msd) {
            this.lemma = lemma;
            this.inflectedForm = inflectedForm;
            this.msd = msd;
        }
    }

    public static class TestExample {
        String lemma;
        String correctForm;
        String msd;

        TestExample(String lemma, String correctForm, String msd) {
            this.lemma = lemma;
            this.correctForm = correctForm;
            this.msd = msd;
        }
    }

    public static class LanguageModel {
        private final String languageType;
        private final Map<String, List<Rule>> prefixRules = new HashMap<>();
        private final Map<String, List<Rule>> suffixRules = new HashMap<>();
        private final Map<String, Integer> ruleFrequencies = new HashMap<>();

        public LanguageModel(String languageType) {
            this.languageType = languageType;
        }

        public void addRule(String msd, String lemmaPart, String formPart, boolean isPrefix) {
            String ruleKey = lemmaPart + "->" + formPart;
            ruleFrequencies.merge(ruleKey, 1, Integer::sum);

            if (isPrefix) {
                prefixRules.computeIfAbsent(msd, k -> new ArrayList<>())
                        .add(new Rule(lemmaPart, formPart));
            } else {
                suffixRules.computeIfAbsent(msd, k -> new ArrayList<>())
                        .add(new Rule(lemmaPart, formPart));
            }
        }

        public String generate(String lemma, String msd) {
            String processedLemma = lemma;
            boolean isPrefixLang = "префиксальный".equals(languageType);

            if (isPrefixLang) {
                processedLemma = new StringBuilder(lemma).reverse().toString();
            }

            StringBuilder result = new StringBuilder(processedLemma);

            // Применение префиксных правил
            if (prefixRules.containsKey(msd) && !prefixRules.get(msd).isEmpty()) {
                Rule bestRule = getBestRule(prefixRules.get(msd));
                if (processedLemma.startsWith(bestRule.getLemmaPart())) {
                    result.replace(0, bestRule.getLemmaPart().length(), bestRule.getFormPart());
                }
            }

            // Применение суффиксных правил
            if (suffixRules.containsKey(msd) && !suffixRules.get(msd).isEmpty()) {
                Rule bestRule = getBestRule(suffixRules.get(msd));
                if (processedLemma.endsWith(bestRule.getLemmaPart())) {
                    int startIdx = processedLemma.length() - bestRule.getLemmaPart().length();
                    result.replace(startIdx, result.length(), bestRule.getFormPart());
                }
            }

            // Дополнительная проверка для префиксальных языков
            if (isPrefixLang && !result.toString().equals(processedLemma)) {
                result = new StringBuilder(result.toString().replaceAll("_", ""));
            }

            String finalResult = isPrefixLang ? result.reverse().toString() : result.toString();
            return finalResult.isEmpty() ? lemma : finalResult;
        }

        private Rule getBestRule(List<Rule> rules) {
            return rules.stream()
                    .max(Comparator.comparingDouble((Rule r) -> {
                        double frequency = ruleFrequencies.getOrDefault(r.getLemmaPart() + "->" + r.getFormPart(), 0);
                        double lengthFactor = r.getFormPart().length() * 0.1;
                        return frequency + lengthFactor;
                    }))
                    .orElse(rules.get(0));
        }

        public String getRuleSummary() {
            StringBuilder sb = new StringBuilder();
            sb.append("Префиксные правила: ").append(prefixRules.size()).append("\n");
            sb.append("Суффиксные правила: ").append(suffixRules.size()).append("\n\n");

            if (!prefixRules.isEmpty()) {
                sb.append("Примеры префиксных правил:\n");
                prefixRules.entrySet().stream()
                        .limit(3)
                        .forEach(entry -> {
                            sb.append("MSD: ").append(entry.getKey()).append("\n");
                            entry.getValue().stream().limit(2).forEach(rule ->
                                    sb.append("  ").append(rule.getLemmaPart()).append(" → ").append(rule.getFormPart()).append("\n"));
                        });
            }

            if (!suffixRules.isEmpty()) {
                sb.append("\nПримеры суффиксных правил:\n");
                suffixRules.entrySet().stream()
                        .limit(3)
                        .forEach(entry -> {
                            sb.append("MSD: ").append(entry.getKey()).append("\n");
                            entry.getValue().stream().limit(2).forEach(rule ->
                                    sb.append("  ").append(rule.getLemmaPart()).append(" → ").append(rule.getFormPart()).append("\n"));
                        });
            }

            return sb.toString();
        }

        public static class Rule {
            private String lemmaPart;
            private String formPart;

            Rule(String lemmaPart, String formPart) {
                this.lemmaPart = lemmaPart;
                this.formPart = formPart;
            }

            public String getLemmaPart() {
                return lemmaPart;
            }

            public String getFormPart() {
                return formPart;
            }
        }
    }

    public static class MorphologyEngine {
        // Добавляем кэш для выравниваний
        private final Map<String, Alignment> alignmentCache = new ConcurrentHashMap<>();

        public String analyzeLanguageType(List<TrainingExample> examples) {
            int prefixCount = 0;
            int suffixCount = 0;
            int total = 0;

            for (TrainingExample ex : examples.subList(0, Math.min(200, examples.size()))) {
                Alignment alignment = alignStrings(ex.lemma, ex.inflectedForm);

                // Подсчет префиксов
                int prefixLen = 0;
                while (prefixLen < alignment.alignedLemma.length() &&
                        (alignment.alignedLemma.charAt(prefixLen) == '_' || alignment.alignedForm.charAt(prefixLen) == '_')) {
                    prefixLen++;
                }

                // Подсчет суффиксов
                int suffixLen = 0;
                for (int i = alignment.alignedLemma.length() - 1; i >= 0; i--) {
                    if (alignment.alignedLemma.charAt(i) == '_' || alignment.alignedForm.charAt(i) == '_') {
                        suffixLen++;
                    } else {
                        break;
                    }
                }

                // Оценка типа языка
                if (prefixLen > 0 && prefixLen > suffixLen) {
                    prefixCount++;
                } else if (suffixLen > 0 && suffixLen > prefixLen) {
                    suffixCount++;
                }
                total++;
            }

            double prefixRatio = (double) prefixCount / total;
            double suffixRatio = (double) suffixCount / total;

            if (prefixRatio > 0.7) return "префиксальный";
            if (suffixRatio > 0.7) return "суффиксальный";
            return "смешанный";
        }

        public LanguageModel trainModel(List<TrainingExample> examples, String languageType) {
            LanguageModel model = new LanguageModel(languageType);

            for (TrainingExample ex : examples) {
                // Для префиксальных языков реверсим строки
                String lemma = "префиксальный".equals(languageType) ?
                        new StringBuilder(ex.lemma).reverse().toString() : ex.lemma;
                String form = "префиксальный".equals(languageType) ?
                        new StringBuilder(ex.inflectedForm).reverse().toString() : ex.inflectedForm;

                Alignment alignment = alignStrings(lemma, form);
                extractRules(model, alignment, ex.msd);
            }

            return model;
        }

        private void extractRules(LanguageModel model, Alignment alignment, String msd) {
            // Более точное определение границ стема
            int prefixEnd = 0;
            int suffixStart = alignment.alignedLemma.length() - 1;

            // Ищем максимальный общий префикс
            while (prefixEnd < alignment.alignedLemma.length() &&
                    alignment.alignedLemma.charAt(prefixEnd) == alignment.alignedForm.charAt(prefixEnd) &&
                    alignment.alignedLemma.charAt(prefixEnd) != '_') {
                prefixEnd++;
            }

            // Ищем максимальный общий суффикс
            while (suffixStart >= 0 &&
                    alignment.alignedLemma.charAt(suffixStart) == alignment.alignedForm.charAt(suffixStart) &&
                    alignment.alignedLemma.charAt(suffixStart) != '_') {
                suffixStart--;
            }

            // Извлечение префиксных правил
            String prefixLemma = alignment.alignedLemma.substring(0, prefixEnd).replace("_", "");
            String prefixForm = alignment.alignedForm.substring(0, prefixEnd).replace("_", "");

            if (prefixLemma.length() > 0 || prefixForm.length() > 0) {
                model.addRule(msd, prefixLemma, prefixForm, true);
            }

            // Извлечение суффиксных правил
            if (suffixStart < alignment.alignedLemma.length() - 1) {
                String suffixLemma = alignment.alignedLemma.substring(suffixStart + 1).replace("_", "");
                String suffixForm = alignment.alignedForm.substring(suffixStart + 1).replace("_", "");

                if (suffixLemma.length() > 0 || suffixForm.length() > 0) {
                    model.addRule(msd, suffixLemma, suffixForm, false);
                }
            }

            // Извлечение внутренних правил (чередования)
            if (prefixEnd <= suffixStart) {
                String stemLemma = alignment.alignedLemma.substring(prefixEnd, suffixStart + 1).replace("_", "");
                String stemForm = alignment.alignedForm.substring(prefixEnd, suffixStart + 1).replace("_", "");

                if (stemLemma.length() > 0 || stemForm.length() > 0) {
                    model.addRule(msd, stemLemma, stemForm, false);
                }
            }
        }

        public Alignment alignStrings(String s1, String s2) {
            String key = s1 + "|||" + s2;
            if (alignmentCache.containsKey(key)) {
                return alignmentCache.get(key);
            }

            Alignment alignment = calculateAlignment(s1, s2);
            alignmentCache.put(key, alignment);
            return alignment;
        }

        private Alignment calculateAlignment(String s1, String s2) {
            // Оптимизированная реализация выравнивания
            if (s1.isEmpty() || s2.isEmpty()) {
                return new Alignment("_".repeat(s2.length()), s2, "_".repeat(s1.length()), s1);
            }

            // Используем адаптивный подход: для коротких строк - полный Левенштейн,
            // для длинных - эвристический метод
            if (s1.length() + s2.length() < 30) {
                return levenshteinAlign(s1, s2);
            } else {
                return hammingAlign(s1, s2);
            }
        }

        private Alignment levenshteinAlign(String s, String t) {
            int n = s.length();
            int m = t.length();
            double[][] dp = new double[n + 1][m + 1]; // Используем double вместо int

            // Инициализация матрицы расстояний
            for (int i = 0; i <= n; i++) dp[i][0] = i;
            for (int j = 0; j <= m; j++) dp[0][j] = j;

            // Заполнение матрицы с весом для замен (как в Python-версии)
            for (int i = 1; i <= n; i++) {
                for (int j = 1; j <= m; j++) {
                    double cost = (s.charAt(i - 1) == t.charAt(j - 1)) ? 0 : 1.1; // Вес 1.1 для замен
                    dp[i][j] = Math.min(
                            Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                            dp[i - 1][j - 1] + cost
                    );
                }
            }

            // Восстановление выравнивания
            StringBuilder alignedS = new StringBuilder();
            StringBuilder alignedT = new StringBuilder();
            int i = n, j = m;

            while (i > 0 || j > 0) {
                if (i > 0 && j > 0 && dp[i][j] == dp[i - 1][j - 1] + ((s.charAt(i - 1) == t.charAt(j - 1)) ? 0 : 1.1)) {
                    alignedS.append(s.charAt(i - 1));
                    alignedT.append(t.charAt(j - 1));
                    i--;
                    j--;
                } else if (i > 0 && dp[i][j] == dp[i - 1][j] + 1) {
                    alignedS.append(s.charAt(i - 1));
                    alignedT.append('_');
                    i--;
                } else if (j > 0 && dp[i][j] == dp[i][j - 1] + 1) {
                    alignedS.append('_');
                    alignedT.append(t.charAt(j - 1));
                    j--;
                }
            }

            return new Alignment(
                    alignedS.reverse().toString(),
                    alignedT.reverse().toString(),
                    s,
                    t
            );
        }

        private Alignment hammingAlign(String s, String t) {
            // Упрощённое выравнивание для длинных строк
            int maxLen = Math.max(s.length(), t.length());
            StringBuilder sb1 = new StringBuilder(s);
            StringBuilder sb2 = new StringBuilder(t);

            while (sb1.length() < maxLen) sb1.append('_');
            while (sb2.length() < maxLen) sb2.append('_');

            return new Alignment(sb1.toString(), sb2.toString(), s, t);
        }

        private int countLeadingBlanks(String s) {
            int count = 0;
            for (char c : s.toCharArray()) {
                if (c == '_') count++;
                else break;
            }
            return count;
        }

        private int countTrailingBlanks(String s) {
            int count = 0;
            for (int i = s.length() - 1; i >= 0; i--) {
                if (s.charAt(i) == '_') count++;
                else break;
            }
            return count;
        }
    }

    public static class Alignment {
        String alignedLemma;
        String alignedForm;
        String originalLemma;
        String originalForm;

        Alignment(String alignedLemma, String alignedForm, String originalLemma, String originalForm) {
            this.alignedLemma = alignedLemma;
            this.alignedForm = alignedForm;
            this.originalLemma = originalLemma;
            this.originalForm = originalForm;
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}