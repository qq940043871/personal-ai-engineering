package com.openclaw.harness.provider;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openclaw.harness.util.Json;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 手写 HTTP 薄客户端：OkHttp + Jackson，无任何模型 SDK。
 *
 * <p>对应 Python 版里 openai / anthropic SDK 的角色——只负责把请求发出去、把 JSON 读回来。</p>
 */
public class HttpClient {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient http;
    private final ObjectMapper mapper = Json.mapper();

    public HttpClient() {
        this(new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build());
    }

    public HttpClient(OkHttpClient http) {
        this.http = http;
    }

    /** POST JSON，返回解析后的根节点（失败抛 IOException）。 */
    public JsonNode postJson(String url, Map<String, Object> body, String... extraHeaders) throws IOException {
        String payload = mapper.writeValueAsString(body);
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(RequestBody.create(payload, JSON));
        for (int i = 0; i + 1 < extraHeaders.length; i += 2) {
            builder.addHeader(extraHeaders[i], extraHeaders[i + 1]);
        }
        try (Response response = http.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code() + " " + response.message() + " from " + url
                        + (text.isEmpty() ? "" : " : " + truncate(text, 500)));
            }
            return mapper.readTree(text);
        }
    }

    /**
     * 执行原始请求并返回 okhttp 响应（流式 SSE 解析用）。
     *
     * <p>调用方负责关闭响应（okhttp3.Response 实现了 Closeable）。</p>
     */
    public okhttp3.Response execute(Request request) throws IOException {
        return http.newCall(request).execute();
    }

    public String postRaw(String url, String payload, String... extraHeaders) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(RequestBody.create(payload, JSON));
        for (int i = 0; i + 1 < extraHeaders.length; i += 2) {
            builder.addHeader(extraHeaders[i], extraHeaders[i + 1]);
        }
        try (Response response = http.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code() + " " + response.message() + " from " + url
                        + (text.isEmpty() ? "" : " : " + truncate(text, 500)));
            }
            return text;
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
