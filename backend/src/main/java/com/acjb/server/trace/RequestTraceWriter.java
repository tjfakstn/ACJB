package com.acjb.server.trace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * 요청 추적 기록(평가 운영 기록)을 logs/trace.jsonl에 한 줄씩 추가한다.
 * 기록에 실패해도 요청은 그대로 진행한다 — 추적은 제품 응답을 바꾸지 않는다.
 * 키·토큰은 애초에 입력으로 들어오지 않지만, 입력 문자열에 섞인 이메일·전화번호는 기록 전에 가린다.
 */
@Component
public class RequestTraceWriter {

    private static final Logger log = LoggerFactory.getLogger(RequestTraceWriter.class);
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern PHONE = Pattern.compile("0\\d{1,2}[-. ]?\\d{3,4}[-. ]?\\d{4}");

    private final Path path;
    private final String commit;
    private final Object lock = new Object();
    private final JsonMapper mapper = JsonMapper.builder().build();

    public RequestTraceWriter(@Value("${app.trace.path}") String path, @Value("${app.trace.commit}") String commit) {
        this.path = Path.of(path).toAbsolutePath();
        this.commit = commit;
    }

    public RequestTrace start(String kind, String model) {
        return new RequestTrace(this, kind, model);
    }

    String commit() {
        return commit;
    }

    void write(Object record) {
        try {
            String line = mapper.writeValueAsString(record) + "\n";
            synchronized (lock) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("추적 기록을 쓰지 못했습니다({}). 요청 처리는 계속합니다.", e.getClass().getSimpleName());
        }
    }

    /** 입력 문자열에서 이메일과 전화번호를 가린다 */
    static String redact(String text) {
        if (text == null) {
            return null;
        }
        String masked = EMAIL.matcher(text).replaceAll("[email]");
        return PHONE.matcher(masked).replaceAll("[phone]");
    }
}
