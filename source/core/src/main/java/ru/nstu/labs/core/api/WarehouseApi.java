package ru.nstu.labs.core.api;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import ru.nstu.labs.core.structure.OpenAddressingHashTable.NodeState;

public interface WarehouseApi {
  int MAX_GENERATED_BATCHES = 100_000;

  record Probe(
      BatchDto batch,
      boolean found,
      int probes,
      int[] visitedIndices,
      int capacityBefore,
      int capacityAfter) {}

  record Bucket(int index, NodeState state, String key, BatchDto batch) {}

  record Snapshot(long revision, int size, int capacity, List<Bucket> buckets) {}

  List<BatchDto> findAll(Map<String, String> filters) throws IOException;

  BatchDto find(String sku) throws IOException;

  Probe lookup(String sku) throws IOException;

  Probe create(BatchDto batch) throws IOException;

  Probe update(String sku, BatchDto batch) throws IOException;

  Probe delete(String sku) throws IOException;

  int generate(int count) throws IOException;

  Snapshot snapshot() throws IOException;

  byte[] exportData(String format, int version) throws IOException;

  void importData(String format, byte[] data) throws IOException;
}
