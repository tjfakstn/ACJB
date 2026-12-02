package com.acjb.server.ops;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 요청 하나의 추적 기록(운영 기록, logs/trace.jsonl 한 줄). 서비스가 단계마다 결과를 붙이고,
 * 컨트롤러가 끝에 RequestTraceLog.finish로 한 줄을 쓴다. noop()은 기록하지 않는 빈 추적 — 기존 호출부용.
 * API 키·토큰·로그인 이메일·이름은 넣지 않는다.
 */
public final class RequestTrace {

    private final boolean enabled;
    private final String requestId;
    private final String feature;
    private final String ts;
    private final long startNanos = System.nanoTime();
    private final Map<String, Object> input;
    private final List<Map<String, Object>> steps = new ArrayList<>();
    private String model;
    private String promptVersion;
    private Object output;

    RequestTrace(boolean enabled, String requestId, String feature, String ts, Map<String, Object> input) {
        this.enabled = enabled;
        this.requestId = requestId;
        this.feature = feature;
        this.ts = ts;
        this.input = input;
    }

    public static RequestTrace noop() {
        return new RequestTrace(false, null, null, null, Map.of());
    }

    /** 단계 결과 — keyValues는 이름, 값 순서의 쌍 */
    public RequestTrace step(String name, Object... keyValues) {
        if (!enabled) {
            return this;
        }
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("name", name);
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            s.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        steps.add(s);
        return this;
    }

    public RequestTrace model(String model, String promptVersion) {
        this.model = model;
        this.promptVersion = promptVersion;
        return this;
    }

    public RequestTrace output(Object output) {
        this.output = output;
        return this;
    }

    public long elapsedMs() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    boolean enabled() {
        return enabled;
    }

    String requestId() {
        return requestId;
    }

    Map<String, Object> toRecord(String commit, Map<String, Object> error) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("request_id", requestId);
        r.put("ts", ts);
        r.put("feature", feature);
        r.put("input", input);
        r.put("steps", steps);
        r.put("output", output);
        r.put("commit", commit);
        r.put("model", model);
        r.put("prompt_version", promptVersion);
        r.put("latency_ms", elapsedMs());
        r.put("error", error);
        return r;
    }
}
