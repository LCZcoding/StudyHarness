package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.exception.BadRequestException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.model.deepseek.autoconfigure.DeepSeekChatProperties;
import org.springframework.ai.model.deepseek.autoconfigure.DeepSeekConnectionProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Spring AI 1.1.0 的 DeepSeek ChatModel 只会序列化消息文字。 */
@Component
public class DeepSeekVisionClient {
    private static final String MODEL = "deepseek-flash";

    private final RestClient client;
    private final String apiKey;
    private final String completionsPath;

    public DeepSeekVisionClient(RestClient.Builder builder, DeepSeekConnectionProperties connection,
                                DeepSeekChatProperties chat) {
        String baseUrl = StringUtils.hasText(chat.getBaseUrl()) ? chat.getBaseUrl() : connection.getBaseUrl();
        apiKey = StringUtils.hasText(chat.getApiKey()) ? chat.getApiKey() : connection.getApiKey();
        completionsPath = chat.getCompletionsPath();
        client = builder.clone().baseUrl(baseUrl).build();
    }

    public ChatResponse ask(String system, String question, byte[] jpeg) {
        String image = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg);
        var messages = List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", List.of(
                        Map.of("type", "text", "text", question),
                        Map.of("type", "image_url", "image_url", Map.of("url", image)))));
        var request = Map.of(
                "model", MODEL,
                "messages", messages,
                "thinking", Map.of("type", "disabled"),
                "max_tokens", 2048);

        DeepSeekApi.ChatCompletion completion = client.post().uri(completionsPath)
                .headers(headers -> headers.setBearerAuth(apiKey))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(DeepSeekApi.ChatCompletion.class);
        if (completion == null || completion.choices() == null || completion.choices().isEmpty()
                || completion.choices().getFirst().message() == null) {
            throw new IllegalStateException("DeepSeek 未返回视觉批注");
        }
        var choice = completion.choices().getFirst();
        if (choice.finishReason() == DeepSeekApi.ChatCompletionFinishReason.LENGTH) {
            throw new BadRequestException("回答达到了模型输出上限，请缩小问题范围后重试");
        }
        String answer = choice.message().content();
        if (!StringUtils.hasText(answer)) {
            throw new IllegalStateException("DeepSeek 未返回视觉批注");
        }
        var metadata = ChatResponseMetadata.builder();
        if (completion.usage() != null) {
            var usage = completion.usage();
            metadata.usage(new DefaultUsage(usage.promptTokens(), usage.completionTokens(), usage.totalTokens()));
        }
        return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))), metadata.build());
    }
}
