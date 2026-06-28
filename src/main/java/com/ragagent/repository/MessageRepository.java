package com.ragagent.repository;

import com.ragagent.entity.MessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

    /** 按时间正序取某会话的全部消息 */
    List<MessageEntity> findByConversationIdOrderByCreatedAtAsc(Long conversationId);
}
