package ru.nstu.labs.server;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class WarehouseControllerTest {
  private static final String PATH = "/api/batches";
  private static final String BATCH =
      """
      {"sku":"91005","name":"Клавиатура","quantity":12,"cell":"A-01","deliveryDate":"2026-09-20"}
      """;

  @Autowired private MockMvc mvc;

  @BeforeEach
  void clearWarehouse() throws Exception {
    mvc.perform(
            post("/api/import?format=json")
                .content("""
        {"schema_version":3,"capacity":16,"items":[]}
        """))
        .andExpect(status().isNoContent());
  }

  @Test
  void crudAndProbe() throws Exception {
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", PATH + "/91005"))
        .andExpect(jsonPath("$.probes").isNumber());
    mvc.perform(get(PATH).param("name", "клав"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].quantity").value(12));
    mvc.perform(get(PATH + "/91005")).andExpect(jsonPath("$.sku").value("91005"));
    mvc.perform(
            put(PATH + "/91005")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH.replace("12", "14")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.batch.quantity").value(14));
    mvc.perform(get("/api/store/probe").param("sku", "91005"))
        .andExpect(jsonPath("$.found").value(true));
    mvc.perform(delete(PATH + "/91005")).andExpect(status().isOk());
    mvc.perform(get(PATH + "/91005"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("BATCH_NOT_FOUND"));
  }

  @Test
  void generationAppendsUniqueBatchesAndRejectsInvalidCounts() throws Exception {
    mvc.perform(
            post(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH.replace("91005", "SKU-000001")))
        .andExpect(status().isCreated());
    mvc.perform(post("/api/store/generate").param("count", "30"))
        .andExpect(status().isOk())
        .andExpect(content().string("30"));
    mvc.perform(post("/api/store/generate").param("count", "2"))
        .andExpect(status().isOk())
        .andExpect(content().string("2"));
    mvc.perform(post("/api/store/generate").param("count", "0"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    mvc.perform(get(PATH + "/SKU-000001")).andExpect(jsonPath("$.quantity").value(12));
    mvc.perform(get("/api/store/snapshot")).andExpect(jsonPath("$.size").value(33));
  }

  @Test
  void validationAndConflictAreProblemDetails() throws Exception {
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH.replace("12", "-1")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_JSON"));
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isCreated());
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));
  }

  @Test
  void archivedBatchRejectsUpdate() throws Exception {
    mvc.perform(
            post("/api/import?format=csv")
                .content("ARCHIVED;91005;Клавиатура;12;A-01;2026-09-20;;"))
        .andExpect(status().isNoContent());
    mvc.perform(put(PATH + "/91005").contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("READ_ONLY_BATCH"));
  }

  @Test
  void exportsBothFormatsAndImportsPreviousSchema() throws Exception {
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isCreated());
    byte[] json =
        mvc.perform(post("/api/export?format=json&version=1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.schema_version").value(1))
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    mvc.perform(post("/api/import?format=json").content(json)).andExpect(status().isNoContent());
    byte[] bin =
        mvc.perform(post("/api/export?format=bin"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    mvc.perform(post("/api/import?format=bin").content(bin)).andExpect(status().isNoContent());
    mvc.perform(get("/api/store/snapshot")).andExpect(jsonPath("$.size").value(1));
  }

  @Test
  void futureVersionLeavesWarehouseIntact() throws Exception {
    mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BATCH))
        .andExpect(status().isCreated());
    mvc.perform(
            post("/api/import?format=json")
                .content("""
        {"schema_version":99,"capacity":16,"items":[]}
        """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VERSION_TOO_NEW"));
    mvc.perform(get(PATH + "/91005")).andExpect(status().isOk());
  }

  @Test
  void insertionReportsRehashAndSnapshotCapacity() throws Exception {
    boolean grew = false;
    for (int sku = 10000; sku < 10012; sku++) {
      String response =
          mvc.perform(
                  post(PATH)
                      .contentType(MediaType.APPLICATION_JSON)
                      .content(BATCH.replace("91005", Integer.toString(sku))))
              .andExpect(status().isCreated())
              .andReturn()
              .getResponse()
              .getContentAsString();
      grew |= response.contains("\"capacityBefore\":16,\"capacityAfter\":32");
    }
    assertTrue(grew);
    mvc.perform(get("/api/store/snapshot")).andExpect(jsonPath("$.capacity").value(32));
  }
}
