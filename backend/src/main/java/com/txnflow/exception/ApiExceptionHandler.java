package com.txnflow.exception;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import com.txnflow.risk.RiskServiceUnavailableException;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<?> notFound(ResourceNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ResponseEntity<?> accountNotFound(AccountNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler({InvalidAmountException.class, InvalidIdempotencyKeyException.class,
            UnsupportedCurrencyException.class, SelfTransferException.class})
    ResponseEntity<?> invalidFinancialRequest(TxnFlowException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler({InsufficientBalanceException.class, AccountInactiveException.class,
            IdempotencyConflictException.class, ConcurrencyConflictException.class})
    ResponseEntity<?> financialConflict(TxnFlowException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalidOperatorRequest(IllegalArgumentException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(OperatorAuthorizationException.class)
    ResponseEntity<?> operatorAuthorization(OperatorAuthorizationException ex) {
        return error(ex.isConfigured() ? HttpStatus.FORBIDDEN : HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(IdentityProvisioningAuthorizationException.class)
    ResponseEntity<?> identityProvisioningAuthorization(IdentityProvisioningAuthorizationException ex) {
        return error(ex.isConfigured() ? HttpStatus.FORBIDDEN : HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(TransactionFailedException.class)
    ResponseEntity<?> financialFailure(TransactionFailedException ex) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, ex.getMessage());
    }

    @ExceptionHandler(RiskServiceUnavailableException.class)
    ResponseEntity<?> riskUnavailable(RiskServiceUnavailableException ex) {
        if (ex.transactionId() != null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "timestamp", Instant.now(), "status", HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "error", HttpStatus.SERVICE_UNAVAILABLE.getReasonPhrase(), "message", ex.getMessage(),
                    "transactionId", ex.transactionId(), "financialStatus", "PENDING",
                    "riskStatus", ex.retryable() ? "UNAVAILABLE" : "RETRY_EXHAUSTED",
                    "retryable", ex.retryable()));
        }
        return error(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(DuplicateResourceException.class)
    ResponseEntity<?> conflict(DuplicateResourceException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> invalid(MethodArgumentNotValidException ex) {
        return error(HttpStatus.BAD_REQUEST, "Request validation failed");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> databaseFailure(DataAccessException ex) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Database operation unavailable");
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("timestamp", Instant.now(),
                "status", status.value(), "error", status.getReasonPhrase(), "message", message));
    }
}
