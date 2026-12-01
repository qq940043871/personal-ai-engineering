package com.multiagent.v2.repository;

import com.multiagent.v2.entity.ChatMessageEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, Long> {

    List<ChatMessageEntity> findByThreadIdOrderByCreatedAtAsc(String threadId);

    Page<ChatMessageEntity> findByAgentIdOrderByCreatedAtDesc(Long agentId, Pageable pageable);

    // ── 成本聚合（只统计带 modelName 的调用记录）────────────────

    @Query("select coalesce(sum(m.tokenCount), 0) from ChatMessageEntity m "
            + "where m.modelName is not null and m.createdAt between :from and :to")
    Long sumTokensBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select coalesce(sum(m.tokenCount), 0) from ChatMessageEntity m "
            + "where m.modelName is not null and m.agentId = :agentId and m.createdAt between :from and :to")
    Long sumTokensByAgentBetween(@Param("agentId") Long agentId,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to);

    @Query("select m.modelName, coalesce(sum(m.tokenCount), 0), count(m) from ChatMessageEntity m "
            + "where m.modelName is not null and m.createdAt between :from and :to "
            + "group by m.modelName order by sum(m.tokenCount) desc")
    List<Object[]> sumTokensGroupByModel(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select m.agentId, coalesce(sum(m.tokenCount), 0), count(m) from ChatMessageEntity m "
            + "where m.modelName is not null and m.createdAt between :from and :to "
            + "group by m.agentId order by sum(m.tokenCount) desc")
    List<Object[]> sumTokensGroupByAgent(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select coalesce(sum(m.tokenCount), 0) from ChatMessageEntity m "
            + "where m.modelName is not null and m.threadId = :threadId")
    Long sumTokensByThread(@Param("threadId") String threadId);
}
