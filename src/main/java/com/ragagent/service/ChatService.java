package com.ragagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.entity.ConversationEntity;
import com.ragagent.entity.MessageEntity;
import com.ragagent.entity.MessageRole;
import com.ragagent.repository.ConversationRepository;
import com.ragagent.repository.MessageRepository;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * RAG 问答服务：
 *  1. 把问题向量化，在 Redis 向量库检索 Top-K 相关片段；
 *  2. 拼接系统提示 + 多轮历史 + 参考资料，调用 DeepSeek 流式生成；
 *  3. 通过 SSE 逐字推送，结束后把整轮对话写入 MySQL。
 */
@Slf4j
@Service
public class ChatService {

    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final StreamingChatModel streamingChatModel;
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final ObjectMapper objectMapper;

    @Value("${rag.retrieve.top-k:4}")
    private int topK;
    /** 带入 Prompt 的历史消息条数上限（避免 token 过长） */
    @Value("${rag.retrieve.history-limit:10}")
    private int historyLimit;
    /** 相似度下限：低于此分数的片段视为不相关，不返回为来源、也不作为参考资料 */
    @Value("${rag.retrieve.min-score:0.6}")
    private double minScore;

    public ChatService(EmbeddingModel embeddingModel,
                       EmbeddingStore<TextSegment> embeddingStore,
                       StreamingChatModel streamingChatModel,
                       ConversationRepository conversationRepository,
                       MessageRepository messageRepository,
                       ObjectMapper objectMapper) {
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.streamingChatModel = streamingChatModel;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * 发起一次提问，返回 SSE 流。
     * 事件类型：meta(会话信息) -> sources(引用来源) -> token(逐字答案)* -> done / error
     */
    public SseEmitter chat(Long conversationId, String question) {
        // 0 表示不超时（由流式回调负责 complete）
        SseEmitter emitter = new SseEmitter(0L);

        // 1. 解析/新建会话
        ConversationEntity conversation = resolveConversation(conversationId, question);

        // 2. 取历史（必须在落当前问题之前），再落当前用户问题
        List<MessageEntity> history = messageRepository
                .findByConversationIdOrderByCreatedAtAsc(conversation.getId());
        saveMessage(conversation.getId(), MessageRole.USER, question, null);

        // 3. 检索 Top-K 相关片段
        List<EmbeddingMatch<TextSegment>> matches = retrieve(question);

        try {
            // 推送会话元信息（前端拿 conversationId 续聊）
            emitter.send(SseEmitter.event().name("meta")
                    .data(Map.of("conversationId", conversation.getId(),
                            "title", conversation.getTitle())));
            // 推送引用来源
            List<Map<String, Object>> sources = buildSources(matches);
            emitter.send(SseEmitter.event().name("sources").data(sources));

            // 4. 拼 Prompt
            List<ChatMessage> messages = buildMessages(history, question, matches);

            // 5. 流式调用 DeepSeek
            StringBuilder answer = new StringBuilder();
            String sourcesJson = objectMapper.writeValueAsString(sources);

            streamingChatModel.chat(ChatRequest.builder().messages(messages).build(),
                    new StreamingChatResponseHandler() {
                        @Override
                        public void onPartialResponse(String partial) {
                            answer.append(partial);
                            try {
                                emitter.send(SseEmitter.event().name("token")
                                        .data(Map.of("text", partial)));
                            } catch (Exception e) {
                                log.warn("推送 token 失败: {}", e.getMessage());
                            }
                        }

                        @Override
                        public void onCompleteResponse(ChatResponse response) {
                            // 落库助手回答 + 引用来源
                            saveMessage(conversation.getId(), MessageRole.ASSISTANT,
                                    answer.toString(), sourcesJson);
                            try {
                                emitter.send(SseEmitter.event().name("done").data(Map.of()));
                            } catch (Exception ignored) {
                            }
                            emitter.complete();
                            log.info("问答完成: conversationId={}, 答案长度={}",
                                    conversation.getId(), answer.length());
                        }

                        @Override
                        public void onError(Throwable error) {
                            log.error("DeepSeek 流式生成失败: conversationId={}",
                                    conversation.getId(), error);
                            try {
                                emitter.send(SseEmitter.event().name("error")
                                        .data(Map.of("message", String.valueOf(error.getMessage()))));
                            } catch (Exception ignored) {
                            }
                            emitter.complete();
                        }
                    });
        } catch (Exception e) {
            log.error("发起问答失败: conversationId={}", conversation.getId(), e);
            emitter.completeWithError(e);
        }

        return emitter;
    }

    /** 检索 Top-K 相关片段 */
    private List<EmbeddingMatch<TextSegment>> retrieve(String question) {
        Embedding queryEmbedding = embeddingModel.embed(question).content();
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(topK)
                .minScore(minScore)   // 过滤掉低于阈值的不相关片段，避免硬凑满 topK 条来源
                .build();
        return embeddingStore.search(request).matches();
    }

    /** 构造发给 DeepSeek 的消息列表：系统提示 + 历史 + （参考资料 + 当前问题） */
    private List<ChatMessage> buildMessages(List<MessageEntity> history,
                                            String question,
                                            List<EmbeddingMatch<TextSegment>> matches) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(
                "你是一个企业知识库助手。请严格根据下面提供的「参考资料」回答用户的问题。\n" +
                "如果参考资料中没有相关信息，请明确回答「根据已上传的文档，我无法找到相关信息」，不要编造。\n" +
                "回答使用简体中文，简洁准确。"));

        // 带入最近若干条历史，支持多轮追问
        int from = Math.max(0, history.size() - historyLimit);
        for (MessageEntity m : history.subList(from, history.size())) {
            if (m.getRole() == MessageRole.USER) {
                messages.add(UserMessage.from(m.getContent()));
            } else {
                messages.add(AiMessage.from(m.getContent()));
            }
        }

        // 当前问题 + 检索到的参考资料
        StringBuilder context = new StringBuilder();
        if (matches.isEmpty()) {
            context.append("（未检索到相关参考资料）\n");
        } else {
            for (int i = 0; i < matches.size(); i++) {
                TextSegment seg = matches.get(i).embedded();
                String fileName = seg.metadata().getString("fileName");
                context.append("【片段").append(i + 1).append("】")
                        .append(fileName == null ? "" : "（来自 " + fileName + "）").append("\n")
                        .append(seg.text()).append("\n\n");
            }
        }
        messages.add(UserMessage.from(
                "参考资料：\n" + context + "\n用户问题：" + question));
        return messages;
    }

    /** 把检索结果转成可返回/落库的来源列表 */
    private List<Map<String, Object>> buildSources(List<EmbeddingMatch<TextSegment>> matches) {
        List<Map<String, Object>> sources = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> match : matches) {
            TextSegment seg = match.embedded();
            String text = seg.text();
            String snippet = text.length() > 120 ? text.substring(0, 120) + "..." : text;
            Map<String, Object> s = new java.util.HashMap<>();
            s.put("documentId", seg.metadata().getString("documentId"));
            s.put("fileName", seg.metadata().getString("fileName"));
            s.put("score", match.score());
            s.put("snippet", snippet);
            sources.add(s);
        }
        return sources;
    }

    /** 解析会话：传入 id 则复用，否则新建并用问题前 20 字作标题 */
    private ConversationEntity resolveConversation(Long conversationId, String question) {
        if (conversationId != null) {
            return conversationRepository.findById(conversationId)
                    .orElseThrow(() -> new IllegalArgumentException("会话不存在: " + conversationId));
        }
        ConversationEntity conv = new ConversationEntity();
        conv.setTitle(question.length() > 20 ? question.substring(0, 20) : question);
        return conversationRepository.save(conv);
    }

    private void saveMessage(Long conversationId, MessageRole role, String content, String sources) {
        MessageEntity msg = new MessageEntity();
        msg.setConversationId(conversationId);
        msg.setRole(role);
        msg.setContent(content);
        msg.setSources(sources);
        messageRepository.save(msg);
        // 触发会话 updatedAt 刷新，便于按最近排序
        conversationRepository.findById(conversationId).ifPresent(conversationRepository::save);
    }

    /** 列出所有会话 */
    public List<ConversationEntity> listConversations() {
        return conversationRepository.findAllByOrderByUpdatedAtDesc();
    }

    /** 取某会话的历史消息 */
    public List<MessageEntity> listMessages(Long conversationId) {
        return messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
    }
}
