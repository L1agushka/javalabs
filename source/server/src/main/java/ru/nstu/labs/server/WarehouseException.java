package ru.nstu.labs.server;

import org.springframework.http.HttpStatus;

final class WarehouseException extends RuntimeException {
  private final HttpStatus status;
  private final String code;

  WarehouseException(HttpStatus status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  HttpStatus status() {
    return status;
  }

  String code() {
    return code;
  }
}
