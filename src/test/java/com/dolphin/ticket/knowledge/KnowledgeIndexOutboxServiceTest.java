package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionRepository;
import com.dolphin.ticket.knowledge.repo.KbIndexOutboxEntity;
import com.dolphin.ticket.knowledge.repo.KbIndexOutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 索引 outbox:落待办、提交后消费、过期保护、失败重试与滞留回收。 */
class KnowledgeIndexOutboxServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T00:00:00Z");

    private final KbIndexOutboxRepository outboxRepository = mock(KbIndexOutboxRepository.class);
    private final KbArticleRepository articleRepository = mock(KbArticleRepository.class);
    private final KbArticleVersionRepository versionRepository = mock(KbArticleVersionRepository.class);
    private final KnowledgeIndexer indexer = mock(KnowledgeIndexer.class);

    private KnowledgeProperties properties;
    private KnowledgeIndexOutboxService service;

    @BeforeEach
    void setUp() {
        properties = new KnowledgeProperties();
        properties.getOutbox().setMaxAttempts(2);
        properties.getOutbox().setStaleAfter(Duration.ofMinutes(5));
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(isA(TransactionDefinition.class)))
                .thenReturn(mock(TransactionStatus.class));
        service = new KnowledgeIndexOutboxService(outboxRepository, articleRepository, versionRepository,
                indexer, properties, Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry(),
                transactionManager);
    }

    @Test
    void enqueueStoresPendingRow() {
        KbIndexOutboxEntity saved = mock(KbIndexOutboxEntity.class);
        when(saved.getId()).thenReturn(7L);
        when(outboxRepository.save(any(KbIndexOutboxEntity.class))).thenReturn(saved);

        Long id = service.enqueue(KbIndexOutboxEntity.OP_PUBLISH, "a-1", 3);

        assertThat(id).isEqualTo(7L);
        ArgumentCaptor<KbIndexOutboxEntity> captor = ArgumentCaptor.forClass(KbIndexOutboxEntity.class);
        verify(outboxRepository).save(captor.capture());
        KbIndexOutboxEntity row = captor.getValue();
        assertThat(row.getOperation()).isEqualTo(KbIndexOutboxEntity.OP_PUBLISH);
        assertThat(row.getArticleId()).isEqualTo("a-1");
        assertThat(row.getVersionNo()).isEqualTo(3);
        assertThat(row.getStatus()).isEqualTo(KbIndexOutboxEntity.STATUS_PENDING);
    }

    @Test
    void publishDispatchesIndexerAndMarksDone() {
        KbIndexOutboxEntity row = pendingRow(1L, KbIndexOutboxEntity.OP_PUBLISH, "a-1", 2);
        KbArticleEntity article = mock(KbArticleEntity.class);
        KbArticleVersionEntity version = mock(KbArticleVersionEntity.class);
        when(outboxRepository.findById(1L)).thenReturn(Optional.of(row));
        when(outboxRepository.markStatus(any(), anyString(), anyString(), any())).thenReturn(1);
        when(articleRepository.findById("a-1")).thenReturn(Optional.of(article));
        when(article.getStatus()).thenReturn(KbArticleEntity.STATUS_PUBLISHED);
        when(article.getPublishedVersion()).thenReturn(2);
        when(versionRepository.findByArticleIdAndVersion("a-1", 2)).thenReturn(Optional.of(version));

        int processed = service.dispatch(List.of(1L));

        assertThat(processed).isEqualTo(1);
        verify(indexer).index(article, version);
        verify(outboxRepository).markStatus(1L, KbIndexOutboxEntity.STATUS_PENDING,
                KbIndexOutboxEntity.STATUS_PROCESSING, NOW);
        verify(outboxRepository).markStatus(1L, KbIndexOutboxEntity.STATUS_PROCESSING,
                KbIndexOutboxEntity.STATUS_DONE, NOW);
    }

    @Test
    void obsoletePublishIsSkippedWithoutIndexing() {
        KbIndexOutboxEntity row = pendingRow(2L, KbIndexOutboxEntity.OP_PUBLISH, "a-2", 1);
        KbArticleEntity article = mock(KbArticleEntity.class);
        when(outboxRepository.findById(2L)).thenReturn(Optional.of(row));
        when(outboxRepository.markStatus(any(), anyString(), anyString(), any())).thenReturn(1);
        when(articleRepository.findById("a-2")).thenReturn(Optional.of(article));
        when(article.getStatus()).thenReturn(KbArticleEntity.STATUS_PUBLISHED);
        when(article.getPublishedVersion()).thenReturn(2);

        service.dispatch(List.of(2L));

        verify(indexer, never()).index(any(), any());
        verify(outboxRepository).markStatus(2L, KbIndexOutboxEntity.STATUS_PROCESSING,
                KbIndexOutboxEntity.STATUS_DONE, NOW);
    }

    @Test
    void removeSkipsVersionThatIsCurrentlyPublished() {
        KbIndexOutboxEntity row = pendingRow(3L, KbIndexOutboxEntity.OP_REMOVE, "a-3", 4);
        KbArticleEntity article = mock(KbArticleEntity.class);
        when(outboxRepository.findById(3L)).thenReturn(Optional.of(row));
        when(outboxRepository.markStatus(any(), anyString(), anyString(), any())).thenReturn(1);
        when(articleRepository.findById("a-3")).thenReturn(Optional.of(article));
        when(article.getStatus()).thenReturn(KbArticleEntity.STATUS_PUBLISHED);
        when(article.getPublishedVersion()).thenReturn(4);

        service.dispatch(List.of(3L));

        verify(indexer, never()).remove(anyString(), eq(4));
        verify(outboxRepository).markStatus(3L, KbIndexOutboxEntity.STATUS_PROCESSING,
                KbIndexOutboxEntity.STATUS_DONE, NOW);
    }

    @Test
    void failureRetriesThenMarksFailedAtLimit() {
        KbIndexOutboxEntity retry = pendingRow(4L, KbIndexOutboxEntity.OP_REMOVE, "a-4", 1);
        KbIndexOutboxEntity dead = pendingRow(5L, KbIndexOutboxEntity.OP_REMOVE, "a-5", 1);
        when(retry.getAttempts()).thenReturn(0);
        when(dead.getAttempts()).thenReturn(1);
        when(outboxRepository.findById(4L)).thenReturn(Optional.of(retry));
        when(outboxRepository.findById(5L)).thenReturn(Optional.of(dead));
        when(outboxRepository.markStatus(any(), anyString(), anyString(), any())).thenReturn(1);
        when(articleRepository.findById(anyString())).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new IllegalStateException("qdrant down"))
                .when(indexer).remove(anyString(), org.mockito.ArgumentMatchers.anyInt());

        service.dispatch(List.of(4L, 5L));

        verify(outboxRepository).finish(4L, KbIndexOutboxEntity.STATUS_PENDING, 1,
                "qdrant down", NOW);
        verify(outboxRepository).finish(5L, KbIndexOutboxEntity.STATUS_FAILED, 2,
                "qdrant down", NOW);
    }

    @Test
    void drainConsumesPendingInBatches() {
        KbIndexOutboxEntity first = pendingRow(6L, KbIndexOutboxEntity.OP_REMOVE, "a-6", 1);
        KbIndexOutboxEntity second = pendingRow(7L, KbIndexOutboxEntity.OP_REMOVE, "a-7", 1);
        when(outboxRepository.findTop50ByStatusOrderByIdAsc(KbIndexOutboxEntity.STATUS_PENDING))
                .thenReturn(List.of(first, second));
        when(outboxRepository.findById(6L)).thenReturn(Optional.of(first));
        when(outboxRepository.findById(7L)).thenReturn(Optional.of(second));
        when(outboxRepository.markStatus(any(), anyString(), anyString(), any())).thenReturn(1);
        when(articleRepository.findById(anyString())).thenReturn(Optional.empty());

        int processed = service.drain(1);

        assertThat(processed).isEqualTo(1);
        verify(indexer).remove("a-6", 1);
        verify(indexer, never()).remove("a-7", 1);
    }

    @Test
    void recoverStaleUsesConfiguredThreshold() {
        service.recoverStale();

        verify(outboxRepository).resetStale(NOW.minus(Duration.ofMinutes(5)), NOW);
    }

    private static KbIndexOutboxEntity pendingRow(Long id, String operation, String articleId, int version) {
        KbIndexOutboxEntity row = mock(KbIndexOutboxEntity.class);
        when(row.getId()).thenReturn(id);
        when(row.getOperation()).thenReturn(operation);
        when(row.getArticleId()).thenReturn(articleId);
        when(row.getVersionNo()).thenReturn(version);
        when(row.getStatus()).thenReturn(KbIndexOutboxEntity.STATUS_PENDING);
        return row;
    }
}
