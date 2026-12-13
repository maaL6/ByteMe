package org.example.controller;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.*;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.example.common.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

@ControllerAdvice(assignableTypes = AuthController.class)
public class AuthJsonAdvice extends RequestBodyAdviceAdapter {
    public static final int DEFAULT_MAX_BODY_BYTES = 16 * 1024;
    private static final int READ_CHUNK_SIZE = 4096;

    private final ObjectMapper strict;
    private final int maxBodyBytes;

    public AuthJsonAdvice(ObjectMapper shared) {
        this(shared, DEFAULT_MAX_BODY_BYTES);
    }

    @Autowired
    public AuthJsonAdvice(
            ObjectMapper shared,
            @Value("${auth.max-body-bytes:" + DEFAULT_MAX_BODY_BYTES + "}") int maxBodyBytes) {
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("auth.max-body-bytes phải lớn hơn 0.");
        }
        this.maxBodyBytes = maxBodyBytes;
        this.strict = shared.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        for (var shape : new CoercionInputShape[]{CoercionInputShape.Integer,
                CoercionInputShape.Float, CoercionInputShape.Boolean}) {
            this.strict.coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail);
        }
    }

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return parameter.getContainingClass() == AuthController.class;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter,
            Type targetType, Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        long contentLength = input.getHeaders().getContentLength();
        if (contentLength > maxBodyBytes) {
            throw payloadTooLarge();
        }
        byte[] body = readBounded(input.getBody(), maxBodyBytes);
        try {
            strict.readerFor(strict.constructType(targetType)).readValue(body);
        } catch (IOException e) {
            throw new HttpMessageNotReadableException("JSON/schema không hợp lệ.", input);
        }
        return new HttpInputMessage() {
            @Override public InputStream getBody() { return new ByteArrayInputStream(body); }
            @Override public HttpHeaders getHeaders() { return input.getHeaders(); }
        };
    }

    private static byte[] readBounded(InputStream stream, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, READ_CHUNK_SIZE));
        byte[] buffer = new byte[READ_CHUNK_SIZE];
        int total = 0;
        while (true) {
            int remainingAllowed = (maxBytes + 1) - total;
            int toRead = Math.min(buffer.length, remainingAllowed);
            int read = stream.read(buffer, 0, toRead);
            if (read == -1) {
                break;
            }
            total += read;
            if (total > maxBytes) {
                throw payloadTooLarge();
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static BusinessException payloadTooLarge() {
        return BusinessException.payloadTooLarge(
                "PAYLOAD_TOO_LARGE",
                "Kích thước nội dung yêu cầu vượt quá giới hạn cho phép.");
    }
}
