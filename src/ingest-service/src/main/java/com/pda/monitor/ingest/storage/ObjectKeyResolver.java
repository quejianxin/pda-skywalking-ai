package com.pda.monitor.ingest.storage;

import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 从请求原始路径解析对象键：整段 RFC 3986 编码后作为单个路径段，服务端解码。
 */
@Component
public class ObjectKeyResolver {

    private static final String PREFIX = "/evidence/objects/";
    private static final int MAX_KEY_LENGTH = 512;

    public String resolve(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (!uri.startsWith(PREFIX)) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键缺失");
        }
        String encoded = uri.substring(PREFIX.length());
        if (encoded.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键缺失");
        }
        if (encoded.indexOf('/') >= 0) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键必须整体编码为单个路径段");
        }
        String key = decode(encoded);
        validate(key);
        return key;
    }

    private String decode(String encoded) {
        StringBuilder result = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int index = 0;
        while (index < encoded.length()) {
            char current = encoded.charAt(index);
            if (current == '%') {
                if (index + 2 >= encoded.length()) {
                    throw badEncoding();
                }
                int high = Character.digit(encoded.charAt(index + 1), 16);
                int low = Character.digit(encoded.charAt(index + 2), 16);
                if (high < 0 || low < 0) {
                    throw badEncoding();
                }
                bytes.write((high << 4) + low);
                index += 3;
                continue;
            }
            flushBytes(result, bytes);
            result.append(current);
            index++;
        }
        flushBytes(result, bytes);
        return result.toString();
    }

    private void flushBytes(StringBuilder result, ByteArrayOutputStream bytes) {
        if (bytes.size() == 0) {
            return;
        }
        result.append(bytes.toString(StandardCharsets.UTF_8));
        bytes.reset();
    }

    private void validate(String key) {
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键长度非法");
        }
        if (key.startsWith("/") || key.endsWith("/") || key.indexOf('\\') >= 0) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键格式非法");
        }
        for (char ch : key.toCharArray()) {
            if (ch < 0x20 || ch == 0x7f) {
                throw new ApiException(ErrorCode.BAD_BATCH, "对象键含非法字符");
            }
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new ApiException(ErrorCode.BAD_BATCH, "对象键格式非法");
            }
        }
    }

    private ApiException badEncoding() {
        return new ApiException(ErrorCode.BAD_BATCH, "对象键编码非法");
    }
}
