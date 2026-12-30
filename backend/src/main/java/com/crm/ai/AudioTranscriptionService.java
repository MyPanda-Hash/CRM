package com.crm.ai;

import com.crm.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * OpenAI 兼容协议的语音转文字客户端（POST /audio/transcriptions）。
 * 支持独立配置 crm.ai.asr-*，未单独配置时自动复用 crm.ai.base-url 与 api-key。
 */
@Component
public class AudioTranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(AudioTranscriptionService.class);

    private final AiModelConfigService aiConfig;
    private final String explicitBaseUrl;
    private final String explicitApiKey;
    private final String model;
    private final int timeoutSeconds;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public AudioTranscriptionService(
            AiModelConfigService aiConfig,
            @Value("${crm.ai.asr-base-url:}") String asrBaseUrl,
            @Value("${crm.ai.asr-api-key:}") String asrApiKey,
            @Value("${crm.ai.asr-model:whisper-1}") String asrModel,
            @Value("${crm.ai.timeout-seconds:120}") int timeoutSeconds) {
        this.aiConfig = aiConfig;
        this.explicitBaseUrl = asrBaseUrl == null ? "" : asrBaseUrl.trim().replaceAll("/+$", "");
        this.explicitApiKey = asrApiKey == null ? "" : asrApiKey.trim();
        this.model = (asrModel == null || asrModel.isBlank()) ? "whisper-1" : asrModel.trim();
        this.timeoutSeconds = Math.max(30, timeoutSeconds);
    }

    private String effectiveBaseUrl() {
        return !explicitBaseUrl.isBlank() ? explicitBaseUrl : aiConfig.current().baseUrl();
    }

    private String effectiveApiKey() {
        return !explicitApiKey.isBlank() ? explicitApiKey : aiConfig.current().apiKey();
    }

    public boolean enabled() {
        return !effectiveBaseUrl().isBlank() && !effectiveApiKey().isBlank();
    }

    public String getModel() {
        return model;
    }

    public String transcribe(byte[] audioBytes, String filename, String contentType) {
        String baseUrl = effectiveBaseUrl();
        String apiKey = effectiveApiKey();
        if (baseUrl.isBlank() || apiKey.isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE,
                    "未配置语音转文字服务（请在「模型配置」配置接口地址或配置 CRM_AI_ASR_BASE_URL）");
        }
        if (audioBytes == null || audioBytes.length == 0) {
            throw new BizException("音频文件为空");
        }
        String safeName = (filename == null || filename.isBlank())
                ? "voice.webm"
                : filename.replaceAll("[\"\\r\\n]", "_");
        String mime = (contentType == null || contentType.isBlank())
                ? "application/octet-stream"
                : contentType;

        try {
            String boundary = "----CrmAsr" + UUID.randomUUID().toString().replace("-", "");
            byte[] payload = buildMultipartBody(boundary, audioBytes, safeName, mime);

            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/audio/transcriptions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Authorization", "Bearer " + apiKey);
            if (explicitBaseUrl.isBlank()) {
                AiModelConfigService.applyProviderHeaders(rb, aiConfig.current());
            }
            HttpRequest req = rb.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();

            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() / 100 != 2) {
                String body = resp.body() == null ? "" : resp.body();
                log.warn("ASR 转写失败 HTTP {}: {}", resp.statusCode(),
                        body.substring(0, Math.min(300, body.length())));
                throw new BizException(HttpStatus.BAD_GATEWAY,
                        "语音转写服务返回 HTTP " + resp.statusCode() + "（当前模型服务可能未开启 /audio/transcriptions，可配置 CRM_AI_ASR_BASE_URL）");
            }
            String body = resp.body() == null ? "" : resp.body().trim();
            if (body.startsWith("{")) {
                JsonNode node = json.readTree(body);
                String text = node.path("text").asText("").trim();
                if (!text.isEmpty()) return text;
            }
            return body;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("ASR 转写异常", e);
            throw new BizException(HttpStatus.BAD_GATEWAY, "语音转写调用异常：" + e.getMessage());
        }
    }

    private byte[] buildMultipartBody(String boundary, byte[] audioBytes, String filename, String mime)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeField(out, boundary, "model", model);
        writeField(out, boundary, "language", "zh");
        writeField(out, boundary, "response_format", "json");

        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(audioBytes);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write((value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
