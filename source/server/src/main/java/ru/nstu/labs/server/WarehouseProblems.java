package ru.nstu.labs.server;

import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import ru.nstu.labs.core.serialization.SerializationException;

@RestControllerAdvice
class WarehouseProblems extends ResponseEntityExceptionHandler {
  @ExceptionHandler(WarehouseException.class)
  ProblemDetail domain(WarehouseException error) {
    return problem(error.status(), error.code(), error.getMessage());
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail validation(IllegalArgumentException error) {
    return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", error.getMessage());
  }

  @ExceptionHandler(SerializationException.class)
  ProblemDetail serialization(SerializationException error) {
    if (error.getErrorCode()
        == ru.nstu.labs.core.serialization.SerializationErrorCode.SERIALIZATION_FAILED) {
      return io(error);
    }
    return problem(
        HttpStatus.BAD_REQUEST, error.getErrorCode().name(), error.getErrorCode().getDescription());
  }

  @ExceptionHandler(IOException.class)
  ProblemDetail io(IOException error) {
    return problem(
        HttpStatus.INTERNAL_SERVER_ERROR, "FILE_IO", "Не удалось обработать файл на сервере");
  }

  @Override
  protected org.springframework.http.ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException error,
      org.springframework.http.HttpHeaders headers,
      org.springframework.http.HttpStatusCode status,
      org.springframework.web.context.request.WebRequest request) {
    return handleExceptionInternal(
        error,
        problem(HttpStatus.BAD_REQUEST, "INVALID_JSON", "Проверьте структуру JSON и типы полей"),
        headers,
        status,
        request);
  }

  private static ProblemDetail problem(HttpStatus status, String code, String message) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
    problem.setProperty("code", code);
    return problem;
  }
}
