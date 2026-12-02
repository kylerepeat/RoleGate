package com.rolegate.sample.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EchoController.class)
class EchoControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void echoReturnsServiceNameAndRoleHeader() throws Exception {
        mockMvc.perform(get("/api/echo").header("X-Role", "member"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("rolegate-sample"))
                .andExpect(jsonPath("$.roleHeader").value("member"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void echoWorksWithoutRoleHeader() throws Exception {
        mockMvc.perform(get("/api/echo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roleHeader").doesNotExist())
                .andExpect(jsonPath("$.clientIp").isNotEmpty());
    }

    @Test
    void echoPrefersForwardedForAsClientIp() throws Exception {
        mockMvc.perform(get("/api/echo")
                        .header("X-Forwarded-For", "198.51.100.9, 172.16.0.1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientIp").value("198.51.100.9"));
    }

    @Test
    void helloEndpointReturnsGreeting() throws Exception {
        mockMvc.perform(get("/api/hello").header("X-Role", "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("rolegate-sample"))
                .andExpect(jsonPath("$.roleHeader").value("user"))
                .andExpect(jsonPath("$.message").value("hello from sample service"));
    }
}
