package ru.nstu.labs.client.remote;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ru.nstu.labs.core.api.BatchDto;
import ru.nstu.labs.core.api.WarehouseApi;

public final class HttpWarehouseClient implements WarehouseApi, AutoCloseable {
  private static final String BATCHES = "/api/batches";
  private static final String JSON = "application/json";
  private static final String BYTES = "application/octet-stream";

  private final ObjectMapper mapper =
      new ObjectMapper()
          .registerModule(new JavaTimeModule())
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  private final URI base;
  private final HttpClient http;

  public HttpWarehouseClient(String address) {
    this(address, Duration.ofSeconds(5), Duration.ofSeconds(12));
  }

  HttpWarehouseClient(String address, Duration connectTimeout, Duration requestTimeout) {
    try {
      URI uri = URI.create(address);
      if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          || uri.getHost() == null
          || uri.getUserInfo() != null
          || uri.getQuery() != null
          || uri.getFragment() != null
          || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))
          || uri.getPort() == 0
          || uri.getPort() > 65535) {
        throw new IllegalArgumentException();
      }
      base = uri;
    } catch (IllegalArgumentException error) {
      throw new IllegalArgumentException(
          "Укажите адрес сервера, например http://127.0.0.1:8080", error);
    }
    this.requestTimeout = requestTimeout;
    http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
  }

  private final Duration requestTimeout;

  @Override
  public List<BatchDto> findAll(Map<String, String> filters) throws IOException {
    String query =
        filters.entrySet().stream()
            .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
            .collect(Collectors.joining("&"));
    byte[] body = send("GET", BATCHES + (query.isEmpty() ? "" : "?" + query), null, null, 200);
    return decode(
        body, mapper.getTypeFactory().constructCollectionType(List.class, BatchDto.class));
  }

  @Override
  public BatchDto find(String sku) throws IOException {
    return decode(
        send("GET", batchPath(sku), null, null, 200), mapper.constructType(BatchDto.class));
  }

  @Override
  public Probe lookup(String sku) throws IOException {
    return readProbe("GET", "/api/store/probe?sku=" + encode(sku), null, 200);
  }

  @Override
  public Probe create(BatchDto batch) throws IOException {
    return readProbe("POST", BATCHES, batch, 201);
  }

  @Override
  public Probe update(String sku, BatchDto batch) throws IOException {
    return readProbe("PUT", batchPath(sku), batch, 200);
  }

  @Override
  public Probe delete(String sku) throws IOException {
    return readProbe("DELETE", batchPath(sku), null, 200);
  }

  @Override
  public Snapshot snapshot() throws IOException {
    byte[] body = send("GET", "/api/store/snapshot", null, null, 200);
    Snapshot result = decode(body, mapper.constructType(Snapshot.class));
    if (result.buckets() == null
        || result.capacity() != result.buckets().size()
        || result.capacity() <= 0) throw new IOException("Неполный снимок хеш-таблицы от сервера");
    return result;
  }

  @Override
  public byte[] exportData(String format, int version) throws IOException {
    return send(
        "POST", "/api/export?format=" + encode(format) + "&version=" + version, null, null, 200);
  }

  @Override
  public void importData(String format, byte[] data) throws IOException {
    send("POST", "/api/import?format=" + encode(format), data, BYTES, 204);
  }

  private Probe readProbe(String method, String path, BatchDto batch, int expected)
      throws IOException {
    byte[] body =
        send(
            method,
            path,
            batch == null ? null : mapper.writeValueAsBytes(batch),
            batch == null ? null : JSON,
            expected);
    return decode(body, mapper.constructType(Probe.class));
  }

  private <T> T decode(byte[] body, JavaType type) throws IOException {
    try {
      T result = mapper.readValue(body, type);
      if (result == null) throw new IOException("Ответ сервера не содержит данных");
      return result;
    } catch (IOException error) {
      throw new IOException("Сервер вернул ответ в неожиданном формате", error);
    }
  }

  private byte[] send(String method, String path, byte[] data, String contentType, int expected)
      throws IOException {
    var request =
        HttpRequest.newBuilder(base.resolve(path))
            .timeout(requestTimeout)
            .header(
                "Accept", "application/json, application/problem+json, application/octet-stream")
            .method(
                method,
                data == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(data));
    if (contentType != null) request.header("Content-Type", contentType);
    HttpResponse<byte[]> response;
    try {
      response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    } catch (HttpConnectTimeoutException error) {
      throw new IOException(
          "Сервер недоступен по адресу " + base + ". Истекло время подключения", error);
    } catch (HttpTimeoutException error) {
      throw new IOException(
          "Сервер не ответил вовремя. Обновите список перед повтором операции", error);
    } catch (ConnectException | UnknownHostException error) {
      throw new IOException(
          "Сервер недоступен по адресу " + base + ". Проверьте запуск и порт", error);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw new IOException("Ожидание ответа прервано", error);
    } catch (IOException error) {
      if (error.getCause() instanceof UnresolvedAddressException) {
        throw new IOException("Не удалось найти сервер " + base.getHost(), error);
      }
      throw new IOException(
          "Связь с сервером потеряна. Проверьте соединение и обновите список", error);
    }
    if (response.statusCode() != expected) throw problem(response);
    return response.body();
  }

  private IOException problem(HttpResponse<byte[]> response) {
    String prefix = "HTTP " + response.statusCode();
    try {
      var root = mapper.readTree(response.body());
      String detail = root == null ? "" : root.path("detail").asText("");
      if (!detail.isBlank()) return new IOException(prefix + " · " + detail);
    } catch (IOException ignored) {
      // Веб-сервер или прокси может вернуть страницу HTML вместо ProblemDetail.
    }
    return new IOException(prefix + " · Сервер отклонил запрос или вернул неожиданный ответ");
  }

  private static String batchPath(String sku) {
    return BATCHES + "/" + encode(sku);
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  @Override
  public void close() {
    http.shutdownNow();
  }
}
