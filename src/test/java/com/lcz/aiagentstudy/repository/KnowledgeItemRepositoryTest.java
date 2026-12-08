package com.lcz.aiagentstudy.repository;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class KnowledgeItemRepositoryTest {
    @Test
    void sendsTheChapterListAsOneCompactStatement() {
        var jdbc = mock(JdbcTemplate.class);
        var userId = UUID.randomUUID();
        var statement = ArgumentCaptor.forClass(String.class);

        new KnowledgeItemRepository(jdbc).findAllByUserId(userId);

        verify(jdbc).query(statement.capture(), ArgumentMatchers.<RowMapper<KnowledgeItemRepository.SectionRow>>any(),
                eq(userId));
        assertThat(statement.getValue()).doesNotContain("\n", "\r").contains("where ki.user_id = ?");
        assertThat(statement.getValue().getBytes(StandardCharsets.UTF_8)).hasSizeLessThan(1200);
    }
}
