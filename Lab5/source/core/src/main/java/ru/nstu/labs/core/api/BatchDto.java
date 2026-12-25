package ru.nstu.labs.core.api;

import java.time.LocalDate;
import ru.nstu.labs.core.model.ArchivedBatch;
import ru.nstu.labs.core.model.Batch;
import ru.nstu.labs.core.model.ImportedBatch;

public record BatchDto(
    String sku,
    String name,
    Integer quantity,
    String cell,
    LocalDate deliveryDate,
    Kind type,
    String country,
    String customsCode,
    String note,
    LocalDate lastUpdated) {

  public enum Kind {
    BATCH,
    IMPORTED,
    ARCHIVED
  }

  public static BatchDto from(Batch batch) {
    ImportedBatch imported = batch instanceof ImportedBatch value ? value : null;
    Kind kind =
        imported != null
            ? Kind.IMPORTED
            : batch instanceof ArchivedBatch ? Kind.ARCHIVED : Kind.BATCH;
    return new BatchDto(
        batch.getSku(),
        batch.getName(),
        batch.getQuantity(),
        batch.getCell(),
        batch.getDeliveryDate(),
        kind,
        imported == null ? null : imported.getCountry(),
        imported == null ? null : imported.getCustomsCode(),
        batch.getNote(),
        batch.getLastUpdated());
  }

  public Batch toBatch() {
    if (quantity == null) throw new IllegalArgumentException("Укажите количество");
    Kind kind = type == null ? Kind.BATCH : type;
    String normalizedNote = note == null ? "" : note;
    LocalDate updated = lastUpdated == null ? deliveryDate : lastUpdated;
    return switch (kind) {
      case BATCH -> new Batch(sku, name, quantity, cell, deliveryDate, normalizedNote, updated);
      case IMPORTED ->
          new ImportedBatch(
              sku,
              name,
              quantity,
              cell,
              deliveryDate,
              country,
              customsCode,
              normalizedNote,
              updated);
      case ARCHIVED ->
          new ArchivedBatch(sku, name, quantity, cell, deliveryDate, normalizedNote, updated);
    };
  }
}
