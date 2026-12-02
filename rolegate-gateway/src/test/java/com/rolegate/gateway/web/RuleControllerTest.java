package com.rolegate.gateway.web;

import com.rolegate.gateway.ratelimit.RateLimitRule;
import com.rolegate.gateway.ratelimit.RuleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@WebFluxTest(RuleController.class)
class RuleControllerTest {

    @Autowired
    private WebTestClient webClient;

    @MockBean
    private RuleService ruleService;

    private final RateLimitRule member =
            new RateLimitRule("member", "会员", 60, 10, true);

    @Test
    void listReturnsAllRules() {
        when(ruleService.findAll()).thenReturn(Flux.just(
                new RateLimitRule("anonymous", "匿名", 5, 10, true),
                member));

        webClient.get().uri("/api/rules")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].role").isEqualTo("anonymous")
                .jsonPath("$[1].role").isEqualTo("member")
                .jsonPath("$[1].limit").isEqualTo(60);
    }

    @Test
    void getSingleRuleReturns200() {
        when(ruleService.findByRole("member")).thenReturn(Mono.just(member));

        webClient.get().uri("/api/rules/member")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.role").isEqualTo("member")
                .jsonPath("$.windowSeconds").isEqualTo(10);
    }

    @Test
    void getMissingRuleReturns404() {
        when(ruleService.findByRole("ghost")).thenReturn(Mono.empty());

        webClient.get().uri("/api/rules/ghost")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void createRuleReturns201AndSaves() {
        when(ruleService.exists("vip")).thenReturn(Mono.just(false));
        when(ruleService.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        webClient.post().uri("/api/rules")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"vip","description":"VIP","limit":100,"windowSeconds":10,"enabled":true}
                        """)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.role").isEqualTo("vip")
                .jsonPath("$.limit").isEqualTo(100);

        verify(ruleService).save(any(RateLimitRule.class));
    }

    @Test
    void createDuplicateRoleReturns409() {
        when(ruleService.exists("member")).thenReturn(Mono.just(true));

        webClient.post().uri("/api/rules")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"member","limit":100,"windowSeconds":10}
                        """)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.message").isNotEmpty();

        verify(ruleService, never()).save(any());
    }

    @Test
    void createWithInvalidLimitReturns400() {
        webClient.post().uri("/api/rules")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"bad","limit":0,"windowSeconds":10}
                        """)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.fields.limit").isNotEmpty();

        verify(ruleService, never()).save(any());
    }

    @Test
    void createWithIllegalRoleNameReturns400() {
        webClient.post().uri("/api/rules")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"bad role!","limit":5,"windowSeconds":10}
                        """)
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void updateExistingRuleReturns200AndMergesDescription() {
        when(ruleService.findByRole("member")).thenReturn(Mono.just(member));
        when(ruleService.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        webClient.put().uri("/api/rules/member")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"member","description":null,"limit":80,"windowSeconds":15,"enabled":true}
                        """)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.limit").isEqualTo(80)
                .jsonPath("$.windowSeconds").isEqualTo(15)
                .jsonPath("$.description").isEqualTo("会员");
    }

    @Test
    void updateMissingRuleCreatesItWith201() {
        when(ruleService.findByRole("vip")).thenReturn(Mono.empty());
        when(ruleService.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        webClient.put().uri("/api/rules/vip")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"vip","description":"new","limit":9,"windowSeconds":5}
                        """)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.role").isEqualTo("vip");
    }

    @Test
    void deleteExistingRuleReturns204() {
        when(ruleService.delete("member")).thenReturn(Mono.just(true));

        webClient.delete().uri("/api/rules/member")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void deleteMissingRuleReturns404() {
        when(ruleService.delete("ghost")).thenReturn(Mono.just(false));

        webClient.delete().uri("/api/rules/ghost")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void resetRoleCountersReturnsClearedCount() {
        when(ruleService.resetCounters("member")).thenReturn(Mono.just(3L));

        webClient.post().uri("/api/rules/member/reset")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.role").isEqualTo("member")
                .jsonPath("$.clearedKeys").isEqualTo(3);
    }

    @Test
    void resetAllCountersUsesWildcard() {
        when(ruleService.resetCounters(eq(null))).thenReturn(Mono.just(12L));

        webClient.post().uri("/api/rules/reset")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.clearedKeys").isEqualTo(12);
    }
}
