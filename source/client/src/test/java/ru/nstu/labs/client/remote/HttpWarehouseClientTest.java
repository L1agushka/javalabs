package ru.nstu.labs.client.remote;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpWarehouseClientTest {
  private HttpServer server;
  private String address;

  @BeforeEach
  void bindPort() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    address = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void closedPortIsReadable() throws Exception {
    stopServer();
    try (var api = new HttpWarehouseClient(address)) {
      IOException error = assertThrows(IOException.class, api::snapshot);
      String message = error.getMessage();
      assertTrue(
          message.startsWith("Сервер недоступен")
              || message.startsWith("Сервер не ответил вовремя"),
          error::getMessage);
    }
  }

  @Test
  void requestTimeoutIsReadable() throws Exception {
    server.createContext(
        "/api/store/snapshot",
        exchange -> {
          try (exchange) {
            Thread.sleep(600);
          } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
          }
        });
    server.start();
    try (var api =
        new HttpWarehouseClient(address, Duration.ofSeconds(2), Duration.ofMillis(200))) {
      IOException error = assertThrows(IOException.class, api::snapshot);
      assertTrue(error.getMessage().startsWith("Сервер не ответил вовремя"), error::getMessage);
    }
  }

  @Test
  void decodesProblemDetailsWithStatus() throws Exception {
    respond(409, "{\"detail\":\"Артикул уже существует\"}");
    try (var api = new HttpWarehouseClient(address)) {
      assertEquals(
          "HTTP 409 · Артикул уже существует",
          assertThrows(IOException.class, api::snapshot).getMessage());
    }
  }

  @Test
  void handlesUnexpectedSuccessfulResponse() throws Exception {
    respond(200, "<html>Ошибка</html>");
    try (var api = new HttpWarehouseClient(address)) {
      assertTrue(
          assertThrows(IOException.class, api::snapshot)
              .getMessage()
              .contains("неожиданном формате"));
    }
  }

  @Test
  void encodesCyrillicSpacesAndPlusInFilter() throws Exception {
    server.createContext(
        "/api/batches",
        exchange -> {
          try (exchange) {
            String query = exchange.getRequestURI().getRawQuery();
            boolean valid = "name=Ж + X".equals(URLDecoder.decode(query, StandardCharsets.UTF_8));
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(valid ? 200 : 400, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try (var api = new HttpWarehouseClient(address)) {
      assertTrue(api.findAll(Map.of("name", "Ж + X")).isEmpty());
    }
  }

  @Test
  void generatesBatchesByPostingCountToServer() throws Exception {
    server.createContext(
        "/api/store/generate",
        exchange -> {
          try (exchange) {
            boolean valid =
                "POST".equals(exchange.getRequestMethod())
                    && "count=30".equals(exchange.getRequestURI().getQuery());
            byte[] body = "30".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(valid ? 200 : 400, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try (var api = new HttpWarehouseClient(address)) {
      assertEquals(30, api.generate(30));
    }
  }

  @Test
  void transfersBinaryFilesWithoutTextConversion() throws Exception {
    byte[] file = {0, 42, -128, -1};
    server.createContext(
        "/api/import",
        exchange -> {
          try (exchange) {
            boolean matches =
                java.util.Arrays.equals(file, exchange.getRequestBody().readAllBytes())
                    && "POST".equals(exchange.getRequestMethod())
                    && "format=bin".equals(exchange.getRequestURI().getQuery());
            exchange.sendResponseHeaders(matches ? 204 : 400, -1);
          }
        });
    server.createContext(
        "/api/export",
        exchange -> {
          try (exchange) {
            exchange.sendResponseHeaders(200, file.length);
            exchange.getResponseBody().write(file);
          }
        });
    server.start();
    try (var api = new HttpWarehouseClient(address)) {
      api.importData("bin", file);
      assertArrayEquals(file, api.exportData("bin", 3));
    }
  }

  private void respond(int status, String text) {
    server.createContext(
        "/api/store/snapshot",
        exchange -> {
          try (exchange) {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
  }
}
