package com.ragagent.repository;

import com.ragagent.entity.ConversationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConversationRepository extends JpaRepository<ConversationEntity, Long> {

    /** 按更新时间倒序列出会话 */
    List<ConversationEntity> findAllByOrderByUpdatedAtDesc();
}
