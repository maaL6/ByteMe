package org.example.service;

import org.example.common.ApiError;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class AuthValidation {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Pattern PHONE_PATTERN = Pattern.compile("(?:0[0-9]{9}|\\+[1-9][0-9]{7,14})");
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_EMAIL_LOCAL_PART = 64;
    private static final int MAX_PHONE_LENGTH = 20;
    private static final int MAX_PASSWORD_LENGTH = 72;

    private AuthValidation() {
    }

    public static String email(String value) {
        String normalized = text(value, "email", MAX_EMAIL_LENGTH).toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(normalized).matches()
                || normalized.substring(0, normalized.indexOf('@')).length() > MAX_EMAIL_LOCAL_PART) {
            invalid("email", "Email không hợp lệ.");
        }
        return normalized;
    }

    public static String phone(String value) {
        String normalized = text(value, "phone", MAX_PHONE_LENGTH);
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            invalid("phone", "Cần số nội địa 10 chữ số bắt đầu 0 hoặc số quốc tế.");
        }
        return normalized;
    }

    public static String text(String value, String field, int max) {
        if (value == null) {
            invalid(field, "Trường bắt buộc.");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank() || trimmed.codePointCount(0, trimmed.length()) > max) {
            invalid(field, "Độ dài không hợp lệ.");
        }
        return trimmed;
    }

    public static void password(String value, String field, int min) {
        if (value == null) {
            invalid(field, "Độ dài password không hợp lệ.");
        }
        int codePoints = value.codePointCount(0, value.length());
        int utf8Bytes = value.getBytes(StandardCharsets.UTF_8).length;
        if (codePoints < min || codePoints > MAX_PASSWORD_LENGTH || utf8Bytes > MAX_PASSWORD_LENGTH) {
            invalid(field, "Độ dài password không hợp lệ.");
        }
    }

    public static void invalid(String field, String message) {
        throw new AuthFailure(
                "VALIDATION_ERROR",
                "Dữ liệu đầu vào không hợp lệ.",
                List.of(new ApiError.FieldError(field, message)));
    }
}
