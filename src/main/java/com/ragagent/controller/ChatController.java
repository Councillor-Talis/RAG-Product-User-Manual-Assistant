package com.ragagent.controller;

import com.ragagent.entity.ConversationEntity;
import com.ragagent.entity.MessageEntity;
import com.ragagent.service.ChatService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /** 提问（SSE 流式返回答案） */
    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody ChatRequestDto req) {
        return chatService.chat(req.conversationId(), req.question());
    }

    /** 会话列表 */
    @GetMapping("/conversations")
    public List<Map<String, Object>> conversations() {
        return chatService.listConversations().stream().map(this::toConvView).toList();
    }

    /** 某会话的历史消息 */
    @GetMapping("/conversations/{id}/messages")
    public List<Map<String, Object>> messages(@PathVariable Long id) {
        return chatService.listMessages(id).stream().map(this::toMsgView).toList();
    }

    private Map<String, Object> toConvView(ConversationEntity c) {
        return Map.of(
                "id", c.getId(),
                "title", c.getTitle() == null ? "" : c.getTitle(),
                "createdAt", String.valueOf(c.getCreatedAt()),
                "updatedAt", String.valueOf(c.getUpdatedAt()));
    }

    private Map<String, Object> toMsgView(MessageEntity m) {
        return Map.of(
                "id", m.getId(),
                "role", m.getRole().name(),
                "content", m.getContent() == null ? "" : m.getContent(),
                "sources", m.getSources() == null ? "" : m.getSources(),
                "createdAt", String.valueOf(m.getCreatedAt()));
    }

    /** 提问请求体 */
    public record ChatRequestDto(Long conversationId, String question) {
    }
}
