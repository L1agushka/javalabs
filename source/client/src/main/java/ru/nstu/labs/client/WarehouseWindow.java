package ru.nstu.labs.client;

import java.io.File;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import ru.nstu.labs.client.dialog.BatchEditDialog;
import ru.nstu.labs.client.view.HashTableCanvas;
import ru.nstu.labs.core.api.BatchDto;
import ru.nstu.labs.core.api.BatchDto.Kind;
import ru.nstu.labs.core.api.WarehouseApi;
import ru.nstu.labs.core.api.WarehouseApi.Probe;
import ru.nstu.labs.core.api.WarehouseApi.Snapshot;
import ru.nstu.labs.core.model.Batch;
import ru.nstu.labs.core.structure.OpenAddressingHashTable.BucketSnapshot;

public final class WarehouseWindow implements AutoCloseable {
  private record View(Snapshot snapshot, List<BatchDto> rows, Probe probe, String status) {}

  private final WarehouseApi api;
  private final String title;
  private final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().daemon().name("warehouse-io").factory());
  private final TableView<BatchDto> table = new TableView<>();
  private final HashTableCanvas canvas = new HashTableCanvas();
  private final TextField sku = new TextField();
  private final TextField name = new TextField();
  private final Label status = new Label("Подключение к складу…");
  private final Label cellDetails = new Label("Выберите ячейку для просмотра");
  private final VBox menus = new VBox(8);
  private Stage stage;
  private boolean busy;
  private long requestedRevision = -1;
  private long renderedRevision = -1;
  private boolean closed;

  public WarehouseWindow(WarehouseApi api, String title) {
    this.api = api;
    this.title = title;
  }

  public void show(Stage stage) {
    this.stage = stage;
    stage.setTitle("Склад партий · " + title);
    status.setStyle("-fx-text-fill: #f0e6dc;");
    cellDetails.setStyle("-fx-text-fill: #bcb1a6;");
    configureTable();
    sku.setPromptText("Артикул");
    name.setPromptText("Часть названия");
    Button update = button("Изменить", this::editSelected);
    Button delete = button("Удалить", this::deleteSelected);
    update.setDisable(true);
    delete.setDisable(true);
    table
        .getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (observable, previous, current) -> {
              update.setDisable(current == null || current.type() == Kind.ARCHIVED);
              delete.setDisable(current == null);
            });
    menus
        .getChildren()
        .setAll(
            new HBox(
                8,
                button("Добавить", () -> edit(null)),
                update,
                delete,
                button("Сгенерировать", this::generate),
                button("Импорт", this::importFile),
                button("Экспорт", this::exportFile),
                button("Обновить", this::refresh)),
            new HBox(
                8,
                sku,
                name,
                button("Фильтр", this::refresh),
                button("Искать с пробами", this::probe)));
    sku.setOnAction(event -> probe());
    name.setOnAction(event -> refresh());

    ScrollPane scroll = new ScrollPane(canvas);
    scroll.setFitToWidth(true);
    scroll
        .viewportBoundsProperty()
        .addListener(
            (observable, previous, bounds) -> {
              canvas.setWidth(Math.max(320, bounds.getWidth()));
              canvas.renderInstant();
            });
    canvas.setOnScrollRequested(scroll::setVvalue);
    canvas.setOnCellSelected(
        bucket ->
            cellDetails.setText(
                "Ячейка "
                    + bucket.index()
                    + " · "
                    + bucket.state()
                    + (bucket.key() == null ? "" : " · " + bucket.key())));
    VBox layout = new VBox(8, scroll, cellDetails);
    VBox.setVgrow(scroll, Priority.ALWAYS);

    SplitPane content = new SplitPane(table, layout);
    content.setDividerPositions(0.60);
    BorderPane root = new BorderPane(content, menus, null, status, null);
    root.setPadding(new Insets(14));
    BorderPane.setMargin(content, new Insets(12, 0, 12, 0));
    Scene scene = new Scene(root, 1180, 690);
    scene.getStylesheets().add(WarehouseWindow.class.getResource("style.css").toExternalForm());
    stage.setScene(scene);
    stage.show();
    refresh();
  }

  public void warehouseChanged(long revision) {
    if (closed) return;
    requestedRevision = Math.max(requestedRevision, revision);
    refreshIfPending();
  }

  private void configureTable() {
    table
        .getColumns()
        .setAll(
            List.of(
                column("Артикул", BatchDto::sku, 76),
                column("Название", BatchDto::name, 186),
                column("Кол-во", BatchDto::quantity, 62),
                column("Ячейка", BatchDto::cell, 70),
                column("Завоз", BatchDto::deliveryDate, 94),
                column(
                    "Тип",
                    batch ->
                        switch (batch.type()) {
                          case BATCH -> "Обычная";
                          case IMPORTED -> "Импорт";
                          case ARCHIVED -> "Архив";
                        },
                    76),
                column("Страна", BatchDto::country, 83),
                column("Тамож. код", BatchDto::customsCode, 100),
                column("Заметка", BatchDto::note, 130),
                column("Обновлена", BatchDto::lastUpdated, 94)));
    table.setPlaceholder(new Label("Нет партий"));
  }

  private static <T> TableColumn<BatchDto, T> column(
      String title, Function<BatchDto, T> value, int width) {
    TableColumn<BatchDto, T> column = new TableColumn<>(title);
    column.setPrefWidth(width);
    column.setCellValueFactory(item -> new ReadOnlyObjectWrapper<>(value.apply(item.getValue())));
    return column;
  }

  private static Button button(String label, Runnable action) {
    Button button = new Button(label);
    button.setOnAction(event -> action.run());
    return button;
  }

  private Map<String, String> filters() {
    Map<String, String> filters = new HashMap<>();
    if (!sku.getText().isBlank()) filters.put("sku", sku.getText().strip());
    if (!name.getText().isBlank()) filters.put("name", name.getText().strip());
    return filters;
  }

  private void refresh() {
    Map<String, String> filters = filters();
    submit(() -> readView(filters, null, "Данные актуальны"), this::render);
  }

  private View readView(Map<String, String> filters, Probe probe, String message)
      throws java.io.IOException {
    Snapshot snapshot = api.snapshot();
    List<BatchDto> rows =
        filters.isEmpty()
            ? snapshot.buckets().stream()
                .filter(bucket -> bucket.batch() != null)
                .map(WarehouseApi.Bucket::batch)
                .sorted(Comparator.comparing(BatchDto::sku))
                .toList()
            : api.findAll(filters);
    return new View(snapshot, rows, probe, message);
  }

  private void render(View view) {
    BatchDto selected = table.getSelectionModel().getSelectedItem();
    table.getItems().setAll(view.rows());
    if (selected != null) {
      table.getItems().stream()
          .filter(row -> row.sku().equals(selected.sku()))
          .findFirst()
          .ifPresent(table.getSelectionModel()::select);
    }
    Snapshot snap = view.snapshot();
    renderedRevision = snap.revision();
    @SuppressWarnings("unchecked")
    BucketSnapshot<String, Batch>[] buckets = new BucketSnapshot[snap.capacity()];
    for (var bucket : snap.buckets()) {
      buckets[bucket.index()] =
          new BucketSnapshot<>(
              bucket.index(),
              bucket.state(),
              bucket.key(),
              bucket.batch() == null ? null : bucket.batch().toBatch());
    }
    Probe probe = view.probe();
    boolean showProbe = probe != null && probe.capacityAfter() == snap.capacity();
    canvas.render(
        buckets,
        showProbe ? probe.visitedIndices() : null,
        showProbe ? probe.probes() : 0,
        view.status());
    String resize =
        probe != null && probe.capacityBefore() != probe.capacityAfter()
            ? " · рехеш " + probe.capacityBefore() + " → " + probe.capacityAfter()
            : "";
    status.setText(
        view.status()
            + " · записей "
            + snap.size()
            + " / "
            + snap.capacity()
            + " · ревизия "
            + snap.revision()
            + (probe == null ? "" : " · проб " + probe.probes())
            + resize);
  }

  private void editSelected() {
    BatchDto selected = table.getSelectionModel().getSelectedItem();
    if (selected != null) {
      submit(() -> api.find(selected.sku()), this::edit);
    }
  }

  private void edit(BatchDto selected) {
    BatchEditDialog dialog = new BatchEditDialog(selected == null ? null : selected.toBatch());
    dialog.initOwner(stage);
    dialog
        .showAndWait()
        .ifPresent(
            batch -> {
              Map<String, String> filters = filters();
              BatchDto dto = BatchDto.from(batch);
              submit(
                  () -> {
                    Probe result =
                        selected == null ? api.create(dto) : api.update(selected.sku(), dto);
                    return readView(
                        filters, result, selected == null ? "Партия добавлена" : "Партия изменена");
                  },
                  this::render);
            });
  }

  private void deleteSelected() {
    BatchDto batch = table.getSelectionModel().getSelectedItem();
    if (batch == null || !confirm("Удалить партию " + batch.sku() + "?")) return;
    Map<String, String> filters = filters();
    submit(() -> readView(filters, api.delete(batch.sku()), "Партия удалена"), this::render);
  }

  private void generate() {
    TextInputDialog dialog = new TextInputDialog("30");
    dialog.initOwner(stage);
    dialog.setTitle("Генерация партий");
    dialog.setHeaderText("Новые партии добавятся в склад");
    dialog.setContentText("Количество:");
    dialog
        .showAndWait()
        .ifPresent(
            input -> {
              int count;
              try {
                count = Integer.parseInt(input.strip());
                if (count < 1 || count > WarehouseApi.MAX_GENERATED_BATCHES) {
                  throw new NumberFormatException();
                }
              } catch (NumberFormatException error) {
                status.setText("Введите целое число от 1 до " + WarehouseApi.MAX_GENERATED_BATCHES);
                return;
              }
              Map<String, String> filters = filters();
              submit(
                  () -> readView(filters, null, "Сгенерировано партий: " + api.generate(count)),
                  this::render);
            });
  }

  private void probe() {
    String key = sku.getText().strip();
    if (key.isEmpty()) {
      status.setText("Введите артикул для поиска");
      sku.requestFocus();
      return;
    }
    Map<String, String> filters = filters();
    submit(
        () -> {
          Probe result = api.lookup(key);
          return readView(
              filters, result, result.found() ? "Найдена партия " + key : "Партия не найдена");
        },
        this::render);
  }

  private void importFile() {
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Импорт партий");
    chooser
        .getExtensionFilters()
        .add(new FileChooser.ExtensionFilter("Файлы склада", "*.json", "*.bin", "*.csv"));
    File file = chooser.showOpenDialog(stage);
    if (file == null || !confirm("Импорт заменит текущий список партий. Продолжить?")) return;
    String extension =
        file.getName()
            .substring(file.getName().lastIndexOf('.') + 1)
            .toLowerCase(java.util.Locale.ROOT);
    Map<String, String> filters = filters();
    submit(
        () -> {
          if (Files.size(file.toPath()) > 10_000_000)
            throw new IllegalArgumentException("Файл превышает 10 МБ");
          api.importData(extension, Files.readAllBytes(file.toPath()));
          return readView(filters, null, "Файл загружен");
        },
        this::render);
  }

  private void exportFile() {
    ChoiceDialog<Integer> versions = new ChoiceDialog<>(3, 3, 2, 1);
    versions.initOwner(stage);
    versions.setHeaderText("Версия файла экспорта");
    Integer version = versions.showAndWait().orElse(null);
    if (version == null) return;
    if (version < 3
        && !confirm(
            version == 1
                ? "В версии 1 теряются заметка и дата изменения. Продолжить?"
                : "В версии 2 теряется дата изменения. Продолжить?")) return;
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Экспорт партий");
    chooser.setInitialFileName("warehouse");
    chooser
        .getExtensionFilters()
        .addAll(
            new FileChooser.ExtensionFilter("JSON", "*.json"),
            new FileChooser.ExtensionFilter("Бинарный файл", "*.bin"));
    File file = chooser.showSaveDialog(stage);
    if (file == null) return;
    String format = chooser.getSelectedExtensionFilter().getExtensions().getFirst().substring(2);
    submit(
        () -> Files.write(file.toPath(), api.exportData(format, version)),
        path -> status.setText("Сохранён файл " + path.getFileName()));
  }

  private boolean confirm(String message) {
    Alert dialog =
        new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
    dialog.initOwner(stage);
    return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
  }

  private <T> void submit(Callable<T> operation, Consumer<T> success) {
    if (closed || busy) return;
    busy = true;
    menus.setDisable(true);
    status.setStyle("-fx-text-fill: #f0e6dc;");
    status.setText("Выполняется операция…");
    Task<T> task =
        new Task<>() {
          @Override
          protected T call() throws Exception {
            return operation.call();
          }
        };
    task.setOnSucceeded(
        event -> {
          finish();
          success.accept(task.getValue());
          refreshIfPending();
        });
    task.setOnFailed(
        event -> {
          finish();
          String message = task.getException().getMessage();
          status.setStyle("-fx-text-fill: #ffb483;");
          status.setText(message == null ? "Ошибка чтения или записи" : message);
          refreshIfPending();
        });
    worker.submit(task);
  }

  private void finish() {
    busy = false;
    menus.setDisable(false);
  }

  private void refreshIfPending() {
    if (requestedRevision > renderedRevision && !busy) {
      requestedRevision = -1;
      refresh();
    }
  }

  @Override
  public void close() {
    closed = true;
    worker.shutdownNow();
  }
}
