package com.ragagent.controller;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 连通性验证接口：用于确认硅基流动 Embedding 与 DeepSeek Chat 两个 API 是否可用。
 * 第一步搭好骨架后，访问这两个接口验证整条链路。
 */
@RestController
@RequestMapping("/api/ping")
public class PingController {

    private final EmbeddingModel embeddingModel;
    private final ChatModel chatModel;

    public PingController(EmbeddingModel embeddingModel, ChatModel chatModel) {
        this.embeddingModel = embeddingModel;
        this.chatModel = chatModel;
    }

    /** 验证硅基流动 Embedding：返回向量维度和前几位数值 */
    @GetMapping("/embedding")
    public Map<String, Object> embedding(@RequestParam(defaultValue = "你好，世界") String text) {
        Embedding e = embeddingModel.embed(text).content();
        float[] v = e.vector();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("text", text);
        result.put("dimension", e.dimension());
        result.put("preview", Arrays.toString(Arrays.copyOf(v, Math.min(5, v.length))));
        return result;
    }

    /** 验证 DeepSeek Chat：返回模型回答 */
    @GetMapping("/chat")
    public Map<String, Object> chat(@RequestParam(defaultValue = "用一句话介绍你自己") String q) {
        String answer = chatModel.chat(q);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("question", q);
        result.put("answer", answer);
        return result;
    }
}
