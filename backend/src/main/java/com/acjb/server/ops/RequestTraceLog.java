package com.acjb.server.ops;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.acjb.server.common.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * 운영 기록 — LLM을 쓰는 요청(AI 문장 정리 parse, 재검증 범위 제안 recheck)마다 logs/trace.jsonl에 JSON 한 줄을 더한다
 * (강의 90 최종 평가 지침, evals의 두 task와 같은 기능). 경로는 app.trace.path(비우면 기록하지 않음 — 테스트).
 * 기록을 못 써도 요청은 실패시키지 않는다. 커밋은 GIT_COMMIT 환경 변수, 없으면 실행 위치의 git에서 읽는다.
 */
@Component
public class RequestTraceLog {

    private static final Logger log = LoggerFactory.getLogger(RequestTraceLog.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    /** 연락처 가림(지침: 실명·연락처는 기록하지 않는다) — 사용자가 이슈 텍스트에 적은 이메일·전화번호. 오단비 final-eval-prep의 규칙을 옮김 */
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern PHONE = Pattern.compile("0\\d{1,2}[-. ]?\\d{3,4}[-. ]?\\d{4}");

    private final Path path;
    private final String commit;
    private final ObjectMapper mapper = new ObjectMapper();

    public RequestTraceLog(@Value("${app.trace.path:}") String path, @Value("${app.trace.commit:}") String commit) {
        this.path = path == null || path.isBlank() ? null : Path.of(path).toAbsolutePath().normalize();
        this.commit = commit == null || commit.isBlank() ? gitCommit() : commit.strip();
        if (this.path != null) {
            log.info("운영 기록: {} (commit {})", this.path, this.commit);
        }
    }

    public RequestTrace start(String feature, Map<String, Object> input) {
        if (path == null) {
            return RequestTrace.noop();
        }
        OffsetDateTime now = OffsetDateTime.now(ZONE).truncatedTo(ChronoUnit.SECONDS);
        String id = feature + "-" + now.format(ID_TIME) + "-" + HexFormat.of().toHexDigits((short) ThreadLocalRandom.current().nextInt());
        return new RequestTrace(true, id, feature, now.toString(), input);
    }

    /** 요청이 끝날 때(성공·실패 모두) 한 줄을 쓴다. error가 null이면 성공 */
    public void finish(RequestTrace trace, Throwable error) {
        if (path == null || !trace.enabled()) {
            return;
        }
        Map<String, Object> err = null;
        if (error != null) {
            err = new LinkedHashMap<>();
            if (error instanceof ApiException api) {
                err.put("status", api.getStatus().value());
                err.put("code", api.getCode());
            } else {
                err.put("status", 500);
                err.put("code", error.getClass().getSimpleName());
            }
            err.put("message", error.getMessage());
        }
        String line;
        try {
            // 입력뿐 아니라 LLM 원문·출력·오류 메시지에도 같은 값이 되풀이되므로 모든 문자열에서 가린다
            line = mapper.writeValueAsString(redactAll(mapper.valueToTree(trace.toRecord(commit, err)))) + "\n";
        } catch (JsonProcessingException e) {
            log.warn("운영 기록 직렬화 실패: {}", trace.requestId());
            return;
        }
        synchronized (this) {
            try {
                Files.createDirectories(path.getParent());
                Files.writeString(path, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                log.warn("운영 기록을 쓰지 못했습니다: {} ({})", path, e.getClass().getSimpleName());
            }
        }
    }

    /** 이메일·전화번호를 [email]·[phone]으로 바꾼다 */
    static String redact(String text) {
        if (text == null) {
            return null;
        }
        return PHONE.matcher(EMAIL.matcher(text).replaceAll("[email]")).replaceAll("[phone]");
    }

    private static JsonNode redactAll(JsonNode node) {
        if (node.isTextual()) {
            return TextNode.valueOf(redact(node.asText()));
        }
        if (node instanceof ObjectNode obj) {
            obj.properties().forEach(e -> e.setValue(redactAll(e.getValue())));
        } else if (node instanceof ArrayNode arr) {
            for (int i = 0; i < arr.size(); i++) {
                arr.set(i, redactAll(arr.get(i)));
            }
        }
        return node;
    }

    private static String gitCommit() {
        try {
            Process p = new ProcessBuilder("git", "rev-parse", "--short", "HEAD").redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "unknown";
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (p.exitValue() != 0 || out.isEmpty()) {
                return "unknown";
            }
            // 커밋하지 않은 추적 파일 수정이 있으면 -dirty — 기록된 출력이 어떤 코드에서 나왔는지 속이지 않게
            Process d = new ProcessBuilder("git", "diff", "--quiet", "HEAD").start();
            return d.waitFor(3, TimeUnit.SECONDS) && d.exitValue() == 1 ? out + "-dirty" : out;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return "unknown";
        }
    }
}
