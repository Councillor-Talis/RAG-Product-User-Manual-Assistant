package com.ragagent.config;

import dev.langchain4j.community.store.embedding.redis.RedisEmbeddingStore;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import redis.clients.jedis.JedisPooled;

/**
 * LangChain4j 核心组件配置：
 *  - EmbeddingModel：硅基流动 bge-m3（OpenAI 兼容接口）
 *  - ChatModel：DeepSeek（OpenAI 兼容接口）
 *  - EmbeddingStore：Redis（RediSearch）向量库
 */
@Configuration
public class LangChain4jConfig {

    @Value("${rag.siliconflow.api-key}")
    private String siliconflowApiKey;
    @Value("${rag.siliconflow.base-url}")
    private String siliconflowBaseUrl;
    @Value("${rag.siliconflow.embedding-model}")
    private String embeddingModelName;

    @Value("${rag.deepseek.api-key}")
    private String deepseekApiKey;
    @Value("${rag.deepseek.base-url}")
    private String deepseekBaseUrl;
    @Value("${rag.deepseek.chat-model}")
    private String chatModelName;

    @Value("${rag.vector.host}")
    private String vectorHost;
    @Value("${rag.vector.port}")
    private int vectorPort;
    @Value("${rag.vector.dimension}")
    private int vectorDimension;
    @Value("${rag.vector.index-name}")
    private String vectorIndexName;

    /** 硅基流动 Embedding 模型 */
    @Bean
    public EmbeddingModel embeddingModel() {
        return OpenAiEmbeddingModel.builder()
                .baseUrl(siliconflowBaseUrl)
                .apiKey(siliconflowApiKey)
                .modelName(embeddingModelName)
                .build();
    }

    /** DeepSeek Chat 模型 */
    @Bean
    public ChatModel chatModel() {
        return OpenAiChatModel.builder()
                .baseUrl(deepseekBaseUrl)
                .apiKey(deepseekApiKey)
                .modelName(chatModelName)
                .build();
    }

    /** DeepSeek 流式 Chat 模型（用于 SSE 逐字返回） */
    @Bean
    public StreamingChatModel streamingChatModel() {
        return OpenAiStreamingChatModel.builder()
                .baseUrl(deepseekBaseUrl)
                .apiKey(deepseekApiKey)
                .modelName(chatModelName)
                .build();
    }

    /** Redis 向量库（通过 JedisPooled 连接 RediSearch） */
    @Bean
    public EmbeddingStore<TextSegment> embeddingStore() {
        JedisPooled jedis = new JedisPooled(vectorHost, vectorPort);
        return RedisEmbeddingStore.builder()
                .unifiedJedis(jedis)
                .indexName(vectorIndexName)
                .dimension(vectorDimension)
                // 声明需要持久化/可过滤的元数据字段，用于检索时按文档溯源
                .metadataKeys(java.util.List.of("documentId", "fileName"))
                .build();
    }
}
