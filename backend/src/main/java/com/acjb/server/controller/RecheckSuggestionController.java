package com.acjb.server.controller;

import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.acjb.server.auth.CurrentMember;
import com.acjb.server.common.ApiResponses;
import com.acjb.server.service.RecheckSuggestionService;

/** 재검증 범위 제안 (SPEC AC20). 프로젝트 멤버 여부는 Security 단계에서 확인했다(AC12). 본문은 받지 않는다 */
@RestController
public class RecheckSuggestionController {

    private final RecheckSuggestionService service;
    private final CurrentMember currentMember;

    public RecheckSuggestionController(RecheckSuggestionService service, CurrentMember currentMember) {
        this.service = service;
        this.currentMember = currentMember;
    }

    /** 사용량 한도(2026-11-11) */
    @org.springframework.beans.factory.annotation.Autowired
    private com.acjb.server.service.UsageLimits limits;

    /** 운영 기록(logs/trace.jsonl) — 제안 요청마다 한 줄 */
    @org.springframework.beans.factory.annotation.Autowired
    private com.acjb.server.ops.RequestTraceLog traceLog;

    @PostMapping("/api/v1/projects/{projectId}/qa-issues/{issueId}/recheck-suggestions")
    public Map<String, Object> suggest(@PathVariable Long projectId, @PathVariable String issueId,
                                       @AuthenticationPrincipal OAuth2User principal) {
        java.util.Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("project_id", projectId);
        input.put("issue_id", issueId);
        com.acjb.server.ops.RequestTrace trace = traceLog.start("recheck", input);
        Throwable failure = null;
        try {
            limits.hit(com.acjb.server.service.UsageLimits.Counter.SUGGESTION, projectId);
            com.acjb.server.dto.RecheckSuggestionResponse result =
                service.suggest(projectId, issueId, currentMember.require(principal), trace);
            trace.output(java.util.Map.of("suggestions", result.suggestions().stream()
                .map(s -> java.util.Map.of("screen", s.screen(), "reason", s.reason(),
                    "evidence", s.evidence().stream().map(ev -> ev.type() + ":" + ev.id()).toList()))
                .toList(), "searched_count", result.searchedCount(), "dropped_count", result.droppedCount()));
            return ApiResponses.ok(result);
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            traceLog.finish(trace, failure);
        }
    }
}
