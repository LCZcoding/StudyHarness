package com.lcz.aiagentstudy.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.model.deepseek.autoconfigure.DeepSeekChatProperties;
import org.springframework.ai.model.deepseek.autoconfigure.DeepSeekConnectionProperties;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DeepSeekVisionClientTest {
    @Test
    void sendsJpegAndQuestionToConfiguredDeepSeekChatEndpoint() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var connection = new DeepSeekConnectionProperties();
        connection.setApiKey("fallback-key");
        var chat = new DeepSeekChatProperties();
        chat.setBaseUrl("https://deepseek.test");
        chat.setCompletionsPath("/v1/chat/completions");
        chat.setApiKey("chat-key");
        var client = new DeepSeekVisionClient(builder, connection, chat);

        server.expect(requestTo("https://deepseek.test/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer chat-key"))
                .andExpect(jsonPath("$.model").value("deepseek-flash"))
                .andExpect(jsonPath("$.thinking.type").value("disabled"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content[0].text").value("图里写了什么？"))
                .andExpect(jsonPath("$.messages[1].content[1].type").value("image_url"))
                .andExpect(jsonPath("$.messages[1].content[1].image_url.url").value("data:image/jpeg;base64,AQID"))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"图里写着 123。"}}],
                         "usage":{"prompt_tokens":120,"completion_tokens":7,"total_tokens":127}}
                        """, MediaType.APPLICATION_JSON));

        var response = client.ask("你是批注助手", "图里写了什么？", new byte[]{1, 2, 3});

        assertThat(response.getResult().getOutput().getText()).isEqualTo("图里写着 123。");
        assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(120);
        assertThat(response.getMetadata().getUsage().getCompletionTokens()).isEqualTo(7);
        server.verify();
    }
}
