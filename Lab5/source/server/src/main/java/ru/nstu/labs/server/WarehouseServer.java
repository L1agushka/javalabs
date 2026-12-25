package ru.nstu.labs.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import ru.nstu.labs.core.structure.BatchStorage;
import ru.nstu.labs.core.structure.HashTableBatchStorage;

@SpringBootApplication
public class WarehouseServer {
  public static void main(String[] args) {
    SpringApplication.run(WarehouseServer.class, args);
  }

  @Bean
  BatchStorage batchStorage() {
    return new HashTableBatchStorage();
  }
}
