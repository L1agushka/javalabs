package ru.nstu.labs.server;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import ru.nstu.labs.core.api.BatchDto;
import ru.nstu.labs.core.api.BatchDto.Kind;
import ru.nstu.labs.core.api.WarehouseApi;
import ru.nstu.labs.core.csv.CsvBatchRepository;
import ru.nstu.labs.core.model.ArchivedBatch;
import ru.nstu.labs.core.model.Batch;
import ru.nstu.labs.core.model.Editable;
import ru.nstu.labs.core.serialization.BinaryBatchSerializer;
import ru.nstu.labs.core.serialization.JsonBatchSerializer;
import ru.nstu.labs.core.serialization.Serializer;
import ru.nstu.labs.core.serialization.StorageData;
import ru.nstu.labs.core.structure.BatchGenerator;
import ru.nstu.labs.core.structure.BatchStorage;
import ru.nstu.labs.core.structure.HashTableBatchStorage;
import ru.nstu.labs.core.structure.TableResult;

@Service
public class WarehouseService implements WarehouseApi {
  public record Changed(long revision) {}

  private static final Set<String> FILTERS =
      Set.of(
          "sku",
          "name",
          "quantity",
          "cell",
          "deliveryDate",
          "type",
          "country",
          "customsCode",
          "note",
          "lastUpdated");

  private final ApplicationEventPublisher events;
  private BatchStorage storage;
  private long revision;
  private long nextGeneratedSku = 1;

  WarehouseService(BatchStorage storage, ApplicationEventPublisher events) {
    this.storage = storage;
    this.events = events;
  }

  @Override
  public synchronized List<BatchDto> findAll(Map<String, String> filters) {
    for (String field : filters.keySet()) {
      if (!FILTERS.contains(field))
        throw new IllegalArgumentException("Неизвестный фильтр: " + field);
    }
    return Arrays.stream(storage.toArray())
        .map(BatchDto::from)
        .filter(batch -> filters.entrySet().stream().allMatch(filter -> matches(batch, filter)))
        .sorted(Comparator.comparing(BatchDto::sku))
        .toList();
  }

  private static boolean matches(BatchDto batch, Map.Entry<String, String> filter) {
    Object value =
        switch (filter.getKey()) {
          case "sku" -> batch.sku();
          case "name" -> batch.name();
          case "quantity" -> batch.quantity();
          case "cell" -> batch.cell();
          case "deliveryDate" -> batch.deliveryDate();
          case "type" -> batch.type();
          case "country" -> batch.country();
          case "customsCode" -> batch.customsCode();
          case "note" -> batch.note();
          case "lastUpdated" -> batch.lastUpdated();
          default -> throw new IllegalArgumentException("Неизвестный фильтр");
        };
    String query = filter.getValue();
    if (query.isBlank()) return true;
    if (value == null) return false;
    String text = value.toString();
    return switch (filter.getKey()) {
      case "name", "note" -> text.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
      default -> text.equalsIgnoreCase(query);
    };
  }

  @Override
  public synchronized BatchDto find(String sku) {
    return BatchDto.from(requireBatch(sku));
  }

  @Override
  public synchronized Probe lookup(String sku) {
    return probe(storage.get(sku), storage.capacity());
  }

  @Override
  public synchronized Probe create(BatchDto dto) {
    Batch batch = editableInput(dto);
    if (storage.get(batch.getSku()).found()) throw duplicate(batch.getSku());
    return store(batch);
  }

  @Override
  public synchronized Probe update(String sku, BatchDto dto) {
    Batch current = requireBatch(sku);
    if (current instanceof ArchivedBatch || !(current instanceof Editable)) {
      throw readOnly("Архивная партия доступна только для чтения");
    }
    Batch batch = editableInput(dto);
    if (!sku.equals(batch.getSku())
        || BatchDto.from(current).type() != BatchDto.from(batch).type()) {
      throw new IllegalArgumentException("Артикул и тип существующей партии менять нельзя");
    }
    return store(batch);
  }

  @Override
  public synchronized Probe delete(String sku) {
    TableResult<Batch> result = storage.remove(sku);
    if (!result.found()) throw missing(sku);
    return changed(probe(result, storage.capacity()));
  }

  @Override
  public synchronized int generate(int count) throws IOException {
    if (count < 1 || count > MAX_GENERATED_BATCHES) {
      throw new IllegalArgumentException("Количество должно быть от 1 до " + MAX_GENERATED_BATCHES);
    }
    List<Batch> batches = new ArrayList<>(count);
    try {
      BatchGenerator.generate(count, i -> nextAvailableSku(), batches::add);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw new IOException("Генерация прервана", error);
    }
    batches.forEach(storage::put);
    publishChange();
    return batches.size();
  }

  private String nextAvailableSku() {
    String sku;
    do {
      sku = String.format(Locale.ROOT, "SKU-%06d", nextGeneratedSku++);
    } while (storage.get(sku).found());
    return sku;
  }

  @Override
  public synchronized Snapshot snapshot() {
    List<Bucket> buckets =
        Arrays.stream(storage.getSnapshots())
            .map(
                bucket ->
                    new Bucket(
                        bucket.index(),
                        bucket.state(),
                        bucket.key(),
                        bucket.value() == null ? null : BatchDto.from(bucket.value())))
            .toList();
    return new Snapshot(revision, storage.size(), storage.capacity(), buckets);
  }

  @Override
  public byte[] exportData(String format, int version) throws IOException {
    if (version < 1 || version > StorageData.CURRENT_VERSION) {
      throw new IllegalArgumentException("Допустимые версии: 1, 2 и 3");
    }
    Serializer<StorageData> serializer = serializer(format);
    StorageData copy;
    synchronized (this) {
      copy = new StorageData(storage.capacity(), List.of(storage.toArray()));
    }
    Path path = Files.createTempFile("warehouse-export-", "." + format);
    try {
      serializer.save(copy, path, version);
      return Files.readAllBytes(path);
    } finally {
      Files.deleteIfExists(path);
    }
  }

  @Override
  public void importData(String format, byte[] bytes) throws IOException {
    if (bytes.length > 10_000_000) throw new IllegalArgumentException("Файл превышает 10 МБ");
    Path path = Files.createTempFile("warehouse-import-", ".data");
    try {
      Files.write(path, bytes);
      if ("csv".equals(format)) {
        var result = new CsvBatchRepository().load(path);
        if (result.items().isEmpty() && !result.errors().isEmpty())
          throw new IllegalArgumentException(result.errors().getFirst().getMessage());
        replace(new StorageData(16, result.items()));
      } else {
        replace(serializer(format).load(path));
      }
    } finally {
      Files.deleteIfExists(path);
    }
  }

  private void replace(StorageData data) {
    if (data.getCapacity() <= 0
        || data.getCapacity() > 262_144
        || data.getItems().size() > 100_000) {
      throw new IllegalArgumentException("Ёмкость или число записей вне допустимого диапазона");
    }
    BatchStorage replacement = new HashTableBatchStorage(data.getCapacity(), 0.75);
    for (Batch batch : data.getItems()) {
      validate(batch);
      if (replacement.get(batch.getSku()).found()) throw duplicate(batch.getSku());
      replacement.put(batch);
    }
    synchronized (this) {
      storage = replacement;
      changed(null);
    }
  }

  private static Serializer<StorageData> serializer(String format) {
    return switch (format) {
      case "json" -> new JsonBatchSerializer();
      case "bin" -> new BinaryBatchSerializer();
      default -> throw new IllegalArgumentException("Укажите формат json или bin");
    };
  }

  private Batch requireBatch(String sku) {
    TableResult<Batch> result = storage.get(sku);
    if (!result.found()) throw missing(sku);
    return result.value();
  }

  private static Batch editableInput(BatchDto dto) {
    if (dto == null) throw new IllegalArgumentException("Укажите данные партии");
    if (dto.type() == Kind.ARCHIVED) throw readOnly("Архивную партию нельзя создать вручную");
    Batch batch = dto.toBatch();
    validate(batch);
    return batch;
  }

  private static void validate(Batch batch) {
    if (batch == null) throw new IllegalArgumentException("Пустая запись");
    List<String> errors = batch.validate();
    if (!errors.isEmpty()) throw new IllegalArgumentException(String.join(". ", errors));
  }

  private Probe store(Batch batch) {
    int previousCapacity = storage.capacity();
    return changed(probe(storage.put(batch), previousCapacity));
  }

  private Probe probe(TableResult<Batch> result, int previousCapacity) {
    return new Probe(
        result.value() == null ? null : BatchDto.from(result.value()),
        result.found(),
        result.probesCount(),
        result.visitedIndices(),
        previousCapacity,
        storage.capacity());
  }

  private Probe changed(Probe result) {
    publishChange();
    return result;
  }

  private void publishChange() {
    events.publishEvent(new Changed(++revision));
  }

  private static WarehouseException missing(String sku) {
    return new WarehouseException(NOT_FOUND, "BATCH_NOT_FOUND", "Партия " + sku + " не найдена");
  }

  private static WarehouseException duplicate(String sku) {
    return new WarehouseException(CONFLICT, "DUPLICATE_SKU", "Артикул уже существует: " + sku);
  }

  private static WarehouseException readOnly(String message) {
    return new WarehouseException(UNPROCESSABLE_ENTITY, "READ_ONLY_BATCH", message);
  }
}
