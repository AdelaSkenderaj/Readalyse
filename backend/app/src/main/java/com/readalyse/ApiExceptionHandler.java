package com.readalyse;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Answers every API error with RFC 9457 problem details. A validation error lists the invalid
 * values under {@code errors}.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  record InvalidValue(String name, String message) {}

  @Override
  protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
      HandlerMethodValidationException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    List<InvalidValue> errors = new ArrayList<>();
    for (ParameterValidationResult result : exception.getParameterValidationResults()) {
      String name = Objects.requireNonNullElse(result.getMethodParameter().getParameterName(), "");
      for (MessageSourceResolvable error : result.getResolvableErrors()) {
        String message = Objects.requireNonNullElse(error.getDefaultMessage(), "is invalid");
        errors.add(new InvalidValue(name, message));
      }
    }
    exception.getBody().setProperty("errors", errors);
    return super.handleHandlerMethodValidationException(exception, headers, status, request);
  }
}
