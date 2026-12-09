package org.example.common;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import org.example.platform.observability.CorrelationIdFilter;
import org.example.service.AccountPersistenceException;
import org.hibernate.StaleObjectStateException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

@RestControllerAdvice
public class GlobalErrors {
    private static final Logger log = LoggerFactory.getLogger(GlobalErrors.class);
    private static final int MYSQL_DUPLICATE_KEY = 1062;
    private static final int MYSQL_LOCK_WAIT_TIMEOUT = 1205;
    private static final int MYSQL_DEADLOCK = 1213;
    private static final int MYSQL_OUT_OF_RANGE = 1264;
    private static final int MYSQL_INCORRECT_DATETIME = 1292;
    private static final int MYSQL_INCORRECT_STRING = 1366;
    private static final int MYSQL_DATA_TOO_LONG = 1406;
    private static final int MYSQL_FK_PARENT_REFERENCED = 1451;
    private static final int MYSQL_FK_CHILD_CONSTRAINT = 1452;
    private static final int MYSQL_NUMERIC_OVERFLOW = 1690;
    private static final int MYSQL_CHECK_CONSTRAINT = 3819;

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiError> business(BusinessException e, HttpServletRequest r) {
        int status = switch (e.type()) {
            case INVALID -> 400;
            case FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            case PAYLOAD_TOO_LARGE -> 413;
            case PRECONDITION_REQUIRED -> 428;
        };
        return error(r, status, e.code(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalid(MethodArgumentNotValidException e, HttpServletRequest r) {
        var fields = e.getBindingResult().getFieldErrors().stream()
                .map(f -> new ApiError.FieldError(f.getField(), f.getDefaultMessage())).toList();
        return ResponseEntity.status(400).cacheControl(CacheControl.noStore())
                .body(new ApiError(400, "VALIDATION_ERROR", "Dữ liệu đầu vào không hợp lệ.", r.getRequestURI(), fields));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    ResponseEntity<ApiError> badRequest(HttpServletRequest r) {
        return error(r, 400, "VALIDATION_ERROR", "JSON hoặc tham số không hợp lệ.");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiError> notFound(HttpServletRequest r) {
        return error(r, 404, "NOT_FOUND", "Không tìm thấy tài nguyên.");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> method(HttpServletRequest r) {
        return error(r, 405, "METHOD_NOT_ALLOWED", "Method không được hỗ trợ.");
    }

    @ExceptionHandler({
            DataAccessException.class,
            TransactionSystemException.class,
            PersistenceException.class,
            AccountPersistenceException.class
    })
    ResponseEntity<ApiError> persistenceFailure(Exception e, HttpServletRequest r) {
        DbErrorMapping mapped = classifyDatabaseFailure(e);
        if (mapped != null) {
            log.warn("Lỗi dữ liệu/đồng thời [correlationId={}] tại {}: status={}, code={}, cause={}, sqlErrorCode={}, sqlState={}",
                    correlationId(), r.getRequestURI(), mapped.status(), mapped.code(),
                    mapped.causeClass(), mapped.sqlErrorCode(), mapped.sqlState());
            return error(r, mapped.status(), mapped.code(), mapped.message());
        }
        log.error("Lỗi persistence nội bộ [correlationId={}] tại {}: cause={}",
                correlationId(), r.getRequestURI(), e.getClass().getSimpleName(), e);
        return error(r, 500, "INTERNAL_ERROR", "Đã xảy ra lỗi hệ thống.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> media(HttpServletRequest r) {
        return error(r, 415, "UNSUPPORTED_MEDIA_TYPE", "Chỉ hỗ trợ application/json.");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> internal(Exception e, HttpServletRequest r) {
        log.error("Lỗi không xử lý [correlationId={}] tại {}", correlationId(), r.getRequestURI(), e);
        return error(r, 500, "INTERNAL_ERROR", "Đã xảy ra lỗi hệ thống.");
    }

    private static String correlationId() {
        String id = MDC.get(CorrelationIdFilter.MDC_KEY);
        return id != null ? id : "-";
    }

    private record DbErrorMapping(int status, String code, String message,
                                  String causeClass, Integer sqlErrorCode, String sqlState) {}

    private static DbErrorMapping classifyDatabaseFailure(Throwable root) {
        SQLException sqlEx = findFirstCause(root, SQLException.class);
        if (sqlEx != null) {
            DbErrorMapping sqlMapped = classifySqlException(sqlEx);
            if (sqlMapped != null) {
                return sqlMapped;
            }
        }
        if (hasCause(root, OptimisticLockingFailureException.class)
                || hasCause(root, OptimisticLockException.class)
                || hasCause(root, StaleObjectStateException.class)) {
            return new DbErrorMapping(409, "CONCURRENCY_CONFLICT",
                    "Dữ liệu đã được cập nhật bởi giao dịch khác, vui lòng tải lại và thử lại.",
                    findCauseClass(root, OptimisticLockingFailureException.class,
                            OptimisticLockException.class, StaleObjectStateException.class),
                    sqlCodeOrNull(sqlEx), sqlStateOrNull(sqlEx));
        }
        if (hasCause(root, PessimisticLockingFailureException.class)
                || hasCause(root, PessimisticLockException.class)
                || hasCause(root, LockTimeoutException.class)
                || hasCause(root, ConcurrencyFailureException.class)) {
            return new DbErrorMapping(409, "CONCURRENT_UPDATE",
                    "Dữ liệu đang được cập nhật đồng thời, vui lòng thử lại.",
                    findCauseClass(root, PessimisticLockingFailureException.class,
                            PessimisticLockException.class, LockTimeoutException.class,
                            ConcurrencyFailureException.class),
                    sqlCodeOrNull(sqlEx), sqlStateOrNull(sqlEx));
        }
        if (sqlEx == null && hasCause(root, DataIntegrityViolationException.class)) {
            return new DbErrorMapping(409, "CONFLICT",
                    "Dữ liệu trùng hoặc vi phạm ràng buộc.",
                    DataIntegrityViolationException.class.getSimpleName(), null, null);
        }
        return null;
    }

    private static DbErrorMapping classifySqlException(SQLException sqlEx) {
        int code = sqlEx.getErrorCode();
        String state = sqlEx.getSQLState();
        if (code == MYSQL_DEADLOCK || code == MYSQL_LOCK_WAIT_TIMEOUT) {
            return new DbErrorMapping(409, "CONCURRENT_UPDATE",
                    "Dữ liệu đang được cập nhật đồng thời, vui lòng thử lại.",
                    sqlEx.getClass().getSimpleName(), code, state);
        }
        if (code == MYSQL_DATA_TOO_LONG
                || code == MYSQL_OUT_OF_RANGE
                || code == MYSQL_NUMERIC_OVERFLOW
                || code == MYSQL_INCORRECT_DATETIME
                || code == MYSQL_INCORRECT_STRING
                || (state != null && state.startsWith("22"))) {
            return new DbErrorMapping(400, "VALIDATION_ERROR",
                    "Dữ liệu vượt quá độ dài hoặc phạm vi cho phép.",
                    sqlEx.getClass().getSimpleName(), code, state);
        }
        if (code == MYSQL_DUPLICATE_KEY
                || code == MYSQL_FK_PARENT_REFERENCED
                || code == MYSQL_FK_CHILD_CONSTRAINT
                || code == MYSQL_CHECK_CONSTRAINT
                || (state != null && state.startsWith("23"))) {
            return new DbErrorMapping(409, "CONFLICT",
                    "Dữ liệu trùng hoặc vi phạm ràng buộc.",
                    sqlEx.getClass().getSimpleName(), code, state);
        }
        return null;
    }

    private static <T extends Throwable> T findFirstCause(Throwable root, Class<T> target) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable curr = root; curr != null && visited.add(curr); curr = curr.getCause()) {
            if (target.isInstance(curr)) {
                return target.cast(curr);
            }
        }
        return null;
    }

    private static boolean hasCause(Throwable root, Class<? extends Throwable> target) {
        return findFirstCause(root, target) != null;
    }

    @SafeVarargs
    private static String findCauseClass(Throwable root, Class<? extends Throwable>... targets) {
        for (Class<? extends Throwable> target : targets) {
            Throwable found = findFirstCause(root, target);
            if (found != null) {
                return found.getClass().getSimpleName();
            }
        }
        return root.getClass().getSimpleName();
    }

    private static Integer sqlCodeOrNull(SQLException sqlEx) {
        return sqlEx != null ? sqlEx.getErrorCode() : null;
    }

    private static String sqlStateOrNull(SQLException sqlEx) {
        return sqlEx != null ? sqlEx.getSQLState() : null;
    }

    public static ResponseEntity<ApiError> error(HttpServletRequest r, int status, String code, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new ApiError(status, code, message, r.getRequestURI()));
    }
}
