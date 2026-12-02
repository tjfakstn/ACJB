package com.acjb.server.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;

import com.acjb.server.common.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 운영 기록 — 요청마다 JSON 한 줄, 지침의 필수 항목(요청 id·시각·입력·단계·출력·커밋·모델·지연·오류) */
class RequestTraceLogTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 성공과_실패_요청이_각각_한_줄씩_필수_항목과_함께_쌓인다(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("logs/trace.jsonl");
        RequestTraceLog traceLog = new RequestTraceLog(file.toString(), "abc1234");

        RequestTrace ok = traceLog.start("parse", Map.of("text", "버튼이 안 눌려요"));
        ok.model("claude-sonnet-5", "parse_query@0000000").step("llm", "raw_output", "{}").output(Map.of("missing", List.of()));
        traceLog.finish(ok, null);
        RequestTrace fail = traceLog.start("recheck", Map.of("issue_id", "1"));
        traceLog.finish(fail, ApiException.conflict("fixed 상태인 이슈만"));

        List<String> lines = Files.readAllLines(file);
        assertThat(lines).hasSize(2);
        JsonNode first = mapper.readTree(lines.get(0));
        for (String key : List.of("request_id", "ts", "input", "steps", "output", "commit", "model", "prompt_version", "latency_ms", "error")) {
            assertThat(first.has(key)).as(key).isTrue();
        }
        assertThat(first.get("commit").asText()).isEqualTo("abc1234");
        assertThat(first.get("error").isNull()).isTrue();
        assertThat(first.get("steps").get(0).get("name").asText()).isEqualTo("llm");
        JsonNode second = mapper.readTree(lines.get(1));
        assertThat(second.get("error").get("status").asInt()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(second.get("request_id").asText()).startsWith("recheck-").isNotEqualTo(first.get("request_id").asText());
    }

    @Test
    void 경로를_비우면_기록하지_않는다(@TempDir Path dir) throws Exception {
        RequestTraceLog traceLog = new RequestTraceLog("", "abc1234");
        traceLog.finish(traceLog.start("parse", Map.of()), null);
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void 이메일과_전화번호는_입력과_LLM_원문_어디에서도_가린다(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("trace.jsonl");
        RequestTraceLog traceLog = new RequestTraceLog(file.toString(), "abc1234");
        RequestTrace trace = traceLog.start("parse", Map.of("text", "qa.tester@example.com 으로 연락, 010-1234-5678 / 02 345 6789"));
        trace.model("claude-sonnet-5", "parse_query@0123456").step("llm", "raw_output", "{\"symptom\":\"01012345678로 전화\"}");
        traceLog.finish(trace, null);

        String line = Files.readString(file);
        assertThat(line).doesNotContain("qa.tester@example.com", "010-1234-5678", "02 345 6789", "01012345678")
            .contains("[email]", "[phone]");
        JsonNode r = mapper.readTree(line);
        // 요청 id·시각·버전처럼 숫자가 많은 값은 그대로 둔다
        assertThat(r.get("request_id").asText()).doesNotContain("[phone]");
        assertThat(r.get("ts").asText()).doesNotContain("[phone]");
        assertThat(r.get("prompt_version").asText()).isEqualTo("parse_query@0123456");
    }
}
