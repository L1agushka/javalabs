package ru.nstu.labs.server;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;
import ru.nstu.labs.core.api.BatchDto;
import ru.nstu.labs.core.api.WarehouseApi.Probe;
import ru.nstu.labs.core.api.WarehouseApi.Snapshot;
import ru.nstu.labs.core.serialization.StorageData;

@RestController
@RequestMapping("/api")
class WarehouseController {
  private final WarehouseService warehouse;

  WarehouseController(WarehouseService warehouse) {
    this.warehouse = warehouse;
  }

  @GetMapping("/batches")
  List<BatchDto> list(@RequestParam Map<String, String> filters) {
    return warehouse.findAll(filters);
  }

  @GetMapping("/batches/{sku}")
  BatchDto one(@PathVariable String sku) {
    return warehouse.find(sku);
  }

  @PostMapping("/batches")
  ResponseEntity<Probe> create(@RequestBody BatchDto batch) {
    Probe result = warehouse.create(batch);
    var location =
        UriComponentsBuilder.fromPath("/api/batches")
            .pathSegment("{sku}")
            .encode(StandardCharsets.UTF_8)
            .buildAndExpand(result.batch().sku())
            .toUri();
    return ResponseEntity.created(location).body(result);
  }

  @PutMapping("/batches/{sku}")
  Probe update(@PathVariable String sku, @RequestBody BatchDto batch) {
    return warehouse.update(sku, batch);
  }

  @DeleteMapping("/batches/{sku}")
  Probe delete(@PathVariable String sku) {
    return warehouse.delete(sku);
  }

  @PostMapping("/store/generate")
  int generate(@RequestParam int count) throws IOException {
    return warehouse.generate(count);
  }

  @GetMapping("/store/probe")
  Probe lookup(@RequestParam String sku) {
    return warehouse.lookup(sku);
  }

  @GetMapping("/store/snapshot")
  Snapshot snapshot() {
    return warehouse.snapshot();
  }

  @PostMapping("/export")
  ResponseEntity<byte[]> exportData(
      @RequestParam String format,
      @RequestParam(defaultValue = "" + StorageData.CURRENT_VERSION) int version)
      throws IOException {
    byte[] bytes = warehouse.exportData(format, version);
    MediaType mediaType =
        "json".equals(format) ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_OCTET_STREAM;
    String attachment =
        ContentDisposition.attachment().filename("warehouse." + format).build().toString();
    return ResponseEntity.ok()
        .contentType(mediaType)
        .header(HttpHeaders.CONTENT_DISPOSITION, attachment)
        .body(bytes);
  }

  @PostMapping("/import")
  ResponseEntity<Void> importData(@RequestParam String format, HttpServletRequest request)
      throws IOException {
    byte[] bytes = request.getInputStream().readNBytes(10_000_001);
    warehouse.importData(format, bytes);
    return ResponseEntity.noContent().build();
  }
}
