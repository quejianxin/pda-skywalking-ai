package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.PageCursor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 组合游标编解码：发生时间（或下载时间）与记录键。
 */
public final class CursorCodec {

    private static final String SEPARATOR = "|";

    private CursorCodec() {
    }

    public static String encode(long anchor, String id) {
        String raw = anchor + SEPARATOR + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static PageCursor decode(String value) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            int index = raw.indexOf(SEPARATOR);
            if (index <= 0) {
                throw invalid();
            }
            long anchor = Long.parseLong(raw.substring(0, index));
            String id = raw.substring(index + 1);
            if (id.isBlank()) {
                throw invalid();
            }
            return new PageCursor(anchor, id);
        } catch (RuntimeException ex) {
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.BAD_QUERY, "分页游标非法");
    }
}
