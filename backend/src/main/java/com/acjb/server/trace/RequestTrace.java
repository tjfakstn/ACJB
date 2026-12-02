package com.acjb.server.trace;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 요청 한 건의 추적 기록을 모은다. finish()를 한 번 부르면 trace.jsonl에 한 줄이 추가된다.
 * 단계(step)에는 중간 결과만 넣는다. 키·토큰·실명·연락처는 넣지 않는다.
 */
public final class RequestTrace {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final RequestTraceWriter writer;
    private final String requestId = UUID.randomUUID().toString();
    private final long startNanos = System.nanoTime();
    private final Map<String, Object> record = new LinkedHashMap<>();
    private final List<Map<String, Object>> steps = new ArrayList<>();
    private boolean finished;

    RequestTrace(RequestTraceWriter writer, String kind, String model) {
        this.writer = writer;
        record.put("request_id", requestId);
        record.put("ts", ZonedDateTime.now(SEOUL).toOffsetDateTime().toString());
        record.put("kind", kind);
        record.put("commit", writer.commit());
        record.put("model", model);
    }

    public String requestId() {
        return requestId;
    }

    public RequestTrace input(String text) {
        record.put("input", RequestTraceWriter.redact(text));
        return this;
    }

    public RequestTrace step(String name, Object result) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("result", result);
        steps.add(step);
        return this;
    }

    /** 요청의 끝. error가 null이면 성공 */
    public void finish(Object output, Throwable error) {
        if (finished) {
            return;
        }
        finished = true;
        record.put("steps", steps);
        record.put("output", output);
        record.put("latency_ms", (System.nanoTime() - startNanos) / 1_000_000);
        record.put("error", error != null);
        record.put("error_type", error == null ? null : error.getClass().getSimpleName());
        writer.write(record);
    }
}
