package org.example.common;

public class BusinessException extends RuntimeException {
    public enum Type { INVALID, FORBIDDEN, NOT_FOUND, CONFLICT, PAYLOAD_TOO_LARGE, PRECONDITION_REQUIRED }

    private final Type type;
    private final String code;

    public BusinessException(Type type, String code, String message) {
        super(message);
        this.type = type;
        this.code = code;
    }

    public static BusinessException invalid(String code, String message) {
        return new BusinessException(Type.INVALID, code, message);
    }

    public static BusinessException forbidden(String code, String message) {
        return new BusinessException(Type.FORBIDDEN, code, message);
    }

    public static BusinessException notFound(String code, String message) {
        return new BusinessException(Type.NOT_FOUND, code, message);
    }

    public static BusinessException conflict(String code, String message) {
        return new BusinessException(Type.CONFLICT, code, message);
    }

    public static BusinessException preconditionRequired(String code, String message) {
        return new BusinessException(Type.PRECONDITION_REQUIRED, code, message);
    }

    public static BusinessException payloadTooLarge(String code, String message) {
        return new BusinessException(Type.PAYLOAD_TOO_LARGE, code, message);
    }

    public Type type() { return type; }

    public String code() { return code; }
}
