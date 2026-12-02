package com.rolegate.gateway.web;

import com.rolegate.gateway.ratelimit.RateLimitRule;
import com.rolegate.gateway.ratelimit.RuleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 角色限流规则管理接口。保存即写 Redis，限流过滤器下一次请求即读到新规则，无需重启。
 */
@RestController
@RequestMapping("/api/rules")
public class RuleController {

    private final RuleService ruleService;

    public RuleController(RuleService ruleService) {
        this.ruleService = ruleService;
    }

    @GetMapping
    public Flux<RateLimitRule> list() {
        return ruleService.findAll();
    }

    @GetMapping("/{role}")
    public Mono<ResponseEntity<RateLimitRule>> get(@PathVariable String role) {
        return ruleService.findByRole(role)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PostMapping
    public Mono<ResponseEntity<Object>> create(@Valid @RequestBody Mono<RuleRequest> request) {
        return request.flatMap(body -> ruleService.exists(body.role())
                .flatMap(exists -> Boolean.TRUE.equals(exists)
                        ? Mono.just(ResponseEntity.status(HttpStatus.CONFLICT)
                        .body((Object) new ErrorBody(409, "角色 " + body.role() + " 已存在，请用 PUT 修改")))
                        : ruleService.save(toRule(body))
                        .map(saved -> ResponseEntity.status(HttpStatus.CREATED).body((Object) saved))));
    }

    @PutMapping("/{role}")
    public Mono<ResponseEntity<RateLimitRule>> update(@PathVariable String role,
                                                      @Valid @RequestBody Mono<RuleRequest> request) {
        return request.flatMap(body -> ruleService.findByRole(role)
                .flatMap(existing -> {
                    RateLimitRule merged = new RateLimitRule(
                            role,
                            body.description() != null ? body.description() : existing.description(),
                            body.limit(),
                            body.windowSeconds(),
                            body.isEnabled());
                    return ruleService.save(merged).map(ResponseEntity::ok);
                })
                .switchIfEmpty(Mono.defer(() ->
                        ruleService.save(new RateLimitRule(
                                        role, body.description(), body.limit(),
                                        body.windowSeconds(), body.isEnabled()))
                                .map(saved -> ResponseEntity.status(HttpStatus.CREATED).body(saved)))));
    }

    @DeleteMapping("/{role}")
    public Mono<ResponseEntity<Void>> delete(@PathVariable String role) {
        return ruleService.delete(role)
                .map(removed -> Boolean.TRUE.equals(removed)
                        ? ResponseEntity.noContent().<Void>build()
                        : ResponseEntity.notFound().<Void>build());
    }

    @PostMapping("/{role}/reset")
    public Mono<ResponseEntity<ResetResult>> reset(@PathVariable String role) {
        return ruleService.resetCounters(role)
                .map(count -> ResponseEntity.ok(new ResetResult(role, count)));
    }

    @PostMapping("/reset")
    public Mono<ResponseEntity<ResetResult>> resetAll() {
        return ruleService.resetCounters(null)
                .map(count -> ResponseEntity.ok(new ResetResult("*", count)));
    }

    private RateLimitRule toRule(RuleRequest body) {
        return new RateLimitRule(body.role(), body.description(),
                body.limit(), body.windowSeconds(), body.isEnabled());
    }

    public record ErrorBody(int status, String message) {
    }

    public record ResetResult(String role, long clearedKeys) {
    }
}
