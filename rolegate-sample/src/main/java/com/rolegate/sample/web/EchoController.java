package com.rolegate.sample.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 样例业务接口：能走到这里的请求都说明通过了网关限流。
 */
@RestController
@RequestMapping("/api")
public class EchoController {

    @GetMapping("/echo")
    public Map<String, Object> echo(HttpServletRequest request,
                                    @RequestHeader(value = "X-Role", required = false) String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", "rolegate-sample");
        body.put("message", "请求已通过网关限流，到达样例服务");
        body.put("roleHeader", role);
        body.put("clientIp", clientIp(request));
        body.put("timestamp", Instant.now().toString());
        return body;
    }

    @GetMapping("/hello")
    public Map<String, Object> hello(@RequestHeader(value = "X-Role", required = false) String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", "rolegate-sample");
        body.put("message", "hello from sample service");
        body.put("roleHeader", role);
        body.put("timestamp", Instant.now().toString());
        return body;
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma > 0 ? forwarded.substring(0, comma).trim() : forwarded.trim();
        }
        return request.getRemoteAddr();
    }
}
